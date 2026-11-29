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
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.entity.living.player.Player;
import org.spongepowered.api.event.Cancellable;
import org.spongepowered.api.event.Event;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.InteractBlockEvent;
import org.spongepowered.api.event.item.inventory.InteractItemEvent;
import org.spongepowered.api.util.Ticks;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Tests that using an item on cooldown marks the interaction events with {@link EventContextKeys#ITEM_COOLDOWN}.
 * Vanilla checks the cooldown after we throw these events, so without the key the use looks like any other interaction.
 */
@GameTestGroup("item_cooldown")
public final class ItemCooldownGameTests {

    private static final String STRUCTURE = "sponge:item_cooldown/stone";
    private static final BlockPos STONE = new BlockPos(1, 0, 1);
    private static final int COOLDOWN = 100;
    private static final int COUNT = 16;
    private static final List<Optional<Long>> ON_COOLDOWN = List.of(Optional.of((long) ItemCooldownGameTests.COOLDOWN));
    private static final List<Optional<Long>> NO_COOLDOWN = List.of(Optional.empty());

    @GameTest(structure = ItemCooldownGameTests.STRUCTURE, skyAccess = true)
    void useInAirOnCooldown(final GameTestHelper helper) {
        final ServerPlayer player = ItemCooldownGameTests.survivalPlayer(helper, Items.ENDER_PEARL);
        player.getCooldowns().addCooldown(player.getMainHandItem(), ItemCooldownGameTests.COOLDOWN);
        final Interactions interactions = Interactions.listen(player, false);
        try {
            ItemCooldownGameTests.useInAir(player);
            ItemCooldownGameTests.assertSkipped(helper, player, interactions);
        } finally {
            interactions.stop();
            ItemCooldownGameTests.cleanUp(helper, player);
        }
        helper.succeed();
    }

    @GameTest(structure = ItemCooldownGameTests.STRUCTURE, skyAccess = true)
    void useInAirWithoutCooldown(final GameTestHelper helper) {
        final ServerPlayer player = ItemCooldownGameTests.survivalPlayer(helper, Items.ENDER_PEARL);
        final Interactions interactions = Interactions.listen(player, false);
        try {
            ItemCooldownGameTests.useInAir(player);
            final List<Optional<Long>> cooldowns = interactions.items();
            GameTestAssertions.assertValueEqual(helper, cooldowns, ItemCooldownGameTests.NO_COOLDOWN, "item cooldowns");
            // Without a cooldown the pearl is thrown, so the tests on cooldown would see a pearl if the use went ahead
            ItemCooldownGameTests.assertPearlsThrown(helper, player, 1);
        } finally {
            interactions.stop();
            ItemCooldownGameTests.cleanUp(helper, player);
        }
        helper.succeed();
    }

    @GameTest(structure = ItemCooldownGameTests.STRUCTURE, skyAccess = true)
    void useOnBlockOnCooldown(final GameTestHelper helper) {
        final ServerPlayer player = ItemCooldownGameTests.survivalPlayer(helper, Items.STONE);
        final ItemStack stack = player.getMainHandItem();
        player.getCooldowns().addCooldown(stack, ItemCooldownGameTests.COOLDOWN);
        final Interactions interactions = Interactions.listen(player, false);
        final BlockPos placed = ItemCooldownGameTests.STONE.above();
        try {
            ItemCooldownGameTests.useOnStone(helper, player);
            // Using an item on a block only throws the block interaction, and no item interaction
            final List<Optional<Long>> blocks = interactions.blocks();
            GameTestAssertions.assertValueEqual(helper, blocks, ItemCooldownGameTests.ON_COOLDOWN, "block cooldowns");
            GameTestAssertions.assertValueEqual(helper, interactions.items(), List.of(), "item cooldowns");
            GameTestAssertions.assertTrue(helper, helper.getBlockState(placed).isAir(), "Stone was placed on cooldown");
            GameTestAssertions.assertValueEqual(helper, stack.getCount(), ItemCooldownGameTests.COUNT, "stone in hand");

            // Once we remove the cooldown the same use places the stone, so the checks above would notice the stone
            player.getCooldowns().removeCooldown(player.getCooldowns().getCooldownGroup(stack));
            ItemCooldownGameTests.useOnStone(helper, player);
            GameTestAssertions.assertValueEqual(
                helper,
                blocks.getLast(),
                Optional.<Long>empty(),
                "block cooldown once reset"
            );
            GameTestAssertions.assertTrue(helper, helper.getBlockState(placed).is(Blocks.STONE), "No stone placed");
        } finally {
            interactions.stop();
            ItemCooldownGameTests.cleanUp(helper, player);
        }
        helper.succeed();
    }

    @GameTest(structure = ItemCooldownGameTests.STRUCTURE, skyAccess = true)
    void cancelledUseOnCooldown(final GameTestHelper helper) {
        final ServerPlayer player = ItemCooldownGameTests.survivalPlayer(helper, Items.ENDER_PEARL);
        player.getCooldowns().addCooldown(player.getMainHandItem(), ItemCooldownGameTests.COOLDOWN);
        final Interactions interactions = Interactions.listen(player, true);
        try {
            ItemCooldownGameTests.useInAir(player);
            ItemCooldownGameTests.assertSkipped(helper, player, interactions);
        } finally {
            interactions.stop();
            ItemCooldownGameTests.cleanUp(helper, player);
        }
        helper.succeed();
    }

    /**
     * Asserts that the use carried the cooldown and that vanilla skipped it, so no pearl was thrown and the pearl is
     * still on cooldown.
     */
    private static void assertSkipped(final GameTestHelper helper, final ServerPlayer player, final Interactions used) {
        GameTestAssertions.assertValueEqual(helper, used.items(), ItemCooldownGameTests.ON_COOLDOWN, "item cooldowns");
        ItemCooldownGameTests.assertPearlsThrown(helper, player, 0);
        final boolean onCooldown = player.getCooldowns().isOnCooldown(player.getMainHandItem());
        GameTestAssertions.assertTrue(helper, onCooldown, "The ender pearl is no longer on cooldown");
    }

    private static void assertPearlsThrown(final GameTestHelper helper, final ServerPlayer player, final int thrown) {
        final int thrownPearls = helper.getEntities(EntityTypes.ENDER_PEARL).size();
        GameTestAssertions.assertValueEqual(helper, thrownPearls, thrown, "thrown ender pearls");
        final int usedUp = ItemCooldownGameTests.COUNT - player.getMainHandItem().getCount();
        GameTestAssertions.assertValueEqual(helper, usedUp, thrown, "used up ender pearls");
    }

    private static void useInAir(final ServerPlayer player) {
        final ServerboundUseItemPacket packet =
            new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, player.getYRot(), player.getXRot());
        PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
    }

    private static void useOnStone(final GameTestHelper helper, final ServerPlayer player) {
        final BlockPos stone = helper.absolutePos(ItemCooldownGameTests.STONE);
        final BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(stone), Direction.UP, stone, false);
        final ServerboundUseItemOnPacket packet = new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, 0);
        PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
    }

    /**
     * Creates a player holding the item. Vanilla's mock player is in creative, where nothing is used up, so we switch
     * it to survival.
     */
    private static ServerPlayer survivalPlayer(final GameTestHelper helper, final Item item) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        final Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1, 0.5));
        player.snapTo(pos.x, pos.y, pos.z, 0, 0);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item, ItemCooldownGameTests.COUNT));
        return player;
    }

    private static void cleanUp(final GameTestHelper helper, final ServerPlayer player) {
        helper.getEntities(EntityTypes.ENDER_PEARL).forEach(Entity::discard);
        player.level().getServer().getPlayerList().remove(player);
    }

    /** Records the {@link EventContextKeys#ITEM_COOLDOWN} ticks of each interaction event the player throws */
    private record Interactions(
        List<Optional<Long>> items,
        List<Optional<Long>> blocks,
        EventListener<InteractItemEvent.Secondary.Pre> itemListener,
        EventListener<InteractBlockEvent.Secondary.Pre> blockListener
    ) {

        static Interactions listen(final ServerPlayer player, final boolean cancel) {
            final List<Optional<Long>> items = new ArrayList<>();
            final List<Optional<Long>> blocks = new ArrayList<>();
            final EventListener<InteractItemEvent.Secondary.Pre> itemListener =
                event -> Interactions.record(player, cancel, event, items);
            final EventListener<InteractBlockEvent.Secondary.Pre> blockListener =
                event -> Interactions.record(player, cancel, event, blocks);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Pre.class, itemListener);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, blockListener);
            return new Interactions(items, blocks, itemListener, blockListener);
        }

        private static <E extends Event & Cancellable> void record(
            final ServerPlayer player,
            final boolean cancel,
            final E event,
            final List<Optional<Long>> cooldowns
        ) {
            final var source = event.cause().first(Player.class);
            if (source.orElse(null) != player) {
                return;
            }
            cooldowns.add(event.context().get(EventContextKeys.ITEM_COOLDOWN).map(Ticks::ticks));
            if (cancel) {
                event.setCancelled(true);
            }
        }

        void stop() {
            Sponge.eventManager().unregisterListeners(this.itemListener);
            Sponge.eventManager().unregisterListeners(this.blockListener);
        }
    }
}
