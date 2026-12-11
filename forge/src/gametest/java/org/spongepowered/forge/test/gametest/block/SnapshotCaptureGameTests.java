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
package org.spongepowered.forge.test.gametest.block;

import com.google.common.collect.Lists;
import io.leangen.geantyref.TypeToken;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.level.BlockEvent;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.block.transaction.NotificationTicket;
import org.spongepowered.api.block.transaction.ScheduleUpdateTicket;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.Order;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.block.NotifyNeighborBlockEvent;
import org.spongepowered.api.event.block.ScheduleBlockUpdateEvent;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.test.gametest.BlockChangeTrace;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * How Sponge treats Forge's block snapshot capture. A mod that turns the capture on owns the changes it captures:
 * they fill its list and hold back their side effects as Forge does. Sponge keeps the world from before the capture,
 * so a simulation that the mod restores leaves nothing in Sponge's events, while whatever the mod leaves changed, kept
 * or missed by its restore, is logged from before the capture. Everything else stays tracked. Forge's own capture
 * around an item used by a player is left to Forge as well. Sponge logs the placed blocks when Forge replays them, and
 * a placement that Forge restores for a cancelled place event leaves nothing in Sponge's events.
 *
 * <p>Every test uses the empty 3x3x3 structure. The player stands at its north edge facing south and places onto a
 * floor block below the center.</p>
 */
@GameTestGroup("snapshot_capture")
public final class SnapshotCaptureGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos CENTER = new BlockPos(1, 1, 1);
    private static final BlockPos ABOVE = SnapshotCaptureGameTests.CENTER.above();
    private static final BlockPos BESIDE = new BlockPos(0, 1, 1);
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    // A bed placed at the center facing south has its head here
    private static final BlockPos BED_HEAD = SnapshotCaptureGameTests.CENTER.south();

    // A capture that the mod keeps is logged from before the capture once the tick's changes are processed
    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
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

        GameTestAssertions.assertValueEqual(helper, captured.size(), 1, "number of captured snapshots");
        GameTestAssertions.assertValueEqual(helper, captured.get(0).getPos(), center, "captured position");
        GameTestAssertions.assertTrue(
            helper,
            captured.get(0).getReplacedBlock().isAir(),
            "Expected air as the replaced block"
        );
        GameTestAssertions.assertTrue(
            helper,
            calls.stream().noneMatch(call -> call.startsWith("onPlace ")),
            "onPlace ran while the change was captured: " + calls
        );
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.STONE, SnapshotCaptureGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                changes.transitions,
                List.of("air -> stone"),
                "changes Sponge logged"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                changes.seen,
                List.of(new Change(VecHelper.toVector3i(center), true)),
                "changes Sponge logged"
            );
            changes.stop();
        });
    }

    // A kept capture that is all a block entity tick changed is still logged when the tick's changes are processed
    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
    void keptCaptureAloneInABlockEntityTickIsLogged(final GameTestHelper helper) {
        helper.setBlock(SnapshotCaptureGameTests.BESIDE, Blocks.BEACON);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            final SpongeChanges changes = SpongeChanges.at(helper, SnapshotCaptureGameTests.CENTER);
            final BlockEntity beacon = helper.getBlockEntity(SnapshotCaptureGameTests.BESIDE, BlockEntity.class);
            TrackingUtil.tickTileEntity(beacon, () -> {
                level.captureBlockSnapshots = true;
                try {
                    helper.setBlock(SnapshotCaptureGameTests.CENTER, Blocks.STONE);
                } finally {
                    level.captureBlockSnapshots = false;
                }
                level.capturedBlockSnapshots.clear();
            });
            GameTestAssertions.assertValueEqual(
                helper,
                changes.transitions,
                List.of("air -> stone"),
                "changes Sponge logged"
            );
            changes.stop();
            helper.succeed();
        });
    }

    // A restore that misses a block, such as one restoring in the order it captured, leaves it logged from before
    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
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
                snapshot.restore(true, false);
            }
        } finally {
            level.restoringBlockSnapshots = false;
        }

        GameTestAssertions.assertValueEqual(helper, captured.size(), 2, "number of captured snapshots");
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.STONE, SnapshotCaptureGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                changes.transitions,
                List.of("air -> stone"),
                "changes Sponge logged"
            );
            changes.stop();
        });
    }

    // A block that the mod breaks under its capture is logged ahead of the write as any break is, but the write is
    // the mod's, so that change is dropped and the block from before the capture is kept again, not the one it broke
    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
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
            GameTestAssertions.assertValueEqual(
                helper,
                changes.transitions,
                List.of("air -> dirt"),
                "changes Sponge logged"
            );
            changes.stop();
        });
    }

    // A simulation, such as a tree grown to see its shape, captures its changes and restores them right away. The
    // change beside the center afterwards is logged as usual, which shows that the events of the test were thrown.
    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
    void modRestoreOfItsCaptureStaysUntracked(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final SpongeChanges changes = SpongeChanges.at(
            helper,
            SnapshotCaptureGameTests.CENTER,
            SnapshotCaptureGameTests.ABOVE,
            SnapshotCaptureGameTests.BESIDE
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
                snapshot.restore(true, false);
            }
        } finally {
            level.restoringBlockSnapshots = false;
        }
        helper.setBlock(SnapshotCaptureGameTests.BESIDE, Blocks.STONE);

        GameTestAssertions.assertValueEqual(helper, captured.size(), 2, "number of captured snapshots");
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.AIR, SnapshotCaptureGameTests.CENTER);
            helper.assertBlockPresent(Blocks.AIR, SnapshotCaptureGameTests.ABOVE);
            GameTestAssertions.assertValueEqual(
                helper,
                changes.transitions,
                List.of("air -> stone"),
                "changes Sponge logged"
            );
            changes.stop();
        });
    }

    // A restore with neighbor updates, like Astral Sorcery's restore of the tree it simulates, notifies the blocks next
    // to the restored ones and schedules their ticks. These still run, but Sponge does not log them, because the
    // changes they follow never reach its events. The change after the restore is notified as usual, which shows that
    // the events of the test were thrown.
    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
    void sideEffectsOfAModRestoreStayUntracked(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        // Leaves schedule a tick when the block next to them changes
        helper.setBlock(SnapshotCaptureGameTests.BESIDE, Blocks.OAK_LEAVES);
        final SideEffects sideEffects = SideEffects.listen(helper);

        level.captureBlockSnapshots = true;
        try {
            helper.setBlock(SnapshotCaptureGameTests.CENTER, Blocks.OAK_LOG);
        } finally {
            level.captureBlockSnapshots = false;
        }
        final List<BlockSnapshot> captured = new ArrayList<>(level.capturedBlockSnapshots);
        level.capturedBlockSnapshots.clear();
        level.restoringBlockSnapshots = true;
        try {
            captured.forEach(snapshot -> snapshot.restore(true, true));
        } finally {
            level.restoringBlockSnapshots = false;
        }
        helper.setBlock(SnapshotCaptureGameTests.ABOVE, Blocks.STONE);

        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.AIR, SnapshotCaptureGameTests.CENTER);
            GameTestAssertions.assertTrue(
                helper,
                sideEffects.aboveNotified,
                "No notification from the change after the restore"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                sideEffects.ofRestore,
                List.of(),
                "side effects of the restore Sponge logged"
            );
            sideEffects.stop();
        });
    }

    // A restore of a block with a block entity, like a chest that a mod places to test the spot, removes the block
    // entity again. Sponge does not log the removal, because it would show the break of a chest that was never placed,
    // and a plugin that cancelled it would put that chest into the world. The change beside the chest after the restore
    // is logged as usual, which shows that the events of the test were thrown.
    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
    void blockEntityRemovedByAModRestoreStaysUntracked(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final SpongeChanges changes = SpongeChanges.at(
            helper,
            SnapshotCaptureGameTests.CENTER,
            SnapshotCaptureGameTests.BESIDE
        );

        level.captureBlockSnapshots = true;
        try {
            helper.setBlock(SnapshotCaptureGameTests.CENTER, Blocks.CHEST);
        } finally {
            level.captureBlockSnapshots = false;
        }
        GameTestAssertions.assertTrue(
            helper,
            level.getBlockEntity(helper.absolutePos(SnapshotCaptureGameTests.CENTER)) != null,
            "No block entity for the captured chest"
        );
        final List<BlockSnapshot> captured = new ArrayList<>(level.capturedBlockSnapshots);
        level.capturedBlockSnapshots.clear();
        level.restoringBlockSnapshots = true;
        try {
            captured.forEach(snapshot -> snapshot.restore(true, false));
        } finally {
            level.restoringBlockSnapshots = false;
        }
        helper.setBlock(SnapshotCaptureGameTests.BESIDE, Blocks.STONE);

        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.AIR, SnapshotCaptureGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                changes.transitions,
                List.of("air -> stone"),
                "changes Sponge logged"
            );
            changes.stop();
        });
    }

    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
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
            captured.forEach(snapshot -> snapshot.restore(true, false));
        } finally {
            level.restoringBlockSnapshots = false;
        }
        helper.setBlock(SnapshotCaptureGameTests.BESIDE, Blocks.STONE);

        final Vector3i beside = VecHelper.toVector3i(helper.absolutePos(SnapshotCaptureGameTests.BESIDE));
        helper.succeedWhen(() -> {
            GameTestAssertions.assertValueEqual(
                helper,
                changes.seen,
                List.of(new Change(beside, true)),
                "changes Sponge logged"
            );
            changes.stop();
        });
    }

    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
    void placingABlockFiresAPlaceEvent(final GameTestHelper helper) {
        helper.setBlock(SnapshotCaptureGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final BlockPos center = helper.absolutePos(SnapshotCaptureGameTests.CENTER);
        final ServerPlayer player = SnapshotCaptureGameTests.survivalPlayer(helper, new ItemStack(Items.STONE, 2));
        final PlaceEvents events = PlaceEvents.listen(helper, false);
        final SpongeChanges changes = SpongeChanges.at(helper, SnapshotCaptureGameTests.CENTER);

        SnapshotCaptureGameTests.placeOnFloor(helper, player);
        events.stop();

        GameTestAssertions.assertValueEqual(helper, events.events.size(), 1, "number of place events");
        final BlockEvent.EntityPlaceEvent event = events.events.get(0);
        GameTestAssertions.assertFalse(
            helper,
            event instanceof BlockEvent.EntityMultiPlaceEvent,
            "Expected a single place event"
        );
        GameTestAssertions.assertValueEqual(helper, event.getPos(), center, "placed position");
        GameTestAssertions.assertTrue(
            helper,
            event.getBlockSnapshot().getReplacedBlock().isAir(),
            "Expected air as the replaced block"
        );
        GameTestAssertions.assertTrue(
            helper,
            event.getPlacedBlock().is(Blocks.STONE),
            "Expected stone as the placed block"
        );
        GameTestAssertions.assertTrue(
            helper,
            event.getPlacedAgainst().is(Blocks.SMOOTH_STONE),
            "Expected the floor as the block placed against"
        );
        GameTestAssertions.assertValueEqual(helper, events.heldCounts, List.of(2), "stone held during the event");
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.STONE, SnapshotCaptureGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "stone left in hand");
            GameTestAssertions.assertValueEqual(
                helper,
                changes.seen,
                List.of(new Change(VecHelper.toVector3i(center), true)),
                "changes Sponge logged"
            );
            changes.stop();
        });
    }

    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
    void placingABedFiresAMultiPlaceEvent(final GameTestHelper helper) {
        helper.setBlock(SnapshotCaptureGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = SnapshotCaptureGameTests.survivalPlayer(helper, new ItemStack(Items.BED.red(), 2));
        final PlaceEvents events = PlaceEvents.listen(helper, false);

        SnapshotCaptureGameTests.placeOnFloor(helper, player);
        events.stop();

        GameTestAssertions.assertValueEqual(helper, events.events.size(), 1, "number of place events");
        GameTestAssertions.assertTrue(
            helper,
            events.events.get(0) instanceof BlockEvent.EntityMultiPlaceEvent,
            "Expected a multi place event"
        );
        final List<BlockPos> placed = ((BlockEvent.EntityMultiPlaceEvent) events.events.get(0))
            .getReplacedBlockSnapshots()
            .stream()
            .map(BlockSnapshot::getPos)
            .toList();
        GameTestAssertions.assertValueEqual(
            helper,
            placed,
            List.of(
                helper.absolutePos(SnapshotCaptureGameTests.CENTER),
                helper.absolutePos(SnapshotCaptureGameTests.BED_HEAD)
            ),
            "placed positions"
        );
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.BED.red(), SnapshotCaptureGameTests.CENTER);
            helper.assertBlockPresent(Blocks.BED.red(), SnapshotCaptureGameTests.BED_HEAD);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "beds left in hand");
        });
    }

    // Forge restores the block of a cancelled place event before the hook around the item's use returns, and Sponge
    // only logs a captured block once Forge replays it. So the cancelled placement is in none of Sponge's events. The
    // second placement is let through as the control, and it is the only change that Sponge logs.
    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
    void cancellingThePlaceEventRestoresTheBlockAndItem(final GameTestHelper helper) {
        helper.setBlock(SnapshotCaptureGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final BlockPos center = helper.absolutePos(SnapshotCaptureGameTests.CENTER);
        final ServerPlayer player = SnapshotCaptureGameTests.survivalPlayer(helper, new ItemStack(Items.STONE, 2));
        final PlaceEvents events = PlaceEvents.listen(helper, true);
        final SpongeChanges changes = SpongeChanges.at(helper, SnapshotCaptureGameTests.CENTER);

        SnapshotCaptureGameTests.placeOnFloor(helper, player);
        events.stop();
        final boolean restored = helper.getLevel().getBlockState(center).isAir();
        final int heldAfterTheCancel = player.getMainHandItem().getCount();
        final List<Change> seenAfterTheCancel = List.copyOf(changes.seen);
        SnapshotCaptureGameTests.placeOnFloor(helper, player);

        GameTestAssertions.assertValueEqual(helper, events.events.size(), 1, "number of place events");
        GameTestAssertions.assertTrue(
            helper,
            restored,
            "Expected the center to be air once the cancelled placement returned"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            heldAfterTheCancel,
            2,
            "stone left in hand after the cancelled placement"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            seenAfterTheCancel,
            List.of(),
            "changes Sponge logged for the cancelled placement"
        );
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.STONE, SnapshotCaptureGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "stone left in hand");
            GameTestAssertions.assertValueEqual(
                helper,
                changes.seen,
                List.of(new Change(VecHelper.toVector3i(center), true)),
                "changes Sponge logged"
            );
            changes.stop();
        });
    }

    @GameTest(structure = SnapshotCaptureGameTests.EMPTY)
    void cancellingTheMultiPlaceEventRestoresBothHalves(final GameTestHelper helper) {
        helper.setBlock(SnapshotCaptureGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = SnapshotCaptureGameTests.survivalPlayer(helper, new ItemStack(Items.BED.red(), 2));
        final PlaceEvents events = PlaceEvents.listen(helper, true);

        SnapshotCaptureGameTests.placeOnFloor(helper, player);
        events.stop();

        GameTestAssertions.assertValueEqual(helper, events.events.size(), 1, "number of place events");
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.AIR, SnapshotCaptureGameTests.CENTER);
            helper.assertBlockPresent(Blocks.AIR, SnapshotCaptureGameTests.BED_HEAD);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "beds left in hand");
        });
    }

    private static ServerPlayer survivalPlayer(final GameTestHelper helper, final ItemStack held) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        final Vec3 standing = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(1, 1, 0)));
        player.snapTo(standing.x, standing.y, standing.z, 0.0F, 0.0F);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        return player;
    }

    // Uses the held item on the top of the floor block through the packet, as a player's click arrives
    private static void placeOnFloor(final GameTestHelper helper, final ServerPlayer player) {
        final BlockPos floor = helper.absolutePos(SnapshotCaptureGameTests.FLOOR);
        final Vec3 top = Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0);
        final BlockHitResult hit = new BlockHitResult(top, Direction.UP, floor, false);
        final ServerboundUseItemOnPacket packet = new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, 0);
        PacketPhaseUtil.onProcessPacket(packet, player.connection, () -> packet.handle(player.connection));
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

    // The notifications from the center and the ticks of the block beside it that Sponge's events report, and whether
    // the block above the center notified its neighbors
    private static final class SideEffects {

        private final List<String> ofRestore = new ArrayList<>();
        private boolean aboveNotified;
        private final EventListener<NotifyNeighborBlockEvent> notifications;
        private final EventListener<ScheduleBlockUpdateEvent<?>> ticks;

        private SideEffects(final Vector3i center, final Vector3i beside, final Vector3i above) {
            this.notifications = event -> {
                for (final NotificationTicket ticket : event.tickets()) {
                    if (ticket.notifierPosition().equals(center)) {
                        this.ofRestore.add("notification of " + ticket.targetPosition());
                    } else if (ticket.notifierPosition().equals(above)) {
                        this.aboveNotified = true;
                    }
                }
            };
            this.ticks = event -> {
                for (final ScheduleUpdateTicket<?> ticket : event.tickets()) {
                    if (ticket.block().blockPosition().equals(beside)) {
                        this.ofRestore.add("tick of " + ticket.block().blockPosition());
                    }
                }
            };
        }

        static SideEffects listen(final GameTestHelper helper) {
            final SideEffects sideEffects = new SideEffects(
                VecHelper.toVector3i(helper.absolutePos(SnapshotCaptureGameTests.CENTER)),
                VecHelper.toVector3i(helper.absolutePos(SnapshotCaptureGameTests.BESIDE)),
                VecHelper.toVector3i(helper.absolutePos(SnapshotCaptureGameTests.ABOVE))
            );
            SpongeGameTests.listen(NotifyNeighborBlockEvent.class, sideEffects.notifications);
            SpongeGameTests.listen(new TypeToken<ScheduleBlockUpdateEvent<?>>() {}, Order.DEFAULT, sideEffects.ticks);
            return sideEffects;
        }

        void stop() {
            Sponge.eventManager().unregisterListeners(this.notifications);
            Sponge.eventManager().unregisterListeners(this.ticks);
        }
    }

    // Forge's place events for blocks inside the test's structure, with the count of the item held during each
    // Forge's event bus posts a multi place event only to the listeners of that event, not to the place event's
    private static final class PlaceEvents implements Predicate<BlockEvent.EntityPlaceEvent> {

        private final AABB bounds;
        private final boolean cancel;
        private final List<BlockEvent.EntityPlaceEvent> events = new ArrayList<>();
        private final List<Integer> heldCounts = new ArrayList<>();
        private net.minecraftforge.eventbus.api.listener.@Nullable EventListener listener;
        private net.minecraftforge.eventbus.api.listener.@Nullable EventListener multiListener;

        private PlaceEvents(final AABB bounds, final boolean cancel) {
            this.bounds = bounds;
            this.cancel = cancel;
        }

        static PlaceEvents listen(final GameTestHelper helper, final boolean cancel) {
            final PlaceEvents events = new PlaceEvents(helper.getBounds(), cancel);
            events.listener = BlockEvent.EntityPlaceEvent.BUS.addListener(events);
            // A typed predicate, since a method reference would also match the bus's consumer listeners
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multi = events::test;
            events.multiListener = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multi);
            return events;
        }

        // Cancels the event by returning true, as Forge's event bus asks of a listener that may cancel
        @Override
        public boolean test(final BlockEvent.EntityPlaceEvent event) {
            if (!this.bounds.contains(Vec3.atCenterOf(event.getPos()))) {
                return false;
            }
            this.events.add(event);
            if (event.getEntity() instanceof final ServerPlayer player) {
                this.heldCounts.add(player.getMainHandItem().getCount());
            }
            return this.cancel;
        }

        void stop() {
            if (this.listener != null) {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(this.listener);
                this.listener = null;
            }
            if (this.multiListener != null) {
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(this.multiListener);
                this.multiListener = null;
            }
        }
    }
}
