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
package org.spongepowered.forge.test.gametest.player;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityTravelToDimensionEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.entity.ChangeEntityWorldEvent;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.test.gametest.player.Clicks;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Tests for the travel of an entity to another dimension on Forge. Forge fires its travel event ahead of a player's
 * teleport, and Sponge posts that event to plugins as a {@link ChangeEntityWorldEvent.Pre}. The plugins that listen at
 * the default order are asked after the mods. Forge reads the outcome from what its bus returns, which is the outcome
 * of Sponge's event, so a plugin's cancellation stops the travel.
 *
 * <p>The test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge. It
 * registers its listeners right before the teleport and removes them right after it.</p>
 */
@GameTestGroup("travel_events")
public final class TravelEventGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";

    // A player is teleported to the nether. Forge fires one travel event. A protection plugin cancels the event that
    // Sponge posts for it, at the default order. The teleport stops there, so the player stays in its level and Sponge
    // posts no event of its own for the travel.
    @GameTest(structure = TravelEventGameTests.EMPTY)
    void cancellingTheTravelEventInSpongeStopsTheTravel(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        final ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger travels = new AtomicInteger();
            final Consumer<EntityTravelToDimensionEvent> travel = event -> {
                if (event.getEntity() == player) {
                    travels.incrementAndGet();
                }
            };
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeEntityWorldEvent.Pre> protection = event -> {
                // Only the first event is cancelled, which is the one of the travel event. A travel that goes on has
                // Sponge post its own event next, and cancelling that one as well would hide a travel event that was
                // not stopped.
                if (asked.getAndIncrement() == 0) {
                    event.setCancelled(true);
                }
            };
            MinecraftForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                EntityTravelToDimensionEvent.class,
                travel
            );
            SpongeGameTests.listen(ChangeEntityWorldEvent.Pre.class, protection);
            final @Nullable ServerPlayer travelled;
            try {
                travelled = player.teleport(
                    new TeleportTransition(
                        nether,
                        player.position(),
                        Vec3.ZERO,
                        0.0F,
                        0.0F,
                        TeleportTransition.DO_NOTHING
                    )
                );
            } finally {
                MinecraftForge.EVENT_BUS.unregister(travel);
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, travels.get(), 1, "number of travel events");
            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            GameTestAssertions.assertTrue(
                helper,
                travelled == null,
                "Expected the cancelled teleport to return no player"
            );
            GameTestAssertions.assertTrue(
                helper,
                player.level() == helper.getLevel(),
                "Expected the player to stay in its level"
            );
            helper.succeed();
        });
    }
}
