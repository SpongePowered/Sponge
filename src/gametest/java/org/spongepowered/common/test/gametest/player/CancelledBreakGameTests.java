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

import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.BlockSnapshot;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.event.Cause;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.block.InteractBlockEvent;
import org.spongepowered.api.event.entity.SpawnEntityEvent;
import org.spongepowered.api.event.item.inventory.DropItemEvent;
import org.spongepowered.common.mixin.gametest.ConnectionAccessor_GameTest;
import org.spongepowered.common.mixin.gametest.ServerCommonPacketListenerImplAccessor_GameTest;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tests that a player's break of a block with a tool is undone as a whole when a plugin cancels it. A break removes the
 * block, drops its items and wears the tool. A chest also drops what it holds, and an ore also drops experience. When a
 * plugin cancels the {@link ChangeBlockEvent.All} of the break or invalidates its transaction, the block is back with
 * its contents, none of its drops lie in the world and the tool is as it was, so nothing is duplicated and nothing is
 * lost. Cancelling the {@link InteractBlockEvent.Primary.Start} of the click or the {@link ChangeBlockEvent.Pre} of the
 * break stops the break before any of it happens. The items that the destroyed block drops are posted as a
 * {@link DropItemEvent.Destruct}, which is a {@link SpawnEntityEvent}. A plugin that cancels either one only takes the
 * drops away, and the break itself stays. The experience of an ore is no item, so it is posted as a plain spawn.
 *
 * <p>A creative player breaks a block another way through vanilla, drops nothing of the block itself and wears no tool,
 * and the same holds for that break. A door is two blocks, and breaking one half removes the other half as well, so a
 * cancelled break of a door puts both halves back. A survival player breaks the lower half, which drops the door. Only
 * a creative player breaks the upper half, because NeoForge asks {@code Player#isCreative()} whether the upper half of
 * a broken door drops it, and vanilla's mock player always answers that it is creative.</p>
 *
 * <p>The client of a player shows a block as broken as soon as it clicks, before the server has answered. Some tests
 * read what the server sent to the player, to check that the client of a cancelled break is told the truth. A mock
 * player's connection keeps those packets. The server sends the answer to a click in the next tick of the player's
 * connection, and nothing ticks the connection of a mock player, so these tests tick it themselves.</p>
 *
 * <p>Every test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge facing
 * south, and breaks the block at its center with one left click. Grass breaks at once. The other blocks do not, so the
 * tests with them raise the player's block break speed until they do. The player is given the tool in the test's first
 * tick and clicks in the next one, for the reason that {@link InteractSecondaryGameTests} gives. A test registers its
 * listeners right before its click and removes them right after it.</p>
 */
@GameTestGroup("cancelled_break")
public final class CancelledBreakGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = CancelledBreakGameTests.FLOOR.above();
    private static final BlockPos UPPER = CancelledBreakGameTests.CENTER.above();
    private static final BlockState UPPER_DOOR = Blocks.OAK_DOOR.defaultBlockState()
        .setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);

    // Vanilla removes the grass, drops it once since it is cut with shears, and wears the shears by one
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void breakingGrassDropsItOnceAndWearsTheShears(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SHEARS));
        helper.runAfterDelay(1, () -> {
            Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getEntities(EntityTypes.ITEM).size(),
                1,
                "number of item entities"
            );
            helper.assertItemEntityCountIs(Items.SHORT_GRASS, CancelledBreakGameTests.CENTER, 1.0, 1);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "shears damage");
            helper.succeed();
        });
    }

    // Vanilla removes the stone, drops one cobblestone and wears the pickaxe by one
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void breakingStoneDropsItOnceAndWearsThePickaxe(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_PICKAXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        helper.runAfterDelay(1, () -> {
            Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getEntities(EntityTypes.ITEM).size(),
                1,
                "number of item entities"
            );
            helper.assertItemEntityCountIs(Items.COBBLESTONE, CancelledBreakGameTests.CENTER, 1.0, 1);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "pickaxe damage");
            helper.succeed();
        });
    }

    // Vanilla removes the chest, drops the chest and the diamond that it held, and wears the axe by one
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void breakingAChestDropsItAndItsItemAndWearsTheAxe(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.CHEST);
        helper.getBlockEntity(CancelledBreakGameTests.CENTER, ChestBlockEntity.class)
            .setItem(0, new ItemStack(Items.DIAMOND));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        helper.runAfterDelay(1, () -> {
            Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getEntities(EntityTypes.ITEM).size(),
                2,
                "number of item entities"
            );
            helper.assertItemEntityCountIs(Items.CHEST, CancelledBreakGameTests.CENTER, 1.0, 1);
            helper.assertItemEntityCountIs(Items.DIAMOND, CancelledBreakGameTests.CENTER, 1.0, 1);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "axe damage");
            helper.succeed();
        });
    }

    // Vanilla removes the diamond ore, drops one diamond and some experience, and wears the pickaxe by one
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void breakingOreDropsItsDiamondAndExperienceAndWearsThePickaxe(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.DIAMOND_ORE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_PICKAXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        helper.runAfterDelay(1, () -> {
            Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getEntities(EntityTypes.ITEM).size(),
                1,
                "number of item entities"
            );
            helper.assertItemEntityCountIs(Items.DIAMOND, CancelledBreakGameTests.CENTER, 1.0, 1);
            helper.assertEntityPresent(EntityTypes.EXPERIENCE_ORB);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "pickaxe damage");
            helper.succeed();
        });
    }

    // A protection plugin cancels the change of the break. The grass is back, no item lies in the world and the shears
    // are not worn. The grass was broken and put back while the click was handled, so the server sends no block for it
    // then and only answers the click. On that answer the client shows the grass that it kept from before the click,
    // and the grass reaches it once more with the changes of its chunk in the next tick, which this test does not read.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheChangeOfAGrassBreakUndoesIt(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SHEARS));
        final BlockPos center = helper.absolutePos(CancelledBreakGameTests.CENTER);
        final Vector3i grass = VecHelper.toVector3i(center);
        final Connection connection = ((ServerCommonPacketListenerImplAccessor_GameTest) player.connection)
            .gametest$connection();
        final EmbeddedChannel channel = (EmbeddedChannel) ((ConnectionAccessor_GameTest) connection).gametest$channel();
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(grass))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                // Forgets what the server sent to the player before the click
                channel.flushOutbound().outboundMessages().clear();
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
                player.connection.tick();
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            GameTestAssertions.assertValueEqual(
                helper,
                CancelledBreakGameTests.toldTheClient(channel, center),
                List.of("ack 0"),
                "what the client was told in order"
            );
            helper.assertBlockPresent(Blocks.SHORT_GRASS, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "shears damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // The shears have one use left, so the break wears them out and they break. A protection plugin cancels the change
    // of the break, and the player then holds the shears again, with the one use left.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheChangeOfABreakGivesTheBrokenShearsBack(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.SHORT_GRASS);
        final ItemStack shears = new ItemStack(Items.SHEARS);
        shears.setDamageValue(shears.getMaxDamage() - 1);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, shears);
        final Vector3i grass = VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(grass))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            helper.assertBlockPresent(Blocks.SHORT_GRASS, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getItem(),
                Items.SHEARS,
                "item in the player's hand"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the change of the break. The stone is back, no item lies in the world and the pickaxe
    // is not worn.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheChangeOfAStoneBreakUndoesIt(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_PICKAXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final Vector3i stone = VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(stone))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            helper.assertBlockPresent(Blocks.STONE, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "pickaxe damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the change of the break. The chest is back and holds its diamond, neither of them
    // lies in the world as an item and the axe is not worn.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheChangeOfAChestBreakUndoesIt(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.CHEST);
        helper.getBlockEntity(CancelledBreakGameTests.CENTER, ChestBlockEntity.class)
            .setItem(0, new ItemStack(Items.DIAMOND));
        final BlockState placed = helper.getBlockState(CancelledBreakGameTests.CENTER);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final Vector3i chest = VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(chest))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getBlockState(CancelledBreakGameTests.CENTER),
                placed,
                "state of the chest"
            );
            helper.assertContainerContains(CancelledBreakGameTests.CENTER, Items.DIAMOND);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "axe damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the change of the break. The diamond ore is back, neither its diamond nor its
    // experience lies in the world and the pickaxe is not worn.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheChangeOfAnOreBreakUndoesIt(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.DIAMOND_ORE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_PICKAXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final Vector3i ore = VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(ore))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            helper.assertBlockPresent(Blocks.DIAMOND_ORE, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            helper.assertEntityNotPresent(EntityTypes.EXPERIENCE_ORB);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "pickaxe damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A protection plugin lets the event pass and invalidates the transaction of the grass in it. The grass is back, no
    // item lies in the world and the shears are not worn.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void invalidatingAGrassBreakUndoesIt(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SHEARS));
        final Vector3i grass = VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger invalidated = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                for (final BlockTransaction change : event.transactions()) {
                    if (change.original().position().equals(grass)) {
                        invalidated.incrementAndGet();
                        change.setValid(false);
                    }
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                invalidated.get(),
                1,
                "number of transactions that the plugin invalidated"
            );
            helper.assertBlockPresent(Blocks.SHORT_GRASS, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "shears damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A protection plugin lets the event pass and invalidates the transaction of the stone in it. The stone is back, no
    // item lies in the world and the pickaxe is not worn.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void invalidatingAStoneBreakUndoesIt(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_PICKAXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final Vector3i stone = VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger invalidated = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                for (final BlockTransaction change : event.transactions()) {
                    if (change.original().position().equals(stone)) {
                        invalidated.incrementAndGet();
                        change.setValid(false);
                    }
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                invalidated.get(),
                1,
                "number of transactions that the plugin invalidated"
            );
            helper.assertBlockPresent(Blocks.STONE, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "pickaxe damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A protection plugin lets the event pass and invalidates the transaction of the chest in it. The chest is back and
    // holds its diamond, neither of them lies in the world as an item and the axe is not worn.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void invalidatingAChestBreakUndoesIt(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.CHEST);
        helper.getBlockEntity(CancelledBreakGameTests.CENTER, ChestBlockEntity.class)
            .setItem(0, new ItemStack(Items.DIAMOND));
        final BlockState placed = helper.getBlockState(CancelledBreakGameTests.CENTER);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final Vector3i chest = VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger invalidated = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                for (final BlockTransaction change : event.transactions()) {
                    if (change.original().position().equals(chest)) {
                        invalidated.incrementAndGet();
                        change.setValid(false);
                    }
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                invalidated.get(),
                1,
                "number of transactions that the plugin invalidated"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getBlockState(CancelledBreakGameTests.CENTER),
                placed,
                "state of the chest"
            );
            helper.assertContainerContains(CancelledBreakGameTests.CENTER, Items.DIAMOND);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "axe damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the pre event of the break, so the break never starts. The grass stays, no item lies
    // in the world and the shears are not worn. Vanilla answers a break that it refused with the block, so the client
    // is sent the grass and then the answer to its click.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingThePreOfAGrassBreakChangesNothing(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SHEARS));
        final BlockPos center = helper.absolutePos(CancelledBreakGameTests.CENTER);
        final Vector3i grass = VecHelper.toVector3i(center);
        final Connection connection = ((ServerCommonPacketListenerImplAccessor_GameTest) player.connection)
            .gametest$connection();
        final EmbeddedChannel channel = (EmbeddedChannel) ((ConnectionAccessor_GameTest) connection).gametest$channel();
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.Pre> protection = event -> {
                if (event.locations().stream().anyMatch(location -> location.blockPosition().equals(grass))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.Pre.class, protection);
            try {
                // Forgets what the server sent to the player before the click
                channel.flushOutbound().outboundMessages().clear();
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
                player.connection.tick();
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            GameTestAssertions.assertValueEqual(
                helper,
                CancelledBreakGameTests.toldTheClient(channel, center),
                List.of("short_grass", "ack 0"),
                "what the client was told in order"
            );
            helper.assertBlockPresent(Blocks.SHORT_GRASS, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "shears damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the pre event of the break, so the break never starts. The stone stays, no item lies
    // in the world and the pickaxe is not worn.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingThePreOfAStoneBreakChangesNothing(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_PICKAXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final Vector3i stone = VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.Pre> protection = event -> {
                if (event.locations().stream().anyMatch(location -> location.blockPosition().equals(stone))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.Pre.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            helper.assertBlockPresent(Blocks.STONE, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "pickaxe damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the pre event of the break, so the break never starts. The chest stays and holds its
    // diamond, neither of them lies in the world as an item and the axe is not worn.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingThePreOfAChestBreakChangesNothing(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.CHEST);
        helper.getBlockEntity(CancelledBreakGameTests.CENTER, ChestBlockEntity.class)
            .setItem(0, new ItemStack(Items.DIAMOND));
        final BlockState placed = helper.getBlockState(CancelledBreakGameTests.CENTER);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final Vector3i chest = VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.Pre> protection = event -> {
                if (event.locations().stream().anyMatch(location -> location.blockPosition().equals(chest))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.Pre.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getBlockState(CancelledBreakGameTests.CENTER),
                placed,
                "state of the chest"
            );
            helper.assertContainerContains(CancelledBreakGameTests.CENTER, Items.DIAMOND);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "axe damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the start of the first break, so the click never reaches the game mode. The grass
    // stays, no item lies in the world and the shears are not worn. The client is sent the grass and then the answer to
    // its click. The second break is let through as the control, and it breaks the grass.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheStartOfAGrassBreakChangesNothing(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SHEARS));
        final BlockPos center = helper.absolutePos(CancelledBreakGameTests.CENTER);
        final Vector3i grass = VecHelper.toVector3i(center);
        final Connection connection = ((ServerCommonPacketListenerImplAccessor_GameTest) player.connection)
            .gametest$connection();
        final EmbeddedChannel channel = (EmbeddedChannel) ((ConnectionAccessor_GameTest) connection).gametest$channel();
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            // Cancels the first start of a break of the grass and lets every later one through
            final EventListener<InteractBlockEvent.Primary.Start> protection = event -> {
                if (event.block().position().equals(grass)) {
                    if (asked.getAndIncrement() == 0) {
                        event.setCancelled(true);
                    }
                }
            };
            SpongeGameTests.listen(InteractBlockEvent.Primary.Start.class, protection);
            try {
                // Forgets what the server sent to the player before the click
                channel.flushOutbound().outboundMessages().clear();
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
                player.connection.tick();
                GameTestAssertions.assertValueEqual(
                    helper,
                    CancelledBreakGameTests.toldTheClient(channel, center),
                    List.of("short_grass", "ack 0"),
                    "what the client was told in order"
                );
                helper.assertBlockPresent(Blocks.SHORT_GRASS, CancelledBreakGameTests.CENTER);
                helper.assertEntityNotPresent(EntityTypes.ITEM);
                GameTestAssertions.assertValueEqual(
                    helper,
                    player.getMainHandItem().getDamageValue(),
                    0,
                    "shears damage after the cancelled break"
                );
                GameTestAssertions.assertTrue(
                    helper,
                    ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                    "Expected the player's inventory to be as it was before the cancelled break"
                );
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 2, "number of times the plugin was asked");
            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            helper.assertItemEntityCountIs(Items.SHORT_GRASS, CancelledBreakGameTests.CENTER, 1.0, 1);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "shears damage");
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of the drops takes the drops away and nothing else. The grass is broken and the
    // shears are worn by one, as after any break. Only this break spawns an entity while the click is handled.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheDropsOfAGrassBreakKeepsTheBreak(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SHEARS));
        helper.runAfterDelay(1, () -> {
            final EventListener<SpawnEntityEvent> noDrops = event -> event.setCancelled(true);
            SpongeGameTests.listen(SpawnEntityEvent.class, noDrops);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(noDrops);
            }

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "shears damage");
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of the drops takes the drops away and nothing else. The stone is broken and the
    // pickaxe is worn by one, as after any break. Only this break spawns an entity while the click is handled.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheDropsOfAStoneBreakKeepsTheBreak(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_PICKAXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        helper.runAfterDelay(1, () -> {
            final EventListener<SpawnEntityEvent> noDrops = event -> event.setCancelled(true);
            SpongeGameTests.listen(SpawnEntityEvent.class, noDrops);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(noDrops);
            }

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "pickaxe damage");
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of the drops takes the drops away and nothing else, so neither the chest nor its
    // diamond lies in the world. The chest is broken and the axe is worn by one, as after any break. Only this break
    // spawns an entity while the click is handled.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheDropsOfAChestBreakKeepsTheBreak(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.CHEST);
        helper.getBlockEntity(CancelledBreakGameTests.CENTER, ChestBlockEntity.class)
            .setItem(0, new ItemStack(Items.DIAMOND));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        helper.runAfterDelay(1, () -> {
            final EventListener<SpawnEntityEvent> noDrops = event -> event.setCancelled(true);
            SpongeGameTests.listen(SpawnEntityEvent.class, noDrops);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(noDrops);
            }

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "axe damage");
            helper.succeed();
        });
    }

    // The API documents DropItemEvent.Destruct as the event of the items that the destruction of a block drops. A
    // plugin that keeps those drops out of the world cancels it, and it is asked once, for the cobblestone. The event
    // is caused by the broken stone, inside the change of the break and the player's click that started it. The stone
    // is broken and the pickaxe is worn by one, as after any break, and no cobblestone lies in the world.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheDestructDropsOfAStoneBreakKeepsTheBreak(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_PICKAXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final Vector3i stone = VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<Cause> causes = new ArrayList<>();
            final EventListener<DropItemEvent.Destruct> noDrops = event -> {
                causes.add(event.cause());
                event.setCancelled(true);
            };
            SpongeGameTests.listen(DropItemEvent.Destruct.class, noDrops);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(noDrops);
            }

            GameTestAssertions.assertValueEqual(helper, causes.size(), 1, "number of cancelled drop events");
            GameTestAssertions.assertValueEqual(
                helper,
                causes.get(0).first(BlockSnapshot.class).map(BlockSnapshot::position),
                Optional.of(stone),
                "position of the block that caused the drop event"
            );
            GameTestAssertions.assertTrue(
                helper,
                causes.get(0).containsType(ChangeBlockEvent.All.class)
                    && causes.get(0).containsType(InteractBlockEvent.Primary.Start.class)
                    && causes.get(0).contains(player),
                "Expected the drop event to be caused by the change of the break and by the player's click"
            );
            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "pickaxe damage");
            helper.succeed();
        });
    }

    // A chest drops itself and what it held when it is destroyed, so a plugin that cancels the drop event of the
    // destruction takes both away and nothing else. The chest is broken and the axe is worn by one, as after any break.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheDestructDropsOfAChestBreakKeepsTheBreak(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.CHEST);
        helper.getBlockEntity(CancelledBreakGameTests.CENTER, ChestBlockEntity.class)
            .setItem(0, new ItemStack(Items.DIAMOND));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger dropped = new AtomicInteger();
            final EventListener<DropItemEvent.Destruct> noDrops = event -> {
                dropped.addAndGet(event.entities().size());
                event.setCancelled(true);
            };
            SpongeGameTests.listen(DropItemEvent.Destruct.class, noDrops);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(noDrops);
            }

            GameTestAssertions.assertValueEqual(helper, dropped.get(), 2, "number of items in the drop events");
            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "axe damage");
            helper.succeed();
        });
    }

    // The experience of a broken ore is no item, so it is no drop of the destruction. A plugin that cancels the drop
    // event takes the diamond away and leaves the experience, which is posted as a plain spawn.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheDestructDropsOfAnOreBreakLeavesItsExperience(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.DIAMOND_ORE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_PICKAXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger dropped = new AtomicInteger();
            final EventListener<DropItemEvent.Destruct> noDrops = event -> {
                dropped.addAndGet(event.entities().size());
                event.setCancelled(true);
            };
            SpongeGameTests.listen(DropItemEvent.Destruct.class, noDrops);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(noDrops);
            }

            GameTestAssertions.assertValueEqual(helper, dropped.get(), 1, "number of items in the drop events");
            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            helper.assertEntityPresent(EntityTypes.EXPERIENCE_ORB);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "pickaxe damage");
            helper.succeed();
        });
    }

    // A creative player breaks the chest with the click that starts the break, and drops nothing of the chest itself.
    // Vanilla still empties the chest into the world as it removes it, so the diamond that it held is dropped.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void breakingAChestInCreativeDropsOnlyWhatItHeld(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.CHEST);
        helper.getBlockEntity(CancelledBreakGameTests.CENTER, ChestBlockEntity.class)
            .setItem(0, new ItemStack(Items.DIAMOND));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.setGameMode(GameType.CREATIVE);
        helper.runAfterDelay(1, () -> {
            Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getEntities(EntityTypes.ITEM).size(),
                1,
                "number of item entities"
            );
            helper.assertItemEntityCountIs(Items.DIAMOND, CancelledBreakGameTests.CENTER, 1.0, 1);
            helper.succeed();
        });
    }

    // A protection plugin cancels the pre event of a creative player's break. The chest stays and holds its diamond,
    // and no item lies in the world. Vanilla answers a creative break that it refused with the block as well, so the
    // client is sent the chest and then the answer to its click.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingThePreOfACreativeChestBreakChangesNothing(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.CHEST);
        helper.getBlockEntity(CancelledBreakGameTests.CENTER, ChestBlockEntity.class)
            .setItem(0, new ItemStack(Items.DIAMOND));
        final BlockState placed = helper.getBlockState(CancelledBreakGameTests.CENTER);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.setGameMode(GameType.CREATIVE);
        final BlockPos center = helper.absolutePos(CancelledBreakGameTests.CENTER);
        final Vector3i chest = VecHelper.toVector3i(center);
        final Connection connection = ((ServerCommonPacketListenerImplAccessor_GameTest) player.connection)
            .gametest$connection();
        final EmbeddedChannel channel = (EmbeddedChannel) ((ConnectionAccessor_GameTest) connection).gametest$channel();
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.Pre> protection = event -> {
                if (event.locations().stream().anyMatch(location -> location.blockPosition().equals(chest))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.Pre.class, protection);
            try {
                // Forgets what the server sent to the player before the click
                channel.flushOutbound().outboundMessages().clear();
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
                player.connection.tick();
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            GameTestAssertions.assertValueEqual(
                helper,
                CancelledBreakGameTests.toldTheClient(channel, center),
                List.of("chest", "ack 0"),
                "what the client was told in order"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getBlockState(CancelledBreakGameTests.CENTER),
                placed,
                "state of the chest"
            );
            helper.assertContainerContains(CancelledBreakGameTests.CENTER, Items.DIAMOND);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            helper.succeed();
        });
    }

    // A protection plugin cancels the change of a creative player's break. The chest is back and holds its diamond, and
    // the diamond that vanilla emptied out of the chest does not lie in the world.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheChangeOfACreativeChestBreakUndoesIt(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.CHEST);
        helper.getBlockEntity(CancelledBreakGameTests.CENTER, ChestBlockEntity.class)
            .setItem(0, new ItemStack(Items.DIAMOND));
        final BlockState placed = helper.getBlockState(CancelledBreakGameTests.CENTER);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.setGameMode(GameType.CREATIVE);
        final Vector3i chest = VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(chest))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getBlockState(CancelledBreakGameTests.CENTER),
                placed,
                "state of the chest"
            );
            helper.assertContainerContains(CancelledBreakGameTests.CENTER, Items.DIAMOND);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of the drops of a creative player's break takes the diamond away and nothing
    // else, so the chest is broken and nothing lies in the world
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheDropsOfACreativeChestBreakKeepsTheBreak(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.CHEST);
        helper.getBlockEntity(CancelledBreakGameTests.CENTER, ChestBlockEntity.class)
            .setItem(0, new ItemStack(Items.DIAMOND));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.setGameMode(GameType.CREATIVE);
        helper.runAfterDelay(1, () -> {
            final EventListener<SpawnEntityEvent> noDrops = event -> event.setCancelled(true);
            SpongeGameTests.listen(SpawnEntityEvent.class, noDrops);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(noDrops);
            }

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            helper.succeed();
        });
    }

    // Vanilla removes the lower half of the door that the player broke, and then the upper half, which is no door
    // without the lower one. The lower half drops the door once, and the axe is worn by one.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void breakingTheLowerHalfOfADoorRemovesBothHalvesAndDropsTheDoorOnce(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.STONE);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.OAK_DOOR);
        helper.setBlock(CancelledBreakGameTests.UPPER, CancelledBreakGameTests.UPPER_DOOR);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        helper.runAfterDelay(1, () -> {
            Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.UPPER);
            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getEntities(EntityTypes.ITEM).size(),
                1,
                "number of item entities"
            );
            helper.assertItemEntityCountIs(Items.OAK_DOOR, CancelledBreakGameTests.CENTER, 1.0, 1);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "axe damage");
            helper.succeed();
        });
    }

    // A protection plugin that protects both halves of the door cancels the change of the break. The removal of the
    // upper half is in the same event as the removal of the lower half that caused it, so the plugin is asked once.
    // Both halves are back, the door does not lie in the world and the axe is not worn.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheChangeOfADoorBreakUndoesBothHalves(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.STONE);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.OAK_DOOR);
        helper.setBlock(CancelledBreakGameTests.UPPER, CancelledBreakGameTests.UPPER_DOOR);
        final BlockState lower = helper.getBlockState(CancelledBreakGameTests.CENTER);
        final BlockState upper = helper.getBlockState(CancelledBreakGameTests.UPPER);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        final List<Vector3i> door = List.of(
            VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER)),
            VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.UPPER))
        );
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> door.contains(change.original().position()))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getBlockState(CancelledBreakGameTests.CENTER),
                lower,
                "state of the lower half"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getBlockState(CancelledBreakGameTests.UPPER),
                upper,
                "state of the upper half"
            );
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "axe damage");
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the break"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of the drops takes the door away and nothing else. Both halves are gone and the
    // axe is worn by one, as after any break.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheDropsOfADoorBreakKeepsTheBreak(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.STONE);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.OAK_DOOR);
        helper.setBlock(CancelledBreakGameTests.UPPER, CancelledBreakGameTests.UPPER_DOOR);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        helper.runAfterDelay(1, () -> {
            final EventListener<SpawnEntityEvent> noDrops = event -> event.setCancelled(true);
            SpongeGameTests.listen(SpawnEntityEvent.class, noDrops);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(noDrops);
            }

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.UPPER);
            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "axe damage");
            helper.succeed();
        });
    }

    // The door that the broken lower half drops is a drop of its destruction, so a plugin that cancels the drop event
    // takes the door away and nothing else. Both halves are gone and the axe is worn by one, as after any break.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheDestructDropsOfADoorBreakKeepsTheBreak(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.STONE);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.OAK_DOOR);
        helper.setBlock(CancelledBreakGameTests.UPPER, CancelledBreakGameTests.UPPER_DOOR);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        // The click that starts a break only finishes it for a block that the player breaks at once
        player.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(100.0);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger dropped = new AtomicInteger();
            final EventListener<DropItemEvent.Destruct> noDrops = event -> {
                dropped.addAndGet(event.entities().size());
                event.setCancelled(true);
            };
            SpongeGameTests.listen(DropItemEvent.Destruct.class, noDrops);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(noDrops);
            }

            GameTestAssertions.assertValueEqual(helper, dropped.get(), 1, "number of items in the drop events");
            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.UPPER);
            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "axe damage");
            helper.succeed();
        });
    }

    // A creative player who breaks the upper half of a door has vanilla remove the lower half first, without its drop,
    // and then the upper half. Nothing lies in the world.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void breakingADoorInCreativeRemovesBothHalvesAndDropsNothing(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.STONE);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.OAK_DOOR);
        helper.setBlock(CancelledBreakGameTests.UPPER, CancelledBreakGameTests.UPPER_DOOR);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.setGameMode(GameType.CREATIVE);
        helper.runAfterDelay(1, () -> {
            Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.UPPER);

            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.UPPER);
            helper.assertBlockPresent(Blocks.AIR, CancelledBreakGameTests.CENTER);
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            helper.succeed();
        });
    }

    // A protection plugin that protects both halves of the door cancels the change of a creative player's break, which
    // holds the removal of both halves. Both halves are back.
    @GameTest(structure = CancelledBreakGameTests.EMPTY)
    void cancellingTheChangeOfACreativeDoorBreakUndoesBothHalves(final GameTestHelper helper) {
        helper.setBlock(CancelledBreakGameTests.FLOOR, Blocks.STONE);
        helper.setBlock(CancelledBreakGameTests.CENTER, Blocks.OAK_DOOR);
        helper.setBlock(CancelledBreakGameTests.UPPER, CancelledBreakGameTests.UPPER_DOOR);
        final BlockState lower = helper.getBlockState(CancelledBreakGameTests.CENTER);
        final BlockState upper = helper.getBlockState(CancelledBreakGameTests.UPPER);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.setGameMode(GameType.CREATIVE);
        final List<Vector3i> door = List.of(
            VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.CENTER)),
            VecHelper.toVector3i(helper.absolutePos(CancelledBreakGameTests.UPPER))
        );
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> door.contains(change.original().position()))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, CancelledBreakGameTests.UPPER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getBlockState(CancelledBreakGameTests.CENTER),
                lower,
                "state of the lower half"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getBlockState(CancelledBreakGameTests.UPPER),
                upper,
                "state of the upper half"
            );
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            helper.succeed();
        });
    }

    // Describes what the server has sent to the player since the test last read it, in order: the name of the block
    // for an update of the block at the given position, and "ack 0" for the answer to the click with the sequence 0
    private static List<String> toldTheClient(final EmbeddedChannel channel, final BlockPos pos) {
        // The server holds back what it sends to a player during a tick, so the test lets it out itself
        channel.flushOutbound();
        final List<String> told = new ArrayList<>();
        for (final Object packet : channel.outboundMessages()) {
            if (packet instanceof final ClientboundBlockUpdatePacket update && update.getPos().equals(pos)) {
                told.add(BuiltInRegistries.BLOCK.getKey(update.getBlockState().getBlock()).getPath());
            } else if (packet instanceof final ClientboundBlockChangedAckPacket ack) {
                told.add("ack " + ack.sequence());
            }
        }
        channel.outboundMessages().clear();
        return told;
    }
}
