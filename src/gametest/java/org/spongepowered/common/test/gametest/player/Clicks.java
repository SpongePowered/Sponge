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
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;

/**
 * The player and the clicks that the interaction gametests share. A click is sent as the packet that a client sends for
 * it. The packet is processed in its own phase, so every event of the click has been posted when the click returns. A
 * use that a mod makes for its fake player is made without a packet.
 */
public final class Clicks {

    // Makes vanilla's mock player in survival mode. It stands at the north edge of the structure, faces south and holds
    // the given stack in its main hand.
    public static ServerPlayer survivalPlayerAtTheNorthEdge(final GameTestHelper helper, final ItemStack held) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        final Vec3 standing = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(1, 1, 0)));
        player.snapTo(standing.x, standing.y, standing.z, 0.0F, 0.0F);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        return player;
    }

    // Sends the packet of a main hand right click on the top face of the block at the given position of the test
    public static void rightClickTopOf(final GameTestHelper helper, final ServerPlayer player, final BlockPos pos) {
        final BlockPos target = helper.absolutePos(pos);
        final BlockHitResult hit = new BlockHitResult(
            Vec3.atCenterOf(target).add(0.0, 0.5, 0.0),
            Direction.UP,
            target,
            false
        );
        final ServerboundUseItemOnPacket packet = new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, 0);
        PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
    }

    // Sends the packet of a right click with the held item at no block, while the player looks at the given point
    public static void rightClickLookingAt(final ServerPlayer player, final Vec3 point) {
        final Vec3 to = point.subtract(player.getEyePosition());
        final float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
        final float pitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z)));
        final ServerboundUseItemPacket packet = new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, yaw, pitch);
        PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
    }

    // Turns the player to the block at the given position of the test and sends the packet of a left click on it, as
    // the click of a survival player who starts to break a block arrives at the server. The click only starts the
    // break, so it breaks a block that breaks at once, such as grass.
    public static void leftClickBlock(final GameTestHelper helper, final ServerPlayer player, final BlockPos pos) {
        final BlockPos target = helper.absolutePos(pos);
        final Vec3 to = Vec3.atCenterOf(target).subtract(player.getEyePosition());
        final float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
        final float pitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z)));
        player.snapTo(player.getX(), player.getY(), player.getZ(), yaw, pitch);
        final ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(
            ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
            target,
            Direction.UP
        );
        PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
    }

    // Uses the held item at no block through the player's game mode, inside the tick of the block entity at the given
    // position of the test, as a mod uses an item for its fake player. No packet is handled for such a use.
    public static void useHeldItemInTickOf(final GameTestHelper helper, final ServerPlayer player, final BlockPos pos) {
        TrackingUtil.tickTileEntity(helper.getBlockEntity(pos, BlockEntity.class), () -> {
            player.gameMode.useItem(player, helper.getLevel(), player.getMainHandItem(), InteractionHand.MAIN_HAND);
        });
    }

    private Clicks() {
    }
}
