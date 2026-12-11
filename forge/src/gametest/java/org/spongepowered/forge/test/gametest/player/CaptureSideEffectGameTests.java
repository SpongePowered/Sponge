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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrafterBlock;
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
import org.spongepowered.common.test.gametest.ItemUseProbe;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.test.gametest.player.InteractSecondaryGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * Tests for what happens in the world while Forge captures the blocks of an item's use. Forge holds the side effects of
 * a captured block back until its place event has passed, but a block can still act on the world itself while it is
 * placed, as a triggered crafter schedules its tick. Sponge keeps what it does and posts it with the placement when the
 * placement stays. When a claim mod cancels the place event, Forge restores its blocks, and Sponge posts only what the
 * world still holds after that.
 *
 * <p>Every test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge facing
 * south. The player is given the items in the test's first tick and clicks in the next one, for the reason that
 * {@link InteractSecondaryGameTests} gives. A test registers its listeners right before its click and removes them
 * right after it. The children of the click's composite event are written down in the order the composite holds them,
 * see {@link #children}. Code that a mod runs inside the use of its item is run by {@link ItemUseProbe} from the head
 * of an axe's use, as in {@link InteractionModGameTests}.</p>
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

    // A claim mod cancels the place event of the bed, and Forge takes both halves back. Since 26.2 the bed's foot no
    // longer updates its neighbors itself, so the updates of this click come from Forge's restore, where taking the
    // head back removes the foot as well. They change nothing, and nothing of the placement is left, so the click has
    // no children.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void cancelledBedPlacementPostsNothing(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BED.red(), 2));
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

    // A crafter that is placed beside a powered block is triggered by its placement, and it schedules its tick while
    // Forge is still capturing. Sponge keeps that tick and posts it with the placement, behind the change that Forge
    // replayed and the update of that change.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void triggeredCrafterTicksWhenThePlacementStays(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(CaptureSideEffectGameTests.BESIDE, Blocks.REDSTONE_BLOCK);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.CRAFTER, 2));
        final BlockPos center = helper.absolutePos(CaptureSideEffectGameTests.CENTER);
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
                    "air -> crafter at (1,1,1)",
                    "notify from (1,1,1)",
                    "tick of crafter at (1,1,1)",
                    "slot 2 crafter -> 1 crafter"
                ),
                "children of the post event in order"
            );
            helper.assertBlockProperty(CaptureSideEffectGameTests.CENTER, CrafterBlock.TRIGGERED, true);
            GameTestAssertions.assertTrue(
                helper,
                helper.getLevel().getBlockTicks().hasScheduledTick(center, Blocks.CRAFTER),
                "Expected the crafter to have its tick scheduled"
            );
            helper.succeed();
        });
    }

    // Since 26.2 no vanilla block updates its neighbors while it is placed, so this test stands in for a mod's block of
    // two halves, as a bed, a coffin or a double chest copied from vanilla's bed. Inside the use of its item, the mod
    // sets both halves, and then it updates the neighbors of the first half and the shapes around it itself, while
    // Forge is still capturing. Forge holds back the updates of the two changes, but not the mod's updates, which reach
    // the water and the observer next to the first half right away, as on plain Forge. Sponge keeps the neighbor update
    // apart until Forge replays the first half, and then posts it as a child of that change, with the water's tick as
    // its child. The shape update has no event of its own, so the observer's tick is posted behind the replay, as the
    // tick of a triggered crafter is. Nothing is posted twice. The water's tick from when it was set is cleared first,
    // since a tick that is already scheduled is not scheduled again.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void updatesThatAModSendsAfterPlacingBothHalvesArePostedWithTheFirstHalf(final GameTestHelper helper) {
        final BlockPos secondHalf = CaptureSideEffectGameTests.BESIDE.south();
        final BlockPos waterSpot = CaptureSideEffectGameTests.BESIDE.north();
        final BlockPos observerSpot = CaptureSideEffectGameTests.BESIDE.above();
        helper.setBlock(CaptureSideEffectGameTests.CENTER, Blocks.OAK_LOG);
        helper.setBlock(waterSpot.below(), Blocks.SMOOTH_STONE);
        helper.setBlock(waterSpot, Blocks.WATER);
        helper.setBlock(
            observerSpot,
            Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.DOWN)
        );
        final BlockPos first = helper.absolutePos(CaptureSideEffectGameTests.BESIDE);
        final BlockPos second = helper.absolutePos(secondHalf);
        final BlockPos water = helper.absolutePos(waterSpot);
        final BlockPos observer = helper.absolutePos(observerSpot);
        helper.getLevel().getFluidTicks().clearArea(new BoundingBox(water));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            final AtomicBoolean capturing = new AtomicBoolean();
            final AtomicBoolean heldBack = new AtomicBoolean();
            final AtomicBoolean reachedAtOnce = new AtomicBoolean();
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> {
                capturing.set(level.captureBlockSnapshots);
                level.setBlock(first, Blocks.GLASS.defaultBlockState(), 3);
                level.setBlock(second, Blocks.GLASS.defaultBlockState(), 3);
                heldBack.set(
                    !level.getFluidTicks().hasScheduledTick(water, Fluids.WATER)
                        && !level.getBlockTicks().hasScheduledTick(observer, Blocks.OBSERVER)
                );
                level.updateNeighborsAt(first, Blocks.AIR);
                Blocks.GLASS.defaultBlockState().updateNeighbourShapes(level, first, 3);
                reachedAtOnce.set(
                    level.getFluidTicks().hasScheduledTick(water, Fluids.WATER)
                        && level.getBlockTicks().hasScheduledTick(observer, Blocks.OBSERVER)
                );
            };
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertTrue(helper, capturing.get(), "Expected the mod's code to run under the capture");
            GameTestAssertions.assertTrue(
                helper,
                heldBack.get(),
                "Expected Forge to hold back the updates of both halves' own changes"
            );
            GameTestAssertions.assertTrue(
                helper,
                reachedAtOnce.get(),
                "Expected the mod's updates to reach the water and the observer inside the use, as on plain Forge"
            );
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of(
                    "air -> glass at (0,1,1)",
                    "air -> glass at (0,1,2)",
                    "oak_log -> stripped_oak_log at (1,1,1)",
                    "notify from (0,1,1)",
                    "tick of water at (0,1,0)",
                    "notify from (0,1,2)",
                    "notify from (1,1,1)",
                    "tick of observer at (0,2,1)",
                    "slot 1 iron_axe -> 1 iron_axe"
                ),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.GLASS, CaptureSideEffectGameTests.BESIDE);
            helper.assertBlockPresent(Blocks.GLASS, secondHalf);
            helper.assertBlockPresent(Blocks.STRIPPED_OAK_LOG, CaptureSideEffectGameTests.CENTER);
            GameTestAssertions.assertTrue(
                helper,
                level.getFluidTicks().hasScheduledTick(water, Fluids.WATER),
                "Expected the water to have its tick scheduled"
            );
            GameTestAssertions.assertTrue(
                helper,
                level.getBlockTicks().hasScheduledTick(observer, Blocks.OBSERVER),
                "Expected the observer to have its tick scheduled"
            );
            helper.succeed();
        });
    }

    // Since 26.2 no vanilla block updates its neighbors or schedules a tick elsewhere while it is placed, so this test
    // stands in for mods that set several blocks at once and then act on them. Inside the use of its item, the mod sets
    // two blocks without updates and updates the neighbors of each itself. Then it schedules a tick for the upper
    // block, and one for water at another spot that no update reaches, as a mod schedules the tick of the fluid around
    // the blocks that it placed. Forge replays the two blocks without updates, so their updates are the mod's own, and
    // Sponge posts each as a child of its block's change. The ticks were scheduled outside of any update, so Sponge
    // keeps them until Forge has replayed its capture, and posts each once behind the replay. The water's tick from
    // when it was set is cleared first, since a tick that is already scheduled is not scheduled again.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void ticksThatAModSchedulesItselfArePostedBehindTheReplay(final GameTestHelper helper) {
        final BlockPos upperSpot = CaptureSideEffectGameTests.BESIDE.above();
        final BlockPos waterSpot = new BlockPos(2, 1, 2);
        helper.setBlock(CaptureSideEffectGameTests.CENTER, Blocks.OAK_LOG);
        helper.setBlock(waterSpot.below(), Blocks.SMOOTH_STONE);
        helper.setBlock(waterSpot, Blocks.WATER);
        final BlockPos lower = helper.absolutePos(CaptureSideEffectGameTests.BESIDE);
        final BlockPos upper = helper.absolutePos(upperSpot);
        final BlockPos water = helper.absolutePos(waterSpot);
        helper.getLevel().getFluidTicks().clearArea(new BoundingBox(water));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            final AtomicBoolean capturing = new AtomicBoolean();
            final AtomicBoolean tickBeforeTheMod = new AtomicBoolean();
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> {
                capturing.set(level.captureBlockSnapshots);
                tickBeforeTheMod.set(level.getFluidTicks().hasScheduledTick(water, Fluids.WATER));
                level.setBlock(lower, Blocks.GLASS.defaultBlockState(), 2);
                level.setBlock(upper, Blocks.GLASS.defaultBlockState(), 2);
                level.updateNeighborsAt(lower, Blocks.GLASS);
                level.updateNeighborsAt(upper, Blocks.GLASS);
                level.scheduleTick(upper, Blocks.GLASS, 1);
                level.scheduleTick(water, Fluids.WATER, Fluids.WATER.getTickDelay(level));
            };
            final AtomicInteger posts = new AtomicInteger();
            final List<String> children = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                children.addAll(CaptureSideEffectGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureSideEffectGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertTrue(helper, capturing.get(), "Expected the mod's code to run under the capture");
            GameTestAssertions.assertFalse(
                helper,
                tickBeforeTheMod.get(),
                "Expected the water to have no tick before the mod scheduled one"
            );
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of(
                    "air -> glass at (0,1,1)",
                    "air -> glass at (0,2,1)",
                    "oak_log -> stripped_oak_log at (1,1,1)",
                    "notify from (0,1,1)",
                    "notify from (0,2,1)",
                    "notify from (1,1,1)",
                    "tick of glass at (0,2,1)",
                    "tick of water at (2,1,2)",
                    "slot 1 iron_axe -> 1 iron_axe"
                ),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.GLASS, CaptureSideEffectGameTests.BESIDE);
            helper.assertBlockPresent(Blocks.GLASS, upperSpot);
            helper.assertBlockPresent(Blocks.STRIPPED_OAK_LOG, CaptureSideEffectGameTests.CENTER);
            GameTestAssertions.assertTrue(
                helper,
                level.getFluidTicks().hasScheduledTick(water, Fluids.WATER),
                "Expected the water to have its tick scheduled"
            );
            helper.succeed();
        });
    }

    // An observer looks at the spot of a bed's foot, and a claim mod cancels the place event of the bed. Since 26.2 the
    // foot no longer updates the shapes of its neighbors itself, so the observer sees nothing while Forge captures. It
    // sees the foot go in Forge's restore, where taking the head back removes the foot as well, and it schedules its
    // tick then. The tick stays scheduled, as on plain Forge, so it is the one thing of the cancelled placement that
    // Sponge posts, and a plugin can still cancel it.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void observerOfACancelledBedStillTicksAndItsTickIsPosted(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(
            CaptureSideEffectGameTests.BESIDE,
            Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.EAST)
        );
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BED.red(), 2));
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

    // Water lies beside the spot of a bed's foot, and a claim mod cancels the place event of the bed. Since 26.2 the
    // foot no longer updates its neighbors itself, so the update that reaches the water comes from Forge's restore,
    // where taking the head back removes the foot as well. The water schedules its tick then, and the tick stays in the
    // world, as on plain Forge. So Sponge posts that update with the tick as its child, and a plugin can still cancel
    // either. The updates that left nothing behind are not posted. The water's tick from when it was set is cleared
    // first, since a tick that is already scheduled is not scheduled again.
    @GameTest(structure = CaptureSideEffectGameTests.EMPTY)
    void waterBesideACancelledBedKeepsItsTickAndTheUpdateIsPosted(final GameTestHelper helper) {
        helper.setBlock(CaptureSideEffectGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(CaptureSideEffectGameTests.BESIDE.below(), Blocks.SMOOTH_STONE);
        helper.setBlock(CaptureSideEffectGameTests.BESIDE, Blocks.WATER);
        final BlockPos beside = helper.absolutePos(CaptureSideEffectGameTests.BESIDE);
        helper.getLevel().getFluidTicks().clearArea(new BoundingBox(beside));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BED.red(), 2));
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
