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
package org.spongepowered.neoforge.test.gametest.block;

import com.google.common.collect.Lists;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.test.gametest.BlockChangeTrace;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * How Sponge treats NeoForge's block snapshot capture. A mod that turns the capture on owns the changes it captures:
 * they fill its list and hold back their side effects as NeoForge does. Sponge keeps the world from before the capture,
 * so a simulation that the mod restores leaves nothing in Sponge's events, while whatever the mod leaves changed, kept
 * or missed by its restore, is logged from before the capture. Everything else stays tracked. An item used by a player
 * is logged by Sponge as on SpongeVanilla, and NeoForge's place events are fired from the logged changes, so a
 * cancelled place event restores them.
 *
 * <p>Every test uses the empty 3x3x3 structure. The player stands at its north edge facing south and places onto a
 * floor block below the center.</p>
 */
@GameTestGroup("snapshot_capture")
public final class SnapshotCaptureGameTests {

    private static final BlockPos CENTER = new BlockPos(1, 1, 1);
    private static final BlockPos ABOVE = SnapshotCaptureGameTests.CENTER.above();
    private static final BlockPos BESIDE = new BlockPos(0, 1, 1);
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    // A bed placed at the center facing south has its head here
    private static final BlockPos BED_HEAD = SnapshotCaptureGameTests.CENTER.south();

    // A capture that the mod keeps is logged from before the capture once the tick's changes are processed
    @GameTest
    void modCaptureFillsTheListAndIsLoggedWhenKept(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final BlockPos center = helper.absolutePos(SnapshotCaptureGameTests.CENTER);
        final SpongeChanges changes = SpongeChanges.at(helper, SnapshotCaptureGameTests.CENTER);

        final List<String> calls;
        level.captureBlockSnapshots = true;
        try {
            calls = BlockChangeTrace.record(
                center,
                () -> helper.setBlock(SnapshotCaptureGameTests.CENTER, Blocks.STONE)
            );
        } finally {
            level.captureBlockSnapshots = false;
        }
        final List<BlockSnapshot> captured = new ArrayList<>(level.capturedBlockSnapshots);
        level.capturedBlockSnapshots.clear();

        helper.assertValueEqual(captured.size(), 1, "number of captured snapshots");
        helper.assertValueEqual(captured.get(0).getPos(), center, "captured position");
        helper.assertTrue(captured.get(0).getState().isAir(), "Expected air as the replaced block");
        helper.assertTrue(calls.stream().noneMatch(call -> call.startsWith("onPlace ")),
            "onPlace ran while the change was captured: " + calls);
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.STONE, SnapshotCaptureGameTests.CENTER);
            helper.assertValueEqual(changes.transitions, List.of("air -> stone"), "changes Sponge logged");
            helper.assertValueEqual(
                changes.seen,
                List.of(new Change(VecHelper.toVector3i(center), true)),
                "changes Sponge logged"
            );
            changes.stop();
        });
    }

    // A kept capture that is all a block entity tick changed is still logged when the tick's changes are processed
    @GameTest
    void keptCaptureAloneInABlockEntityTickIsLogged(final GameTestHelper helper) {
        helper.setBlock(SnapshotCaptureGameTests.BESIDE, Blocks.BEACON);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            final SpongeChanges changes = SpongeChanges.at(helper, SnapshotCaptureGameTests.CENTER);
            TrackingUtil.tickTileEntity(helper.getBlockEntity(SnapshotCaptureGameTests.BESIDE), () -> {
                level.captureBlockSnapshots = true;
                try {
                    helper.setBlock(SnapshotCaptureGameTests.CENTER, Blocks.STONE);
                } finally {
                    level.captureBlockSnapshots = false;
                }
                level.capturedBlockSnapshots.clear();
            });
            helper.assertValueEqual(changes.transitions, List.of("air -> stone"), "changes Sponge logged");
            changes.stop();
            helper.succeed();
        });
    }

    // A restore that misses a block, such as one restoring in the order it captured, leaves it logged from before
    @GameTest
    void restoreThatMissesABlockIsLoggedFromBeforeTheCapture(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final SpongeChanges changes = SpongeChanges.at(helper, SnapshotCaptureGameTests.CENTER);

        level.captureBlockSnapshots = true;
        try {
            helper.setBlock(SnapshotCaptureGameTests.CENTER, Blocks.STONE);
            helper.setBlock(SnapshotCaptureGameTests.CENTER, Blocks.DIRT);
        } finally {
            level.captureBlockSnapshots = false;
        }
        final List<BlockSnapshot> captured = new ArrayList<>(level.capturedBlockSnapshots);
        level.capturedBlockSnapshots.clear();
        level.restoringBlockSnapshots = true;
        try {
            for (final BlockSnapshot snapshot : captured) {
                snapshot.restore(snapshot.getFlags() | Block.UPDATE_CLIENTS);
            }
        } finally {
            level.restoringBlockSnapshots = false;
        }

        helper.assertValueEqual(captured.size(), 2, "number of captured snapshots");
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.STONE, SnapshotCaptureGameTests.CENTER);
            helper.assertValueEqual(changes.transitions, List.of("air -> stone"), "changes Sponge logged");
            changes.stop();
        });
    }

    // A block that the mod breaks under its capture is logged ahead of the write as any break is, but the write is
    // the mod's, so that change is dropped and the block from before the capture is kept again, not the one it broke
    @GameTest
    void blockBrokenUnderTheCaptureIsLoggedFromBeforeIt(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final BlockPos center = helper.absolutePos(SnapshotCaptureGameTests.CENTER);
        final SpongeChanges changes = SpongeChanges.at(helper, SnapshotCaptureGameTests.CENTER);

        level.captureBlockSnapshots = true;
        try {
            // Glass drops nothing without silk touch, but its break is still logged ahead of the drops
            helper.setBlock(SnapshotCaptureGameTests.CENTER, Blocks.GLASS);
            level.destroyBlock(center, true);
            helper.setBlock(SnapshotCaptureGameTests.CENTER, Blocks.DIRT);
        } finally {
            level.captureBlockSnapshots = false;
        }
        level.capturedBlockSnapshots.clear();

        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.DIRT, SnapshotCaptureGameTests.CENTER);
            helper.assertValueEqual(changes.transitions, List.of("air -> dirt"), "changes Sponge logged");
            changes.stop();
        });
    }

    // A simulation, such as a tree grown to see its shape, captures its changes and restores them right away
    @GameTest
    void modRestoreOfItsCaptureStaysUntracked(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final SpongeChanges changes = SpongeChanges.at(
            helper,
            SnapshotCaptureGameTests.CENTER,
            SnapshotCaptureGameTests.ABOVE
        );

        level.captureBlockSnapshots = true;
        try {
            helper.setBlock(SnapshotCaptureGameTests.CENTER, Blocks.OAK_LOG);
            helper.setBlock(SnapshotCaptureGameTests.ABOVE, Blocks.OAK_LEAVES);
        } finally {
            level.captureBlockSnapshots = false;
        }
        final List<BlockSnapshot> captured = new ArrayList<>(level.capturedBlockSnapshots);
        level.capturedBlockSnapshots.clear();
        level.restoringBlockSnapshots = true;
        try {
            for (final BlockSnapshot snapshot : Lists.reverse(captured)) {
                snapshot.restore(snapshot.getFlags() | Block.UPDATE_CLIENTS);
            }
        } finally {
            level.restoringBlockSnapshots = false;
        }

        helper.assertValueEqual(captured.size(), 2, "number of captured snapshots");
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.AIR, SnapshotCaptureGameTests.CENTER);
            helper.assertBlockPresent(Blocks.AIR, SnapshotCaptureGameTests.ABOVE);
            helper.assertTrue(changes.seen.isEmpty(), "Sponge logged the simulation: " + changes.seen);
            changes.stop();
        });
    }

    @GameTest
    void changesOutsideTheCaptureStayTracked(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final SpongeChanges changes = SpongeChanges.at(
            helper,
            SnapshotCaptureGameTests.CENTER,
            SnapshotCaptureGameTests.BESIDE
        );

        level.captureBlockSnapshots = true;
        try {
            helper.setBlock(SnapshotCaptureGameTests.CENTER, Blocks.STONE);
        } finally {
            level.captureBlockSnapshots = false;
        }
        final List<BlockSnapshot> captured = new ArrayList<>(level.capturedBlockSnapshots);
        level.capturedBlockSnapshots.clear();
        level.restoringBlockSnapshots = true;
        try {
            captured.forEach(snapshot -> snapshot.restore(snapshot.getFlags() | Block.UPDATE_CLIENTS));
        } finally {
            level.restoringBlockSnapshots = false;
        }
        helper.setBlock(SnapshotCaptureGameTests.BESIDE, Blocks.STONE);

        final Vector3i beside = VecHelper.toVector3i(helper.absolutePos(SnapshotCaptureGameTests.BESIDE));
        helper.succeedWhen(() -> {
            helper.assertValueEqual(changes.seen, List.of(new Change(beside, true)), "changes Sponge logged");
            changes.stop();
        });
    }

    @GameTest
    void placingABlockFiresAPlaceEvent(final GameTestHelper helper) {
        helper.setBlock(SnapshotCaptureGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final BlockPos center = helper.absolutePos(SnapshotCaptureGameTests.CENTER);
        final ServerPlayer player = SnapshotCaptureGameTests.survivalPlayer(helper, new ItemStack(Items.STONE, 2));
        final PlaceEvents events = PlaceEvents.listen(helper, false);
        final SpongeChanges changes = SpongeChanges.at(helper, SnapshotCaptureGameTests.CENTER);

        SnapshotCaptureGameTests.placeOnFloor(helper, player);
        events.stop();

        helper.assertValueEqual(events.events.size(), 1, "number of place events");
        final BlockEvent.EntityPlaceEvent event = events.events.get(0);
        helper.assertFalse(event instanceof BlockEvent.EntityMultiPlaceEvent, "Expected a single place event");
        helper.assertValueEqual(event.getPos(), center, "placed position");
        helper.assertTrue(event.getBlockSnapshot().getState().isAir(), "Expected air as the replaced block");
        helper.assertTrue(event.getPlacedBlock().is(Blocks.STONE), "Expected stone as the placed block");
        helper.assertTrue(
            event.getPlacedAgainst().is(Blocks.SMOOTH_STONE),
            "Expected the floor as the block placed against"
        );
        helper.assertValueEqual(events.heldCounts, List.of(2), "stone held during the event");
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.STONE, SnapshotCaptureGameTests.CENTER);
            helper.assertValueEqual(player.getMainHandItem().getCount(), 1, "stone left in hand");
            helper.assertValueEqual(
                changes.seen,
                List.of(new Change(VecHelper.toVector3i(center), true)),
                "changes Sponge logged"
            );
            changes.stop();
        });
    }

    @GameTest
    void placingABedFiresAMultiPlaceEvent(final GameTestHelper helper) {
        helper.setBlock(SnapshotCaptureGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = SnapshotCaptureGameTests.survivalPlayer(helper, new ItemStack(Items.RED_BED, 2));
        final PlaceEvents events = PlaceEvents.listen(helper, false);

        SnapshotCaptureGameTests.placeOnFloor(helper, player);
        events.stop();

        helper.assertValueEqual(events.events.size(), 1, "number of place events");
        helper.assertTrue(
            events.events.get(0) instanceof BlockEvent.EntityMultiPlaceEvent,
            "Expected a multi place event"
        );
        final List<BlockPos> placed = ((BlockEvent.EntityMultiPlaceEvent) events.events.get(0))
            .getReplacedBlockSnapshots()
            .stream()
            .map(BlockSnapshot::getPos)
            .toList();
        helper.assertValueEqual(placed, List.of(
            helper.absolutePos(SnapshotCaptureGameTests.CENTER),
            helper.absolutePos(SnapshotCaptureGameTests.BED_HEAD)
        ), "placed positions");
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.RED_BED, SnapshotCaptureGameTests.CENTER);
            helper.assertBlockPresent(Blocks.RED_BED, SnapshotCaptureGameTests.BED_HEAD);
            helper.assertValueEqual(player.getMainHandItem().getCount(), 1, "beds left in hand");
        });
    }

    @GameTest
    void cancellingThePlaceEventRestoresTheBlockAndItem(final GameTestHelper helper) {
        helper.setBlock(SnapshotCaptureGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final BlockPos center = helper.absolutePos(SnapshotCaptureGameTests.CENTER);
        final ServerPlayer player = SnapshotCaptureGameTests.survivalPlayer(helper, new ItemStack(Items.STONE, 2));
        final PlaceEvents events = PlaceEvents.listen(helper, true);
        final SpongeChanges changes = SpongeChanges.at(helper, SnapshotCaptureGameTests.CENTER);

        SnapshotCaptureGameTests.placeOnFloor(helper, player);
        events.stop();

        helper.assertValueEqual(events.events.size(), 1, "number of place events");
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.AIR, SnapshotCaptureGameTests.CENTER);
            helper.assertValueEqual(player.getMainHandItem().getCount(), 2, "stone left in hand");
            helper.assertValueEqual(
                changes.seen,
                List.of(new Change(VecHelper.toVector3i(center), false)),
                "changes Sponge logged"
            );
            changes.stop();
        });
    }

    @GameTest
    void cancellingTheMultiPlaceEventRestoresBothHalves(final GameTestHelper helper) {
        helper.setBlock(SnapshotCaptureGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = SnapshotCaptureGameTests.survivalPlayer(helper, new ItemStack(Items.RED_BED, 2));
        final PlaceEvents events = PlaceEvents.listen(helper, true);

        SnapshotCaptureGameTests.placeOnFloor(helper, player);
        events.stop();

        helper.assertValueEqual(events.events.size(), 1, "number of place events");
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.AIR, SnapshotCaptureGameTests.CENTER);
            helper.assertBlockPresent(Blocks.AIR, SnapshotCaptureGameTests.BED_HEAD);
            helper.assertValueEqual(player.getMainHandItem().getCount(), 2, "beds left in hand");
        });
    }

    private static ServerPlayer survivalPlayer(final GameTestHelper helper, final ItemStack held) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        final Vec3 standing = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(1, 1, 0)));
        player.moveTo(standing.x, standing.y, standing.z, 0.0F, 0.0F);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        return player;
    }

    // Uses the held item on the top of the floor block through the packet, as a player's click arrives
    private static void placeOnFloor(final GameTestHelper helper, final ServerPlayer player) {
        final BlockPos floor = helper.absolutePos(SnapshotCaptureGameTests.FLOOR);
        final Vec3 top = Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0);
        final BlockHitResult hit = new BlockHitResult(top, Direction.UP, floor, false);
        PacketPhaseUtil.onProcessPacket(
            new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, 0),
            player.connection
        );
    }

    private record Change(Vector3i position, boolean valid) {}

    // The block transactions of Sponge's events at the given positions, with whether they were valid
    private static final class SpongeChanges implements EventListener<ChangeBlockEvent.All> {

        private final List<Vector3i> positions;
        private final List<Change> seen = new ArrayList<>();
        // Each change as its original block and the block it ended as, e.g. "air -> stone"
        private final List<String> transitions = new ArrayList<>();

        private SpongeChanges(final List<Vector3i> positions) {
            this.positions = positions;
        }

        static SpongeChanges at(final GameTestHelper helper, final BlockPos... relative) {
            final List<Vector3i> positions = new ArrayList<>();
            for (final BlockPos pos : relative) {
                positions.add(VecHelper.toVector3i(helper.absolutePos(pos)));
            }
            final SpongeChanges changes = new SpongeChanges(positions);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, changes);
            return changes;
        }

        @Override
        public void handle(final ChangeBlockEvent.All event) {
            for (final BlockTransaction transaction : event.transactions()) {
                if (!this.positions.contains(transaction.original().position())) {
                    continue;
                }
                this.seen.add(new Change(transaction.original().position(), transaction.isValid()));
                this.transitions.add(SpongeChanges.name(transaction.original()) + " -> "
                    + SpongeChanges.name(transaction.finalReplacement()));
            }
        }

        private static String name(final org.spongepowered.api.block.BlockSnapshot snapshot) {
            final BlockState state = (BlockState) (Object) snapshot.state();
            return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        }

        void stop() {
            Sponge.eventManager().unregisterListeners(this);
        }
    }

    // NeoForge's place events for blocks inside the test's structure, with the count of the item held during each
    private static final class PlaceEvents implements Consumer<BlockEvent.EntityPlaceEvent> {

        private final AABB bounds;
        private final boolean cancel;
        private final List<BlockEvent.EntityPlaceEvent> events = new ArrayList<>();
        private final List<Integer> heldCounts = new ArrayList<>();

        private PlaceEvents(final AABB bounds, final boolean cancel) {
            this.bounds = bounds;
            this.cancel = cancel;
        }

        static PlaceEvents listen(final GameTestHelper helper, final boolean cancel) {
            final PlaceEvents events = new PlaceEvents(helper.getBounds(), cancel);
            NeoForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                BlockEvent.EntityPlaceEvent.class,
                events
            );
            return events;
        }

        @Override
        public void accept(final BlockEvent.EntityPlaceEvent event) {
            if (!this.bounds.contains(Vec3.atCenterOf(event.getPos()))) {
                return;
            }
            this.events.add(event);
            if (event.getEntity() instanceof final ServerPlayer player) {
                this.heldCounts.add(player.getMainHandItem().getCount());
            }
            if (this.cancel) {
                event.setCanceled(true);
            }
        }

        void stop() {
            NeoForge.EVENT_BUS.unregister(this);
        }
    }
}
