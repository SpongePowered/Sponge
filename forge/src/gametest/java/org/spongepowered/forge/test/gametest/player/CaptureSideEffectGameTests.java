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

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.level.BlockEvent;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.block.transaction.NotificationTicket;
import org.spongepowered.api.block.transaction.ScheduleUpdateTicket;
import org.spongepowered.api.event.Event;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.block.InteractBlockEvent;
import org.spongepowered.api.event.block.NotifyNeighborBlockEvent;
import org.spongepowered.api.event.block.ScheduleBlockUpdateEvent;
import org.spongepowered.api.event.item.inventory.ChangeInventoryEvent;
import org.spongepowered.api.item.inventory.transaction.SlotTransaction;
import org.spongepowered.api.registry.RegistryTypes;
import org.spongepowered.common.test.gametest.EventRecorder;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.test.gametest.player.InteractSecondaryGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * Tests for what happens in the world while Forge captures the blocks of an item's use. Forge holds the side effects of
 * a captured block back until its place event has passed, but some blocks update their neighbors themselves while they
 * are placed, as a bed does from its foot. Those updates are delivered at once. Sponge posts them with the placement
 * when it stays, as children of the change that they are about. When a claim mod cancels the place event, Forge
 * restores its blocks, and Sponge posts only what the world still holds after that.
 *
 * <p>Every test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge facing
 * south. The player is given the items in the test's first tick and clicks in the next one, for the reason that
 * {@link InteractSecondaryGameTests} gives. A test registers its listeners right before its click and removes them
 * right after it. The children of the click's composite event are written down in the order the composite holds them,
 * see {@link #children}.</p>
 *
 * <p>Forge's event bus posts a multi place event only to the listeners of that event, and not to those of the place
 * event. A listener for place events is therefore registered with both buses.</p>
 */
@GameTestGroup("capture_side_effects")
public final class CaptureSideEffectGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = CaptureSideEffectGameTests.FLOOR.above();
    private static final BlockPos ABOVE = CaptureSideEffectGameTests.CENTER.above();
    private static final BlockPos BED_HEAD = CaptureSideEffectGameTests.CENTER.south();
    private static final BlockPos BESIDE = new BlockPos(0, 1, 1);

    // A bed places its head and then updates the neighbors of its foot itself, while Forge is still capturing. Both
    // updates are posted with the placement, each as a child of the half that it is about.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void bedNotifiesFromBothHalvesWhenThePlacementStays(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.RED_BED, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of(
                    "air -> red_bed at (1,1,1)",
                    "air -> red_bed at (1,1,2)",
                    "notify from (1,1,1)",
                    "notify from (1,1,2)",
                    "slot 2 red_bed -> 1 red_bed"
                ),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.RED_BED, CaptureSideEffectGameTests.CENTER);
            helper.assertBlockPresent(Blocks.RED_BED, CaptureSideEffectGameTests.BED_HEAD);
            helper.succeed();
        });
    }

    // A claim mod cancels the place event of the bed. The update from the foot was delivered by then, but it changed
    // nothing, and Forge takes both halves back. Nothing of the placement is left, so the click has no children.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void cancelledBedPlacementPostsNothing(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.RED_BED, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger claimed = new AtomicInteger();
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> {
                claimed.incrementAndGet();
                return true;
            };
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.FLOOR);
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, claimed.get(), 1, "number of cancelled place events");
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertValueEqual(helper, children, List.of(), "children of the post event in order");
            helper.assertBlockPresent(Blocks.AIR, CaptureSideEffectGameTests.CENTER);
            helper.assertBlockPresent(Blocks.AIR, CaptureSideEffectGameTests.BED_HEAD);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "beds left in hand");
            helper.succeed();
        });
    }

    // A door places its upper half from its lower one. Forge captures both and replays them once its place event has
    // passed, so each half posts its own update as a child of its change.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void doorNotifiesFromBothHalvesWhenThePlacementStays(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.OAK_DOOR, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of(
                    "air -> oak_door at (1,1,1)",
                    "air -> oak_door at (1,2,1)",
                    "notify from (1,1,1)",
                    "notify from (1,2,1)",
                    "slot 2 oak_door -> 1 oak_door"
                ),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.OAK_DOOR, CaptureSideEffectGameTests.CENTER);
            helper.assertBlockPresent(Blocks.OAK_DOOR, CaptureSideEffectGameTests.ABOVE);
            helper.succeed();
        });
    }

    // A claim mod cancels the place event of the door. Forge takes both halves back before anything was notified, so
    // the click has no children and the player keeps the door.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void cancelledDoorPlacementPostsNothing(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.OAK_DOOR, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger claimed = new AtomicInteger();
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> {
                claimed.incrementAndGet();
                return true;
            };
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.FLOOR);
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, claimed.get(), 1, "number of cancelled place events");
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertValueEqual(helper, children, List.of(), "children of the post event in order");
            helper.assertBlockPresent(Blocks.AIR, CaptureSideEffectGameTests.CENTER);
            helper.assertBlockPresent(Blocks.AIR, CaptureSideEffectGameTests.ABOVE);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "doors left in hand");
            helper.succeed();
        });
    }

    // A redstone lamp beside a placed redstone block lights up when the block's update reaches it. Forge delivers that
    // update in its replay, so the lamp's change is a child of the update, as it is on SpongeVanilla. The updates of
    // the block are posted in two events, because the lamp's change is posted right behind the update that made it.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void lampBesideAPlacedRedstoneBlockLightsUp(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(CaptureSideEffectGameTests.BESIDE, Blocks.REDSTONE_LAMP);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.REDSTONE_BLOCK, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of(
                    "air -> redstone_block at (1,1,1)",
                    "notify from (1,1,1)",
                    "redstone_lamp -> redstone_lamp at (0,1,1)",
                    "notify from (1,1,1)",
                    "slot 2 redstone_block -> 1 redstone_block"
                ),
                "children of the post event in order"
            );
            helper.assertBlockProperty(CaptureSideEffectGameTests.BESIDE, RedstoneLampBlock.LIT, true);
            helper.succeed();
        });
    }

    // A claim mod cancels the place event of the redstone block. Forge takes the block back before it updated any
    // neighbor, so the lamp stays dark and the click has no children.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void lampBesideACancelledRedstoneBlockStaysDark(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(CaptureSideEffectGameTests.BESIDE, Blocks.REDSTONE_LAMP);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.REDSTONE_BLOCK, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger claimed = new AtomicInteger();
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> {
                claimed.incrementAndGet();
                return true;
            };
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.FLOOR);
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, claimed.get(), 1, "number of cancelled place events");
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertValueEqual(helper, children, List.of(), "children of the post event in order");
            helper.assertBlockProperty(CaptureSideEffectGameTests.BESIDE, RedstoneLampBlock.LIT, false);
            helper.assertBlockPresent(Blocks.AIR, CaptureSideEffectGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "redstone blocks left in hand"
            );
            helper.succeed();
        });
    }

    // An observer that looks at the spot of a bed's foot sees the foot while Forge is still capturing, because the bed
    // updates the shapes of its neighbors itself, and it schedules its tick then. The tick is posted with the
    // placement, behind the blocks that Forge replayed.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void observerOfABedsFootTicksWhenThePlacementStays(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(
            CaptureSideEffectGameTests.BESIDE,
            Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.EAST)
        );
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.RED_BED, 2));
        final BlockPos beside = helper.absolutePos(CaptureSideEffectGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of(
                    "air -> red_bed at (1,1,1)",
                    "air -> red_bed at (1,1,2)",
                    "notify from (1,1,1)",
                    "notify from (1,1,2)",
                    "tick of observer at (0,1,1)",
                    "slot 2 red_bed -> 1 red_bed"
                ),
                "children of the post event in order"
            );
            GameTestAssertions.assertTrue(
                helper,
                helper.getLevel().getBlockTicks().hasScheduledTick(beside, Blocks.OBSERVER),
                "Expected the observer to have its tick scheduled"
            );
            helper.succeed();
        });
    }

    // A claim mod cancels the place event of that bed. Forge takes both halves back, but the observer has seen the foot
    // and its tick stays scheduled, as on plain Forge. The world keeps that tick, so it is the one thing of the
    // cancelled placement that Sponge posts, and a plugin can still cancel it.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void observerOfACancelledBedStillTicksAndItsTickIsPosted(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(
            CaptureSideEffectGameTests.BESIDE,
            Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.EAST)
        );
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.RED_BED, 2));
        final BlockPos beside = helper.absolutePos(CaptureSideEffectGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger claimed = new AtomicInteger();
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> {
                claimed.incrementAndGet();
                return true;
            };
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.FLOOR);
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, claimed.get(), 1, "number of cancelled place events");
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertTrue(
                helper,
                helper.getLevel().getBlockTicks().hasScheduledTick(beside, Blocks.OBSERVER),
                "Expected the observer to have its tick scheduled, as on plain Forge"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("tick of observer at (0,1,1)"),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.AIR, CaptureSideEffectGameTests.CENTER);
            helper.assertBlockPresent(Blocks.AIR, CaptureSideEffectGameTests.BED_HEAD);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "beds left in hand");
            helper.succeed();
        });
    }

    // Water beside the spot of a bed's foot is told of the foot by the update that the bed sends itself, while Forge is
    // still capturing, and it schedules its tick then. The update is a child of the foot's change, and the tick is a
    // child of the update, so it is posted right behind the updates of the foot. The water's tick from when it was set
    // is cleared first, since a tick that is already scheduled is not scheduled again.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void waterBesideABedsFootTicksWhenThePlacementStays(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(CaptureSideEffectGameTests.BESIDE.below(), Blocks.SMOOTH_STONE);
        helper.setBlock(CaptureSideEffectGameTests.BESIDE, Blocks.WATER);
        final BlockPos beside = helper.absolutePos(CaptureSideEffectGameTests.BESIDE);
        helper.getLevel().getFluidTicks().clearArea(new BoundingBox(beside));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.RED_BED, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of(
                    "air -> red_bed at (1,1,1)",
                    "air -> red_bed at (1,1,2)",
                    "notify from (1,1,1)",
                    "tick of water at (0,1,1)",
                    "notify from (1,1,2)",
                    "slot 2 red_bed -> 1 red_bed"
                ),
                "children of the post event in order"
            );
            GameTestAssertions.assertTrue(
                helper,
                helper.getLevel().getFluidTicks().hasScheduledTick(beside, Fluids.WATER),
                "Expected the water to have its tick scheduled"
            );
            helper.succeed();
        });
    }

    // A claim mod cancels the place event of that bed. Forge takes both halves back, but the water was told of the foot
    // and its tick stays scheduled, as on plain Forge. The update that was delivered has left that tick in the world,
    // so Sponge posts the update with the tick as its child, and a plugin can still cancel either. The updates that
    // left nothing behind are not posted, since the foot that they were about is gone again.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void waterBesideACancelledBedKeepsItsTickAndTheUpdateIsPosted(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(CaptureSideEffectGameTests.BESIDE.below(), Blocks.SMOOTH_STONE);
        helper.setBlock(CaptureSideEffectGameTests.BESIDE, Blocks.WATER);
        final BlockPos beside = helper.absolutePos(CaptureSideEffectGameTests.BESIDE);
        helper.getLevel().getFluidTicks().clearArea(new BoundingBox(beside));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.RED_BED, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger claimed = new AtomicInteger();
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> {
                claimed.incrementAndGet();
                return true;
            };
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.FLOOR);
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, claimed.get(), 1, "number of cancelled place events");
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertTrue(
                helper,
                helper.getLevel().getFluidTicks().hasScheduledTick(beside, Fluids.WATER),
                "Expected the water to have its tick scheduled, as on plain Forge"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("notify from (1,1,1)", "tick of water at (0,1,1)"),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.AIR, CaptureSideEffectGameTests.CENTER);
            helper.assertBlockPresent(Blocks.AIR, CaptureSideEffectGameTests.BED_HEAD);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "beds left in hand");
            helper.succeed();
        });
    }

    // Describes the children of a composite event in order: "air -> red_bed at (1,1,1)" for a block change inside the
    // test, with the position relative to the test, "notify from (1,1,1)" for the neighbor updates that a block sent,
    // "tick of observer at (0,1,1)" for a scheduled block tick, "slot 2 red_bed -> 1 red_bed" for a slot change, and
    // the name of the event for any other child. The block changes of one event are sorted, because the event holds
    // them in no fixed order.
    private static List<String> children(final GameTestHelper helper, final List<Event> children) {
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        final List<String> described = new ArrayList<>();
        for (final Event child : children) {
            if (child instanceof final ChangeBlockEvent.All all) {
                final List<String> changes = new ArrayList<>();
                for (final BlockTransaction transaction : all.transactions()) {
                    final BlockPos pos = VecHelper.toBlockPos(transaction.original().position());
                    if (!helper.getBounds().contains(Vec3.atCenterOf(pos))) {
                        continue;
                    }
                    changes.add(
                        transaction.original().state().type().key(RegistryTypes.BLOCK_TYPE).value()
                            + " -> "
                            + transaction.finalReplacement().state().type().key(RegistryTypes.BLOCK_TYPE).value()
                            + " at " + CaptureSideEffectGameTests.relative(origin, pos)
                    );
                }
                changes.sort(null);
                described.addAll(changes);
            } else if (child instanceof final NotifyNeighborBlockEvent notify) {
                final List<String> sources = new ArrayList<>();
                for (final NotificationTicket ticket : notify.tickets()) {
                    final Vector3i source = ticket.notifierPosition();
                    final String from = "notify from "
                        + CaptureSideEffectGameTests.relative(origin, VecHelper.toBlockPos(source));
                    if (!sources.contains(from)) {
                        sources.add(from);
                    }
                }
                described.addAll(sources);
            } else if (child instanceof final ScheduleBlockUpdateEvent<?> schedule) {
                for (final ScheduleUpdateTicket<?> ticket : schedule.tickets()) {
                    described.add(
                        "tick of " + ticket.block().blockState().type().key(RegistryTypes.BLOCK_TYPE).value()
                            + " at "
                            + CaptureSideEffectGameTests.relative(
                                origin,
                                VecHelper.toBlockPos(ticket.block().blockPosition())
                            )
                    );
                }
            } else if (child instanceof final ChangeInventoryEvent inventory) {
                for (final SlotTransaction slot : inventory.transactions()) {
                    described.add(
                        "slot " + slot.original().quantity()
                            + " " + slot.original().type().key(RegistryTypes.ITEM_TYPE).value()
                            + " -> " + slot.finalReplacement().quantity()
                            + " " + slot.finalReplacement().type().key(RegistryTypes.ITEM_TYPE).value()
                    );
                }
            } else {
                described.add(EventRecorder.apiName(child));
            }
        }
        return described;
    }

    // Writes a position of the level as its position in the test, such as "(1,1,1)"
    private static String relative(final BlockPos origin, final BlockPos pos) {
        final BlockPos relative = pos.subtract(origin);
        return "(" + relative.getX() + "," + relative.getY() + "," + relative.getZ() + ")";
    }
}
