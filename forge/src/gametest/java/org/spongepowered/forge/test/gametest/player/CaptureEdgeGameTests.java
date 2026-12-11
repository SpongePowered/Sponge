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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.level.BlockEvent;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.event.Event;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.block.InteractBlockEvent;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.ItemUseProbe;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.test.gametest.player.InteractSecondaryGameTests;
import org.spongepowered.common.util.VecHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Tests for the edges of the capture that Forge runs around the use of an item: a mod that edits the list of captured
 * snapshots, an item that is used inside a capture of a mod's own, a use that throws, and a block with a block entity.
 * Each test names the plain Forge result and asserts it, and asserts what Sponge posts for it. A use that throws is the
 * one case where Sponge does not leave the capture as plain Forge does.
 *
 * <p>Code that a mod runs inside the use of its item is run by {@link ItemUseProbe} from the head of an axe's use, as
 * in {@link InteractionModGameTests}. Every test uses the empty 3x3x3 structure, with the player of {@link Clicks}
 * standing at its north edge facing south. The player is given the items in the test's first tick and clicks in the
 * next one, for the reason that {@link InteractSecondaryGameTests} gives. A test registers its listeners right before
 * its click and removes them right after it.</p>
 *
 * <p>Forge's event bus posts a multi place event only to the listeners of that event, and not to those of the place
 * event. A listener for place events is therefore registered with both buses.</p>
 */
@GameTestGroup("capture_edges")
public final class CaptureEdgeGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = CaptureEdgeGameTests.FLOOR.above();
    private static final BlockPos BESIDE = new BlockPos(0, 1, 1);
    private static final BlockPos BLOCK_ENTITY = new BlockPos(2, 1, 2);

    // A mod tries to keep a block out of the replay by removing its snapshot from the level's list in its place event
    // listener. Plain Forge has moved the snapshots to a list of its own by then, so nothing is removed and the block
    // is replayed. Sponge logs the placement as any other.
    @GameTest(structure = CaptureEdgeGameTests.EMPTY)
    void snapshotRemovedInAPlaceEventListenerIsStillReplayed(final GameTestHelper helper) {
        helper.setBlock(CaptureEdgeGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            final List<Boolean> removals = new ArrayList<>();
            final Consumer<BlockEvent.EntityPlaceEvent> editor = event -> removals.add(
                level.capturedBlockSnapshots.remove(event.getBlockSnapshot())
            );
            final List<String> changes = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> changes.addAll(
                CaptureEdgeGameTests.blockChangesAmongChildren(event)
            );
            final var editorRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(editor);
            final Consumer<BlockEvent.EntityMultiPlaceEvent> multiEditor = editor::accept;
            final var multiEditorRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiEditor);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureEdgeGameTests.FLOOR);
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(editorRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiEditorRegistration);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                removals,
                List.of(false),
                "snapshots that the listener could remove"
            );
            helper.assertBlockPresent(Blocks.STONE, CaptureEdgeGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                changes,
                List.of("air -> stone"),
                "block changes among the children of the click"
            );
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "stone left in hand");
            helper.succeed();
        });
    }

    // A mod's item changes a block inside its use and takes the snapshot of that block out of the level's list, so that
    // Forge neither reports nor rolls it back. Plain Forge fires one place event for the stripped log alone and never
    // runs the side effects of the mod's block. Sponge logs that block with the click once the hook returns.
    @GameTest(structure = CaptureEdgeGameTests.EMPTY)
    void snapshotRemovedInsideAnItemUseStaysOutOfThePlaceEvent(final GameTestHelper helper) {
        helper.setBlock(CaptureEdgeGameTests.CENTER, Blocks.OAK_LOG);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        final BlockPos beside = helper.absolutePos(CaptureEdgeGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            final AtomicBoolean removed = new AtomicBoolean();
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> {
                level.setBlock(beside, Blocks.GLASS.defaultBlockState(), 3);
                removed.set(level.capturedBlockSnapshots.removeIf(snapshot -> snapshot.getPos().equals(beside)));
            };
            final List<String> placeEvents = new ArrayList<>();
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> {
                final String multi = event instanceof BlockEvent.EntityMultiPlaceEvent ? "multi " : "";
                final String block = BuiltInRegistries.BLOCK.getKey(event.getPlacedBlock().getBlock()).getPath();
                placeEvents.add(multi + block + " at (" + event.getPos().subtract(origin).toShortString() + ")");
            };
            final List<String> changes = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> changes.addAll(
                CaptureEdgeGameTests.blockChangesAmongChildren(event)
            );
            final var placesRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(places);
            final Consumer<BlockEvent.EntityMultiPlaceEvent> multiPlaces = places::accept;
            final var multiPlacesRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiPlaces);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureEdgeGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
                BlockEvent.EntityPlaceEvent.BUS.removeListener(placesRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiPlacesRegistration);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertTrue(helper, removed.get(), "Expected the mod to find its snapshot in the list");
            GameTestAssertions.assertValueEqual(
                helper,
                placeEvents,
                List.of("stripped_oak_log at (1, 1, 1)"),
                "place events"
            );
            helper.assertBlockPresent(Blocks.GLASS, CaptureEdgeGameTests.BESIDE);
            helper.assertBlockPresent(Blocks.STRIPPED_OAK_LOG, CaptureEdgeGameTests.CENTER);
            // One event holds its changes in no fixed order
            changes.sort(null);
            GameTestAssertions.assertValueEqual(
                helper,
                changes,
                List.of("air -> glass", "oak_log -> stripped_oak_log"),
                "block changes among the children of the click"
            );
            helper.succeed();
        });
    }

    // A mod's block entity captures its own changes in its tick and has the mod's fake player use an item while the
    // capture is on. Plain Forge runs its hook around that use on the same switch and the same list. The hook fires one
    // multi place event for the block that the block entity set and the item's block, replays both, and leaves the
    // capture off and the list empty, which ends the capture of the block entity too. Sponge logs both blocks when
    // Forge replays them.
    @GameTest(structure = CaptureEdgeGameTests.EMPTY)
    void itemUseInsideAModsOwnCaptureEndsThatCapture(final GameTestHelper helper) {
        helper.setBlock(CaptureEdgeGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(CaptureEdgeGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer fakePlayer = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        final BlockPos floor = helper.absolutePos(CaptureEdgeGameTests.FLOOR);
        final BlockPos beside = helper.absolutePos(CaptureEdgeGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            final List<String> placeEvents = new ArrayList<>();
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> {
                final String multi = event instanceof BlockEvent.EntityMultiPlaceEvent ? "multi " : "";
                final String block = BuiltInRegistries.BLOCK.getKey(event.getPlacedBlock().getBlock()).getPath();
                placeEvents.add(multi + block + " at (" + event.getPos().subtract(origin).toShortString() + ")");
            };
            final List<String> changes = new ArrayList<>();
            final EventListener<ChangeBlockEvent.All> logged = event -> {
                for (final BlockTransaction transaction : event.transactions()) {
                    final BlockPos pos = VecHelper.toBlockPos(transaction.original().position());
                    if (pos.equals(beside) || pos.equals(floor.above())) {
                        final BlockState original = (BlockState) (Object) transaction.original().state();
                        final BlockState replacement = (BlockState) (Object) transaction.finalReplacement().state();
                        changes.add(BuiltInRegistries.BLOCK.getKey(original.getBlock()).getPath()
                            + " -> " + BuiltInRegistries.BLOCK.getKey(replacement.getBlock()).getPath());
                    }
                }
            };
            final var placesRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(places);
            final Consumer<BlockEvent.EntityMultiPlaceEvent> multiPlaces = places::accept;
            final var multiPlacesRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiPlaces);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, logged);
            final AtomicReference<Boolean> capturingAfterTheUse = new AtomicReference<>();
            final AtomicInteger capturedAfterTheUse = new AtomicInteger();
            try {
                // Runs the mod's code inside the tick of the beacon's block entity
                final BlockEntity beacon = helper.getBlockEntity(CaptureEdgeGameTests.BLOCK_ENTITY, BlockEntity.class);
                TrackingUtil.tickTileEntity(beacon, () -> {
                    level.captureBlockSnapshots = true;
                    try {
                        level.setBlock(beside, Blocks.GLASS.defaultBlockState(), 3);
                        fakePlayer.getMainHandItem().useOn(new UseOnContext(
                            fakePlayer,
                            InteractionHand.MAIN_HAND,
                            new BlockHitResult(Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0), Direction.UP, floor, false)
                        ));
                        capturingAfterTheUse.set(level.captureBlockSnapshots);
                        capturedAfterTheUse.set(level.capturedBlockSnapshots.size());
                    } finally {
                        // Turns a leaked capture off again, since every later test in the batch shares the level
                        level.captureBlockSnapshots = false;
                        level.capturedBlockSnapshots.clear();
                    }
                });
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(placesRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiPlacesRegistration);
                Sponge.eventManager().unregisterListeners(logged);
            }

            // The tick swallows what its body throws, and runs nothing when the block entity does not tick
            GameTestAssertions.assertTrue(
                helper,
                capturingAfterTheUse.get() != null,
                "Expected the beacon's tick to run the use"
            );
            GameTestAssertions.assertFalse(
                helper,
                capturingAfterTheUse.get(),
                "Expected the capture to be off after the item's use"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                capturedAfterTheUse.get(),
                0,
                "snapshots left in the list after the item's use"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                placeEvents,
                List.of("multi glass at (0, 1, 1)"),
                "place events"
            );
            helper.assertBlockPresent(Blocks.GLASS, CaptureEdgeGameTests.BESIDE);
            helper.assertBlockPresent(Blocks.STONE, CaptureEdgeGameTests.CENTER);
            // One event holds its changes in no fixed order
            changes.sort(null);
            GameTestAssertions.assertValueEqual(
                helper,
                changes,
                List.of("air -> glass", "air -> stone"),
                "changes Sponge logged"
            );
            helper.succeed();
        });
    }

    // The use of a mod's item changes a block and then throws. Plain Forge has no cleanup in its hook, so its capture
    // would stay on and take in every later block change of the level. Sponge turns the capture off again and takes
    // the snapshot of the failed use out of the list. The block stays without its side effects, as Forge leaves the
    // block of a use that fails, and Sponge logs it with the click. The exception reaches whoever made the click, and
    // the next click is tracked as usual.
    @GameTest(structure = CaptureEdgeGameTests.EMPTY)
    void itemUseThatThrowsLeavesTheCaptureOff(final GameTestHelper helper) {
        helper.setBlock(CaptureEdgeGameTests.CENTER, Blocks.OAK_LOG);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos beside = helper.absolutePos(CaptureEdgeGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> {
                level.setBlock(beside, Blocks.GLASS.defaultBlockState(), 3);
                throw new IllegalStateException("thrown by the test");
            };
            final List<String> changesBeside = new ArrayList<>();
            final EventListener<ChangeBlockEvent.All> logged = event -> {
                for (final BlockTransaction transaction : event.transactions()) {
                    if (transaction.original().position().equals(VecHelper.toVector3i(beside))) {
                        final BlockState original = (BlockState) (Object) transaction.original().state();
                        final BlockState replacement = (BlockState) (Object) transaction.finalReplacement().state();
                        changesBeside.add(BuiltInRegistries.BLOCK.getKey(original.getBlock()).getPath()
                            + " -> " + BuiltInRegistries.BLOCK.getKey(replacement.getBlock()).getPath());
                    }
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, logged);
            final AtomicReference<String> thrown = new AtomicReference<>();
            final boolean capturingAfter;
            final int capturedAfter;
            try {
                Clicks.rightClickTopOf(helper, player, CaptureEdgeGameTests.CENTER);
            } catch (final IllegalStateException e) {
                thrown.set(e.getMessage());
            } finally {
                ItemUseProbe.insideAxeUse = null;
                Sponge.eventManager().unregisterListeners(logged);
                capturingAfter = level.captureBlockSnapshots;
                capturedAfter = level.capturedBlockSnapshots.size();
                // Turns a leaked capture off again, since every later test in the batch shares the level
                level.captureBlockSnapshots = false;
                level.capturedBlockSnapshots.clear();
            }
            final List<String> control = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> control.addAll(
                CaptureEdgeGameTests.blockChangesAmongChildren(event)
            );
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureEdgeGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                thrown.get(),
                "thrown by the test",
                "exception that reached the click"
            );
            GameTestAssertions.assertFalse(
                helper,
                capturingAfter,
                "Expected the capture to be off after the use that threw"
            );
            GameTestAssertions.assertValueEqual(helper, capturedAfter, 0, "snapshots left in the list");
            helper.assertBlockPresent(Blocks.GLASS, CaptureEdgeGameTests.BESIDE);
            GameTestAssertions.assertValueEqual(
                helper,
                changesBeside,
                List.of("air -> glass"),
                "changes Sponge logged for the block"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                control,
                List.of("oak_log -> stripped_oak_log"),
                "block changes among the children of the next click"
            );
            helper.succeed();
        });
    }

    // A mod's block entity captures its own changes in its tick and has the mod's fake player use a mod's item while
    // the capture is on. The use changes a block and then throws, and the block entity catches the exception. Sponge
    // puts the capture back to what it was before the use, which is on, and takes only the snapshot of the failed use
    // out of the list. So the capture of the block entity goes on with the snapshot of the block that the block entity
    // set. Both blocks stay, and Sponge logs both once the block entity has ended its capture, which is when the phase
    // of the test's tick closes here.
    @GameTest(structure = CaptureEdgeGameTests.EMPTY)
    void itemUseThatThrowsInsideAModsOwnCaptureLeavesThatCaptureOn(final GameTestHelper helper) {
        helper.setBlock(CaptureEdgeGameTests.CENTER, Blocks.OAK_LOG);
        helper.setBlock(CaptureEdgeGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer fakePlayer = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos center = helper.absolutePos(CaptureEdgeGameTests.CENTER);
        final BlockPos beside = helper.absolutePos(CaptureEdgeGameTests.BESIDE);
        final BlockPos aboveBeside = beside.above();
        final BlockHitResult topOfTheLog = new BlockHitResult(
            Vec3.atCenterOf(center).add(0.0, 0.5, 0.0),
            Direction.UP,
            center,
            false
        );
        final List<String> changes = new ArrayList<>();
        final EventListener<ChangeBlockEvent.All> logged = event -> {
            for (final BlockTransaction transaction : event.transactions()) {
                final BlockPos pos = VecHelper.toBlockPos(transaction.original().position());
                if (pos.equals(beside) || pos.equals(aboveBeside)) {
                    final BlockState original = (BlockState) (Object) transaction.original().state();
                    final BlockState replacement = (BlockState) (Object) transaction.finalReplacement().state();
                    changes.add(BuiltInRegistries.BLOCK.getKey(original.getBlock()).getPath()
                        + " -> " + BuiltInRegistries.BLOCK.getKey(replacement.getBlock()).getPath());
                }
            }
        };
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> {
                level.setBlock(aboveBeside, Blocks.STONE.defaultBlockState(), 3);
                throw new IllegalStateException("thrown by the test");
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, logged);
            final AtomicReference<String> thrown = new AtomicReference<>();
            final AtomicReference<Boolean> capturingAfterTheUse = new AtomicReference<>();
            final List<BlockPos> capturedAfterTheUse = new ArrayList<>();
            try {
                // Runs the mod's code inside the tick of the beacon's block entity
                final BlockEntity beacon = helper.getBlockEntity(CaptureEdgeGameTests.BLOCK_ENTITY, BlockEntity.class);
                TrackingUtil.tickTileEntity(beacon, () -> {
                    level.captureBlockSnapshots = true;
                    try {
                        level.setBlock(beside, Blocks.GLASS.defaultBlockState(), 3);
                        try {
                            fakePlayer.getMainHandItem().useOn(new UseOnContext(
                                fakePlayer,
                                InteractionHand.MAIN_HAND,
                                topOfTheLog
                            ));
                        } catch (final IllegalStateException e) {
                            thrown.set(e.getMessage());
                        }
                        capturingAfterTheUse.set(level.captureBlockSnapshots);
                        level.capturedBlockSnapshots.forEach(snapshot -> capturedAfterTheUse.add(snapshot.getPos()));
                    } finally {
                        // The block entity ends its capture and keeps its block
                        level.captureBlockSnapshots = false;
                        level.capturedBlockSnapshots.clear();
                    }
                });
            } finally {
                ItemUseProbe.insideAxeUse = null;
            }

            // The tick swallows what its body throws, and runs nothing when the block entity does not tick
            GameTestAssertions.assertTrue(
                helper,
                capturingAfterTheUse.get() != null,
                "Expected the beacon's tick to run the use"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                thrown.get(),
                "thrown by the test",
                "exception that reached the block entity"
            );
            GameTestAssertions.assertTrue(
                helper,
                capturingAfterTheUse.get(),
                "Expected the block entity's capture to be on after the use"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                capturedAfterTheUse,
                List.of(beside),
                "positions of the snapshots left in the list"
            );
            helper.assertBlockPresent(Blocks.GLASS, CaptureEdgeGameTests.BESIDE);
            helper.assertBlockPresent(Blocks.STONE, CaptureEdgeGameTests.BESIDE.above());
            helper.assertBlockPresent(Blocks.OAK_LOG, CaptureEdgeGameTests.CENTER);
        });
        helper.runAfterDelay(2, () -> {
            Sponge.eventManager().unregisterListeners(logged);
            // One event holds its changes in no fixed order
            changes.sort(null);
            GameTestAssertions.assertValueEqual(
                helper,
                changes,
                List.of("air -> glass", "air -> stone"),
                "changes Sponge logged"
            );
            helper.succeed();
        });
    }

    // A sign is a block with a block entity, and its item opens the editor from inside the use. Plain Forge captures
    // the sign like any block and replays it once its place event has passed.
    @GameTest(structure = CaptureEdgeGameTests.EMPTY)
    void placingASignPostsItsChange(final GameTestHelper helper) {
        helper.setBlock(CaptureEdgeGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.OAK_SIGN, 2));
        final BlockPos center = helper.absolutePos(CaptureEdgeGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger placeEvents = new AtomicInteger();
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> placeEvents.incrementAndGet();
            final List<String> changes = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> changes.addAll(
                CaptureEdgeGameTests.blockChangesAmongChildren(event)
            );
            final var placesRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(places);
            final Consumer<BlockEvent.EntityMultiPlaceEvent> multiPlaces = places::accept;
            final var multiPlacesRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiPlaces);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureEdgeGameTests.FLOOR);
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(placesRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiPlacesRegistration);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, placeEvents.get(), 1, "number of place events");
            helper.assertBlockPresent(Blocks.OAK_SIGN, CaptureEdgeGameTests.CENTER);
            GameTestAssertions.assertTrue(
                helper,
                helper.getLevel().getBlockEntity(center) instanceof SignBlockEntity,
                "Expected the sign to have its block entity"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                changes,
                List.of("air -> oak_sign"),
                "block changes among the children of the click"
            );
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "signs left in hand");
            helper.succeed();
        });
    }

    // A claim mod cancels the place event of the sign. Plain Forge takes the sign and its block entity back, and the
    // player keeps the sign item. Sponge posts no change for the sign.
    @GameTest(structure = CaptureEdgeGameTests.EMPTY)
    void cancelledSignPlacementLeavesNoSign(final GameTestHelper helper) {
        helper.setBlock(CaptureEdgeGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.OAK_SIGN, 2));
        final BlockPos center = helper.absolutePos(CaptureEdgeGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger claimed = new AtomicInteger();
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> {
                claimed.incrementAndGet();
                return true;
            };
            final AtomicInteger posts = new AtomicInteger();
            final List<String> changes = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> {
                posts.incrementAndGet();
                changes.addAll(CaptureEdgeGameTests.blockChangesAmongChildren(event));
            };
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, CaptureEdgeGameTests.FLOOR);
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, claimed.get(), 1, "number of cancelled place events");
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            helper.assertBlockPresent(Blocks.AIR, CaptureEdgeGameTests.CENTER);
            GameTestAssertions.assertTrue(
                helper,
                helper.getLevel().getBlockEntity(center) == null,
                "Expected the block entity of the sign to be gone"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                changes,
                List.of(),
                "block changes among the children of the click"
            );
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "signs left in hand");
            helper.succeed();
        });
    }

    // Lists the block changes among the children of a click's composite event, each as its original block and the block
    // that it ended as, such as "air -> glass"
    private static List<String> blockChangesAmongChildren(final InteractBlockEvent.Secondary.Post event) {
        final List<String> changes = new ArrayList<>();
        for (final Event child : event.children()) {
            if (!(child instanceof final ChangeBlockEvent.All all)) {
                continue;
            }
            for (final BlockTransaction transaction : all.transactions()) {
                final BlockState original = (BlockState) (Object) transaction.original().state();
                final BlockState replacement = (BlockState) (Object) transaction.finalReplacement().state();
                changes.add(BuiltInRegistries.BLOCK.getKey(original.getBlock()).getPath()
                    + " -> " + BuiltInRegistries.BLOCK.getKey(replacement.getBlock()).getPath());
            }
        }
        return changes;
    }
}
