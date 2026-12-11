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
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.BlockTypes;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.entity.SpawnEntityEvent;
import org.spongepowered.api.event.item.inventory.ChangeInventoryEvent;
import org.spongepowered.common.test.gametest.EventRecorder;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tests that a plugin which rolls back one part of a click leaves nothing behind twice and uses up no item whose use it
 * rolled back completely. A block that turns into an entity, as powered TNT does, is in the world once, as the block or
 * as the entity. What a player got from a block's use, as the food of a cake, goes back with the block.
 *
 * <p>A block can use up or wear the held item, as TNT wears flint and steel and a respawn anchor takes glowstone. What
 * that use changed and spawned results from the item's use, so the item is given back once a plugin has rolled all of
 * it back, and a plugin that keeps the item with the player has all of it rolled back. A creative player's item is
 * never used up, so there is nothing to give back. A jukebox takes its disc into its block entity before its block
 * changes, and the disc stays in the world once when the change is rolled back.</p>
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

    // A player primes TNT with flint and steel. Vanilla spawns the primed TNT, removes the TNT block and wears the
    // flint and steel by one. The primed TNT is no drop of a destroyed block, so its spawn is posted as a plain spawn.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void ignitingTntWearsTheFlintAndSteelOnce(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.TNT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.FLINT_AND_STEEL));
        helper.runAfterDelay(1, () -> {
            final List<String> spawns = new ArrayList<>();
            final EventListener<SpawnEntityEvent> recorder = event -> spawns.add(EventRecorder.apiName(event));
            SpongeGameTests.listen(SpawnEntityEvent.class, recorder);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(recorder);
            }
            final List<PrimedTnt> primed = helper.getLevel()
                .getEntitiesOfClass(PrimedTnt.class, helper.getBounds().inflate(2.0));
            final int primedCount = primed.size();
            // No primed TNT may stay behind, because it would blow up among the other tests of the batch
            primed.forEach(Entity::discard);

            GameTestAssertions.assertValueEqual(helper, spawns, List.of("SpawnEntityEvent"), "spawn events");
            GameTestAssertions.assertValueEqual(helper, primedCount, 1, "number of primed TNT");
            helper.assertBlockPresent(Blocks.AIR, InteractionRollbackGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getDamageValue(),
                1,
                "flint and steel damage"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the change of TNT that a player primed with flint and steel. The TNT block is back,
    // so the primed TNT is taken back as well, or the TNT would be in the world twice.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void cancellingTheChangeOfIgnitedTntTakesThePrimedTntBack(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.TNT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.FLINT_AND_STEEL));
        final Vector3i tnt = VecHelper.toVector3i(helper.absolutePos(InteractionRollbackGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(tnt))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }
            final List<PrimedTnt> primed = helper.getLevel()
                .getEntitiesOfClass(PrimedTnt.class, helper.getBounds().inflate(2.0));
            final int primedCount = primed.size();
            // No primed TNT may stay behind, because it would blow up among the other tests of the batch
            primed.forEach(Entity::discard);

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            helper.assertBlockPresent(Blocks.TNT, InteractionRollbackGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, primedCount, 0, "number of primed TNT");
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of TNT that a player primed with flint and steel has no primed TNT in the world,
    // so the TNT block is not removed either, or the TNT would be lost
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void cancellingTheSpawnOfIgnitedTntKeepsTheTntBlock(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.TNT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.FLINT_AND_STEEL));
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
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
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
            helper.succeed();
        });
    }

    // The flint and steel is worn by one for the TNT that it primed. A protection plugin that cancels the change of the
    // TNT takes the priming back, so it gives the wear back as well, as a cancelled break does for its tool's wear.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void cancellingTheChangeOfIgnitedTntGivesTheWearBack(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.TNT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.FLINT_AND_STEEL));
        final Vector3i tnt = VecHelper.toVector3i(helper.absolutePos(InteractionRollbackGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(tnt))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }
            // No primed TNT may stay behind, because it would blow up among the other tests of the batch
            helper.getLevel()
                .getEntitiesOfClass(PrimedTnt.class, helper.getBounds().inflate(2.0))
                .forEach(Entity::discard);

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            helper.assertBlockPresent(Blocks.TNT, InteractionRollbackGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getDamageValue(),
                0,
                "flint and steel damage"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of the primed TNT keeps the TNT block, so nothing of the priming is left, and the
    // wear of the flint and steel is given back as well
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void cancellingTheSpawnOfIgnitedTntGivesTheWearBack(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.TNT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.FLINT_AND_STEEL));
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
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }
            // No primed TNT may stay behind, because it would blow up among the other tests of the batch
            helper.getLevel()
                .getEntitiesOfClass(PrimedTnt.class, helper.getBounds().inflate(2.0))
                .forEach(Entity::discard);

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled spawns");
            helper.assertBlockPresent(Blocks.TNT, InteractionRollbackGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getDamageValue(),
                0,
                "flint and steel damage"
            );
            helper.succeed();
        });
    }

    // A creative player's flint and steel is never worn, so a plugin that cancels the change of the TNT that it primed
    // has nothing to give back, and the player is given nothing. The first priming is cancelled and the TNT is back.
    // The second one is let through as the control and primes the TNT. The inventory stays as it was after both.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void cancellingTheChangeOfTntIgnitedInCreativeGivesNothing(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.TNT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.FLINT_AND_STEEL));
        player.setGameMode(GameType.CREATIVE);
        final Vector3i tnt = VecHelper.toVector3i(helper.absolutePos(InteractionRollbackGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            // Cancels the first change of the TNT and lets every later one through
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(tnt))) {
                    if (asked.getAndIncrement() == 0) {
                        event.setCancelled(true);
                    }
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            final boolean tntBackAfterCancel;
            final boolean inventoryKeptAfterCancel;
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
                tntBackAfterCancel = helper.getBlockState(InteractionRollbackGameTests.CENTER).is(Blocks.TNT);
                inventoryKeptAfterCancel = ItemStack.listMatches(
                    inventory,
                    player.getInventory().getNonEquipmentItems()
                );
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }
            final List<PrimedTnt> primed = helper.getLevel()
                .getEntitiesOfClass(PrimedTnt.class, helper.getBounds().inflate(2.0));
            final int primedCount = primed.size();
            // No primed TNT may stay behind, because it would blow up among the other tests of the batch
            primed.forEach(Entity::discard);

            GameTestAssertions.assertTrue(helper, tntBackAfterCancel, "Expected the TNT to be back after the cancel");
            GameTestAssertions.assertTrue(
                helper,
                inventoryKeptAfterCancel,
                "Expected the player's inventory to be as it was after the cancelled priming"
            );
            GameTestAssertions.assertValueEqual(helper, asked.get(), 2, "number of times the plugin was asked");
            GameTestAssertions.assertValueEqual(helper, primedCount, 1, "number of primed TNT");
            helper.assertBlockPresent(Blocks.AIR, InteractionRollbackGameTests.CENTER);
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was after both primings"
            );
            helper.succeed();
        });
    }

    // A player charges a respawn anchor with glowstone. Vanilla raises the charge by one and takes one glowstone.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void chargingARespawnAnchorTakesOneGlowstone(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.RESPAWN_ANCHOR);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.GLOWSTONE, 2));
        helper.runAfterDelay(1, () -> {
            Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);

            helper.assertBlockProperty(InteractionRollbackGameTests.CENTER, RespawnAnchorBlock.CHARGE, 1);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                1,
                "glowstone left in hand"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the change of a respawn anchor that a player charged. The charge is gone again, so
    // the glowstone that charged it is given back.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void cancellingTheChangeOfAChargedRespawnAnchorGivesTheGlowstoneBack(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.RESPAWN_ANCHOR);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.GLOWSTONE, 2));
        final Vector3i anchor = VecHelper.toVector3i(helper.absolutePos(InteractionRollbackGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(anchor))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            helper.assertBlockProperty(InteractionRollbackGameTests.CENTER, RespawnAnchorBlock.CHARGE, 0);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "glowstone left in hand"
            );
            helper.succeed();
        });
    }

    // A player empties a water bucket into a cauldron. Vanilla fills the cauldron and leaves the bucket in the hand.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void fillingACauldronLeavesTheEmptyBucket(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.CAULDRON);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.WATER_BUCKET));
        helper.runAfterDelay(1, () -> {
            Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);

            helper.assertBlockPresent(Blocks.WATER_CAULDRON, InteractionRollbackGameTests.CENTER);
            helper.assertBlockProperty(InteractionRollbackGameTests.CENTER, LayeredCauldronBlock.LEVEL, 3);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getItem(), Items.BUCKET, "held item");
            helper.succeed();
        });
    }

    // A plugin that cancels the inventory change of the fill keeps the water bucket with the player. The water from the
    // bucket is taken out of the cauldron again, or the player would have the water twice.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void cancellingTheInventoryChangeOfAFilledCauldronEmptiesItAgain(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.CAULDRON);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.WATER_BUCKET));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ChangeInventoryEvent> keepTheBucket = event -> {
                cancelled.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(ChangeInventoryEvent.class, keepTheBucket);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(keepTheBucket);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled inventory changes");
            helper.assertBlockPresent(Blocks.CAULDRON, InteractionRollbackGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getItem(),
                Items.WATER_BUCKET,
                "held item"
            );
            helper.succeed();
        });
    }

    // A jukebox puts the disc into its block entity before it changes its block, so the change is logged with the disc
    // already in the block entity. A protection plugin that cancels the change has the jukebox put back with that block
    // entity. The player is not given the disc back as well, so the disc is in the world once.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void cancellingTheChangeOfAJukeboxKeepsTheDiscOnce(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.JUKEBOX);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.MUSIC_DISC_13));
        final Vector3i jukebox = VecHelper.toVector3i(helper.absolutePos(InteractionRollbackGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(jukebox))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }
            // The disc is taken out of the jukebox, so that the jukebox cannot drop it among the other tests of a batch
            final ItemStack kept = helper.getBlockEntity(InteractionRollbackGameTests.CENTER, JukeboxBlockEntity.class)
                .removeTheItem();

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            helper.assertBlockProperty(InteractionRollbackGameTests.CENTER, JukeboxBlock.HAS_RECORD, false);
            GameTestAssertions.assertValueEqual(
                helper,
                kept.getCount() + player.getInventory().countItem(Items.MUSIC_DISC_13),
                1,
                "number of discs in the jukebox and in the inventory"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the change of a cake that a player ate a slice of. The slice is back, so the food
    // that it gave is taken back as well.
    @GameTest(structure = InteractionRollbackGameTests.EMPTY)
    void cancellingTheChangeOfAnEatenSliceTakesTheFoodBack(final GameTestHelper helper) {
        helper.setBlock(InteractionRollbackGameTests.FLOOR, Blocks.STONE);
        helper.setBlock(InteractionRollbackGameTests.CENTER, Blocks.CAKE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getFoodData().setFoodLevel(10);
        final Vector3i cake = VecHelper.toVector3i(helper.absolutePos(InteractionRollbackGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(cake))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            helper.assertBlockProperty(InteractionRollbackGameTests.CENTER, CakeBlock.BITES, 0);
            GameTestAssertions.assertValueEqual(helper, player.getFoodData().getFoodLevel(), 10, "food level");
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
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BED.red(), 2));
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
            helper.assertBlockPresent(Blocks.BED.red(), InteractionRollbackGameTests.BED_HEAD);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "beds left in hand");
            helper.succeed();
        });
    }
}
