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
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.MockPlayers;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The items a destroyed block drops belong to the change that destroyed it: invalidating that change, and only that
 * change, takes them back, and they are thrown as the drops of that destruction.
 *
 * <p>Game test functions run inside the server tick context, so the block changes a test makes are thrown together
 * when the tick unwinds. Uses {@code sponge:empty}, three blocks of air on each side.</p>
 */
@GameTestGroup("block_drop")
public final class BlockDropGameTests {

    private static final BlockPos FIRST = new BlockPos(0, 1, 1);
    private static final BlockPos SUPPORT = new BlockPos(1, 0, 1);
    private static final BlockPos RAIL = new BlockPos(1, 1, 1);

    // A survival player breaking dirt with a shovel throws the change, and the dirt drops once. SpongeForge and
    // SpongeNeo log the break's drops when the tool is used, before the removal, inside the same side effect.
    @GameTest(maxTicks = 40)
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
                helper.assertTrue(thrown.get(), "No ChangeBlockEvent.All was thrown for the broken dirt");
                helper.assertBlockPresent(Blocks.AIR, BlockDropGameTests.FIRST);
                helper.assertValueEqual(
                    BlockDropGameTests.count(helper, Items.DIRT, BlockDropGameTests.FIRST, 0.9),
                    1,
                    "dirt items at the broken dirt"
                );
            })
            .thenSucceed();
    }

    // A rail that loses its support drops itself before it removes itself. Invalidating the rail's removal must
    // restore the rail without its drop, so that the rail exists once, as a block or as an item.
    @GameTest(maxTicks = 40)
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
                helper.assertTrue(invalidated.get(), "No ChangeBlockEvent.All was thrown for the rail's removal");
                final BlockPos railPos = helper.absolutePos(BlockDropGameTests.RAIL);
                final int blocks = helper.getLevel().getBlockState(railPos).is(Blocks.RAIL) ? 1 : 0;
                final int items = BlockDropGameTests.count(helper, Items.RAIL, BlockDropGameTests.RAIL, 2.0);
                helper.assertValueEqual(
                    blocks + items,
                    1,
                    "rails as blocks (" + blocks + ") and items (" + items + ")"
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
