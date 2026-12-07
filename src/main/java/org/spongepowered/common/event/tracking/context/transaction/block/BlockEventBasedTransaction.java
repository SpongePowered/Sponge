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
package org.spongepowered.common.event.tracking.context.transaction.block;

import com.google.common.collect.ImmutableList;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.checkerframework.checker.nullness.qual.MonotonicNonNull;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.block.BlockSnapshot;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.block.transaction.Operation;
import org.spongepowered.api.event.Cause;
import org.spongepowered.api.event.SpongeEventFactory;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.common.SpongeCommon;
import org.spongepowered.common.SpongeServer;
import org.spongepowered.common.block.SpongeBlockSnapshot;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.context.transaction.GameTransaction;
import org.spongepowered.common.event.tracking.context.transaction.type.TransactionTypes;
import org.spongepowered.common.event.tracking.context.transaction.world.WorldBasedTransaction;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

abstract class BlockEventBasedTransaction extends WorldBasedTransaction<ChangeBlockEvent.All> {

    final BlockPos affectedPosition;
    final BlockState originalState;

    private @MonotonicNonNull Supplier<BlockTransaction> eventTransaction;
    // Cancelled by a platform event before Sponge's own event is thrown, so it starts out invalid there
    boolean vetoed;

    BlockEventBasedTransaction(final BlockPos affectedPosition, final BlockState originalState, final ResourceKey worldKey) {
        super(TransactionTypes.BLOCK.get(), worldKey);
        this.affectedPosition = affectedPosition.immutable();
        this.originalState = originalState;
    }

    @Override
    public final Optional<ChangeBlockEvent.All> generateEvent(
        final PhaseContext<@NonNull ?> context,
        final @Nullable GameTransaction<@NonNull ?> parent,
        final ImmutableList<GameTransaction<ChangeBlockEvent.All>> transactions,
        final Cause currentCause
    ) {
        final Optional<ServerWorld> o = ((SpongeServer) SpongeCommon.server()).worldManager().world(this.worldKey);
        if (!o.isPresent()) {
            return Optional.empty();
        }

        final Map<Vector3i, BlockTransaction> eventTransactions = new HashMap<>();
        final Set<Vector3i> vetoedPositions = new HashSet<>();
        for (final GameTransaction<@NonNull ?> transaction : transactions) {
            final BlockEventBasedTransaction blockTransaction = (BlockEventBasedTransaction) transaction;
            if (!blockTransaction.actualBlockTransaction()) {
                continue;
            }
            if (blockTransaction.vetoed) {
                vetoedPositions.add(VecHelper.toVector3i(blockTransaction.affectedPosition));
            }
            final SpongeBlockSnapshot original = blockTransaction.getOriginalSnapshot();
            final SpongeBlockSnapshot result = blockTransaction.getResultingSnapshot();
            final Operation operation = context.getBlockOperation(original, result);
            final BlockTransaction eventTransaction = new BlockTransaction(original, result, operation);
            final BlockTransaction mergedEventTransaction = eventTransactions.merge(eventTransaction.original().position(), eventTransaction, (oldValue, newValue) -> {
                final ImmutableList.Builder<BlockSnapshot> intermediary = ImmutableList.builderWithExpectedSize(oldValue.intermediary().size() + 1);
                intermediary.addAll(oldValue.intermediary());
                intermediary.add(oldValue.finalReplacement());
                final Operation mergedOperation = context.getBlockOperation((SpongeBlockSnapshot) oldValue.original(), (SpongeBlockSnapshot) newValue.finalReplacement());
                return new BlockTransaction(oldValue.original(), newValue.finalReplacement(), intermediary.build(), mergedOperation);
            });
            // Only the original transaction should perform the cancellation.
            if (eventTransaction == mergedEventTransaction) {
                blockTransaction.eventTransaction = () -> eventTransactions.get(eventTransaction.original().position());
            }
        }

        if (eventTransactions.isEmpty()) {
            return Optional.empty();
        }
        // Invalidated once merged, since merging a later change at the same position makes a new transaction
        vetoedPositions.forEach(position -> eventTransactions.get(position).invalidate());

        return Optional.of(SpongeEventFactory.createChangeBlockEventAll(
            currentCause,
            ImmutableList.copyOf(eventTransactions.values()),
            o.get()
        ));
    }

    protected boolean actualBlockTransaction() {
        return true;
    }

    protected abstract SpongeBlockSnapshot getResultingSnapshot();

    protected abstract SpongeBlockSnapshot getOriginalSnapshot();

    @Override
    public final boolean markCancelledTransactions(final ChangeBlockEvent.All event,
        final ImmutableList<? extends GameTransaction<ChangeBlockEvent.All>> blockTransactions
    ) {
        boolean cancelledAny = false;
        if (event.isCancelled()) {
            event.transactions().forEach(BlockTransaction::invalidate);
        }
        for (final GameTransaction<ChangeBlockEvent.All> gameTransaction : blockTransactions) {
            final BlockEventBasedTransaction blockTransaction = (BlockEventBasedTransaction) gameTransaction;
            if (blockTransaction.eventTransaction != null && !blockTransaction.eventTransaction.get().isValid()) {
                cancelledAny = true;
                gameTransaction.markCancelled();
            }
        }

        return cancelledAny;
    }

    /**
     * Cancels this change after its event has been thrown, because a later transaction that it cannot stay without was
     * cancelled. The transaction of this change in that event is invalidated as well, so that the change is restored
     * and {@link ChangeBlockEvent.Post} leaves it out.
     */
    @Override
    public final void cancelAfterEvent() {
        this.markCancelled();
        if (this.eventTransaction != null) {
            this.eventTransaction.get().invalidate();
        }
    }

    @Override
    public void postProcessEvent(final PhaseContext<@NonNull ?> context, final ChangeBlockEvent.All event) {
        for (final BlockTransaction transaction : event.transactions()) {
            if (transaction.isValid()) {
                transaction.custom().ifPresent(b ->
                    transaction.original().location().ifPresent(l ->
                        b.withLocation(l).restore(true, transaction.customFlag())));
            }
        }
    }

    @Override
    public void markEventAsCancelledIfNecessary(final ChangeBlockEvent.All event) {
        super.markEventAsCancelledIfNecessary(event);
        event.transactions().forEach(BlockTransaction::invalidate);
    }
}
