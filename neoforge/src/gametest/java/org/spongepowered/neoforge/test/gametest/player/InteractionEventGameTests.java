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
package org.spongepowered.neoforge.test.gametest.player;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.BonemealEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.UseItemOnBlockEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.block.InteractBlockEvent;
import org.spongepowered.api.event.item.inventory.UseItemStackEvent;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.test.gametest.player.InteractSecondaryGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Tests that the NeoForge events a player's interaction fires on plain NeoForge still fire on SpongeNeo, once, and that
 * cancelling them on either side leaves the world and the inventory as plain NeoForge or SpongeVanilla would. A test
 * that asserts what plain NeoForge does says so in its comment. The other tests assert what Sponge adds around the
 * NeoForge events, such as the order of its own events.
 *
 * <p>Every test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge facing
 * south. The player is given the items in the test's first tick and clicks in the next one, for the reason that
 * {@link InteractSecondaryGameTests} gives. A test registers its listeners right before its click and removes them
 * right after it.</p>
 */
@GameTestGroup("interaction_events")
public final class InteractionEventGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = InteractionEventGameTests.FLOOR.above();

    // Plain NeoForge fires one BreakEvent, before the block is removed, and Sponge's plugins see one change
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void breakingABlockFiresOneBreakEvent(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        final Vector3i grass = VecHelper.toVector3i(center);
        helper.runAfterDelay(1, () -> {
            final List<Boolean> grassDuringBreakEvents = new ArrayList<>();
            final Consumer<BlockEvent.BreakEvent> breaks = event -> {
                if (event.getPos().equals(center)) {
                    grassDuringBreakEvents.add(helper.getLevel().getBlockState(center).is(Blocks.SHORT_GRASS));
                }
            };
            final AtomicInteger spongeChanges = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> changes = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(grass))) {
                    spongeChanges.incrementAndGet();
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, breaks);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, changes);
            try {
                // Grass breaks at once, so the left click that starts breaking it also breaks it
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(breaks);
                Sponge.eventManager().unregisterListeners(changes);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                grassDuringBreakEvents,
                List.of(true),
                "grass present during each BreakEvent"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                spongeChanges.get(),
                1,
                "number of Sponge change events for the grass"
            );
            helper.assertBlockPresent(Blocks.AIR, InteractionEventGameTests.CENTER);
            helper.succeed();
        });
    }

    // A plugin that cancels the change of a break is too late to hide the break from mods. NeoForge has fired its
    // BreakEvent by then, and only the pre event stops a break ahead of them.
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingTheChangeOfABreakStillFiresTheBreakEvent(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        final Vector3i grass = VecHelper.toVector3i(center);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger breakEvents = new AtomicInteger();
            final Consumer<BlockEvent.BreakEvent> breaks = event -> {
                if (event.getPos().equals(center)) {
                    breakEvents.incrementAndGet();
                }
            };
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(grass))) {
                    event.setCancelled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, breaks);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                // Grass breaks at once, so the left click that starts breaking it also breaks it
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(breaks);
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, breakEvents.get(), 1, "number of BreakEvents");
            helper.assertBlockPresent(Blocks.SHORT_GRASS, InteractionEventGameTests.CENTER);
            helper.succeed();
        });
    }

    // Sponge asks plugins about the break before NeoForge fires its BreakEvent, and tells them of the change after it
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void breakEventFiresBetweenSpongesPreAndChange(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        final Vector3i grass = VecHelper.toVector3i(center);
        helper.runAfterDelay(1, () -> {
            final List<String> order = new ArrayList<>();
            final EventListener<InteractBlockEvent.Primary.Finish> finishes = event -> {
                if (event.block().position().equals(grass)) {
                    order.add("sponge finish");
                }
            };
            final EventListener<ChangeBlockEvent.Pre> pres = event -> {
                if (event.locations().stream().anyMatch(location -> location.blockPosition().equals(grass))) {
                    order.add("sponge pre");
                }
            };
            final Consumer<BlockEvent.BreakEvent> breaks = event -> {
                if (event.getPos().equals(center)) {
                    order.add("neo break");
                }
            };
            final EventListener<ChangeBlockEvent.All> changes = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(grass))) {
                    order.add("sponge change");
                }
            };
            SpongeGameTests.listen(InteractBlockEvent.Primary.Finish.class, finishes);
            SpongeGameTests.listen(ChangeBlockEvent.Pre.class, pres);
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, breaks);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, changes);
            try {
                // Grass breaks at once, so the left click that starts breaking it also breaks it
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(finishes);
                Sponge.eventManager().unregisterListeners(pres);
                NeoForge.EVENT_BUS.unregister(breaks);
                Sponge.eventManager().unregisterListeners(changes);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                order,
                List.of("sponge finish", "sponge pre", "neo break", "sponge change"),
                "events in order"
            );
            helper.assertBlockPresent(Blocks.AIR, InteractionEventGameTests.CENTER);
            helper.succeed();
        });
    }

    // A protection plugin cancels the pre event of the first break, so NeoForge fires no BreakEvent for that break and
    // the grass stays. The second break is let through as the control, and NeoForge fires its one BreakEvent for it.
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingThePreOfABreakHidesItFromMods(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        final Vector3i grass = VecHelper.toVector3i(center);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            // Cancels the first break of the grass and lets every later one through
            final EventListener<ChangeBlockEvent.Pre> protection = event -> {
                if (event.locations().stream().anyMatch(location -> location.blockPosition().equals(grass))) {
                    if (asked.getAndIncrement() == 0) {
                        event.setCancelled(true);
                    }
                }
            };
            final AtomicInteger breakEvents = new AtomicInteger();
            final Consumer<BlockEvent.BreakEvent> breaks = event -> {
                if (event.getPos().equals(center)) {
                    breakEvents.incrementAndGet();
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.Pre.class, protection);
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, breaks);
            try {
                // Grass breaks at once, so the left click that starts breaking it also breaks it
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
                GameTestAssertions.assertValueEqual(
                    helper,
                    breakEvents.get(),
                    0,
                    "number of BreakEvents for the cancelled break"
                );
                helper.assertBlockPresent(Blocks.SHORT_GRASS, InteractionEventGameTests.CENTER);
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
                NeoForge.EVENT_BUS.unregister(breaks);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 2, "number of times the plugin was asked");
            GameTestAssertions.assertValueEqual(helper, breakEvents.get(), 1, "number of BreakEvents");
            helper.assertBlockPresent(Blocks.AIR, InteractionEventGameTests.CENTER);
            helper.succeed();
        });
    }

    // A claim mod cancels the BreakEvent, and plain NeoForge then breaks nothing. The grass stays, no item lies in the
    // world and the shears are not worn.
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingTheBreakEventOfAGrassBreakChangesNothing(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SHEARS));
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final Consumer<BlockEvent.BreakEvent> claim = event -> {
                if (event.getPos().equals(center)) {
                    asked.incrementAndGet();
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, claim);
            try {
                // Grass breaks at once, so the left click that starts breaking it also breaks it
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(claim);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of BreakEvents");
            helper.assertBlockPresent(Blocks.SHORT_GRASS, InteractionEventGameTests.CENTER);
            helper.assertEntityNotPresent(EntityType.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "shears damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A claim mod cancels the BreakEvent, and plain NeoForge then breaks nothing. The stone stays, no item lies in the
    // world and the pickaxe is not worn.
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingTheBreakEventOfAStoneBreakChangesNothing(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_PICKAXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final Consumer<BlockEvent.BreakEvent> claim = event -> {
                if (event.getPos().equals(center)) {
                    asked.incrementAndGet();
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, claim);
            try {
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(claim);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of BreakEvents");
            helper.assertBlockPresent(Blocks.STONE, InteractionEventGameTests.CENTER);
            helper.assertEntityNotPresent(EntityType.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "pickaxe damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A claim mod cancels the BreakEvent, and plain NeoForge then breaks nothing. The chest stays and holds its
    // diamond, neither of them lies in the world as an item and the axe is not worn.
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingTheBreakEventOfAChestBreakChangesNothing(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.CHEST);
        helper.getBlockEntity(InteractionEventGameTests.CENTER, ChestBlockEntity.class)
            .setItem(0, new ItemStack(Items.DIAMOND));
        final BlockState placed = helper.getBlockState(InteractionEventGameTests.CENTER);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final Consumer<BlockEvent.BreakEvent> claim = event -> {
                if (event.getPos().equals(center)) {
                    asked.incrementAndGet();
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, claim);
            try {
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(claim);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of BreakEvents");
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getBlockState(InteractionEventGameTests.CENTER),
                placed,
                "state of the chest"
            );
            helper.assertContainerContains(InteractionEventGameTests.CENTER, Items.DIAMOND);
            helper.assertEntityNotPresent(EntityType.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "axe damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A claim mod cancels the BreakEvent of a creative player's first break, and plain NeoForge then breaks nothing.
    // The second break is let through as the control. NeoForge fires one BreakEvent for each break, and a creative
    // player drops nothing.
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingTheBreakEventOfACreativeBreakKeepsTheBlock(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.setGameMode(GameType.CREATIVE);
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger breakEvents = new AtomicInteger();
            // Cancels the first BreakEvent of the stone and lets every later one through
            final Consumer<BlockEvent.BreakEvent> claim = event -> {
                if (event.getPos().equals(center)) {
                    if (breakEvents.getAndIncrement() == 0) {
                        event.setCanceled(true);
                    }
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, claim);
            try {
                // A creative player breaks any block with the click that starts the break
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
                GameTestAssertions.assertValueEqual(
                    helper,
                    breakEvents.get(),
                    1,
                    "number of BreakEvents of the cancelled break"
                );
                helper.assertBlockPresent(Blocks.STONE, InteractionEventGameTests.CENTER);
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(claim);
            }

            GameTestAssertions.assertValueEqual(helper, breakEvents.get(), 2, "number of BreakEvents");
            helper.assertBlockPresent(Blocks.AIR, InteractionEventGameTests.CENTER);
            helper.assertEntityNotPresent(EntityType.ITEM);
            helper.succeed();
        });
    }

    // A claim mod cancels the BreakEvent of the first break of a door's lower half, and plain NeoForge then breaks
    // neither half. NeoForge fires its BreakEvent for the half that the player broke and none for the upper half, which
    // goes with it. The second break is let through as the control, and it removes both halves and drops one door.
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingTheBreakEventOfADoorBreakKeepsBothHalves(final GameTestHelper helper) {
        final BlockPos upperHalf = InteractionEventGameTests.CENTER.above();
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.STONE);
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.OAK_DOOR);
        helper.setBlock(upperHalf, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final BlockPos lower = helper.absolutePos(InteractionEventGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final List<BlockPos> breakEvents = new ArrayList<>();
            // Cancels the first BreakEvent and lets every later one through
            final Consumer<BlockEvent.BreakEvent> claim = event -> {
                if (breakEvents.isEmpty()) {
                    event.setCanceled(true);
                }
                breakEvents.add(event.getPos());
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, claim);
            try {
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
                GameTestAssertions.assertValueEqual(
                    helper,
                    breakEvents,
                    List.of(lower),
                    "positions of the BreakEvents of the cancelled break"
                );
                helper.assertBlockPresent(Blocks.OAK_DOOR, InteractionEventGameTests.CENTER);
                helper.assertBlockPresent(Blocks.OAK_DOOR, upperHalf);
                helper.assertEntityNotPresent(EntityType.ITEM);
                GameTestAssertions.assertValueEqual(
                    helper,
                    player.getMainHandItem().getDamageValue(),
                    0,
                    "axe damage after the cancelled break"
                );
                Clicks.leftClickBlock(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(claim);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                breakEvents,
                List.of(lower, lower),
                "positions of the BreakEvents"
            );
            helper.assertBlockPresent(Blocks.AIR, InteractionEventGameTests.CENTER);
            helper.assertBlockPresent(Blocks.AIR, upperHalf);
            helper.assertItemEntityCountIs(Items.OAK_DOOR, InteractionEventGameTests.CENTER, 1.0, 1);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "axe damage");
            helper.succeed();
        });
    }

    // Eating the last slice removes the cake, and plain NeoForge fires no BreakEvent for it
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void eatingTheLastCakeSliceFiresNoBreakEvent(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.STONE);
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.CAKE.defaultBlockState().setValue(CakeBlock.BITES, 6));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getFoodData().setFoodLevel(10);
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger breakEvents = new AtomicInteger();
            final Consumer<BlockEvent.BreakEvent> breaks = event -> {
                if (event.getPos().equals(center)) {
                    breakEvents.incrementAndGet();
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, breaks);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(breaks);
            }

            helper.assertBlockPresent(Blocks.AIR, InteractionEventGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getFoodData().getFoodLevel(), 12, "food level");
            GameTestAssertions.assertValueEqual(helper, breakEvents.get(), 0, "number of BreakEvents");
            helper.succeed();
        });
    }

    // A mod that shortens eating sets the duration in the start event, and plain NeoForge uses it
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void useStartDurationIsKept(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.APPLE, 2));
        player.getFoodData().setFoodLevel(10);
        helper.runAfterDelay(1, () -> {
            final Consumer<LivingEntityUseItemEvent.Start> shorten = event -> {
                if (event.getEntity() == player) {
                    event.setDuration(5);
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, LivingEntityUseItemEvent.Start.class, shorten);
            try {
                // The player starts eating while looking straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                NeoForge.EVENT_BUS.unregister(shorten);
            }

            GameTestAssertions.assertTrue(helper, player.isUsingItem(), "Expected the player to be eating");
            GameTestAssertions.assertValueEqual(helper, player.getUseItemRemainingTicks(), 5, "ticks left to eat");
            helper.succeed();
        });
    }

    // Plain NeoForge finishes the use on the tick whose event is cancelled. It stores -1 as the time left, which counts
    // as used up, so the apple is eaten on that tick.
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingTheUseTickFinishesTheUse(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.APPLE, 2));
        player.getFoodData().setFoodLevel(10);
        helper.runAfterDelay(1, () -> {
            // The player starts eating while looking straight ahead, to the south
            Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            GameTestAssertions.assertTrue(helper, player.isUsingItem(), "Expected the player to start eating");
            final Consumer<LivingEntityUseItemEvent.Tick> stop = event -> {
                if (event.getEntity() == player) {
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, LivingEntityUseItemEvent.Tick.class, stop);
            try {
                // The server ticks a player through its connection, and nothing ticks the connection of a mock player
                player.doTick();
            } finally {
                NeoForge.EVENT_BUS.unregister(stop);
            }

            GameTestAssertions.assertFalse(
                helper,
                player.isUsingItem(),
                "Expected the use to end with the cancelled tick"
            );
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "apples left in hand");
            GameTestAssertions.assertValueEqual(helper, player.getFoodData().getFoodLevel(), 14, "food level");
            helper.succeed();
        });
    }

    // A tick that a plugin cancels does not stop the use, as on SpongeVanilla. NeoForge's event still sees the real
    // duration, and the use counts that tick down. An uncancelled tick does the same, so the test also counts the ticks
    // that the plugin cancelled.
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingTheUseTickInSpongeKeepsTheCountdown(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.APPLE, 2));
        player.getFoodData().setFoodLevel(10);
        helper.runAfterDelay(1, () -> {
            // The player starts eating while looking straight ahead, to the south
            Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            GameTestAssertions.assertValueEqual(
                helper,
                player.getUseItemRemainingTicks(),
                32,
                "ticks left to eat after the click"
            );
            final AtomicInteger quieted = new AtomicInteger();
            final EventListener<UseItemStackEvent.Tick> quiet = event -> {
                event.setCancelled(true);
                quieted.incrementAndGet();
            };
            final List<Integer> neoDurations = new ArrayList<>();
            final Consumer<LivingEntityUseItemEvent.Tick> ticks = event -> {
                if (event.getEntity() == player) {
                    neoDurations.add(event.getDuration());
                }
            };
            SpongeGameTests.listen(UseItemStackEvent.Tick.class, quiet);
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, LivingEntityUseItemEvent.Tick.class, ticks);
            try {
                // The server ticks a player through its connection, and nothing ticks the connection of a mock player
                player.doTick();
            } finally {
                Sponge.eventManager().unregisterListeners(quiet);
                NeoForge.EVENT_BUS.unregister(ticks);
            }

            GameTestAssertions.assertValueEqual(helper, quieted.get(), 1, "number of use ticks the plugin cancelled");
            GameTestAssertions.assertValueEqual(
                helper,
                neoDurations,
                List.of(32),
                "durations of NeoForge's tick events"
            );
            GameTestAssertions.assertTrue(helper, player.isUsingItem(), "Expected the player to still be eating");
            GameTestAssertions.assertValueEqual(
                helper,
                player.getUseItemRemainingTicks(),
                31,
                "ticks left to eat after the tick"
            );
            helper.succeed();
        });
    }

    // Sponge's event comes first and NeoForge's still fires once, so the lever is pulled once
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void rightClickBlockFiresOnceAfterSpongesEvent(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(
            InteractionEventGameTests.CENTER,
            Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR)
        );
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        helper.runAfterDelay(1, () -> {
            final List<String> order = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Pre> sponge = event -> order.add("sponge");
            final Consumer<PlayerInteractEvent.RightClickBlock> neo = event -> order.add("neo");
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, sponge);
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, PlayerInteractEvent.RightClickBlock.class, neo);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(sponge);
                NeoForge.EVENT_BUS.unregister(neo);
            }

            GameTestAssertions.assertValueEqual(helper, order, List.of("sponge", "neo"), "events in order");
            helper.assertBlockProperty(InteractionEventGameTests.CENTER, LeverBlock.POWERED, true);
            helper.succeed();
        });
    }

    // Plain NeoForge skips the whole click when a mod cancels RightClickBlock, so the lever is not pulled
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingRightClickBlockLeavesTheLever(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(
            InteractionEventGameTests.CENTER,
            Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR)
        );
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        helper.runAfterDelay(1, () -> {
            final Consumer<PlayerInteractEvent.RightClickBlock> denial = event -> event.setCanceled(true);
            NeoForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                PlayerInteractEvent.RightClickBlock.class,
                denial
            );
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(denial);
            }

            helper.assertBlockProperty(InteractionEventGameTests.CENTER, LeverBlock.POWERED, false);
            helper.succeed();
        });
    }

    // Plain NeoForge captures bone meal growth like any item use and fires a place event for the grown crop. A Sponge
    // listener for block changes is registered, as on any real server, since Sponge only tracks growth on its own then.
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void bonemealGrowthFiresAPlaceEvent(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger bonemealEvents = new AtomicInteger();
            final List<Integer> placedAges = new ArrayList<>();
            final Consumer<BonemealEvent> bonemeal = event -> {
                if (event.getPos().equals(center)) {
                    bonemealEvents.incrementAndGet();
                }
            };
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> {
                if (event.getPos().equals(center)) {
                    placedAges.add(event.getPlacedBlock().getValue(CropBlock.AGE));
                }
            };
            final EventListener<ChangeBlockEvent.All> anyPlugin = event -> { };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BonemealEvent.class, bonemeal);
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, places);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, anyPlugin);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(bonemeal);
                NeoForge.EVENT_BUS.unregister(places);
                Sponge.eventManager().unregisterListeners(anyPlugin);
            }

            GameTestAssertions.assertValueEqual(helper, bonemealEvents.get(), 1, "number of BonemealEvents");
            GameTestAssertions.assertValueEqual(helper, placedAges.size(), 1, "number of place events for the crop");
            GameTestAssertions.assertTrue(
                helper,
                placedAges.get(0) > 0,
                "Expected the place event to hold the grown crop, was age " + placedAges.get(0)
            );
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                1,
                "bone meal left in hand"
            );
            helper.succeed();
        });
    }

    // A claim mod cancels the place event of the growth. Plain NeoForge then puts the crop back as it was and gives the
    // bone meal back.
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingThePlaceEventOfBonemealGrowthUndoesIt(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final Consumer<BlockEvent.EntityPlaceEvent> claim = event -> {
                if (event.getPos().equals(center)) {
                    event.setCanceled(true);
                }
            };
            final EventListener<ChangeBlockEvent.All> anyPlugin = event -> { };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, claim);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, anyPlugin);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(claim);
                Sponge.eventManager().unregisterListeners(anyPlugin);
            }

            helper.assertBlockProperty(InteractionEventGameTests.CENTER, CropBlock.AGE, 0);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "bone meal left in hand"
            );
            helper.succeed();
        });
    }

    // Plain NeoForge fires one tool modification event that is not a simulation when an axe strips a log, and one place
    // event for the stripped log
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void strippingALogFiresOneToolEventAndOnePlaceEvent(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.OAK_LOG);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger toolEvents = new AtomicInteger();
            final List<Block> placed = new ArrayList<>();
            final Consumer<BlockEvent.BlockToolModificationEvent> tools = event -> {
                if (event.getPos().equals(center) && !event.isSimulated()) {
                    toolEvents.incrementAndGet();
                }
            };
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> {
                if (event.getPos().equals(center)) {
                    placed.add(event.getPlacedBlock().getBlock());
                }
            };
            NeoForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                BlockEvent.BlockToolModificationEvent.class,
                tools
            );
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, places);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(tools);
                NeoForge.EVENT_BUS.unregister(places);
            }

            GameTestAssertions.assertValueEqual(helper, toolEvents.get(), 1, "number of tool modification events");
            GameTestAssertions.assertValueEqual(
                helper,
                placed,
                List.of(Blocks.STRIPPED_OAK_LOG),
                "blocks of the place events"
            );
            helper.assertBlockPresent(Blocks.STRIPPED_OAK_LOG, InteractionEventGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "axe damage");
            helper.succeed();
        });
    }

    // Plain NeoForge fires each use phase once for an item used on a block: the item before the block, the block, and
    // the item after it
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void placingABlockFiresEachUsePhaseOnce(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        final BlockPos floor = helper.absolutePos(InteractionEventGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final List<UseItemOnBlockEvent.UsePhase> phases = new ArrayList<>();
            final Consumer<UseItemOnBlockEvent> uses = event -> {
                if (event.getPos().equals(floor)) {
                    phases.add(event.getUsePhase());
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, UseItemOnBlockEvent.class, uses);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.FLOOR);
            } finally {
                NeoForge.EVENT_BUS.unregister(uses);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                phases,
                List.of(
                    UseItemOnBlockEvent.UsePhase.ITEM_BEFORE_BLOCK,
                    UseItemOnBlockEvent.UsePhase.BLOCK,
                    UseItemOnBlockEvent.UsePhase.ITEM_AFTER_BLOCK
                ),
                "use phases"
            );
            helper.assertBlockPresent(Blocks.STONE, InteractionEventGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "stone left in hand");
            helper.succeed();
        });
    }
}
