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
package org.spongepowered.common.test.gametest.block;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.BlockSnapshot;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.entity.SpawnEntityEvent;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.MockPlayers;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The items a destroyed block drops belong to the change that destroyed it: invalidating that change, and only that
 * change, takes them back, and they are thrown as the drops of that destruction.
 *
 * <p>Game test functions run inside the server tick context, so the block changes a test makes are thrown together
 * when the tick unwinds. Uses {@code sponge:empty_3x3x3}, three blocks of air on each side.</p>
 */
@GameTestGroup("block_drop")
public final class BlockDropGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FIRST = new BlockPos(0, 1, 1);
    private static final BlockPos SECOND = new BlockPos(2, 1, 1);
    private static final BlockPos SUPPORT = new BlockPos(1, 0, 1);
    private static final BlockPos RAIL = new BlockPos(1, 1, 1);
    private static final BlockPos SOURCE = new BlockPos(1, 1, 1);
    private static final BlockPos WEST_END = new BlockPos(-1, 1, 1);
    private static final BlockPos EAST_END = new BlockPos(3, 1, 1);

    // Two dirt blocks destroyed in one tick are thrown in one ChangeBlockEvent.All. Invalidating the second must
    // restore it without dropping it, and must leave the first one's drop alone.
    @GameTest(structure = BlockDropGameTests.EMPTY, maxTicks = 40)
    void invalidatingOneBreakKeepsTheOtherDrop(final GameTestHelper helper) {
        helper.setBlock(BlockDropGameTests.FIRST, Blocks.DIRT);
        helper.setBlock(BlockDropGameTests.SECOND, Blocks.DIRT);
        final Vector3i first = VecHelper.toVector3i(helper.absolutePos(BlockDropGameTests.FIRST));
        final Vector3i second = VecHelper.toVector3i(helper.absolutePos(BlockDropGameTests.SECOND));
        final AtomicBoolean invalidated = new AtomicBoolean();
        final AtomicReference<Vector3i> dropCause = new AtomicReference<>();
        final EventListener<ChangeBlockEvent.All> invalidate = event -> event.transactions().stream()
            .filter(transaction -> transaction.original().position().equals(second))
            .filter(transaction -> transaction.original().state().type() == (Object) Blocks.DIRT)
            .forEach(transaction -> {
                transaction.invalidate();
                invalidated.set(true);
            });
        // Other tests break dirt in the same ticks, so only the drops at this test's dirt count. On 1.21.10 the
        // structure bounds do not hold the cell of a block at the edge of the structure.
        final AABB bounds = new AABB(helper.absolutePos(BlockDropGameTests.FIRST)).minmax(
            new AABB(helper.absolutePos(BlockDropGameTests.SECOND))
        ).inflate(0.9);
        final EventListener<SpawnEntityEvent> spawns = event -> {
            final boolean dirt = event.entities().stream()
                .anyMatch(entity -> entity instanceof final ItemEntity item
                    && item.getItem().is(Items.DIRT)
                    && bounds.contains(item.position()));
            if (dirt && !event.isCancelled()) {
                event.cause().first(BlockSnapshot.class).ifPresent(snapshot -> dropCause.set(snapshot.position()));
            }
        };
        SpongeGameTests.listen(ChangeBlockEvent.All.class, invalidate);
        SpongeGameTests.listen(SpawnEntityEvent.class, spawns);

        // A tick apart, since changes at one position in one capture are thrown as a single transaction
        helper.startSequence()
            .thenExecuteAfter(1, () -> {
                helper.getLevel().destroyBlock(helper.absolutePos(BlockDropGameTests.FIRST), true);
                helper.getLevel().destroyBlock(helper.absolutePos(BlockDropGameTests.SECOND), true);
            })
            .thenExecuteAfter(2, () -> {
                Sponge.eventManager().unregisterListeners(invalidate);
                Sponge.eventManager().unregisterListeners(spawns);
                GameTestAssertions.assertTrue(
                    helper,
                    invalidated.get(),
                    "No ChangeBlockEvent.All was thrown for the second dirt"
                );
                helper.assertBlockPresent(Blocks.AIR, BlockDropGameTests.FIRST);
                helper.assertBlockPresent(Blocks.DIRT, BlockDropGameTests.SECOND);
                GameTestAssertions.assertValueEqual(
                    helper,
                    BlockDropGameTests.count(helper, Items.DIRT, BlockDropGameTests.SECOND, 0.9),
                    0,
                    "dirt items at the invalidated dirt"
                );
                GameTestAssertions.assertValueEqual(
                    helper,
                    BlockDropGameTests.count(helper, Items.DIRT, BlockDropGameTests.FIRST, 0.9),
                    1,
                    "dirt items at the destroyed dirt"
                );
                GameTestAssertions.assertValueEqual(
                    helper,
                    dropCause.get(),
                    first,
                    "block snapshot in the cause of the first dirt's drop"
                );
            })
            .thenSucceed();
    }

    // A survival player breaking dirt with a shovel throws the change, and the dirt drops once. SpongeForge and
    // SpongeNeo log the break's drops when the tool is used, before the removal, inside the same side effect.
    @GameTest(structure = BlockDropGameTests.EMPTY, maxTicks = 40)
    void survivalBreakThrowsItsChange(final GameTestHelper helper) {
        helper.setBlock(BlockDropGameTests.FIRST, Blocks.DIRT);
        final ServerPlayer player = MockPlayers.survival(helper, new Vec3(2.5, 1, 2.5));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SHOVEL));
        final Vector3i dirt = VecHelper.toVector3i(helper.absolutePos(BlockDropGameTests.FIRST));
        final AtomicBoolean thrown = new AtomicBoolean();
        final EventListener<ChangeBlockEvent.All> listener = event -> {
            for (final BlockTransaction transaction : event.transactions()) {
                if (transaction.original().position().equals(dirt)
                    && transaction.original().state().type() == (Object) Blocks.DIRT
                ) {
                    thrown.set(true);
                }
            }
        };
        SpongeGameTests.listen(ChangeBlockEvent.All.class, listener);

        helper.startSequence()
            .thenExecuteAfter(1, () -> player.gameMode.destroyBlock(helper.absolutePos(BlockDropGameTests.FIRST)))
            .thenExecuteAfter(2, () -> {
                Sponge.eventManager().unregisterListeners(listener);
                GameTestAssertions.assertTrue(
                    helper,
                    thrown.get(),
                    "No ChangeBlockEvent.All was thrown for the broken dirt"
                );
                helper.assertBlockPresent(Blocks.AIR, BlockDropGameTests.FIRST);
                GameTestAssertions.assertValueEqual(
                    helper,
                    BlockDropGameTests.count(helper, Items.DIRT, BlockDropGameTests.FIRST, 0.9),
                    1,
                    "dirt items at the broken dirt"
                );
            })
            .thenSucceed();
    }

    // A rail that loses its support drops itself before it removes itself. Invalidating the rail's removal must
    // restore the rail without its drop, so that the rail exists once, as a block or as an item.
    @GameTest(structure = BlockDropGameTests.EMPTY, maxTicks = 40)
    void invalidatedRailRemovalLeavesNoDrop(final GameTestHelper helper) {
        helper.setBlock(BlockDropGameTests.SUPPORT, Blocks.STONE);
        helper.setBlock(BlockDropGameTests.RAIL, Blocks.RAIL);
        final Vector3i rail = VecHelper.toVector3i(helper.absolutePos(BlockDropGameTests.RAIL));
        final AtomicBoolean invalidated = new AtomicBoolean();
        final EventListener<ChangeBlockEvent.All> invalidate = event -> {
            for (final BlockTransaction transaction : event.transactions()) {
                if (transaction.original().position().equals(rail)
                    && transaction.original().state().type() == (Object) Blocks.RAIL
                    && !invalidated.getAndSet(true)
                ) {
                    transaction.invalidate();
                }
            }
        };

        helper.startSequence()
            .thenExecuteAfter(1, () -> {
                SpongeGameTests.listen(ChangeBlockEvent.All.class, invalidate);
                helper.setBlock(BlockDropGameTests.SUPPORT, Blocks.AIR);
            })
            .thenExecuteAfter(2, () -> {
                Sponge.eventManager().unregisterListeners(invalidate);
                GameTestAssertions.assertTrue(
                    helper,
                    invalidated.get(),
                    "No ChangeBlockEvent.All was thrown for the rail's removal"
                );
                final BlockPos railPos = helper.absolutePos(BlockDropGameTests.RAIL);
                final int blocks = helper.getLevel().getBlockState(railPos).is(Blocks.RAIL) ? 1 : 0;
                final int items = BlockDropGameTests.count(helper, Items.RAIL, BlockDropGameTests.RAIL, 2.0);
                GameTestAssertions.assertValueEqual(
                    helper,
                    blocks + items,
                    1,
                    "rails as blocks (" + blocks + ") and items (" + items + ")"
                );
            })
            .thenSucceed();
    }

    // Water flowing out of a source washes away a torch on each side in one fluid tick: each torch drops before it
    // is replaced, so the batch is [drop, removal, drop, removal]. Invalidating one removal must restore that torch
    // without its drop and leave the other torch's drop alone. Which removal comes last in the batch depends on the
    // order vanilla spreads in, so one test invalidates each.
    @GameTest(structure = BlockDropGameTests.EMPTY, maxTicks = 60)
    void invalidatedWestWashOutLeavesOnlyEastDrop(final GameTestHelper helper) {
        BlockDropGameTests.washOut(helper, BlockDropGameTests.SOURCE.west(), BlockDropGameTests.SOURCE.east());
    }

    @GameTest(structure = BlockDropGameTests.EMPTY, maxTicks = 60)
    void invalidatedEastWashOutLeavesOnlyWestDrop(final GameTestHelper helper) {
        BlockDropGameTests.washOut(helper, BlockDropGameTests.SOURCE.east(), BlockDropGameTests.SOURCE.west());
    }

    // Control: when no listener invalidates anything, each washed away torch drops once
    @GameTest(structure = BlockDropGameTests.EMPTY, maxTicks = 60)
    void washedAwayTorchesDropOnce(final GameTestHelper helper) {
        BlockDropGameTests.washOut(helper, BlockDropGameTests.SOURCE.west(), BlockDropGameTests.SOURCE.east(), false);
    }

    private static void washOut(final GameTestHelper helper, final BlockPos kept, final BlockPos washed) {
        BlockDropGameTests.washOut(helper, kept, washed, true);
    }

    private static void washOut(
        final GameTestHelper helper,
        final BlockPos kept,
        final BlockPos washed,
        final boolean invalidate
    ) {
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                if (z != 1) {
                    helper.setBlock(new BlockPos(x, 1, z), Blocks.GLASS);
                }
            }
        }
        // Water spreads only towards the nearest drop, which on 1.21.10 is on one side of the structure only, so both
        // ends of the channel are closed
        helper.setBlock(BlockDropGameTests.WEST_END, Blocks.GLASS);
        helper.setBlock(BlockDropGameTests.EAST_END, Blocks.GLASS);
        helper.setBlock(kept, Blocks.TORCH);
        helper.setBlock(washed, Blocks.TORCH);
        final BlockPos keptPos = helper.absolutePos(kept);
        final BlockPos washedPos = helper.absolutePos(washed);
        final Vector3i target = VecHelper.toVector3i(keptPos);
        final AtomicBoolean invalidated = new AtomicBoolean();
        final EventListener<ChangeBlockEvent.All> listener = event -> {
            for (final BlockTransaction transaction : event.transactions()) {
                if (invalidate
                    && transaction.original().position().equals(target)
                    && transaction.original().state().type() == (Object) Blocks.TORCH
                    && !invalidated.getAndSet(true)
                ) {
                    transaction.invalidate();
                }
            }
        };

        helper.startSequence()
            .thenExecuteAfter(1, () -> {
                SpongeGameTests.listen(ChangeBlockEvent.All.class, listener);
                helper.setBlock(BlockDropGameTests.SOURCE, Blocks.WATER);
            })
            .thenWaitUntil(() -> {
                final boolean washedAway = !helper.getLevel().getBlockState(keptPos).is(Blocks.TORCH);
                GameTestAssertions.assertTrue(
                    helper,
                    invalidate ? invalidated.get() : washedAway,
                    "The torch was not washed away yet"
                );
            })
            .thenExecuteAfter(1, () -> {
                Sponge.eventManager().unregisterListeners(listener);
                final int keptBlocks = helper.getLevel().getBlockState(keptPos).is(Blocks.TORCH) ? 1 : 0;
                final int keptItems = BlockDropGameTests.count(helper, Items.TORCH, kept, 0.4);
                final int washedBlocks = helper.getLevel().getBlockState(washedPos).is(Blocks.TORCH) ? 1 : 0;
                final int washedItems = BlockDropGameTests.count(helper, Items.TORCH, washed, 0.4);
                // Stop the water before it flows out of the structure
                helper.setBlock(BlockDropGameTests.SOURCE, Blocks.AIR);
                helper.setBlock(kept, Blocks.AIR);
                helper.setBlock(washed, Blocks.AIR);
                helper.setBlock(BlockDropGameTests.WEST_END, Blocks.AIR);
                helper.setBlock(BlockDropGameTests.EAST_END, Blocks.AIR);
                GameTestAssertions.assertValueEqual(
                    helper,
                    List.of(keptBlocks, keptItems, washedBlocks, washedItems),
                    invalidate ? List.of(1, 0, 0, 1) : List.of(0, 1, 0, 1),
                    "torch blocks and items at the first and at the second wash-out"
                );
            })
            .thenSucceed();
    }

    private static int count(
        final GameTestHelper helper,
        final Item type,
        final BlockPos relative,
        final double radius
    ) {
        final AABB around = new AABB(helper.absolutePos(relative)).inflate(radius);
        return helper.getLevel().getEntitiesOfClass(ItemEntity.class, around)
            .stream()
            .filter(item -> item.getItem().is(type))
            .mapToInt(item -> item.getItem().getCount())
            .sum();
    }
}
