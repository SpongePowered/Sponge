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

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.entity.InteractEntityEvent;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * When a player uses an item on an entity while the item is on cooldown, vanilla does nothing. We still throw the
 * interact events, so we check they have {@link EventContextKeys#ITEM_COOLDOWN} in their context.
 *
 * <p>{@code sponge:item_cooldown/entity_floor}: a 3x6 bedrock floor. The player stands at one end holding a saddle
 * and the pig is two blocks in front of them.</p>
 */
@GameTestGroup("item_cooldown_entity")
public final class EntityInteractCooldownGameTests {

    private static final String STRUCTURE = "sponge:item_cooldown/entity_floor";
    private static final Vec3 PLAYER = new Vec3(1.5, 1, 0.5);
    private static final Vec3 PIG = new Vec3(1.5, 1, 2.5);
    private static final int COOLDOWN = 100;

    @GameTest(structure = EntityInteractCooldownGameTests.STRUCTURE)
    void interactOnCooldownIsMarkedAndSkipped(final GameTestHelper helper) {
        final ServerPlayer player = EntityInteractCooldownGameTests.playerWithSaddle(helper);
        player.getCooldowns().addCooldown(player.getMainHandItem(), EntityInteractCooldownGameTests.COOLDOWN);
        final Pig pig = helper.spawn(EntityTypes.PIG, EntityInteractCooldownGameTests.PIG);

        final List<Boolean> marked = EntityInteractCooldownGameTests.interact(player, pig);

        GameTestAssertions.assertFalse(helper, marked.isEmpty(), "No InteractEntityEvent.Secondary for the pig");
        GameTestAssertions.assertFalse(helper, marked.contains(false), "An interaction on cooldown has no item cooldown in its context: " + marked);
        GameTestAssertions.assertFalse(helper, pig.isSaddled(), "A saddle on cooldown was put on the pig");
        GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "saddles left in hand");
        helper.succeed();
    }

    @GameTest(structure = EntityInteractCooldownGameTests.STRUCTURE)
    void interactWithoutCooldownIsUnmarked(final GameTestHelper helper) {
        final ServerPlayer player = EntityInteractCooldownGameTests.playerWithSaddle(helper);
        final Pig pig = helper.spawn(EntityTypes.PIG, EntityInteractCooldownGameTests.PIG);

        final List<Boolean> marked = EntityInteractCooldownGameTests.interact(player, pig);

        GameTestAssertions.assertFalse(helper, marked.isEmpty(), "No InteractEntityEvent.Secondary for the pig");
        GameTestAssertions.assertFalse(helper, marked.contains(true), "An interaction off cooldown has an item cooldown in its context: " + marked);
        GameTestAssertions.assertTrue(helper, pig.isSaddled(), "The saddle was not put on the pig");
        helper.succeed();
    }

    /** Right clicks the pig. Returns one entry per secondary interact event thrown, true if that event had the item cooldown. */
    private static List<Boolean> interact(final ServerPlayer player, final Pig pig) {
        final List<Boolean> marked = new CopyOnWriteArrayList<>();
        final EventListener<InteractEntityEvent.Secondary> listener = event -> {
            if (event.entity() == pig) {
                marked.add(event.context().get(EventContextKeys.ITEM_COOLDOWN).isPresent());
            }
        };
        SpongeGameTests.listen(InteractEntityEvent.Secondary.class, listener);
        try {
            final ServerboundInteractPacket packet = new ServerboundInteractPacket(pig.getId(), InteractionHand.MAIN_HAND, new Vec3(0, 0.5, 0), false);
            PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
        } finally {
            Sponge.eventManager().unregisterListeners(listener);
        }
        return marked;
    }

    private static ServerPlayer playerWithSaddle(final GameTestHelper helper) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        final Vec3 pos = helper.absoluteVec(EntityInteractCooldownGameTests.PLAYER);
        player.snapTo(pos.x, pos.y, pos.z, 0, 0);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SADDLE));
        return player;
    }
}
