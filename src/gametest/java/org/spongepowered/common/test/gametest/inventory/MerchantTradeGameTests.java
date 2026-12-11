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
package org.spongepowered.common.test.gametest.inventory;

import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerGamePacketListener;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.item.inventory.ChangeInventoryEvent;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.inventory.adapter.impl.slots.SlotAdapter;
import org.spongepowered.common.item.util.ItemStackUtil;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.MockPlayers;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Tests for trading then closing a merchant menu. Every step is the packet that a client sends for it, and once the
 * menu is closed, the emeralds and the results in the player's inventory must match the trades that the villager made.
 *
 * <p>The villager sells bread, an apple and a carrot for one, two and three emeralds. Each packet is handled in its own
 * tick, because slot changes made during a test step are only recorded when the step ends.</p>
 */
@GameTestGroup("merchant_trade")
public final class MerchantTradeGameTests {

    private static final int EMERALDS = 32;
    // A trade costs one emerald more than the one before it, so that the emeralds left tell which trades were made
    private static final List<Item> RESULTS = List.of(Items.BREAD, Items.APPLE, Items.CARROT);

    /**
     * What the client sends once the trades are open: a click on a trade in the list, or a left click on a menu slot.
     * Each step names the trade that it selects or the slot that it clicks.
     */
    private enum Step {
        SELECT_BREAD(0),
        SELECT_APPLE(1),
        SELECT_CARROT(2),
        TAKE_RESULT(2),
        // The second hotbar slot is the first free slot of the player's inventory
        PUT_DOWN(31);

        private final int index;

        Step(final int index) {
            this.index = index;
        }
    }

    /**
     * Where the trades and the items stand once the menu is closed.
     *
     * @param trades How often the villager made each trade
     * @param results How many of each trade's result the player's inventory holds
     * @param left The items on the cursor and in the payment slots, since the result slot only previews a trade
     */
    private record Outcome(
        boolean open,
        List<Integer> trades,
        int emeralds,
        List<Integer> results,
        int left,
        int dropped
    ) {
    }

    // The control: no trade is selected, so the close has nothing to hand back
    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void closeWithoutTrading(final GameTestHelper helper) {
        MerchantTradeGameTests.run(helper, List.of(0, 0, 0));
    }

    // Selecting a trade only moves the emeralds to the payment slot, so the close hands all of them back
    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void closeAfterSelectingTrades(final GameTestHelper helper) {
        MerchantTradeGameTests.run(helper, List.of(0, 0, 0), Step.SELECT_BREAD, Step.SELECT_APPLE, Step.SELECT_CARROT);
    }

    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void closeWithResultOnCursor(final GameTestHelper helper) {
        MerchantTradeGameTests.run(
            helper,
            List.of(0, 0, 1),
            Step.SELECT_BREAD,
            Step.SELECT_APPLE,
            Step.SELECT_CARROT,
            Step.TAKE_RESULT
        );
    }

    // The second bread joins the first one on the cursor
    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void closeWithStackedResultsOnCursor(final GameTestHelper helper) {
        MerchantTradeGameTests.run(helper, List.of(2, 0, 0), Step.SELECT_BREAD, Step.TAKE_RESULT, Step.TAKE_RESULT);
    }

    // The held bread cannot join an apple, so the second click on the result makes no trade
    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void closeAfterHeldResultBlocksTrade(final GameTestHelper helper) {
        MerchantTradeGameTests.run(
            helper,
            List.of(1, 0, 0),
            Step.SELECT_BREAD,
            Step.TAKE_RESULT,
            Step.SELECT_APPLE,
            Step.TAKE_RESULT
        );
    }

    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void closeAfterTwoTrades(final GameTestHelper helper) {
        MerchantTradeGameTests.run(
            helper,
            List.of(1, 1, 0),
            Step.SELECT_BREAD,
            Step.TAKE_RESULT,
            Step.PUT_DOWN,
            Step.SELECT_APPLE,
            Step.TAKE_RESULT
        );
    }

    private static void run(final GameTestHelper helper, final List<Integer> trades, final Step... steps) {
        final ServerPlayer[] player = new ServerPlayer[1];
        GameTestSequence sequence = helper.startSequence()
            .thenExecute(() -> player[0] = MerchantTradeGameTests.setup(helper))
            .thenIdle(1)
            .thenExecute(() -> MerchantTradeGameTests.open(helper, player[0]))
            .thenIdle(1);
        for (final Step step : steps) {
            sequence = sequence.thenExecute(() -> MerchantTradeGameTests.send(helper, player[0], step)).thenIdle(1);
        }
        sequence.thenExecute(() -> MerchantTradeGameTests.close(helper, player[0], trades))
            .thenExecute(() -> MenuCloseGameTests.cleanup(helper, player[0]))
            .thenSucceed();
    }

    private static ServerPlayer setup(final GameTestHelper helper) {
        final ServerPlayer player = MockPlayers.survival(helper, MenuCloseGameTests.PLAYER);
        // Stone and dirt sit around the free second hotbar slot, so that the first free slot is not the first slot
        player.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
        player.getInventory().setItem(2, new ItemStack(Items.EMERALD, MerchantTradeGameTests.EMERALDS));
        player.getInventory().setItem(3, new ItemStack(Items.DIRT, 16));
        return player;
    }

    private static void open(final GameTestHelper helper, final ServerPlayer player) {
        final MerchantOffer[] offers = IntStream.range(0, MerchantTradeGameTests.RESULTS.size())
            .mapToObj(trade -> new MerchantOffer(
                new ItemCost(Items.EMERALD, trade + 1),
                new ItemStack(MerchantTradeGameTests.RESULTS.get(trade)),
                12,
                0,
                0.05F
            ))
            .toArray(MerchantOffer[]::new);
        MerchantTradeGameTests.assertChangesHaveEvents(
            helper,
            "open",
            () -> MenuCloseGameTests.openMerchant(helper, player, offers)
        );
        GameTestAssertions.assertTrue(helper, player.containerMenu instanceof MerchantMenu, "The trades did not open");
    }

    private static void send(final GameTestHelper helper, final ServerPlayer player, final Step step) {
        final AbstractContainerMenu menu = player.containerMenu;
        final Packet<ServerGamePacketListener> packet = switch (step) {
            case SELECT_BREAD, SELECT_APPLE, SELECT_CARROT -> new ServerboundSelectTradePacket(step.index);
            case TAKE_RESULT, PUT_DOWN -> new ServerboundContainerClickPacket(
                menu.containerId,
                menu.getStateId(),
                (short) step.index,
                (byte) 0,
                ContainerInput.PICKUP,
                Int2ObjectMaps.emptyMap(),
                HashedStack.EMPTY
            );
        };
        MerchantTradeGameTests.assertChangesHaveEvents(
            helper,
            step.name(),
            () -> PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection))
        );
    }

    private static void close(final GameTestHelper helper, final ServerPlayer player, final List<Integer> trades) {
        final MerchantMenu menu = (MerchantMenu) player.containerMenu;
        final List<ItemStack> before = menu.slots.stream().map(slot -> slot.getItem().copy()).toList();
        final ServerboundContainerClosePacket packet = new ServerboundContainerClosePacket(menu.containerId);
        final List<ChangeInventoryEvent> changes = new ArrayList<>();
        // The close's slot changes are carried by its InteractContainerEvent.Close.Post
        final EventListener<ChangeInventoryEvent> listener = event -> {
            if (event.cause().contains(player)) {
                changes.add(event);
            }
        };
        SpongeGameTests.listen(ChangeInventoryEvent.class, listener);
        try {
            MerchantTradeGameTests.assertChangesHaveEvents(
                helper,
                "close",
                () -> PacketPhaseUtil.onProcessPacket(
                    packet,
                    player.connection,
                    () -> packet.handle(player.connection)
                )
            );
        } finally {
            Sponge.eventManager().unregisterListeners(listener);
        }

        GameTestAssertions.assertValueEqual(
            helper,
            new Outcome(
                player.containerMenu == menu,
                menu.getOffers().stream().map(MerchantOffer::getUses).toList(),
                player.getInventory().countItem(Items.EMERALD),
                MerchantTradeGameTests.RESULTS.stream().map(player.getInventory()::countItem).toList(),
                IntStream.of(0, 1).map(slot -> menu.getSlot(slot).getItem().getCount()).sum()
                    + menu.getCarried().getCount(),
                helper.getLevel().getEntitiesOfClass(ItemEntity.class, helper.getBounds()).size()
            ),
            new Outcome(
                false,
                trades,
                MerchantTradeGameTests.EMERALDS
                    - IntStream.range(0, trades.size()).map(trade -> trades.get(trade) * (trade + 1)).sum(),
                trades,
                0,
                0
            ),
            "outcome"
        );

        final List<String> changed = IntStream.range(0, before.size())
            .filter(slot -> !ItemStack.matches(before.get(slot), menu.getSlot(slot).getItem()))
            .mapToObj(slot -> slot + ": " + before.get(slot) + " -> " + menu.getSlot(slot).getItem())
            .sorted()
            .toList();
        // Every close throws its Close.Post, even when no slot changed
        GameTestAssertions.assertValueEqual(helper, changes.size(), 1, "inventory events of the close");
        GameTestAssertions.assertTrue(
            helper,
            changes.stream().allMatch(event -> event.inventory() == menu),
            "The close reported slot changes against another inventory than the closed menu"
        );
        // The cursor is not a slot, so the held result is only reported in the slot that it is handed to
        GameTestAssertions.assertValueEqual(
            helper,
            changes.stream()
                .flatMap(event -> event.transactions().stream())
                .map(transaction -> ((SlotAdapter) transaction.slot()).getOrdinal()
                    + ": " + ItemStackUtil.fromSnapshotToNative(transaction.original())
                    + " -> " + ItemStackUtil.fromSnapshotToNative(transaction.finalReplacement())
                )
                .sorted()
                .toList(),
            changed,
            "slot changes of the close"
        );
    }

    /** Runs the action, and fails if Sponge logs a slot change of it that no event carries */
    private static void assertChangesHaveEvents(final GameTestHelper helper, final String step, final Runnable action) {
        final List<String> warnings = MenuCloseGameTests.warningsDuring(action);
        GameTestAssertions.assertTrue(
            helper,
            warnings.stream().noneMatch(warning -> warning.contains("without event")),
            step + " logged " + warnings
        );
    }
}
