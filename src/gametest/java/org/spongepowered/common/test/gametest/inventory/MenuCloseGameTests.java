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

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.MenuConstructor;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.item.inventory.ChangeInventoryEvent;
import org.spongepowered.api.event.item.inventory.container.InteractContainerEvent;
import org.spongepowered.api.item.ItemTypes;
import org.spongepowered.api.item.inventory.ItemStackSnapshot;
import org.spongepowered.api.item.inventory.transaction.SlotTransaction;
import org.spongepowered.common.SpongeCommon;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.item.util.ItemStackUtil;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.MockPlayers;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.stream.IntStream;

/**
 * Tests that closing a menu hands the items in it back to the player through one inventory event, and that a plugin
 * which cancels, invalidates or replaces parts of that event cannot make the items disappear.
 *
 * <p>Each menu sets up and closes in separate ticks, because slot changes made during a test step are only recorded
 * when the step ends. Diamonds are the items placed in the menus, and emeralds are what plugins replace them with.</p>
 */
@GameTestGroup("menu_close")
public final class MenuCloseGameTests {

    // The room is large enough that nothing a menu drops can land outside it
    static final String ROOM = "sponge:inventory/menu_room";
    static final Vec3 PLAYER = new Vec3(3.5, 1, 3.5);
    // The villager stands in reach of the player, so that the interact packet opens its trades
    private static final Vec3 VILLAGER = new Vec3(3.5, 1, 4.5);
    private static final BlockPos BLOCK = new BlockPos(3, 3, 3);
    private static final String MARK = "[menu-close] capture ";

    /**
     * A menu that the tests open, fill with diamonds and close.
     *
     * @param slots The menu slots that each get a diamond, because the menu hands them back when it closes
     * @param cursor Whether a diamond is on the cursor, which is not a slot of the menu
     * @param drops Whether the menu drops its items even when the player has room, as the beacon does
     * @param stays Whether the menu is still the player's open menu after closing, as the player's inventory is
     */
    private record Menu(
        String name,
        @Nullable Block block,
        BiFunction<GameTestHelper, ServerPlayer, AbstractContainerMenu> open,
        int[] slots,
        boolean cursor,
        boolean drops,
        boolean stays
    ) {

        int placed() {
            return this.slots.length + (this.cursor ? 1 : 0);
        }
    }

    private static final List<Menu> MENUS = List.of(
        new Menu(
            "merchant",
            null,
            (helper, player) -> MenuCloseGameTests.openMerchant(
                helper,
                player,
                new MerchantOffer(new ItemCost(Items.EMERALD, 1), new ItemStack(Items.BREAD), 12, 0, 0.05F)
            ),
            new int[] {0, 1},
            false,
            false,
            false
        ),
        new Menu(
            "player inventory",
            null,
            (helper, player) -> player.inventoryMenu,
            new int[] {1, 2, 3, 4},
            false,
            false,
            true
        ),
        MenuCloseGameTests.block(
            "crafting table",
            Blocks.CRAFTING_TABLE,
            CraftingMenu::new,
            IntStream.rangeClosed(1, 9).toArray()
        ),
        MenuCloseGameTests.block("anvil", Blocks.ANVIL, AnvilMenu::new, 0, 1),
        new Menu(
            "beacon",
            Blocks.BEACON,
            (helper, player) -> MenuCloseGameTests.open(
                player,
                (id, inventory, p) -> new BeaconMenu(
                    id,
                    inventory,
                    new SimpleContainerData(3),
                    ContainerLevelAccess.create(helper.getLevel(), helper.absolutePos(MenuCloseGameTests.BLOCK))
                )
            ),
            new int[] {0},
            false,
            true,
            false
        ),
        new Menu(
            "chest with the cursor held",
            null,
            (helper, player) -> MenuCloseGameTests.open(
                player,
                (id, inventory, p) -> ChestMenu.threeRows(id, inventory)
            ),
            new int[0],
            true,
            false,
            false
        )
    );

    /** What a plugin listening to the events of the close does to them */
    private enum Plugin {
        NONE,
        CANCEL_CLOSE,
        CANCEL_CHANGE,
        INVALIDATE_GAIN,
        INVALIDATE_TAKE,
        REPLACE_GAIN,
        REPLACE_CURSOR
    }

    /** Where the items ended up, counted in diamonds except for the emeralds that a plugin put in their place */
    private record Outcome(boolean open, int inMenu, int onCursor, int inInventory, int onGround, int emeralds) {
    }

    /** The close's own inventory change, counted in diamonds */
    private record Change(int events, int taken, int given) {
    }

    // The control: nothing was placed, so there is nothing to hand back and nothing to log
    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void closeEmptyMenu(final GameTestHelper helper) {
        MenuCloseGameTests.run(helper, Plugin.NONE, false, false);
    }

    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void closeHandsItemsBack(final GameTestHelper helper) {
        MenuCloseGameTests.run(helper, Plugin.NONE, false, true);
    }

    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void closeDropsItemsWhenInventoryIsFull(final GameTestHelper helper) {
        MenuCloseGameTests.run(helper, Plugin.NONE, true, true);
    }

    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void cancelledCloseKeepsMenuOpen(final GameTestHelper helper) {
        MenuCloseGameTests.run(helper, Plugin.CANCEL_CLOSE, false, true);
    }

    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void cancelledChangeIsIgnored(final GameTestHelper helper) {
        MenuCloseGameTests.run(helper, Plugin.CANCEL_CHANGE, false, true);
    }

    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void cancelledChangeIsIgnoredWhenInventoryIsFull(final GameTestHelper helper) {
        MenuCloseGameTests.run(helper, Plugin.CANCEL_CHANGE, true, true);
    }

    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void invalidatedGainIsIgnored(final GameTestHelper helper) {
        MenuCloseGameTests.run(helper, Plugin.INVALIDATE_GAIN, false, true);
    }

    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void invalidatedTakeIsIgnored(final GameTestHelper helper) {
        MenuCloseGameTests.run(helper, Plugin.INVALIDATE_TAKE, false, true);
    }

    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void pluginReplacesGainedItem(final GameTestHelper helper) {
        MenuCloseGameTests.run(helper, Plugin.REPLACE_GAIN, false, true);
    }

    @GameTest(structure = MenuCloseGameTests.ROOM, maxTicks = 120, skyAccess = true)
    void pluginReplacesCursor(final GameTestHelper helper) {
        MenuCloseGameTests.run(helper, Plugin.REPLACE_CURSOR, false, true);
    }

    private static void run(final GameTestHelper helper, final Plugin plugin, final boolean full, final boolean place) {
        GameTestSequence sequence = helper.startSequence();
        for (final Menu menu : MenuCloseGameTests.MENUS) {
            final ServerPlayer[] player = new ServerPlayer[1];
            sequence = sequence.thenExecute(() -> player[0] = MenuCloseGameTests.setup(helper, menu, full, place))
                .thenIdle(1)
                .thenExecute(() -> MenuCloseGameTests.close(helper, menu, plugin, full, place, player[0]))
                .thenIdle(1)
                .thenExecute(() -> MenuCloseGameTests.cleanup(helper, player[0]));
        }
        sequence.thenSucceed();
    }

    private static ServerPlayer setup(
        final GameTestHelper helper,
        final Menu menu,
        final boolean full,
        final boolean place
    ) {
        helper.setBlock(MenuCloseGameTests.BLOCK, menu.block() == null ? Blocks.AIR : menu.block());
        final ServerPlayer player = MockPlayers.survival(helper, MenuCloseGameTests.PLAYER);
        if (full) {
            player.getInventory().getNonEquipmentItems().replaceAll(stack -> new ItemStack(Items.STONE, 64));
        }
        final AbstractContainerMenu opened = menu.open().apply(helper, player);
        GameTestAssertions.assertTrue(helper, player.containerMenu == opened, menu.name() + " did not open");
        if (place) {
            for (final int slot : menu.slots()) {
                opened.getSlot(slot).set(new ItemStack(Items.DIAMOND));
            }
            if (menu.cursor()) {
                opened.setCarried(new ItemStack(Items.DIAMOND));
            }
        }
        return player;
    }

    private static void close(
        final GameTestHelper helper,
        final Menu menu,
        final Plugin plugin,
        final boolean full,
        final boolean place,
        final ServerPlayer player
    ) {
        final AbstractContainerMenu opened = player.containerMenu;
        final Change[] change = {new Change(0, 0, 0)};
        final EventListener<InteractContainerEvent.Close.Pre> closing = event -> {
            if (!event.cause().contains(player)) {
                return;
            }
            if (plugin == Plugin.CANCEL_CLOSE) {
                event.setCancelled(true);
            } else if (plugin == Plugin.REPLACE_CURSOR) {
                event.cursorTransaction().setCustom(ItemStackUtil.snapshotOf(new ItemStack(Items.EMERALD)));
            }
        };
        // The close's own inventory change is its InteractContainerEvent.Close.Post
        final EventListener<ChangeInventoryEvent> listener = event -> {
            if (!event.cause().contains(player)) {
                return;
            }
            change[0] = new Change(
                change[0].events() + 1,
                MenuCloseGameTests.moved(event, false)
                    .stream()
                    .mapToInt(transaction -> -MenuCloseGameTests.gained(transaction))
                    .sum(),
                MenuCloseGameTests.moved(event, true).stream().mapToInt(MenuCloseGameTests::gained).sum()
            );
            switch (plugin) {
                case CANCEL_CHANGE -> event.setCancelled(true);
                case INVALIDATE_GAIN -> MenuCloseGameTests.moved(event, true)
                    .forEach(transaction -> transaction.setValid(false));
                case INVALIDATE_TAKE -> MenuCloseGameTests.moved(event, false)
                    .forEach(transaction -> transaction.setValid(false));
                case REPLACE_GAIN -> MenuCloseGameTests.moved(event, true).forEach(transaction -> transaction.setCustom(
                    ItemStackUtil.snapshotOf(new ItemStack(Items.EMERALD, transaction.defaultReplacement().quantity()))
                ));
            }
        };
        SpongeGameTests.listen(InteractContainerEvent.Close.Pre.class, closing);
        SpongeGameTests.listen(ChangeInventoryEvent.class, listener);
        final ServerboundContainerClosePacket packet = new ServerboundContainerClosePacket(opened.containerId);
        final List<String> warnings;
        try {
            warnings = MenuCloseGameTests.warningsDuring(() -> PacketPhaseUtil.onProcessPacket(
                packet,
                player.connection,
                () -> packet.handle(player.connection)
            ));
        } finally {
            Sponge.eventManager().unregisterListeners(closing);
            Sponge.eventManager().unregisterListeners(listener);
        }

        final String name = menu.name() + " with " + plugin + (full ? ", full inventory" : "");
        GameTestAssertions.assertTrue(
            helper,
            warnings.stream().noneMatch(warning -> warning.contains("without event")),
            name + " logged " + warnings
        );
        GameTestAssertions.assertValueEqual(
            helper,
            MenuCloseGameTests.outcome(helper, player, opened, menu),
            MenuCloseGameTests.expected(menu, plugin, full, place),
            name
        );
        if (plugin == Plugin.NONE) {
            // Every close throws its Close.Post, but a held item that drops straight from the cursor changes no slot
            final boolean changes = place && (menu.slots().length > 0 || menu.cursor() && !full);
            final Change expected = changes
                ? new Change(1, menu.slots().length, full || menu.drops() ? 0 : menu.placed())
                : new Change(1, 0, 0);
            GameTestAssertions.assertValueEqual(helper, change[0], expected, name + " inventory change");
        }
    }

    private static Outcome outcome(
        final GameTestHelper helper,
        final ServerPlayer player,
        final AbstractContainerMenu opened,
        final Menu menu
    ) {
        final int inMenu = IntStream.of(menu.slots())
            .map(slot -> MenuCloseGameTests.count(opened.getSlot(slot).getItem(), Items.DIAMOND))
            .sum();
        final int onGround = helper.getLevel()
            .getEntitiesOfClass(ItemEntity.class, helper.getBounds())
            .stream()
            .mapToInt(item -> MenuCloseGameTests.count(item.getItem(), Items.DIAMOND))
            .sum();
        return new Outcome(
            player.containerMenu == opened,
            inMenu,
            MenuCloseGameTests.count(opened.getCarried(), Items.DIAMOND),
            player.getInventory().countItem(Items.DIAMOND),
            onGround,
            player.getInventory().countItem(Items.EMERALD)
        );
    }

    private static Outcome expected(final Menu menu, final Plugin plugin, final boolean full, final boolean place) {
        final int placed = place ? menu.placed() : 0;
        if (plugin == Plugin.CANCEL_CLOSE) {
            return new Outcome(true, place ? menu.slots().length : 0, place && menu.cursor() ? 1 : 0, 0, 0, 0);
        }
        int inInventory = full || menu.drops() ? 0 : placed;
        int emeralds = 0;
        if (plugin == Plugin.REPLACE_GAIN) {
            emeralds = inInventory;
            inInventory = 0;
        } else if (plugin == Plugin.REPLACE_CURSOR) {
            // The emerald takes the cursor's place, so a held diamond is replaced instead of joined
            emeralds = 1;
            inInventory -= menu.cursor() && place ? 1 : 0;
        }
        return new Outcome(menu.stays(), 0, 0, inInventory, full || menu.drops() ? placed : 0, emeralds);
    }

    static void cleanup(final GameTestHelper helper, final ServerPlayer player) {
        if (player.containerMenu != player.inventoryMenu) {
            player.closeContainer();
        }
        // Leaving drops whatever is still in the 2x2 crafting grid, so the items are cleared after it
        player.level().getServer().getPlayerList().remove(player);
        helper.getLevel().getEntitiesOfClass(ItemEntity.class, helper.getBounds()).forEach(ItemEntity::discard);
        helper.getLevel().getEntitiesOfClass(Villager.class, helper.getBounds()).forEach(Villager::discard);
    }

    private static int count(final ItemStack stack, final net.minecraft.world.item.Item item) {
        return stack.is(item) ? stack.getCount() : 0;
    }

    private static int diamonds(final ItemStackSnapshot snapshot) {
        return snapshot.type() == ItemTypes.DIAMOND.get() ? snapshot.quantity() : 0;
    }

    private static int gained(final SlotTransaction transaction) {
        return MenuCloseGameTests.diamonds(transaction.defaultReplacement())
            - MenuCloseGameTests.diamonds(transaction.original());
    }

    /** Gets the slot transactions of the event that gain diamonds, or the ones that lose them */
    private static List<SlotTransaction> moved(final ChangeInventoryEvent event, final boolean gain) {
        return event.transactions()
            .stream()
            .filter(transaction -> gain
                ? MenuCloseGameTests.gained(transaction) > 0
                : MenuCloseGameTests.gained(transaction) < 0
            )
            .toList();
    }

    private static Menu block(final String name, final Block block, final BlockMenu menu, final int... slots) {
        return new Menu(
            name,
            block,
            (helper, player) -> MenuCloseGameTests.open(
                player,
                (id, inventory, p) -> menu.create(
                    id,
                    inventory,
                    ContainerLevelAccess.create(helper.getLevel(), helper.absolutePos(MenuCloseGameTests.BLOCK))
                )
            ),
            slots,
            false,
            false,
            false
        );
    }

    @FunctionalInterface
    private interface BlockMenu {

        AbstractContainerMenu create(
            int id,
            net.minecraft.world.entity.player.Inventory inventory,
            ContainerLevelAccess access
        );
    }

    private static AbstractContainerMenu open(final ServerPlayer player, final MenuConstructor constructor) {
        player.openMenu(new SimpleMenuProvider(constructor, Component.literal("test")));
        return player.containerMenu;
    }

    /** Opens the trades of a new villager, which needs at least one offer to open them */
    static AbstractContainerMenu openMerchant(
        final GameTestHelper helper,
        final ServerPlayer player,
        final MerchantOffer... offers
    ) {
        final Villager villager = helper.spawn(EntityTypes.VILLAGER, MenuCloseGameTests.VILLAGER);
        villager.setNoAi(true);
        villager.getOffers().addAll(List.of(offers));
        final ServerboundInteractPacket packet = new ServerboundInteractPacket(
            villager.getId(),
            InteractionHand.MAIN_HAND,
            Vec3.ZERO,
            false
        );
        PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
        return player.containerMenu;
    }

    /**
     * Gets every warning and error that this thread logs while the action runs. SpongeVanilla logs asynchronously, so
     * we log a mark before and after the action and wait for the second one, and a warning logged on purpose proves
     * that the capture sees warnings at all.
     */
    static List<String> warningsDuring(final Runnable action) {
        final BlockingQueue<Map.Entry<Long, String>> logged = new LinkedBlockingQueue<>();
        final AbstractAppender appender = new AbstractAppender("menu-close", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                final String message = event.getMessage().getFormattedMessage();
                if (event.getLevel().isMoreSpecificThan(Level.WARN) || message.startsWith(MenuCloseGameTests.MARK)) {
                    logged.add(Map.entry(event.getThreadId(), message));
                }
            }
        };
        appender.start();
        final LoggerConfig root = ((Logger) SpongeCommon.logger()).getContext().getConfiguration().getRootLogger();
        root.addAppender(appender, null, null);
        try {
            SpongeCommon.logger().info(MenuCloseGameTests.MARK + "begin");
            action.run();
            SpongeCommon.logger().warn(MenuCloseGameTests.MARK + "self-check");
            SpongeCommon.logger().info(MenuCloseGameTests.MARK + "end");
            final long thread = Thread.currentThread().threadId();
            final List<String> warnings = new ArrayList<>();
            boolean began = false;
            while (true) {
                final Map.Entry<Long, String> next = logged.poll(10, TimeUnit.SECONDS);
                if (next == null) {
                    throw new IllegalStateException("The log capture never saw its end mark");
                }
                if (next.getKey() != thread) {
                    continue;
                }
                if (next.getValue().equals(MenuCloseGameTests.MARK + "end")) {
                    if (!warnings.remove(MenuCloseGameTests.MARK + "self-check")) {
                        throw new IllegalStateException("The log capture did not see a warning logged on purpose");
                    }
                    return warnings;
                }
                if (next.getValue().equals(MenuCloseGameTests.MARK + "begin")) {
                    began = true;
                } else if (began) {
                    warnings.add(next.getValue());
                }
            }
        } catch (final InterruptedException e) {
            throw new IllegalStateException(e);
        } finally {
            root.removeAppender("menu-close");
            appender.stop();
        }
    }
}
