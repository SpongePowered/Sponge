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
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerGamePacketListener;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.Event;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.entity.AttackEntityEvent;
import org.spongepowered.api.event.entity.DamageEntityEvent;
import org.spongepowered.api.event.item.inventory.UseItemStackEvent;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.item.util.ItemStackUtil;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Tests the player action packets for a spear jab ({@code STAB}) and for cancelling an item that is being used
 * ({@code CANCEL_USE_ITEM}). We send them through the packet phase, the same way a real packet is handled.
 *
 * <p>{@code sponge:player_action/spear_floor}: a 3x6 bedrock floor. The player stands at one end looking along it.
 * The spear tests spawn a pig three blocks ahead, which is within a spear's reach.</p>
 */
@GameTestGroup("player_action")
public final class PlayerActionGameTests {

    private static final String SPEAR_FLOOR = "sponge:player_action/spear_floor";
    private static final Vec3 PLAYER = new Vec3(1.5, 1, 0.5);
    private static final Vec3 PIG = new Vec3(1.5, 1, 3.5);

    @GameTest(structure = PlayerActionGameTests.SPEAR_FLOOR)
    void stabDamagesTargetWithUsedItem(final GameTestHelper helper) {
        final ServerPlayer player = PlayerActionGameTests.player(helper, new ItemStack(Items.IRON_SPEAR));
        final Pig pig = PlayerActionGameTests.pigInReach(helper, player);
        final AtomicBoolean byPlayer = new AtomicBoolean();
        final AtomicBoolean usedSpear = new AtomicBoolean();
        final AtomicBoolean usedHand = new AtomicBoolean();

        final int damaged = PlayerActionGameTests.during(DamageEntityEvent.Post.class, event -> event.entity() == pig, event -> {
            byPlayer.set(PlayerActionGameTests.causedBy(event, player));
            usedSpear.set(event.context().get(EventContextKeys.USED_ITEM)
                .map(item -> ItemStackUtil.fromSnapshotToNative(item).is(Items.IRON_SPEAR)).orElse(false));
            usedHand.set(event.context().get(EventContextKeys.USED_HAND).isPresent());
        }, () -> PlayerActionGameTests.act(player, ServerboundPlayerActionPacket.Action.STAB));

        GameTestAssertions.assertValueEqual(helper, damaged, 1, "DamageEntityEvent.Post count for the stabbed pig");
        GameTestAssertions.assertTrue(helper, byPlayer.get(), "The player is not in the cause of the stab's damage");
        GameTestAssertions.assertTrue(helper, usedSpear.get(), "The stab's damage has no spear as its used item");
        GameTestAssertions.assertTrue(helper, usedHand.get(), "The stab's damage has no used hand");
        GameTestAssertions.assertTrue(helper, pig.getHealth() < pig.getMaxHealth(), "The stabbed pig lost no health");
        helper.succeed();
    }

    @GameTest(structure = PlayerActionGameTests.SPEAR_FLOOR)
    void cancelledStabLeavesTargetUnhurt(final GameTestHelper helper) {
        final ServerPlayer player = PlayerActionGameTests.player(helper, new ItemStack(Items.IRON_SPEAR));
        final Pig pig = PlayerActionGameTests.pigInReach(helper, player);

        final int damaged = PlayerActionGameTests.during(DamageEntityEvent.Post.class, event -> event.entity() == pig,
            event -> event.setCancelled(true), () -> PlayerActionGameTests.act(player, ServerboundPlayerActionPacket.Action.STAB));

        GameTestAssertions.assertValueEqual(helper, damaged, 1, "DamageEntityEvent.Post count for the stabbed pig");
        GameTestAssertions.assertValueEqual(helper, pig.getHealth(), pig.getMaxHealth(), "health after a cancelled stab");
        helper.succeed();
    }

    // Known issue: we only throw AttackEntityEvent from Player#attack, and a stab goes through LivingEntity#stabAttack instead
    @GameTest(structure = PlayerActionGameTests.SPEAR_FLOOR, required = false)
    void stabThrowsAttackEntityEvent(final GameTestHelper helper) {
        final ServerPlayer player = PlayerActionGameTests.player(helper, new ItemStack(Items.IRON_SPEAR));
        final Pig pig = PlayerActionGameTests.pigInReach(helper, player);

        final int attacks = PlayerActionGameTests.during(AttackEntityEvent.class, event -> event.entity() == pig, event -> { },
            () -> PlayerActionGameTests.act(player, ServerboundPlayerActionPacket.Action.STAB));

        GameTestAssertions.assertTrue(helper, attacks > 0, "No AttackEntityEvent for the stabbed pig");
        helper.succeed();
    }

    // Lunge pushes the player forward after every stab, even if the stab didn't hit anything
    @GameTest(structure = PlayerActionGameTests.SPEAR_FLOOR)
    void lungeStabPushesPlayerForward(final GameTestHelper helper) {
        final ItemStack spear = new ItemStack(Items.IRON_SPEAR);
        spear.enchant(helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.LUNGE), 1);
        final ServerPlayer player = PlayerActionGameTests.player(helper, spear);
        GameTestAssertions.assertValueEqual(helper, player.getDeltaMovement().horizontalDistance(), 0.0, "speed before the stab");

        PlayerActionGameTests.act(player, ServerboundPlayerActionPacket.Action.STAB);

        // The player is looking along +z, so that's the direction we expect to be pushed in
        GameTestAssertions.assertTrue(helper, player.getDeltaMovement().z > 0.1, "Lunge did not push the player forward: " + player.getDeltaMovement());
        helper.succeed();
    }

    // Cancelling a drawn bow should put it away without shooting. We expect the Reset event and no Stop event.
    @GameTest(skyAccess = true)
    void cancelUseItemResetsWithoutStopping(final GameTestHelper helper) {
        final ServerPlayer player = PlayerActionGameTests.drawingBow(helper);
        final AtomicInteger stops = new AtomicInteger();

        final int resets = PlayerActionGameTests.during(UseItemStackEvent.Reset.class, event -> PlayerActionGameTests.causedBy(event, player), event -> { },
            () -> stops.set(PlayerActionGameTests.during(UseItemStackEvent.Stop.class, event -> PlayerActionGameTests.causedBy(event, player), event -> { },
                () -> PlayerActionGameTests.act(player, ServerboundPlayerActionPacket.Action.CANCEL_USE_ITEM))));

        GameTestAssertions.assertFalse(helper, player.isUsingItem(), "The player is still drawing the bow");
        GameTestAssertions.assertValueEqual(helper, resets, 1, "UseItemStackEvent.Reset count for the cancelled use");
        GameTestAssertions.assertValueEqual(helper, stops.get(), 0, "UseItemStackEvent.Stop count for the cancelled use");
        GameTestAssertions.assertValueEqual(helper, player.getInventory().countItem(Items.ARROW), 1, "arrows left after the cancelled use");
        helper.assertEntityNotPresent(EntityTypes.ARROW);
        helper.succeed();
    }

    // Releasing the bow should throw the Stop event. This is the case we compare the cancel against.
    @GameTest(skyAccess = true)
    void releaseUseItemStops(final GameTestHelper helper) {
        final ServerPlayer player = PlayerActionGameTests.drawingBow(helper);

        final int stops = PlayerActionGameTests.during(UseItemStackEvent.Stop.class, event -> PlayerActionGameTests.causedBy(event, player), event -> { },
            () -> PlayerActionGameTests.act(player, ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM));

        GameTestAssertions.assertFalse(helper, player.isUsingItem(), "The player is still drawing the bow");
        GameTestAssertions.assertValueEqual(helper, stops, 1, "UseItemStackEvent.Stop count for the released use");
        helper.succeed();
    }

    /** Runs the action and counts the events of the given type that match the filter. Each matching event is also passed to the listener. */
    private static <E extends Event> int during(final Class<E> type, final java.util.function.Predicate<E> filter, final Consumer<E> listener,
        final Runnable action) {
        final AtomicInteger count = new AtomicInteger();
        final EventListener<E> counting = event -> {
            if (filter.test(event)) {
                count.incrementAndGet();
                listener.accept(event);
            }
        };
        SpongeGameTests.listen(type, counting);
        try {
            action.run();
        } finally {
            Sponge.eventManager().unregisterListeners(counting);
        }
        return count.get();
    }

    private static boolean causedBy(final Event event, final ServerPlayer player) {
        return event.cause().first(org.spongepowered.api.entity.living.player.server.ServerPlayer.class).orElse(null) == player;
    }

    private static void act(final ServerPlayer player, final ServerboundPlayerActionPacket.Action action) {
        PlayerActionGameTests.send(player, new ServerboundPlayerActionPacket(action, BlockPos.ZERO, Direction.DOWN));
    }

    /** We send the packet through the packet phase. Calling the connection's handler directly would skip the phase. */
    private static void send(final ServerPlayer player, final Packet<ServerGamePacketListener> packet) {
        PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
    }

    /** Creates a connected survival player holding the item. They stand at the near end of the floor, looking straight along +z. */
    private static ServerPlayer player(final GameTestHelper helper, final ItemStack held) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        final Vec3 pos = helper.absoluteVec(PlayerActionGameTests.PLAYER);
        player.snapTo(pos.x, pos.y, pos.z, 0, 0);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        return player;
    }

    /**
     * Spawns a pig that doesn't move in front of the player, and turns the player to look at it. We aim at the
     * pig's back and not its middle. If the stab's ray reaches a block, vanilla hits nothing, and aiming at the
     * middle runs the ray into the floor.
     */
    private static Pig pigInReach(final GameTestHelper helper, final ServerPlayer player) {
        final Pig pig = helper.spawn(EntityTypes.PIG, PlayerActionGameTests.PIG);
        pig.setNoAi(true);
        final Vec3 back = pig.getBoundingBox().getCenter().with(Direction.Axis.Y, pig.getBoundingBox().maxY - 0.1);
        final Vec3 to = back.subtract(player.getEyePosition());
        final float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
        final float pitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z)));
        player.snapTo(player.getX(), player.getY(), player.getZ(), yaw, pitch);
        // Stabs use the head rotation, and snapTo doesn't update it, so we set it ourselves.
        player.setYHeadRot(yaw);
        return pig;
    }

    private static ServerPlayer drawingBow(final GameTestHelper helper) {
        final ServerPlayer player = PlayerActionGameTests.player(helper, new ItemStack(Items.BOW));
        player.getInventory().add(new ItemStack(Items.ARROW));
        PlayerActionGameTests.send(player, new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, player.getYRot(), player.getXRot()));
        GameTestAssertions.assertTrue(helper, player.isUsingItem(), "The player did not start drawing the bow");
        return player;
    }
}
