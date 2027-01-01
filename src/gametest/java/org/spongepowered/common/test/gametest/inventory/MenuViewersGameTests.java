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
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerListener;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.spongepowered.api.event.item.inventory.container.ClickContainerEvent;
import org.spongepowered.api.item.ItemTypes;
import org.spongepowered.api.item.inventory.ContainerTypes;
import org.spongepowered.api.item.inventory.Inventory;
import org.spongepowered.api.item.inventory.ItemStack;
import org.spongepowered.api.item.inventory.menu.InventoryMenu;
import org.spongepowered.api.item.inventory.type.ViewableInventory;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.launch.Launch;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.math.vector.Vector2i;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tests that a click which changes a menu another player has open is sent to that viewer with the click, and that the
 * change is not left over for the viewer's next tick, which has no event for it and logs a warning.
 *
 * <p>Menus open a tick before the click, because slot changes made during a test step are only recorded when the step
 * ends.</p>
 */
@GameTestGroup("menu_viewers")
public final class MenuViewersGameTests {

    private static final int EMPTY_SLOT = 4;

    @GameTest
    void clickChangesOtherMenu(final GameTestHelper helper) {
        final ViewableInventory other = MenuViewersGameTests.inventory();
        MenuViewersGameTests.clickChanges(helper, other, () -> other.set(0, ItemStack.of(ItemTypes.DIAMOND)), Items.DIAMOND);
    }

    @GameTest
    void clickEmptiesSlotOfOtherMenu(final GameTestHelper helper) {
        final ViewableInventory other = MenuViewersGameTests.inventory();
        other.set(0, ItemStack.of(ItemTypes.DIAMOND));
        MenuViewersGameTests.clickChanges(helper, other, () -> other.set(0, ItemStack.empty()), Items.AIR);
    }

    @GameTest
    void clickChangesInventoryBehindOtherMenu(final GameTestHelper helper) {
        final Inventory backing = Inventory.builder()
            .grid(4, 1)
            .completeStructure()
            .plugin(Launch.instance().commonPlugin())
            .build();
        final ViewableInventory other = ViewableInventory.builder()
            .type(ContainerTypes.GENERIC_9X1)
            .grid(backing.slots(), Vector2i.from(4, 1), Vector2i.from(0, 0))
            .completeStructure()
            .plugin(Launch.instance().commonPlugin())
            .build();
        MenuViewersGameTests.clickChanges(helper, other, () -> backing.set(0, ItemStack.of(ItemTypes.DIAMOND)), Items.DIAMOND);
    }

    /** Cancelling the click undoes its own changes, but not what a plugin did to another menu */
    @GameTest
    void cancelledClickKeepsChangeToOtherMenu(final GameTestHelper helper) {
        final ServerPlayer clicker = helper.makeMockServerPlayerInLevel();
        final ServerPlayer viewer = helper.makeMockServerPlayerInLevel();
        final ViewableInventory own = MenuViewersGameTests.inventory();
        final ViewableInventory other = MenuViewersGameTests.inventory();
        MenuViewersGameTests.open(viewer, other, () -> {});
        MenuViewersGameTests.open(clicker, own, () -> {
            own.set(0, ItemStack.of(ItemTypes.EMERALD));
            other.set(0, ItemStack.of(ItemTypes.DIAMOND));
        });
        MenuViewersGameTests.cancelClicks(clicker);
        helper.startSequence().thenIdle(1).thenExecute(() -> {
            MenuViewersGameTests.click(helper, clicker, viewer, MenuViewersGameTests.EMPTY_SLOT, ClickType.PICKUP, Items.DIAMOND);
            MenuViewersGameTests.assertSlot(helper, clicker, Items.AIR);
        }).thenSucceed();
    }

    @GameTest
    void takingFromSharedInventory(final GameTestHelper helper) {
        MenuViewersGameTests.takeFromShared(helper, false);
    }

    @GameTest
    void cancelledTakingFromSharedInventory(final GameTestHelper helper) {
        MenuViewersGameTests.takeFromShared(helper, true);
    }

    private static void takeFromShared(final GameTestHelper helper, final boolean cancel) {
        final ServerPlayer clicker = helper.makeMockServerPlayerInLevel();
        final ServerPlayer viewer = helper.makeMockServerPlayerInLevel();
        final ViewableInventory shared = MenuViewersGameTests.inventory();
        shared.set(0, ItemStack.of(ItemTypes.DIAMOND));
        MenuViewersGameTests.open(viewer, shared, () -> {});
        MenuViewersGameTests.open(clicker, shared, () -> {});
        if (cancel) {
            MenuViewersGameTests.cancelClicks(clicker);
        }
        final Item left = cancel ? Items.DIAMOND : Items.AIR;
        helper.startSequence().thenIdle(1).thenExecute(() -> {
            MenuViewersGameTests.click(helper, clicker, viewer, 0, ClickType.QUICK_MOVE, left);
            MenuViewersGameTests.assertSlot(helper, clicker, left);
            GameTestAssertions.assertValueEqual(helper, clicker.getInventory().countItem(Items.DIAMOND), cancel ? 0 : 1, "diamonds taken");
        }).thenSucceed();
    }

    private static void clickChanges(
        final GameTestHelper helper,
        final ViewableInventory other,
        final Runnable change,
        final Item expected
    ) {
        final ServerPlayer clicker = helper.makeMockServerPlayerInLevel();
        final ServerPlayer viewer = helper.makeMockServerPlayerInLevel();
        MenuViewersGameTests.open(viewer, other, () -> {});
        MenuViewersGameTests.open(clicker, MenuViewersGameTests.inventory(), change);
        helper.startSequence()
            .thenIdle(1)
            .thenExecute(() -> MenuViewersGameTests.click(
                helper, clicker, viewer, MenuViewersGameTests.EMPTY_SLOT, ClickType.PICKUP, expected))
            .thenSucceed();
    }

    /** Clicks, then ticks the viewer, and checks that its first slot was up to date before that tick */
    private static void click(
        final GameTestHelper helper,
        final ServerPlayer clicker,
        final ServerPlayer viewer,
        final int slot,
        final ClickType type,
        final Item expected
    ) {
        final Map<Integer, Item> shown = new HashMap<>();
        viewer.containerMenu.slots.forEach(s -> shown.put(s.index, s.getItem().getItem()));
        viewer.containerMenu.addSlotListener(new ContainerListener() {
            @Override
            public void slotChanged(final AbstractContainerMenu menu, final int index, final net.minecraft.world.item.ItemStack stack) {
                shown.put(index, stack.getItem());
            }

            @Override
            public void dataChanged(final AbstractContainerMenu menu, final int index, final int value) {
            }
        });
        final ServerboundContainerClickPacket packet = new ServerboundContainerClickPacket(
            clicker.containerMenu.containerId,
            clicker.containerMenu.getStateId(),
            slot,
            0,
            type,
            net.minecraft.world.item.ItemStack.EMPTY,
            Int2ObjectMaps.emptyMap()
        );
        final Item[] shownAfterClick = new Item[1];
        final List<String> warnings = MenuCloseGameTests.warningsDuring(() -> {
            PacketPhaseUtil.onProcessPacket(packet, clicker.connection);
            shownAfterClick[0] = shown.get(0);
            TrackingUtil.tickEntity(viewer, viewer::tick);
        });
        GameTestAssertions.assertTrue(helper, warnings.isEmpty(), "Expected no warnings but got " + warnings);
        GameTestAssertions.assertValueEqual(helper, shownAfterClick[0], expected, "item shown to the viewer after the click");
        MenuViewersGameTests.assertSlot(helper, viewer, expected);
    }

    private static void assertSlot(final GameTestHelper helper, final ServerPlayer player, final Item expected) {
        GameTestAssertions.assertValueEqual(helper, player.containerMenu.getSlot(0).getItem().getItem(), expected, "item in the first slot");
    }

    private static void cancelClicks(final ServerPlayer player) {
        SpongeGameTests.listen(ClickContainerEvent.class, event -> {
            if (event.cause().root() == player) {
                event.setCancelled(true);
            }
        });
    }

    private static ViewableInventory inventory() {
        return ViewableInventory.builder()
            .type(ContainerTypes.GENERIC_9X1)
            .completeStructure()
            .plugin(Launch.instance().commonPlugin())
            .build();
    }

    private static void open(final ServerPlayer player, final ViewableInventory inventory, final Runnable onClick) {
        final InventoryMenu menu = InventoryMenu.of(inventory);
        menu.registerSlotClick((cause, container, slot, index, type) -> {
            onClick.run();
            return true;
        });
        if (menu.open((org.spongepowered.api.entity.living.player.server.ServerPlayer) player).isEmpty()) {
            throw new IllegalStateException("The menu did not open");
        }
    }
}
