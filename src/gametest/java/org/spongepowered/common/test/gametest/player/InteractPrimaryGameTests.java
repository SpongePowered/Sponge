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
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.Cause;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tests that a player's break of a block asks plugins before anything changes. A break posts one
 * {@link ChangeBlockEvent.Pre} for the block ahead of the change, with the player as its source, and one
 * {@link ChangeBlockEvent.All} once the block is gone. Cancelling the pre event stops the break there, so the block,
 * its drops and the held item stay as they were.
 *
 * <p>Every test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge facing
 * south, and breaks the block at its center. That block is grass in every test but the creative one. Grass breaks at
 * once, so the left click that starts breaking it also breaks it. The player is given the items in the test's first
 * tick and clicks in the next one, for the reason that {@link InteractSecondaryGameTests} gives. A test registers its
 * listeners right before its click and removes them right after it.</p>
 */
@GameTestGroup("interact_primary")
public final class InteractPrimaryGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = InteractPrimaryGameTests.FLOOR.above();

    // Vanilla removes the grass. Sponge posts one pre event before that and one change after it, and names the player
    // as the source of the pre event.
    @GameTest(structure = InteractPrimaryGameTests.EMPTY)
    void breakingABlockPostsOnePreAndOneChange(final GameTestHelper helper) {
        helper.setBlock(InteractPrimaryGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(InteractPrimaryGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        final Vector3i grass = VecHelper.toVector3i(helper.absolutePos(InteractPrimaryGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<String> events = new ArrayList<>();
            final List<Cause> preCauses = new ArrayList<>();
            final EventListener<ChangeBlockEvent.Pre> pres = event -> {
                if (event.locations().stream().anyMatch(location -> location.blockPosition().equals(grass))) {
                    events.add("pre");
                    preCauses.add(event.cause());
                }
            };
            final EventListener<ChangeBlockEvent.All> changes = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(grass))) {
                    events.add("change");
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.Pre.class, pres);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, changes);
            try {
                Clicks.leftClickBlock(helper, player, InteractPrimaryGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(pres);
                Sponge.eventManager().unregisterListeners(changes);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                events,
                List.of("pre", "change"),
                "events for the grass in order"
            );
            // A plugin tells the pre event of a break from the others by its source and by the player break context
            GameTestAssertions.assertValueEqual(helper, preCauses.get(0).root(), player, "source of the pre event");
            GameTestAssertions.assertTrue(
                helper,
                preCauses.get(0).context().containsKey(EventContextKeys.PLAYER_BREAK),
                "Expected the pre event to be marked as a player's break"
            );
            helper.assertBlockPresent(Blocks.AIR, InteractPrimaryGameTests.CENTER);
            helper.succeed();
        });
    }

    // A creative player breaks any block with the click that starts the break. That break goes another way through
    // vanilla and posts the same two events.
    @GameTest(structure = InteractPrimaryGameTests.EMPTY)
    void breakingABlockInCreativePostsOnePreAndOneChange(final GameTestHelper helper) {
        helper.setBlock(InteractPrimaryGameTests.CENTER, Blocks.STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        player.setGameMode(GameType.CREATIVE);
        final Vector3i stone = VecHelper.toVector3i(helper.absolutePos(InteractPrimaryGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<String> events = new ArrayList<>();
            final EventListener<ChangeBlockEvent.Pre> pres = event -> {
                if (event.locations().stream().anyMatch(location -> location.blockPosition().equals(stone))) {
                    events.add("pre");
                }
            };
            final EventListener<ChangeBlockEvent.All> changes = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(stone))) {
                    events.add("change");
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.Pre.class, pres);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, changes);
            try {
                Clicks.leftClickBlock(helper, player, InteractPrimaryGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(pres);
                Sponge.eventManager().unregisterListeners(changes);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                events,
                List.of("pre", "change"),
                "events for the stone in order"
            );
            helper.assertBlockPresent(Blocks.AIR, InteractPrimaryGameTests.CENTER);
            helper.succeed();
        });
    }

    // A protection plugin that cancels the change of the break is asked once and keeps the grass
    @GameTest(structure = InteractPrimaryGameTests.EMPTY)
    void cancellingTheChangeOfABreakKeepsTheBlock(final GameTestHelper helper) {
        helper.setBlock(InteractPrimaryGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(InteractPrimaryGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        final Vector3i grass = VecHelper.toVector3i(helper.absolutePos(InteractPrimaryGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger asked = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(grass))) {
                    asked.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.leftClickBlock(helper, player, InteractPrimaryGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, asked.get(), 1, "number of times the plugin was asked");
            helper.assertBlockPresent(Blocks.SHORT_GRASS, InteractPrimaryGameTests.CENTER);
            helper.succeed();
        });
    }

    // A protection plugin cancels the pre event of the first break, so the grass stays, nothing drops and the shears
    // are not worn. The second break is let through as the control, and it shows what the first one would have posted
    // and dropped. The player holds shears because grass only drops for sure when it is cut with them.
    @GameTest(structure = InteractPrimaryGameTests.EMPTY)
    void cancellingThePreOfABreakKeepsTheBlock(final GameTestHelper helper) {
        helper.setBlock(InteractPrimaryGameTests.FLOOR, Blocks.DIRT);
        helper.setBlock(InteractPrimaryGameTests.CENTER, Blocks.SHORT_GRASS);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SHEARS));
        final Vector3i grass = VecHelper.toVector3i(helper.absolutePos(InteractPrimaryGameTests.CENTER));
        helper.runAfterDelay(1, () -> {
            final List<String> events = new ArrayList<>();
            // Cancels the first break of the grass and lets every later one through
            final EventListener<ChangeBlockEvent.Pre> protection = event -> {
                if (event.locations().stream().anyMatch(location -> location.blockPosition().equals(grass))) {
                    if (!events.contains("pre")) {
                        event.setCancelled(true);
                    }
                    events.add("pre");
                }
            };
            final EventListener<ChangeBlockEvent.All> changes = event -> {
                if (event.transactions().stream().anyMatch(change -> change.original().position().equals(grass))) {
                    events.add("change");
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.Pre.class, protection);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, changes);
            try {
                Clicks.leftClickBlock(helper, player, InteractPrimaryGameTests.CENTER);
                helper.assertBlockPresent(Blocks.SHORT_GRASS, InteractPrimaryGameTests.CENTER);
                helper.assertItemEntityNotPresent(Items.SHORT_GRASS);
                GameTestAssertions.assertValueEqual(
                    helper,
                    player.getMainHandItem().getDamageValue(),
                    0,
                    "shears damage after the cancelled break"
                );
                Clicks.leftClickBlock(helper, player, InteractPrimaryGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
                Sponge.eventManager().unregisterListeners(changes);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                events,
                List.of("pre", "pre", "change"),
                "events for the grass in order"
            );
            helper.assertBlockPresent(Blocks.AIR, InteractPrimaryGameTests.CENTER);
            helper.assertItemEntityCountIs(Items.SHORT_GRASS, InteractPrimaryGameTests.CENTER, 1.0, 1);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "shears damage");
            helper.succeed();
        });
    }
}
