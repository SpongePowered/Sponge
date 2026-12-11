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
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.entity.SpawnEntityEvent;
import org.spongepowered.api.event.item.inventory.ChangeInventoryEvent;
import org.spongepowered.api.event.item.inventory.InteractItemEvent;
import org.spongepowered.api.registry.RegistryTypes;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.test.gametest.player.InteractSecondaryGameTests;
import org.spongepowered.common.util.VecHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Tests for an entity that a mod keeps out of the level by cancelling NeoForge's join event. NeoForge fires that event
 * when the entity is added, which is after Sponge has asked its plugins with the pre event. The entity never spawns
 * then, so Sponge posts no spawn for it. An item that was used to spawn it stays used, as on plain NeoForge.
 *
 * <p>Every test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge facing
 * south. The player is given the items in the test's first tick and clicks in the next one, for the reason that
 * {@link InteractSecondaryGameTests} gives. A test registers its listeners right before its click and removes them
 * right after it.</p>
 */
@GameTestGroup("cancelled_join")
public final class CancelledJoinGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = CancelledJoinGameTests.FLOOR.above();

    // A mod keeps the item of a broken dandelion out of the level. Plain NeoForge breaks the dandelion and drops
    // nothing. The change of the dandelion is posted, which shows that the events of the click were thrown, and no
    // spawn is.
    @GameTest(structure = CancelledJoinGameTests.EMPTY)
    void dropThatAModKeepsOutOfTheLevelIsNotPosted(final GameTestHelper helper) {
        helper.setBlock(CancelledJoinGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(CancelledJoinGameTests.CENTER, Blocks.DANDELION);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        final BlockPos center = helper.absolutePos(CancelledJoinGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger keptOut = new AtomicInteger();
            final Consumer<EntityJoinLevelEvent> filter = event -> {
                if (event.getEntity() instanceof ItemEntity && event.getEntity().blockPosition().equals(center)) {
                    event.setCanceled(true);
                    keptOut.incrementAndGet();
                }
            };
            final AtomicInteger changes = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> breaks = event -> {
                if (event.transactions()
                    .stream()
                    .anyMatch(change -> change.original().position().equals(VecHelper.toVector3i(center)))
                ) {
                    changes.incrementAndGet();
                }
            };
            final List<String> spawned = new ArrayList<>();
            final EventListener<SpawnEntityEvent> spawns = event -> event.entities().forEach(
                entity -> spawned.add(entity.type().key(RegistryTypes.ENTITY_TYPE).value())
            );
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityJoinLevelEvent.class, filter);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, breaks);
            SpongeGameTests.listen(SpawnEntityEvent.class, spawns);
            try {
                // A dandelion breaks at once, so the left click that starts breaking it also breaks it
                Clicks.leftClickBlock(helper, player, CancelledJoinGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(filter);
                Sponge.eventManager().unregisterListeners(breaks);
                Sponge.eventManager().unregisterListeners(spawns);
            }

            GameTestAssertions.assertValueEqual(helper, keptOut.get(), 1, "number of items that the mod kept out");
            GameTestAssertions.assertValueEqual(
                helper,
                changes.get(),
                1,
                "number of Sponge change events for the dandelion"
            );
            GameTestAssertions.assertValueEqual(helper, spawned, List.of(), "entities of Sponge's spawn events");
            helper.assertBlockPresent(Blocks.AIR, CancelledJoinGameTests.CENTER);
            helper.assertItemEntityNotPresent(Items.DANDELION, CancelledJoinGameTests.CENTER, 2.0);
            helper.succeed();
        });
    }

    // A mod keeps a thrown snowball out of the level. Plain NeoForge still takes the snowball from the hand, and so
    // does Sponge, because a mod that puts an entity of its own in the snowball's place would leave the player with
    // both otherwise. Sponge posts no spawn, and it posts the slot change of the used snowball.
    @GameTest(structure = CancelledJoinGameTests.EMPTY)
    void snowballThatAModKeepsOutOfTheLevelIsStillUsed(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger keptOut = new AtomicInteger();
            final Consumer<EntityJoinLevelEvent> filter = event -> {
                if (event.getEntity() instanceof final Snowball snowball && snowball.getOwner() == player) {
                    event.setCanceled(true);
                    keptOut.incrementAndGet();
                }
            };
            final AtomicInteger posts = new AtomicInteger();
            final EventListener<InteractItemEvent.Secondary.Post> post = event -> posts.incrementAndGet();
            final List<String> spawned = new ArrayList<>();
            final EventListener<SpawnEntityEvent> spawns = event -> event.entities().forEach(
                entity -> spawned.add(entity.type().key(RegistryTypes.ENTITY_TYPE).value())
            );
            final AtomicInteger slotChanges = new AtomicInteger();
            final EventListener<ChangeInventoryEvent> slots = event -> slotChanges.incrementAndGet();
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityJoinLevelEvent.class, filter);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(SpawnEntityEvent.class, spawns);
            SpongeGameTests.listen(ChangeInventoryEvent.class, slots);
            try {
                // The player throws while looking straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                NeoForge.EVENT_BUS.unregister(filter);
                Sponge.eventManager().unregisterListeners(post);
                Sponge.eventManager().unregisterListeners(spawns);
                Sponge.eventManager().unregisterListeners(slots);
            }

            GameTestAssertions.assertValueEqual(helper, keptOut.get(), 1, "number of snowballs that the mod kept out");
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertValueEqual(helper, spawned, List.of(), "entities of Sponge's spawn events");
            GameTestAssertions.assertValueEqual(helper, slotChanges.get(), 1, "number of posted inventory changes");
            GameTestAssertions.assertValueEqual(
                helper,
                helper.getLevel().getEntitiesOfClass(Snowball.class, helper.getBounds().inflate(8.0)).size(),
                0,
                "number of snowballs in the level"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                1,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }
}
