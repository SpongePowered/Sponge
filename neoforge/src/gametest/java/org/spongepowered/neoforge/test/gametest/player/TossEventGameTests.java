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
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.entity.Entity;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.entity.SpawnEntityEvent;
import org.spongepowered.api.event.item.inventory.DropItemEvent;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.test.gametest.EventRecorder;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.test.gametest.player.InteractSecondaryGameTests;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Tests for the drop of a player's item on NeoForge. NeoForge fires its toss event for the dropped item, after the pre
 * event that Sponge posts ahead of the drop and before the event that Sponge posts for the dropped item. Mods hear the
 * toss event once, and plugins hear each of Sponge's events once, as on SpongeVanilla. Sponge posts no event of its own
 * for the toss event.
 *
 * <p>Every test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge. The
 * player is given the items in the test's first tick and drops them in the next one, for the reason that
 * {@link InteractSecondaryGameTests} gives. A test registers its listeners right before the drop and removes them right
 * after it.</p>
 */
@GameTestGroup("toss_events")
public final class TossEventGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos NORTH_EDGE = new BlockPos(1, 1, 0);

    // A player drops the held stack with the drop key. NeoForge fires one toss event. Sponge posts the pre event and
    // then the drop as a ChangeInventoryEvent.Drop, which is the only DropItemEvent.Dispense of the drop, as on
    // SpongeVanilla.
    @GameTest(structure = TossEventGameTests.EMPTY)
    void droppingTheHeldStackPostsEachDropEventOnce(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger tosses = new AtomicInteger();
            final Consumer<ItemTossEvent> toss = event -> {
                if (event.getPlayer() == player) {
                    tosses.incrementAndGet();
                }
            };
            final List<String> events = new ArrayList<>();
            final EventListener<DropItemEvent> drops = event -> events.add(EventRecorder.apiName(event));
            final EventListener<SpawnEntityEvent> spawns = event -> {
                if (!(event instanceof DropItemEvent)) {
                    events.add(EventRecorder.apiName(event));
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ItemTossEvent.class, toss);
            SpongeGameTests.listen(DropItemEvent.class, drops);
            SpongeGameTests.listen(SpawnEntityEvent.class, spawns);
            try {
                // The packet that a client sends for the key that drops the whole held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                NeoForge.EVENT_BUS.unregister(toss);
                Sponge.eventManager().unregisterListeners(drops);
                Sponge.eventManager().unregisterListeners(spawns);
            }

            GameTestAssertions.assertValueEqual(helper, tosses.get(), 1, "number of toss events");
            GameTestAssertions.assertValueEqual(
                helper,
                events,
                List.of("DropItemEvent.Pre", "ChangeInventoryEvent.Drop.Full"),
                "Sponge's events of the drop in order"
            );
            helper.assertItemEntityCountIs(Items.STONE, TossEventGameTests.NORTH_EDGE, 2.0, 2);
            GameTestAssertions.assertTrue(helper, player.getMainHandItem().isEmpty(), "Expected the hand to be empty");
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back". A protection plugin cancels the pre event of the drop of
    // the held stack. Sponge posts it before the item entity is made, and NeoForge fires its toss event for that
    // entity, so no mod hears of the drop and nothing is dropped. The stack has left the hand by then and is gone, and
    // the drop that follows is posted with that slot change and no item, as on SpongeVanilla.
    @GameTest(structure = TossEventGameTests.EMPTY)
    void cancellingTheDropPreInSpongeHidesTheDropFromMods(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger tosses = new AtomicInteger();
            final Consumer<ItemTossEvent> toss = event -> {
                if (event.getPlayer() == player) {
                    tosses.incrementAndGet();
                }
            };
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            final List<Integer> dropped = new ArrayList<>();
            final EventListener<DropItemEvent.Dispense> drops = event -> dropped.add(event.entities().size());
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ItemTossEvent.class, toss);
            SpongeGameTests.listen(DropItemEvent.Pre.class, protection);
            SpongeGameTests.listen(DropItemEvent.Dispense.class, drops);
            try {
                // The packet that a client sends for the key that drops the whole held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                NeoForge.EVENT_BUS.unregister(toss);
                Sponge.eventManager().unregisterListeners(protection);
                Sponge.eventManager().unregisterListeners(drops);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            GameTestAssertions.assertValueEqual(helper, tosses.get(), 0, "number of toss events");
            GameTestAssertions.assertValueEqual(helper, dropped, List.of(0), "items of each drop event");
            helper.assertItemEntityNotPresent(Items.STONE, TossEventGameTests.NORTH_EDGE, 2.0);
            GameTestAssertions.assertTrue(helper, player.getMainHandItem().isEmpty(), "Expected the hand to be empty");
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back". A protection plugin cancels the pre event of the drop of
    // one item of the held stack. No mod hears of the drop, nothing is dropped and the one stone that left the stack is
    // gone, as on SpongeVanilla.
    @GameTest(structure = TossEventGameTests.EMPTY)
    void cancellingTheSingleDropPreInSpongeHidesTheDropFromMods(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger tosses = new AtomicInteger();
            final Consumer<ItemTossEvent> toss = event -> {
                if (event.getPlayer() == player) {
                    tosses.incrementAndGet();
                }
            };
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            final List<Integer> dropped = new ArrayList<>();
            final EventListener<DropItemEvent.Dispense> drops = event -> dropped.add(event.entities().size());
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ItemTossEvent.class, toss);
            SpongeGameTests.listen(DropItemEvent.Pre.class, protection);
            SpongeGameTests.listen(DropItemEvent.Dispense.class, drops);
            try {
                // The packet that a client sends for the key that drops one item of the held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ITEM,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                NeoForge.EVENT_BUS.unregister(toss);
                Sponge.eventManager().unregisterListeners(protection);
                Sponge.eventManager().unregisterListeners(drops);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            GameTestAssertions.assertValueEqual(helper, tosses.get(), 0, "number of toss events");
            GameTestAssertions.assertValueEqual(helper, dropped, List.of(0), "items of each drop event");
            helper.assertItemEntityNotPresent(Items.STONE, TossEventGameTests.NORTH_EDGE, 2.0);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "stone left in hand");
            helper.succeed();
        });
    }

    // A protection plugin cancels the drop of the stack that a player drops with the drop key. NeoForge has fired its
    // toss event by then and no mod cancelled it. The plugin is asked once. Nothing is dropped, and the player keeps
    // the stack, as on SpongeVanilla.
    @GameTest(structure = TossEventGameTests.EMPTY)
    void cancellingTheDropOfAPlayerInSpongeKeepsTheStack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger tosses = new AtomicInteger();
            final Consumer<ItemTossEvent> toss = event -> {
                if (event.getPlayer() == player) {
                    tosses.incrementAndGet();
                }
            };
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Dispense> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ItemTossEvent.class, toss);
            SpongeGameTests.listen(DropItemEvent.Dispense.class, protection);
            try {
                // The packet that a client sends for the key that drops the whole held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                NeoForge.EVENT_BUS.unregister(toss);
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, tosses.get(), 1, "number of toss events");
            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled drop events");
            helper.assertItemEntityNotPresent(Items.STONE, TossEventGameTests.NORTH_EDGE, 2.0);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "stone left in hand");
            helper.succeed();
        });
    }

    // A mod cancels NeoForge's toss event of the stack that a player drops with the drop key. Plain NeoForge has taken
    // the stack from the hand by then and adds no item entity, so the stack is gone. Sponge leaves that as it is. It
    // has posted the pre event, and it posts the drop with the slot change and no item.
    @GameTest(structure = TossEventGameTests.EMPTY)
    void cancellingTheTossEventInAModLosesTheStack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger tosses = new AtomicInteger();
            final Consumer<ItemTossEvent> toss = event -> {
                if (event.getPlayer() == player) {
                    event.setCanceled(true);
                    tosses.incrementAndGet();
                }
            };
            final List<String> events = new ArrayList<>();
            final EventListener<DropItemEvent> drops = event -> events.add(EventRecorder.apiName(event));
            final List<Integer> dropped = new ArrayList<>();
            final EventListener<SpawnEntityEvent> spawns = event -> dropped.add(event.entities().size());
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ItemTossEvent.class, toss);
            SpongeGameTests.listen(DropItemEvent.class, drops);
            SpongeGameTests.listen(SpawnEntityEvent.class, spawns);
            try {
                // The packet that a client sends for the key that drops the whole held stack
                final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS,
                    BlockPos.ZERO,
                    Direction.DOWN
                );
                PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
            } finally {
                NeoForge.EVENT_BUS.unregister(toss);
                Sponge.eventManager().unregisterListeners(drops);
                Sponge.eventManager().unregisterListeners(spawns);
            }

            GameTestAssertions.assertValueEqual(helper, tosses.get(), 1, "number of cancelled toss events");
            GameTestAssertions.assertValueEqual(
                helper,
                events,
                List.of("DropItemEvent.Pre", "ChangeInventoryEvent.Drop.Full"),
                "Sponge's events of the drop in order"
            );
            GameTestAssertions.assertValueEqual(helper, dropped, List.of(0), "entities of each spawn event");
            helper.assertItemEntityNotPresent(Items.STONE, TossEventGameTests.NORTH_EDGE, 2.0);
            GameTestAssertions.assertTrue(helper, player.getMainHandItem().isEmpty(), "Expected the hand to be empty");
            helper.succeed();
        });
    }

    // The API says of the pre event that cancelling it "only prevents the items from being dropped" and that
    // "Inventories or blocks affected are not rolled back". A mod takes the stack out of its fake player's hand and
    // drops it by calling the drop directly, and a protection plugin cancels the pre event of the drop. The call
    // returns no item entity, no mod hears of the drop, nothing is dropped and the stack is gone, as on SpongeVanilla.
    @GameTest(structure = TossEventGameTests.EMPTY)
    void cancellingTheDropPreOfAFakePlayerInSpongeStopsIt(final GameTestHelper helper) {
        final ServerPlayer fakePlayer = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger tosses = new AtomicInteger();
            final Consumer<ItemTossEvent> toss = event -> {
                if (event.getPlayer() == fakePlayer) {
                    tosses.incrementAndGet();
                }
            };
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<DropItemEvent.Pre> protection = event -> {
                event.setCancelled(true);
                cancelled.incrementAndGet();
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ItemTossEvent.class, toss);
            SpongeGameTests.listen(DropItemEvent.Pre.class, protection);
            final @Nullable ItemEntity dropped;
            try {
                dropped = fakePlayer.drop(
                    fakePlayer.getInventory().removeFromSelected(true),
                    false,
                    Prediction.SERVER_ONLY
                );
            } finally {
                NeoForge.EVENT_BUS.unregister(toss);
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled pre events");
            GameTestAssertions.assertValueEqual(helper, tosses.get(), 0, "number of toss events");
            GameTestAssertions.assertTrue(
                helper,
                dropped == null,
                "Expected the cancelled drop to return no item entity"
            );
            helper.assertItemEntityNotPresent(Items.STONE, TossEventGameTests.NORTH_EDGE, 2.0);
            GameTestAssertions.assertTrue(
                helper,
                fakePlayer.getInventory().isEmpty(),
                "Expected the stone to have left the inventory"
            );
            helper.succeed();
        });
    }

    // A mod drops what its fake player cannot hold by calling the drop directly. NeoForge fires one toss event, and
    // Sponge posts the spawn of the item once. It posts the spawn when the phase that the drop was made in closes. That
    // is the phase of the test's tick here, so the spawn is counted in a later tick.
    @GameTest(structure = TossEventGameTests.EMPTY)
    void directDropOfAFakePlayerPostsItsSpawnOnce(final GameTestHelper helper) {
        final ServerPlayer fakePlayer = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        final List<Entity> spawned = new ArrayList<>();
        final EventListener<SpawnEntityEvent> spawns = event -> spawned.addAll(event.entities());
        final AtomicReference<@Nullable ItemEntity> dropped = new AtomicReference<>();
        helper.runAfterDelay(1, () -> {
            final AtomicInteger tosses = new AtomicInteger();
            final Consumer<ItemTossEvent> toss = event -> {
                if (event.getPlayer() == fakePlayer) {
                    tosses.incrementAndGet();
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ItemTossEvent.class, toss);
            SpongeGameTests.listen(SpawnEntityEvent.class, spawns);
            try {
                dropped.set(fakePlayer.drop(new ItemStack(Items.STONE, 2), false, Prediction.SERVER_ONLY));
            } finally {
                NeoForge.EVENT_BUS.unregister(toss);
            }

            GameTestAssertions.assertValueEqual(helper, tosses.get(), 1, "number of toss events");
        });
        helper.runAfterDelay(2, () -> {
            Sponge.eventManager().unregisterListeners(spawns);
            GameTestAssertions.assertValueEqual(
                helper,
                Collections.frequency(spawned, dropped.get()),
                1,
                "number of spawn events for the dropped item"
            );
            helper.assertItemEntityCountIs(Items.STONE, TossEventGameTests.NORTH_EDGE, 2.0, 2);
            helper.succeed();
        });
    }
}
