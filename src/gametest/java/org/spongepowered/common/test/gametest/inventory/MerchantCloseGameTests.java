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

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.spongepowered.common.SpongeCommon;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Reproduction for SpongePowered/Sponge#4188: closing a villager's trade menu while a payment slot still holds items
 * logs "Logged transaction without event transaction!" and "Logged slot transactions without event!". Each test plays
 * the packets a client sends, through the packet phase they arrive in, and fails if closing logged either warning.
 */
@GameTestGroup("issue_4188")
public final class MerchantCloseGameTests {

    private static final Vec3 PLAYER = new Vec3(0.5, 1, 0.5);
    // In reach of the player
    private static final Vec3 VILLAGER = new Vec3(0.5, 1, 1.5);
    private static final int EMERALDS = 49;
    private static final int PAYMENT_SLOT = 0;
    private static final int RESULT_SLOT = 2;
    // Where the trade menu shows the first hotbar slot, which holds the emeralds
    private static final int EMERALD_SLOT = 30;
    private static final String SELF_CHECK = "issue-4188 log capture self-check";
    private static final String MARK = "[issue-4188] capture ";
    // Each warning, error and capture mark logged since the first capture, with the id of the thread that logged it
    private static final BlockingQueue<Map.Entry<Long, String>> LOGGED = new LinkedBlockingQueue<>();
    private static int captures;

    // Control: nothing was paid in, so closing has nothing to give back
    @GameTest(structure = "sponge:empty_3x3x3", maxTicks = 40, skyAccess = true)
    void closeWithEmptyPaymentSlots(final GameTestHelper helper) {
        MerchantCloseGameTests.run(helper, "open, close", false, player -> {
        });
    }

    // Picking the trade from the trade list moves every matching item into the payment slots
    @GameTest(structure = "sponge:empty_3x3x3", maxTicks = 40, skyAccess = true)
    void selectTradeThenClose(final GameTestHelper helper) {
        MerchantCloseGameTests.run(helper, "open, select trade, close", true, player ->
            PacketPhaseUtil.onProcessPacket(new ServerboundSelectTradePacket(0), player.connection));
    }

    // As the issue describes it: the trade is also made, by shift-clicking the result until the offer runs out
    @GameTest(structure = "sponge:empty_3x3x3", maxTicks = 40, skyAccess = true)
    void selectTradeTakeResultThenClose(final GameTestHelper helper) {
        MerchantCloseGameTests.run(helper, "open, select trade, shift-click result, close", true, player -> {
            PacketPhaseUtil.onProcessPacket(new ServerboundSelectTradePacket(0), player.connection);
            MerchantCloseGameTests.click(player, MerchantCloseGameTests.RESULT_SLOT, ClickType.QUICK_MOVE);
        });
    }

    // The issue says that paying by hand instead does not warn
    @GameTest(structure = "sponge:empty_3x3x3", maxTicks = 40, skyAccess = true)
    void manualPaymentThenClose(final GameTestHelper helper) {
        MerchantCloseGameTests.run(helper, "open, move emeralds to the payment slot by hand, close", true, player -> {
            MerchantCloseGameTests.click(player, MerchantCloseGameTests.EMERALD_SLOT, ClickType.PICKUP);
            MerchantCloseGameTests.click(player, MerchantCloseGameTests.PAYMENT_SLOT, ClickType.PICKUP);
        });
    }

    private static void run(final GameTestHelper helper, final String scenario, final boolean pays, final Consumer<ServerPlayer> pay) {
        final Villager villager = helper.spawn(EntityType.VILLAGER, MerchantCloseGameTests.VILLAGER);
        villager.setNoAi(true);
        villager.getOffers().add(new MerchantOffer(new ItemCost(Items.EMERALD, 1), new ItemStack(Items.BREAD), 12, 0, 0.05F));

        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        final Vec3 pos = helper.absoluteVec(MerchantCloseGameTests.PLAYER);
        player.snapTo(pos.x, pos.y, pos.z, 0, 0);
        player.getInventory().setItem(0, new ItemStack(Items.EMERALD, MerchantCloseGameTests.EMERALDS));

        final List<String> opening = new ArrayList<>();
        final List<String> paying = new ArrayList<>();
        final List<String> closing = new ArrayList<>();
        helper.startSequence()
            .thenExecute(() -> {
                MerchantCloseGameTests.capture(opening, () -> PacketPhaseUtil.onProcessPacket(
                    ServerboundInteractPacket.createInteractionPacket(villager, false, InteractionHand.MAIN_HAND), player.connection));
                GameTestAssertions.assertTrue(helper, player.containerMenu instanceof MerchantMenu, "The trade menu did not open");
            })
            .thenIdle(2)
            .thenExecute(() -> MerchantCloseGameTests.capture(paying, () -> pay.accept(player)))
            .thenIdle(2)
            .thenExecute(() -> {
                GameTestAssertions.assertTrue(helper, player.containerMenu instanceof MerchantMenu, "The trade menu closed early");
                final ItemStack payment = player.containerMenu.getSlot(MerchantCloseGameTests.PAYMENT_SLOT).getItem().copy();
                MerchantCloseGameTests.capture(closing, () -> {
                    PacketPhaseUtil.onProcessPacket(new ServerboundContainerClosePacket(player.containerMenu.containerId), player.connection);
                    SpongeCommon.logger().warn(MerchantCloseGameTests.SELF_CHECK);
                });
                final boolean captured = closing.remove(MerchantCloseGameTests.SELF_CHECK);
                villager.discard();

                SpongeCommon.logger().info("[issue-4188] {}: payment slot before close = {}, emeralds in inventory after close = {}",
                    scenario, payment, player.getInventory().countItem(Items.EMERALD));
                SpongeCommon.logger().info("[issue-4188] {}: warnings while opening = {}", scenario, opening);
                SpongeCommon.logger().info("[issue-4188] {}: warnings while paying = {}", scenario, paying);
                SpongeCommon.logger().info("[issue-4188] {}: warnings while closing = {}", scenario, closing);

                GameTestAssertions.assertTrue(helper, captured, "The log capture did not see a warning logged on purpose");
                GameTestAssertions.assertTrue(helper, player.containerMenu == player.inventoryMenu, "The trade menu did not close");
                GameTestAssertions.assertValueEqual(helper, !payment.isEmpty(), pays, "items in the payment slot before closing");
                final List<String> issue = closing.stream().filter(warning -> warning.contains("without event")).toList();
                GameTestAssertions.assertTrue(helper, issue.isEmpty(), "Closing the trade menu logged " + issue);
            })
            .thenSucceed();
    }

    private static void click(final ServerPlayer player, final int slot, final ClickType type) {
        PacketPhaseUtil.onProcessPacket(
            new ServerboundContainerClickPacket(
                player.containerMenu.containerId,
                player.containerMenu.getStateId(),
                (short) slot,
                (byte) 0,
                type,
                new Int2ObjectOpenHashMap<>(),
                HashedStack.EMPTY
            ),
            player.connection
        );
    }

    /**
     * Runs the action, adding every warning and error logged on this thread meanwhile to {@code warnings}. SpongeVanilla
     * logs asynchronously, so what was logged is read back between two marks, waiting for the second one to arrive.
     */
    private static void capture(final List<String> warnings, final Runnable action) {
        if (MerchantCloseGameTests.captures++ == 0) {
            final AbstractAppender appender = new AbstractAppender("issue-4188", null, null, true, Property.EMPTY_ARRAY) {
                @Override
                public void append(final LogEvent event) {
                    final String message = event.getMessage().getFormattedMessage();
                    if (event.getLevel().isMoreSpecificThan(Level.WARN) || message.startsWith(MerchantCloseGameTests.MARK)) {
                        final Throwable thrown = event.getThrown();
                        MerchantCloseGameTests.LOGGED.add(
                            Map.entry(event.getThreadId(), message + (thrown == null ? "" : " <" + thrown.getMessage() + ">")));
                    }
                }
            };
            appender.start();
            // Straight onto the root logger's appenders, and left there: Logger#addAppender would give the sponge logger
            // a config of its own, which no longer reaches the log files once the appender is taken off again
            ((Logger) SpongeCommon.logger()).getContext().getConfiguration().getRootLogger().addAppender(appender, null, null);
        }
        final String begin = MerchantCloseGameTests.MARK + MerchantCloseGameTests.captures + " begin";
        final String end = MerchantCloseGameTests.MARK + MerchantCloseGameTests.captures + " end";
        SpongeCommon.logger().info(begin);
        try {
            action.run();
        } finally {
            SpongeCommon.logger().info(end);
        }
        final long thread = Thread.currentThread().threadId();
        boolean began = false;
        while (true) {
            final Map.Entry<Long, String> logged;
            try {
                logged = MerchantCloseGameTests.LOGGED.poll(10, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                throw new IllegalStateException(e);
            }
            if (logged == null) {
                throw new IllegalStateException("The log capture never saw '" + end + "'");
            }
            if (logged.getKey() != thread) {
                continue;
            }
            if (logged.getValue().equals(end)) {
                return;
            }
            if (logged.getValue().equals(begin)) {
                began = true;
            } else if (began) {
                warnings.add(logged.getValue());
            }
        }
    }
}
