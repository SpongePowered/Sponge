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

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.entity.Entity;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.entity.DestructEntityEvent;
import org.spongepowered.api.event.entity.SpawnEntityEvent;
import org.spongepowered.api.event.item.inventory.ChangeInventoryEvent;
import org.spongepowered.api.event.item.inventory.DropItemEvent;
import org.spongepowered.api.event.item.inventory.container.ClickContainerEvent;
import org.spongepowered.api.event.item.inventory.container.InteractContainerEvent;
import org.spongepowered.api.item.ItemTypes;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.test.gametest.EventRecorder;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tests for what cancelling the drop of a player's item does. A drop takes the stack out of its slot or off the cursor
 * before its {@link DropItemEvent.Pre} is posted. The API has documented since 2018 that cancelling that event "only
 * prevents the items from being dropped" and that "Inventories or blocks affected are not rolled back". So the stack of
 * a cancelled pre event is gone, and plugins void drops that way. A plugin that wants the player to keep the stack
 * cancels the event that is posted afterwards for the inventory change of the drop, and that puts the stack back where
 * it was.
 *
 * <p>Each kind of drop is tested with nothing cancelled, with its pre event cancelled and with its later event
 * cancelled. Some drops have no later event that puts the stack back, and their tests pin what happens today.</p>
 *
 * <p>Every test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge. The
 * player holds its stack in a hotbar slot that has empty slots ahead of it, so a stack that was only added to the
 * inventory again would land in another slot. The player is given the items in the test's first tick and drops them in
 * the next one, for the reason that {@link InteractSecondaryGameTests} gives. A test registers its listeners right
 * before the drop and removes them right after it. A drop that is made without a packet has its later events posted
 * when the test's tick is over, so its test removes the listeners and looks at the outcome a tick later.</p>
 */
@GameTestGroup("cancelled_drop")
public final class CancelledDropGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos NORTH_EDGE = new BlockPos(1, 1, 0);
    private static final int HELD = 4;

    // Vanilla takes one stone from the held stack and drops it
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void droppingOneItemTakesItFromTheHeldStack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<String> events = new ArrayList<>();
            final EventListener<DropItemEvent> drops = event -> events.add(EventRecorder.apiName(event));
            SpongeGameTests.listen(DropItemEvent.class, drops);
            try {
                // The packet that a client sends for the key that drops one item of the held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ITEM,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(drops);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                events,
                List.of("DropItemEvent.Pre", "ChangeInventoryEvent.Drop.Single"),
                "events of the drop in order"
            );
            helper.assertItemEntityCountIs(Items.STONE, CancelledDropGameTests.NORTH_EDGE, 2.0, 1);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "stone left in hand");
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so the one stone that left the held stack is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfASingleDropVoidsTheItem(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            final List<Integer> dropped = new ArrayList<>();
            final EventListener<ChangeInventoryEvent.Drop.Single> drops = event -> dropped.add(event.entities().size());
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            SpongeGameTests.listen(ChangeInventoryEvent.Drop.Single.class, drops);
            try {
                // The packet that a client sends for the key that drops one item of the held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ITEM,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
                Sponge.eventManager().unregisterListeners(drops);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            // The drop is still posted for the change of the slot, with no item
            GameTestAssertions.assertValueEqual(helper, dropped, List.of(0), "items of each drop event");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getInventory().getItem(CancelledDropGameTests.HELD).getCount(),
                1,
                "stone left in the held slot"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                player.getInventory().countItem(Items.STONE),
                1,
                "stone left in the inventory"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the drop of one item, which is the event of the inventory change. Nothing is dropped
    // and the stone is back in the held stack.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingTheSingleDropPutsTheItemBack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ChangeInventoryEvent.Drop.Single> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(ChangeInventoryEvent.Drop.Single.class, protection);
            try {
                // The packet that a client sends for the key that drops one item of the held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ITEM,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled drop events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getInventory().getItem(CancelledDropGameTests.HELD).getCount(),
                2,
                "stone in the held slot"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the drop"
            );
            helper.succeed();
        });
    }

    // Vanilla takes the whole held stack out of the hand and drops it
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void droppingTheHeldStackEmptiesTheHand(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<String> events = new ArrayList<>();
            final EventListener<DropItemEvent> drops = event -> events.add(EventRecorder.apiName(event));
            SpongeGameTests.listen(DropItemEvent.class, drops);
            try {
                // The packet that a client sends for the key that drops the whole held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(drops);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                events,
                List.of("DropItemEvent.Pre", "ChangeInventoryEvent.Drop.Full"),
                "events of the drop in order"
            );
            helper.assertItemEntityCountIs(Items.STONE, CancelledDropGameTests.NORTH_EDGE, 2.0, 2);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the stone to have left the inventory"
            );
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so the held stack that left the hand is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfAWholeStackDropVoidsTheStack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            final List<Integer> dropped = new ArrayList<>();
            final EventListener<ChangeInventoryEvent.Drop.Full> drops = event -> dropped.add(event.entities().size());
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            SpongeGameTests.listen(ChangeInventoryEvent.Drop.Full.class, drops);
            try {
                // The packet that a client sends for the key that drops the whole held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
                Sponge.eventManager().unregisterListeners(drops);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            // The drop is still posted for the change of the slot, with no item
            GameTestAssertions.assertValueEqual(helper, dropped, List.of(0), "items of each drop event");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the stone to have left the inventory"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the drop of the held stack, which is the event of the inventory change. Nothing is
    // dropped and the stack is back in its slot.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingTheWholeStackDropPutsTheStackBack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ChangeInventoryEvent.Drop.Full> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(ChangeInventoryEvent.Drop.Full.class, protection);
            try {
                // The packet that a client sends for the key that drops the whole held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled drop events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getInventory().getItem(CancelledDropGameTests.HELD).getCount(),
                2,
                "stone in the held slot"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the drop"
            );
            helper.succeed();
        });
    }

    // A plugin empties the list of items of the pre event instead of cancelling it. Nothing is left to drop, so the
    // held stack is gone as it is when the pre event is cancelled.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void emptyingTheItemsOfThePreVoidsTheStack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger emptied = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> filter = event -> {
                event.droppedItems().clear();
                emptied.incrementAndGet();
            };
            final List<Integer> dropped = new ArrayList<>();
            final EventListener<ChangeInventoryEvent.Drop.Full> drops = event -> dropped.add(event.entities().size());
            SpongeGameTests.listen(DropItemEvent.Pre.class, filter);
            SpongeGameTests.listen(ChangeInventoryEvent.Drop.Full.class, drops);
            try {
                // The packet that a client sends for the key that drops the whole held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(filter);
                Sponge.eventManager().unregisterListeners(drops);
            }

            GameTestAssertions.assertValueEqual(helper, emptied.get(), 1, "number of emptied pre events");
            GameTestAssertions.assertValueEqual(helper, dropped, List.of(0), "items of each drop event");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the stone to have left the inventory"
            );
            helper.succeed();
        });
    }

    // A plugin replaces the stack in the list of items of the pre event. The replacement is dropped in place of the
    // stack that left the hand, as the plugin asked. The stone is neither dropped as well nor given back.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void replacingTheItemOfThePreDropsTheReplacement(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger replaced = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> exchange = event -> {
                event.droppedItems().set(
                    0,
                    org.spongepowered.api.item.inventory.ItemStack.of(ItemTypes.DIAMOND).asImmutable()
                );
                replaced.incrementAndGet();
            };
            SpongeGameTests.listen(DropItemEvent.Pre.class, exchange);
            try {
                // The packet that a client sends for the key that drops the whole held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(exchange);
            }

            GameTestAssertions.assertValueEqual(helper, replaced.get(), 1, "number of replaced pre events");
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getEntities(EntityTypes.ITEM).size(),
                1,
                "number of item entities"
            );
            helper.assertItemEntityCountIs(Items.DIAMOND, CancelledDropGameTests.NORTH_EDGE, 2.0, 1);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the stone to have left the inventory"
            );
            helper.succeed();
        });
    }

    // Vanilla drops the stack on the cursor when the player clicks outside of the inventory window
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void clickingOutsideOfTheWindowDropsTheCursor(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.containerMenu.setCarried(new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<String> events = new ArrayList<>();
            final EventListener<DropItemEvent> drops = event -> events.add(EventRecorder.apiName(event));
            SpongeGameTests.listen(DropItemEvent.class, drops);
            try {
                // The packet that a client sends for a left click outside of the inventory window
                final ServerboundContainerClickPacket packet = new ServerboundContainerClickPacket(
                    player.containerMenu.containerId,
                    player.containerMenu.getStateId(),
                    (short) AbstractContainerMenu.SLOT_CLICKED_OUTSIDE,
                    (byte) 0,
                    ContainerInput.PICKUP,
                    new Int2ObjectOpenHashMap<>(),
                    HashedStack.EMPTY
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(drops);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                events,
                List.of("DropItemEvent.Pre", "ClickContainerEvent.Drop.Outside.Primary"),
                "events of the drop in order"
            );
            helper.assertItemEntityCountIs(Items.STONE, CancelledDropGameTests.NORTH_EDGE, 2.0, 2);
            GameTestAssertions.assertTrue(
                helper,
                player.containerMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so the stack that left the cursor is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfADropFromTheCursorVoidsTheCursor(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.containerMenu.setCarried(new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            final List<Integer> dropped = new ArrayList<>();
            final EventListener<ClickContainerEvent.Drop.Outside.Primary> clicks = event -> {
                dropped.add(event.entities().size());
            };
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            SpongeGameTests.listen(ClickContainerEvent.Drop.Outside.Primary.class, clicks);
            try {
                // The packet that a client sends for a left click outside of the inventory window
                final ServerboundContainerClickPacket packet = new ServerboundContainerClickPacket(
                    player.containerMenu.containerId,
                    player.containerMenu.getStateId(),
                    (short) AbstractContainerMenu.SLOT_CLICKED_OUTSIDE,
                    (byte) 0,
                    ContainerInput.PICKUP,
                    new Int2ObjectOpenHashMap<>(),
                    HashedStack.EMPTY
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
                Sponge.eventManager().unregisterListeners(clicks);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            // The click is still posted for the change of the cursor, with no item
            GameTestAssertions.assertValueEqual(helper, dropped, List.of(0), "items of each click event");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.containerMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the inventory to be empty as before"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the click outside of the window, which is the event of the change of the cursor.
    // Nothing is dropped and the stack is back on the cursor.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingTheClickOutsideOfTheWindowPutsTheCursorBack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.containerMenu.setCarried(new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ClickContainerEvent.Drop.Outside.Primary> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(ClickContainerEvent.Drop.Outside.Primary.class, protection);
            try {
                // The packet that a client sends for a left click outside of the inventory window
                final ServerboundContainerClickPacket packet = new ServerboundContainerClickPacket(
                    player.containerMenu.containerId,
                    player.containerMenu.getStateId(),
                    (short) AbstractContainerMenu.SLOT_CLICKED_OUTSIDE,
                    (byte) 0,
                    ContainerInput.PICKUP,
                    new Int2ObjectOpenHashMap<>(),
                    HashedStack.EMPTY
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled click events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(
                helper,
                player.containerMenu.getCarried().getItem(),
                Items.STONE,
                "item on the cursor"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                player.containerMenu.getCarried().getCount(),
                2,
                "stone on the cursor"
            );
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the inventory to be empty as before"
            );
            helper.succeed();
        });
    }

    // Vanilla drops one item of a slot when the player presses the drop key over that slot of the inventory window
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void pressingTheDropKeyOverASlotDropsOneItem(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<String> events = new ArrayList<>();
            final EventListener<DropItemEvent> drops = event -> events.add(EventRecorder.apiName(event));
            SpongeGameTests.listen(DropItemEvent.class, drops);
            try {
                // The packet that a client sends for the drop key over a slot of the inventory window
                final ServerboundContainerClickPacket packet = new ServerboundContainerClickPacket(
                    player.containerMenu.containerId,
                    player.containerMenu.getStateId(),
                    (short) (InventoryMenu.USE_ROW_SLOT_START + CancelledDropGameTests.HELD),
                    (byte) 0,
                    ContainerInput.THROW,
                    new Int2ObjectOpenHashMap<>(),
                    HashedStack.EMPTY
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(drops);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                events,
                List.of("DropItemEvent.Pre", "ClickContainerEvent.Drop.Single"),
                "events of the drop in order"
            );
            helper.assertItemEntityCountIs(Items.STONE, CancelledDropGameTests.NORTH_EDGE, 2.0, 1);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getInventory().getItem(CancelledDropGameTests.HELD).getCount(),
                1,
                "stone left in the slot"
            );
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so the one stone that left the slot is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfADropKeyOverASlotVoidsTheItem(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            final List<Integer> dropped = new ArrayList<>();
            final EventListener<ClickContainerEvent.Drop.Single> clicks = event -> dropped.add(event.entities().size());
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            SpongeGameTests.listen(ClickContainerEvent.Drop.Single.class, clicks);
            try {
                // The packet that a client sends for the drop key over a slot of the inventory window
                final ServerboundContainerClickPacket packet = new ServerboundContainerClickPacket(
                    player.containerMenu.containerId,
                    player.containerMenu.getStateId(),
                    (short) (InventoryMenu.USE_ROW_SLOT_START + CancelledDropGameTests.HELD),
                    (byte) 0,
                    ContainerInput.THROW,
                    new Int2ObjectOpenHashMap<>(),
                    HashedStack.EMPTY
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
                Sponge.eventManager().unregisterListeners(clicks);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            // The click is still posted for the change of the slot, with no item
            GameTestAssertions.assertValueEqual(helper, dropped, List.of(0), "items of each click event");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getInventory().getItem(CancelledDropGameTests.HELD).getCount(),
                1,
                "stone left in the slot"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                player.getInventory().countItem(Items.STONE),
                1,
                "stone left in the inventory"
            );
            GameTestAssertions.assertTrue(
                helper,
                player.containerMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the click of the drop key over a slot, which is the event of the change of that slot.
    // Nothing is dropped and the stone is back in the stack of the slot.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingTheDropKeyOverASlotPutsTheItemBack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ClickContainerEvent.Drop.Single> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(ClickContainerEvent.Drop.Single.class, protection);
            try {
                // The packet that a client sends for the drop key over a slot of the inventory window
                final ServerboundContainerClickPacket packet = new ServerboundContainerClickPacket(
                    player.containerMenu.containerId,
                    player.containerMenu.getStateId(),
                    (short) (InventoryMenu.USE_ROW_SLOT_START + CancelledDropGameTests.HELD),
                    (byte) 0,
                    ContainerInput.THROW,
                    new Int2ObjectOpenHashMap<>(),
                    HashedStack.EMPTY
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled click events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getInventory().getItem(CancelledDropGameTests.HELD).getCount(),
                2,
                "stone in the slot"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the drop"
            );
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so the whole stack that left the slot is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfAStackDropKeyOverASlotVoidsTheStack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            final List<Integer> dropped = new ArrayList<>();
            final EventListener<ClickContainerEvent.Drop.Full> clicks = event -> dropped.add(event.entities().size());
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            SpongeGameTests.listen(ClickContainerEvent.Drop.Full.class, clicks);
            try {
                // The packet that a client sends for the drop key over a slot while the control key is held
                final ServerboundContainerClickPacket packet = new ServerboundContainerClickPacket(
                    player.containerMenu.containerId,
                    player.containerMenu.getStateId(),
                    (short) (InventoryMenu.USE_ROW_SLOT_START + CancelledDropGameTests.HELD),
                    (byte) 1,
                    ContainerInput.THROW,
                    new Int2ObjectOpenHashMap<>(),
                    HashedStack.EMPTY
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
                Sponge.eventManager().unregisterListeners(clicks);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            // The click is still posted for the change of the slot, with no item
            GameTestAssertions.assertValueEqual(helper, dropped, List.of(0), "items of each click event");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the stone to have left the inventory"
            );
            GameTestAssertions.assertTrue(
                helper,
                player.containerMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the click of the drop key that drops the whole stack of a slot, which is the event of
    // the change of that slot. Nothing is dropped and the stack is back in its slot.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingTheStackDropKeyOverASlotPutsTheStackBack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ClickContainerEvent.Drop.Full> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(ClickContainerEvent.Drop.Full.class, protection);
            try {
                // The packet that a client sends for the drop key over a slot while the control key is held
                final ServerboundContainerClickPacket packet = new ServerboundContainerClickPacket(
                    player.containerMenu.containerId,
                    player.containerMenu.getStateId(),
                    (short) (InventoryMenu.USE_ROW_SLOT_START + CancelledDropGameTests.HELD),
                    (byte) 1,
                    ContainerInput.THROW,
                    new Int2ObjectOpenHashMap<>(),
                    HashedStack.EMPTY
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled click events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getInventory().getItem(CancelledDropGameTests.HELD).getCount(),
                2,
                "stone in the slot"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the drop"
            );
            helper.succeed();
        });
    }

    // A mod or a plugin takes the stack out of its fake player's hand and drops it by calling the drop directly. Sponge
    // posts the pre event at once, and the spawn of the item when the test's tick is over.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void droppingDirectlyLeavesTheStackInTheWorld(final GameTestHelper helper) {
        final ServerPlayer fakePlayer = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        fakePlayer.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        final AtomicReference<@Nullable ItemEntity> dropped = new AtomicReference<>();
        final AtomicInteger spawned = new AtomicInteger();
        final EventListener<SpawnEntityEvent> spawns = event -> {
            if (event.entities().contains(dropped.get())) {
                spawned.incrementAndGet();
            }
        };
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> pres = event -> asked.incrementAndGet();
            SpongeGameTests.listen(DropItemEvent.Pre.class, pres);
            SpongeGameTests.listen(SpawnEntityEvent.class, spawns);
            try {
                dropped.set(fakePlayer.drop(
                    fakePlayer.getInventory().removeFromSelected(true),
                    false,
                    Prediction.SERVER_ONLY
                ));
            } finally {
                Sponge.eventManager().unregisterListeners(pres);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of pre events");
            GameTestAssertions.assertTrue(helper, dropped.get() != null, "Expected the drop to return its item entity");
        });
        helper.runAfterDelay(2, () -> {
            Sponge.eventManager().unregisterListeners(spawns);

            GameTestAssertions.assertValueEqual(
                helper,
                spawned.get(),
                1,
                "number of spawn events for the dropped item"
            );
            helper.assertItemEntityCountIs(Items.STONE, CancelledDropGameTests.NORTH_EDGE, 2.0, 2);
            GameTestAssertions.assertTrue(
                helper,
                fakePlayer.getInventory().isEmpty(),
                "Expected the stone to have left the inventory"
            );
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so the stack that the mod took out of its fake player's
    // hand is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfADirectDropVoidsTheStack(final GameTestHelper helper) {
        final ServerPlayer fakePlayer = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        fakePlayer.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            final @Nullable ItemEntity dropped;
            try {
                dropped = fakePlayer.drop(
                    fakePlayer.getInventory().removeFromSelected(true),
                    false,
                    Prediction.SERVER_ONLY
                );
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            GameTestAssertions.assertTrue(
                helper,
                dropped == null,
                "Expected the cancelled drop to return no item entity"
            );
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                fakePlayer.getInventory().isEmpty(),
                "Expected the stone to have left the inventory"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the spawn of the item of a direct drop. No inventory change is posted for a drop that
    // is made by calling it directly, so no event puts its stack back. This pins what happens today, where the item is
    // taken out of the world again and the stack is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingTheSpawnOfADirectDropLosesTheStack(final GameTestHelper helper) {
        final ServerPlayer fakePlayer = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        fakePlayer.getInventory().setSelectedSlot(CancelledDropGameTests.HELD);
        fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        final AtomicReference<@Nullable ItemEntity> dropped = new AtomicReference<>();
        final AtomicInteger cancelled = new AtomicInteger();
        final EventListener<SpawnEntityEvent> protection = event -> {
            if (event.entities().contains(dropped.get())) {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            }
        };
        helper.runAfterDelay(1, () -> {
            SpongeGameTests.listen(SpawnEntityEvent.class, protection);
            dropped.set(fakePlayer.drop(
                fakePlayer.getInventory().removeFromSelected(true),
                false,
                Prediction.SERVER_ONLY
            ));

            GameTestAssertions.assertTrue(helper, dropped.get() != null, "Expected the drop to return its item entity");
        });
        helper.runAfterDelay(2, () -> {
            Sponge.eventManager().unregisterListeners(protection);

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled spawn events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                fakePlayer.getInventory().isEmpty(),
                "Expected the stone to have left the inventory"
            );
            helper.succeed();
        });
    }

    // A creative player drags a stack out of the creative inventory window. Its client has taken the stack off its own
    // cursor by then, and asks the server to drop it. Vanilla drops the stack.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void draggingAStackOutOfTheCreativeWindowDropsIt(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.setGameMode(GameType.CREATIVE);
        helper.runAfterDelay(1, () -> {
            final List<String> events = new ArrayList<>();
            final EventListener<DropItemEvent> drops = event -> events.add(EventRecorder.apiName(event));
            SpongeGameTests.listen(DropItemEvent.class, drops);
            try {
                // The packet that a creative client sends for a stack that is dropped out of its inventory window
                final ServerboundSetCreativeModeSlotPacket packet = new ServerboundSetCreativeModeSlotPacket(
                    -1,
                    new ItemStack(Items.STONE, 2)
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(drops);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                events,
                List.of("DropItemEvent.Pre", "ClickContainerEvent.Creative.Drop"),
                "events of the drop in order"
            );
            helper.assertItemEntityCountIs(Items.STONE, CancelledDropGameTests.NORTH_EDGE, 2.0, 2);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the inventory to be empty as before"
            );
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so the stack that the creative client let go of is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfADropOutOfTheCreativeWindowVoidsTheStack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.setGameMode(GameType.CREATIVE);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            final List<String> clicks = new ArrayList<>();
            final EventListener<ClickContainerEvent.Creative> clicked = event -> {
                clicks.add(EventRecorder.apiName(event));
            };
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            SpongeGameTests.listen(ClickContainerEvent.Creative.class, clicked);
            try {
                // The packet that a creative client sends for a stack that is dropped out of its inventory window
                final ServerboundSetCreativeModeSlotPacket packet = new ServerboundSetCreativeModeSlotPacket(
                    -1,
                    new ItemStack(Items.STONE, 2)
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
                Sponge.eventManager().unregisterListeners(clicked);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            // No item was made, so the click is posted as one that sets a slot and not as a drop
            GameTestAssertions.assertValueEqual(
                helper,
                clicks,
                List.of("ClickContainerEvent.Creative.Set"),
                "events of the click"
            );
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the inventory to be empty as before"
            );
            GameTestAssertions.assertTrue(
                helper,
                player.containerMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the click that drops a stack out of the creative inventory window. The server never
    // held that stack, since a creative client keeps its cursor to itself, so the click has no slot and no cursor to
    // put it back to. This pins what happens today, where nothing is dropped and the stack is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingTheDropOutOfTheCreativeWindowLosesTheStack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.setGameMode(GameType.CREATIVE);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ClickContainerEvent.Creative.Drop> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(ClickContainerEvent.Creative.Drop.class, protection);
            try {
                // The packet that a creative client sends for a stack that is dropped out of its inventory window
                final ServerboundSetCreativeModeSlotPacket packet = new ServerboundSetCreativeModeSlotPacket(
                    -1,
                    new ItemStack(Items.STONE, 2)
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled click events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the inventory to be empty as before"
            );
            GameTestAssertions.assertTrue(
                helper,
                player.containerMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            helper.succeed();
        });
    }

    // A player closes the window of its own inventory with a stack on the cursor. Vanilla puts that stack into the
    // inventory, and drops it when the inventory is full.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void closingTheInventoryWindowWithAFullInventoryDropsTheCursor(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        for (int slot = 0; slot < player.getInventory().getNonEquipmentItems().size(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.DIRT, 64));
        }
        player.containerMenu.setCarried(new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> pres = event -> asked.incrementAndGet();
            final Set<Entity> dropped = new HashSet<>();
            final EventListener<DropItemEvent.Close> drops = event -> dropped.addAll(event.entities());
            SpongeGameTests.listen(DropItemEvent.Pre.class, pres);
            SpongeGameTests.listen(DropItemEvent.Close.class, drops);
            try {
                // The packet that a client sends when it closes the window of the player's own inventory
                final ServerboundContainerClosePacket packet = new ServerboundContainerClosePacket(
                    player.containerMenu.containerId
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(pres);
                Sponge.eventManager().unregisterListeners(drops);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of pre events");
            // A close posts its drop twice today, so the test counts the items of the drops and not the drops
            GameTestAssertions.assertValueEqual(helper, dropped.size(), 1, "number of items of the drop events");
            helper.assertItemEntityCountIs(Items.STONE, CancelledDropGameTests.NORTH_EDGE, 2.0, 2);
            GameTestAssertions.assertTrue(
                helper,
                player.containerMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so the stack that the full inventory cannot take is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfAClosingInventoryWindowVoidsTheCursor(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        for (int slot = 0; slot < player.getInventory().getNonEquipmentItems().size(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.DIRT, 64));
        }
        player.containerMenu.setCarried(new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            try {
                // The packet that a client sends when it closes the window of the player's own inventory
                final ServerboundContainerClosePacket packet = new ServerboundContainerClosePacket(
                    player.containerMenu.containerId
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.inventoryMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the close"
            );
            helper.succeed();
        });
    }

    // The API says of the drop of a closing window as well that cancelling it "only prevents the items from being
    // dropped" and that "Affected inventories are not rolled back", so this later event does not keep the stack either.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingTheDropOfAClosingInventoryWindowVoidsTheCursor(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        for (int slot = 0; slot < player.getInventory().getNonEquipmentItems().size(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.DIRT, 64));
        }
        player.containerMenu.setCarried(new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Close> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(DropItemEvent.Close.class, voiding);
            try {
                // The packet that a client sends when it closes the window of the player's own inventory
                final ServerboundContainerClosePacket packet = new ServerboundContainerClosePacket(
                    player.containerMenu.containerId
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled drop events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.inventoryMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the close"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the post event of the close, which is the event of what the close changed in the
    // window. The close has happened by then, so cancelling it rolls nothing back, and the stack that the full
    // inventory cannot take is dropped all the same.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePostOfAClosingInventoryWindowStillDropsTheCursor(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        for (int slot = 0; slot < player.getInventory().getNonEquipmentItems().size(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.DIRT, 64));
        }
        player.containerMenu.setCarried(new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<InteractContainerEvent.Close.Post> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(InteractContainerEvent.Close.Post.class, protection);
            try {
                // The packet that a client sends when it closes the window of the player's own inventory
                final ServerboundContainerClosePacket packet = new ServerboundContainerClosePacket(
                    player.containerMenu.containerId
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled post events");
            helper.assertItemEntityCountIs(Items.STONE, CancelledDropGameTests.NORTH_EDGE, 2.0, 2);
            GameTestAssertions.assertTrue(
                helper,
                player.inventoryMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the close"
            );
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so the stack that the player left in the crafting grid of
    // its own inventory is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfAClosingInventoryWindowVoidsTheCraftingGrid(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        for (int slot = 0; slot < player.getInventory().getNonEquipmentItems().size(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.DIRT, 64));
        }
        player.inventoryMenu.getCraftSlots().setItem(0, new ItemStack(Items.FLINT, 2));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            try {
                // The packet that a client sends when it closes the window of the player's own inventory
                final ServerboundContainerClosePacket packet = new ServerboundContainerClosePacket(
                    player.containerMenu.containerId
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.inventoryMenu.getCraftSlots().getItem(0).isEmpty(),
                "Expected the slot of the crafting grid to be empty"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the close"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the post event of the close, which is the event of what the close changed in the
    // window. The close has happened by then, so cancelling it rolls nothing back, and the stack that the full
    // inventory cannot take from the crafting grid is dropped all the same.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePostOfAClosingInventoryWindowStillDropsTheCraftingGrid(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        for (int slot = 0; slot < player.getInventory().getNonEquipmentItems().size(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.DIRT, 64));
        }
        player.inventoryMenu.getCraftSlots().setItem(0, new ItemStack(Items.FLINT, 2));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<InteractContainerEvent.Close.Post> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(InteractContainerEvent.Close.Post.class, protection);
            try {
                // The packet that a client sends when it closes the window of the player's own inventory
                final ServerboundContainerClosePacket packet = new ServerboundContainerClosePacket(
                    player.containerMenu.containerId
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled post events");
            helper.assertItemEntityCountIs(Items.FLINT, CancelledDropGameTests.NORTH_EDGE, 2.0, 2);
            GameTestAssertions.assertTrue(
                helper,
                player.inventoryMenu.getCraftSlots().getItem(0).isEmpty(),
                "Expected the slot of the crafting grid to be empty"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the close"
            );
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so the stack that the player left in the grid of a crafting
    // table is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfAClosingCraftingTableVoidsItsGrid(final GameTestHelper helper) {
        final BlockPos table = new BlockPos(1, 1, 1);
        helper.setBlock(table, Blocks.CRAFTING_TABLE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        for (int slot = 0; slot < player.getInventory().getNonEquipmentItems().size(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.DIRT, 64));
        }
        player.openMenu(helper.getBlockState(table).getMenuProvider(helper.getLevel(), helper.absolutePos(table)));
        // The first slot of the menu of a crafting table is its result, and the slots of its grid follow
        player.containerMenu.getSlot(1).set(new ItemStack(Items.FLINT, 2));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AbstractContainerMenu closing = player.containerMenu;
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            try {
                // The packet that a client sends when it closes the window of the crafting table
                final ServerboundContainerClosePacket packet = new ServerboundContainerClosePacket(
                    player.containerMenu.containerId
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                closing.getSlot(1).getItem().isEmpty(),
                "Expected the slot of the grid to be empty"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the close"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the post event of the close of a crafting table. The API says that cancelling it
    // "will rollback the content of the Container that was mutated during the close", but the menu of a crafting table
    // is gone once its window is closed. Nothing is put back into the menu that the player has left, and the stack
    // that the full inventory cannot take is dropped all the same.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePostOfAClosingCraftingTableStillDropsItsGrid(final GameTestHelper helper) {
        final BlockPos table = new BlockPos(1, 1, 1);
        helper.setBlock(table, Blocks.CRAFTING_TABLE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        for (int slot = 0; slot < player.getInventory().getNonEquipmentItems().size(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.DIRT, 64));
        }
        player.openMenu(helper.getBlockState(table).getMenuProvider(helper.getLevel(), helper.absolutePos(table)));
        // The first slot of the menu of a crafting table is its result, and the slots of its grid follow
        player.containerMenu.getSlot(1).set(new ItemStack(Items.FLINT, 2));
        helper.runAfterDelay(1, () -> {
            final List<ItemStack> inventory = player.getInventory()
                .getNonEquipmentItems()
                .stream()
                .map(ItemStack::copy)
                .toList();
            final AbstractContainerMenu closing = player.containerMenu;
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<InteractContainerEvent.Close.Post> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(InteractContainerEvent.Close.Post.class, protection);
            try {
                // The packet that a client sends when it closes the window of the crafting table
                final ServerboundContainerClosePacket packet = new ServerboundContainerClosePacket(
                    player.containerMenu.containerId
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled post events");
            helper.assertItemEntityCountIs(Items.FLINT, CancelledDropGameTests.NORTH_EDGE, 2.0, 2);
            GameTestAssertions.assertTrue(
                helper,
                player.containerMenu == player.inventoryMenu,
                "Expected the window to be closed"
            );
            GameTestAssertions.assertTrue(
                helper,
                closing.getSlot(1).getItem().isEmpty(),
                "Expected the slot of the grid of the left menu to be empty"
            );
            GameTestAssertions.assertTrue(
                helper,
                player.inventoryMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            GameTestAssertions.assertTrue(
                helper,
                ItemStack.listMatches(inventory, player.getInventory().getNonEquipmentItems()),
                "Expected the player's inventory to be as it was before the close"
            );
            helper.succeed();
        });
    }

    // Vanilla drops everything that a dying player holds: the stacks of its inventory, its armor and its off hand.
    // Sponge posts a pre event for each stack at once, and one spawn for all of the items when the test's tick is over.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void dyingDropsTheInventory(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        final List<Integer> spawned = new ArrayList<>();
        final EventListener<SpawnEntityEvent> spawns = event -> {
            if (event.cause().contains(player)) {
                spawned.add(event.entities().size());
            }
        };
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> pres = event -> asked.incrementAndGet();
            SpongeGameTests.listen(DropItemEvent.Pre.class, pres);
            SpongeGameTests.listen(SpawnEntityEvent.class, spawns);
            try {
                player.kill(helper.getLevel());
            } finally {
                Sponge.eventManager().unregisterListeners(pres);
            }

            GameTestAssertions.assertTrue(helper, player.isDeadOrDying(), "Expected the player to be dead");
            GameTestAssertions.assertValueEqual(helper, asked.get(), 3, "number of pre events");
        });
        helper.runAfterDelay(2, () -> {
            Sponge.eventManager().unregisterListeners(spawns);

            GameTestAssertions.assertValueEqual(helper, spawned, List.of(3), "items of each spawn event");
            helper.assertItemEntityCountIs(Items.STONE, CancelledDropGameTests.NORTH_EDGE, 2.0, 2);
            helper.assertItemEntityCountIs(Items.IRON_HELMET, CancelledDropGameTests.NORTH_EDGE, 2.0, 1);
            helper.assertItemEntityCountIs(Items.SHIELD, CancelledDropGameTests.NORTH_EDGE, 2.0, 1);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the inventory of the dead player to be empty"
            );
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so every stack of the dying player is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfTheDropsOfADyingPlayerVoidsTheInventory(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            try {
                player.kill(helper.getLevel());
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
            }

            GameTestAssertions.assertTrue(helper, player.isDeadOrDying(), "Expected the player to be dead");
            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 3, "number of cancelled pre events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the inventory of the dead player to be empty"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the spawn of the items that a dying player drops. No inventory change is posted for
    // the drops of a death, so no event after them puts the stacks back. This pins what happens today, where the items
    // are taken out of the world again and the stacks are gone. The API points to the death event for keeping them.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingTheSpawnOfTheDropsOfADyingPlayerLosesTheInventory(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        final List<Integer> cancelled = new ArrayList<>();
        final EventListener<SpawnEntityEvent> protection = event -> {
            if (event.cause().contains(player)) {
                event.setCancelled(true);
                cancelled.add(event.entities().size());
            }
        };
        helper.runAfterDelay(1, () -> {
            SpongeGameTests.listen(SpawnEntityEvent.class, protection);
            player.kill(helper.getLevel());

            GameTestAssertions.assertTrue(helper, player.isDeadOrDying(), "Expected the player to be dead");
        });
        helper.runAfterDelay(2, () -> {
            Sponge.eventManager().unregisterListeners(protection);

            GameTestAssertions.assertValueEqual(helper, cancelled, List.of(3), "items of each cancelled spawn event");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the inventory of the dead player to be empty"
            );
            helper.succeed();
        });
    }

    // A plugin that wants a dying player to keep its stacks says so on the death event, which is posted before any
    // stack is dropped. Nothing is dropped then, and every stack stays in its slot.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void keepingTheInventoryOnTheDeathEventKeepsTheStacks(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger kept = new AtomicInteger();
            final EventListener<DestructEntityEvent.Death> keeper = event -> {
                event.setKeepInventory(true);
                kept.incrementAndGet();
            };
            SpongeGameTests.listen(DestructEntityEvent.Death.class, keeper);
            try {
                player.kill(helper.getLevel());
            } finally {
                Sponge.eventManager().unregisterListeners(keeper);
            }

            GameTestAssertions.assertTrue(helper, player.isDeadOrDying(), "Expected the player to be dead");
            GameTestAssertions.assertValueEqual(helper, kept.get(), 1, "number of death events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "stone in the hand of the dead player"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                player.getItemBySlot(EquipmentSlot.HEAD).getItem(),
                Items.IRON_HELMET,
                "item on the head of the dead player"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                player.getOffhandItem().getItem(),
                Items.SHIELD,
                "item in the off hand of the dead player"
            );
            helper.succeed();
        });
    }

    // A player leaves the server with a stack on the cursor. The server saves a leaving player before it takes that
    // player out of the world, where vanilla drops the stack on the cursor. The stack is not lost, since it lies in the
    // world afterwards.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void leavingDropsTheCursor(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.containerMenu.setCarried(new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> pres = event -> asked.incrementAndGet();
            final List<Integer> spawned = new ArrayList<>();
            final EventListener<SpawnEntityEvent> spawns = event -> spawned.add(event.entities().size());
            SpongeGameTests.listen(DropItemEvent.Pre.class, pres);
            SpongeGameTests.listen(SpawnEntityEvent.class, spawns);
            try {
                // The server does this for a player whose client has disconnected
                player.disconnect();
                helper.getLevel().getServer().getPlayerList().remove(player);
            } finally {
                Sponge.eventManager().unregisterListeners(pres);
                Sponge.eventManager().unregisterListeners(spawns);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of pre events");
            GameTestAssertions.assertValueEqual(helper, spawned, List.of(1), "items of each spawn event");
            helper.assertItemEntityCountIs(Items.STONE, CancelledDropGameTests.NORTH_EDGE, 2.0, 2);
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the inventory of the player to be empty"
            );
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back", so the stack on the cursor of the leaving player is gone.
    @GameTest(structure = CancelledDropGameTests.EMPTY)
    void cancellingThePreOfTheCursorDropOfALeavingPlayerVoidsIt(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.containerMenu.setCarried(new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> voiding = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            SpongeGameTests.listen(DropItemEvent.Pre.class, voiding);
            try {
                // The server does this for a player whose client has disconnected
                player.disconnect();
                helper.getLevel().getServer().getPlayerList().remove(player);
            } finally {
                Sponge.eventManager().unregisterListeners(voiding);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            helper.assertEntityNotPresent(EntityTypes.ITEM);
            GameTestAssertions.assertTrue(
                helper,
                player.inventoryMenu.getCarried().isEmpty(),
                "Expected the cursor to be empty"
            );
            GameTestAssertions.assertTrue(
                helper,
                player.getInventory().isEmpty(),
                "Expected the inventory of the player to be empty"
            );
            helper.succeed();
        });
    }
}
