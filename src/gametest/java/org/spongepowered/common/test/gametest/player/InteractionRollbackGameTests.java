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
package org.spongepowered.common.test.gametest.player;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CakeBlock;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.BlockTypes;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.entity.SpawnEntityEvent;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tests that a plugin which rolls back one part of a click leaves nothing behind twice and uses up no item whose use it
 * rolled back completely. A block that turns into an entity, as powered TNT does, is in the world once, as the block or
 * as the entity. What a player got from a block's use, as the food of a cake, goes back with the block.
 *
 * <p>Every test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge facing
 * south. The player is given the items in the test's first tick and clicks in the next one, for the reason that
 * {@link InteractSecondaryGameTests} gives. A test registers its listeners right before its click and removes them
 * right after it.</p>
 */
@GameTestGroup("interaction_rollback")
public final class InteractionRollbackGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = InteractionRollbackGameTests.FLOOR.above();
    private static final BlockPos BED_HEAD = InteractionRollbackGameTests.CENTER.south();
    private static final BlockPos BESIDE = new BlockPos(0, 1, 1);

    // TNT that is placed beside a redstone block primes at once: it spawns the primed TNT and removes its block. A
    // plugin that invalidates the removal has the TNT block back, so the primed TNT is taken back as well, or the TNT
    // would be in the world twice.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void invalidatingTheRemovalOfPrimedTntTakesThePrimedTntBack(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionRollbackGameTests.BESIDE, Blocks.REDSTONE_BLOCK);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.TNT, 2));
        final BlockPos center = helper.absolutePos(InteractionRollbackGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger invalidated = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                for (final BlockTransaction transaction : event.transactions()) {
                    if (transaction.original().position().equals(VecHelper.toVector3i(center))
                        && transaction.original().state().type() == BlockTypes.TNT.get()
                    ) {
                        transaction.invalidate();
                        invalidated.incrementAndGet();
                    }
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }
            final List<PrimedTnt> primed = helper.getLevel()
                .getEntitiesOfClass(PrimedTnt.class, helper.getBounds().inflate(2.0));
            final int primedCount = primed.size();
            // No primed TNT may stay behind, because it would blow up among the other tests of the batch
            primed.forEach(Entity::discard);

            GameTestAssertions.assertValueEqual(helper, invalidated.get(), 1, "number of invalidated removals");
            helper.assertBlockPresent(Blocks.TNT, InteractionRollbackGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, primedCount, 0, "number of primed TNT");
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "TNT left in hand");
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of the primed TNT has no primed TNT in the world, so the TNT block is not removed
    // either, or the TNT would be lost. The block stays as the player placed it.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void cancellingTheSpawnOfPrimedTntKeepsTheTntBlock(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionRollbackGameTests.BESIDE, Blocks.REDSTONE_BLOCK);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.TNT, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<SpawnEntityEvent> protection = event -> {
                if (event.entities().stream().anyMatch(entity -> entity instanceof PrimedTnt)) {
                    event.setCancelled(true);
                    cancelled.incrementAndGet();
                }
            };
            SpongeGameTests.listen(SpawnEntityEvent.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }
            final List<PrimedTnt> primed = helper.getLevel()
                .getEntitiesOfClass(PrimedTnt.class, helper.getBounds().inflate(2.0));
            final int primedCount = primed.size();
            // No primed TNT may stay behind, because it would blow up among the other tests of the batch
            primed.forEach(Entity::discard);

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled spawns");
            GameTestAssertions.assertValueEqual(helper, primedCount, 0, "number of primed TNT");
            helper.assertBlockPresent(Blocks.TNT, InteractionRollbackGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "TNT left in hand");
            helper.succeed();
        });
    }

    // A protection plugin invalidates the change of a cake that a player ate the last slice of. The cake is back as it
    // was, so the food that the slice gave is taken back as well, or a protected cake would feed without end.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void invalidatingTheEatenCakeTakesTheFoodBack(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.FLOOR, Blocks.STONE);
        helper.setBlock(
            InteractionRollbackGameTests.CENTER,
            Blocks.CAKE.defaultBlockState().setValue(CakeBlock.BITES, 6)
        );
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getFoodData().setFoodLevel(10);
        final BlockPos center = helper.absolutePos(InteractionRollbackGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger invalidated = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                for (final BlockTransaction transaction : event.transactions()) {
                    if (transaction.original().position().equals(VecHelper.toVector3i(center))) {
                        transaction.invalidate();
                        invalidated.incrementAndGet();
                    }
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, invalidated.get(), 1, "number of invalidated transactions");
            helper.assertBlockProperty(InteractionRollbackGameTests.CENTER, CakeBlock.BITES, 6);
            GameTestAssertions.assertValueEqual(helper, player.getFoodData().getFoodLevel(), 10, "food level");
            helper.succeed();
        });
    }

    // A plugin that invalidates one of the two changes of a placed bed asks for exactly that. Sponge puts that half
    // back without block updates, so the other half stays, and the bed item stays used because the half that is left
    // resulted from its use. A plugin that wants no bed at all invalidates both changes or cancels the event.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void invalidatingOneHalfOfABedLeavesTheOtherHalf(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.RED_BED, 2));
        final BlockPos center = helper.absolutePos(InteractionRollbackGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger invalidated = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                for (final BlockTransaction transaction : event.transactions()) {
                    if (transaction.original().position().equals(VecHelper.toVector3i(center))) {
                        transaction.invalidate();
                        invalidated.incrementAndGet();
                    }
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, invalidated.get(), 1, "number of invalidated transactions");
            helper.assertBlockPresent(Blocks.AIR, InteractionRollbackGameTests.CENTER);
            helper.assertBlockPresent(Blocks.RED_BED, InteractionRollbackGameTests.BED_HEAD);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "beds left in hand");
            helper.succeed();
        });
    }
}
