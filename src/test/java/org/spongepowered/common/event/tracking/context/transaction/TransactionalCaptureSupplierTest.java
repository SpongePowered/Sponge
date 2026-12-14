/*
 * This file is part of Sponge, licensed under the MIT License (MIT).
 *
 * Copyright (c) SpongePowered <https://www.spongepowered.org>
 * Copyright (c) contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package org.spongepowered.common.event.tracking.context.transaction;

import com.google.common.collect.ImmutableMultimap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.world.DefaultWorldKeys;
import org.spongepowered.common.event.tracking.BlockChangeFlagManager;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.StubPhaseState;
import org.spongepowered.common.event.tracking.context.transaction.effect.ProcessingSideEffect;

import java.util.Iterator;
import java.util.List;
import java.util.Objects;

/**
 * Which transaction the side effects of a transaction are judged against: the one that caused them, whatever batch
 * it ends up in and whatever order vanilla logs them in.
 */
public final class TransactionalCaptureSupplierTest {

    private static final BlockPos RAIL = new BlockPos(0, 300, 0);
    private static final BlockPos OTHER = new BlockPos(2, 300, 0);

    // A rail that lost its support drops itself and then removes itself. The removal is logged after the drops, and
    // must take them over, as it would if the drops were logged under it.
    @SuppressWarnings("deprecation")
    @Test
    void dropsLoggedBeforeTheirRemovalBelongToIt() {
        this.logDropsThen((context, transactor, drop) -> {
            final GameTransaction<@NonNull ?> removal = TransactionalCaptureSupplierTest.logRemoval(
                context,
                transactor,
                TransactionalCaptureSupplierTest.RAIL,
                Blocks.RAIL.defaultBlockState()
            );
            final Iterator<GameTransaction<@NonNull ?>> children = removal.childIterator();
            Assertions.assertTrue(children.hasNext(), "The removal has no side effects");
            Assertions.assertSame(drop, children.next(), "child of the removal");
        });
    }

    // Drops that something else was logged after stay where they are: only a removal that follows them directly is
    // theirs
    @SuppressWarnings("deprecation")
    @Test
    void dropsKeepTheirOwnerWhenAnotherTransactionFollowsThem() {
        this.logDropsThen((context, transactor, drop) -> {
            transactor.logTransaction(new StubTransaction("between"));
            final GameTransaction<@NonNull ?> removal = TransactionalCaptureSupplierTest.logRemoval(
                context,
                transactor,
                TransactionalCaptureSupplierTest.RAIL,
                Blocks.RAIL.defaultBlockState()
            );
            Assertions.assertFalse(removal.childIterator().hasNext(), "The removal took drops it does not follow");
        });
    }

    // The next change takes the drops only if it replaces the block they were computed from
    @SuppressWarnings("deprecation")
    @Test
    void dropsKeepTheirOwnerWhenTheNextChangeIsElsewhere() {
        this.logDropsThen((context, transactor, drop) -> {
            final GameTransaction<@NonNull ?> elsewhere = TransactionalCaptureSupplierTest.logRemoval(
                context,
                transactor,
                TransactionalCaptureSupplierTest.OTHER,
                Blocks.RAIL.defaultBlockState()
            );
            final GameTransaction<@NonNull ?> otherBlock = TransactionalCaptureSupplierTest.logRemoval(
                context,
                transactor,
                TransactionalCaptureSupplierTest.RAIL,
                Blocks.POWERED_RAIL.defaultBlockState()
            );
            Assertions.assertFalse(elsewhere.childIterator().hasNext(), "A removal elsewhere took the drops");
            Assertions.assertFalse(otherBlock.childIterator().hasNext(), "Another block's removal took the drops");
        });
    }

    // SpongeForge and SpongeNeo log a survival break's drops when the tool is used and leave their effect open, with
    // the tool's wear in an effect pushed onto the drops, so the removal is logged inside the drops' own effect. It is
    // their child already: it must keep its event, and must not take the effect it is logged in.
    @SuppressWarnings("deprecation")
    @Test
    void removalLoggedInsideTheDropsEffectKeepsItsEvent() {
        try (final PhaseContext<@NonNull ?> context = StubPhaseState.getInstance()
            .createPhaseContext(PhaseTracker.getInstance())
        ) {
            context.buildAndSwitch();
            final TransactionalCaptureSupplier transactor = context.getTransactor();
            final ServerLevel level = (ServerLevel) Sponge.server()
                .worldManager()
                .world(DefaultWorldKeys.DEFAULT)
                .orElseThrow();
            final EffectTransactor open = transactor.logBlockDrops(
                level,
                TransactionalCaptureSupplierTest.RAIL,
                Blocks.RAIL.defaultBlockState(),
                null
            );
            final GameTransaction<@NonNull ?> drops = Objects.requireNonNull(open.parent);
            try (final EffectTransactor ignored = transactor.pushEffect(
                new ResultingTransactionBySideEffect(ProcessingSideEffect.INVENTORY)
            )) {
                transactor.logTransaction(new StubTransaction("wear"));
            }
            final GameTransaction<@NonNull ?> removal = TransactionalCaptureSupplierTest.logRemoval(
                context,
                transactor,
                TransactionalCaptureSupplierTest.RAIL,
                Blocks.RAIL.defaultBlockState()
            );
            try {
                final List<EventByTransaction<@NonNull ?>> batched = TransactionalCaptureSupplier.batchTransactions(
                    drops,
                    null,
                    context,
                    ImmutableMultimap.builder()
                );
                Assertions.assertTrue(
                    batched.stream().anyMatch(event -> event.transactions().contains(removal)),
                    "The removal has no event"
                );
                Assertions.assertNull(removal.sideEffects, "The removal took the drops' side effects");
            } finally {
                transactor.clear();
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void logDropsThen(final DropsTest test) {
        try (final PhaseContext<@NonNull ?> context = StubPhaseState.getInstance()
            .createPhaseContext(PhaseTracker.getInstance())
        ) {
            context.buildAndSwitch();
            final TransactionalCaptureSupplier transactor = context.getTransactor();
            final ServerLevel level = (ServerLevel) Sponge.server()
                .worldManager()
                .world(DefaultWorldKeys.DEFAULT)
                .orElseThrow();
            final StubTransaction drop = new StubTransaction("drop");
            try (final EffectTransactor ignored = transactor.logBlockDrops(
                level,
                TransactionalCaptureSupplierTest.RAIL,
                Blocks.RAIL.defaultBlockState(),
                null
            )) {
                transactor.logTransaction(drop);
            }
            try {
                test.run(context, transactor, drop);
            } finally {
                transactor.clear();
            }
        }
    }

    private static GameTransaction<@NonNull ?> logRemoval(
        final PhaseContext<@NonNull ?> context,
        final TransactionalCaptureSupplier transactor,
        final BlockPos pos,
        final BlockState state
    ) {
        final ServerLevel level = (ServerLevel) Sponge.server()
            .worldManager()
            .world(DefaultWorldKeys.DEFAULT)
            .orElseThrow();
        return transactor.logPendingBlockChange(
            context,
            level,
            pos,
            state,
            Blocks.AIR.defaultBlockState(),
            BlockChangeFlagManager.fromNativeInt(Block.UPDATE_ALL),
            Block.UPDATE_LIMIT,
            null
        );
    }

    @FunctionalInterface
    private interface DropsTest {

        void run(PhaseContext<@NonNull ?> context, TransactionalCaptureSupplier transactor, StubTransaction drop);
    }

}
