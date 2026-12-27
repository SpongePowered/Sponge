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

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.level.BlockGrowFeatureEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.entity.Entity;
import org.spongepowered.api.event.Cause;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.entity.SpawnEntityEvent;
import org.spongepowered.api.world.LocatableBlock;
import org.spongepowered.common.bridge.world.TrackedWorldBridge;
import org.spongepowered.common.bridge.world.level.chunk.LevelChunkBridge;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Traces what Sponge makes of Astral Sorcery's Tree Beacon (1.21.1 branch, NeoForge), which turns a sapling growing
 * near it into a tree of translucent blocks that it harvests over time. The beacon's block entity tick registers a
 * handler for NeoForge's grow feature event. When a sapling in range grows, the handler simulates the tree with block
 * snapshot capture and reverts it, puts a translucent block at every captured log and leaf and the real block at any
 * other captured position, and cancels the growth. Later block entity ticks harvest a component: its drops pop out
 * above the beacon and its translucent block is removed.
 *
 * <p>The handler and the capture follow Astral's {@code TileTreeBeacon}, {@code TreeGrowUtil} and
 * {@code BlockUtil#captureLevelChanges} step for step. Glass stands in for the translucent tree block and a beacon
 * for the tree beacon, and the harvest takes the first log instead of a weighted random component. The sapling's
 * random tick and the beacon's block entity tick go through the same Sponge wrappers the server ticks them with. The
 * whole trace is logged, and kept in the failure message.</p>
 */
@GameTestGroup("tree_beacon")
public final class TreeBeaconGameTests {

    private static final Logger LOGGER = LogManager.getLogger("sponge");
    // The structure is built around the sapling so that the largest fancy oak grows inside it
    private static final String STRUCTURE = "sponge:growth/tree_beacon";
    private static final BlockPos SAPLING = new BlockPos(7, 1, 7);
    private static final BlockPos BEACON = new BlockPos(0, 1, 0);
    // Stands in for Astral's translucent tree block, which keeps the state it stands for in its block entity
    private static final BlockState TRANSLUCENT = Blocks.GLASS.defaultBlockState();

    @GameTest(structure = TreeBeaconGameTests.STRUCTURE, maxTicks = 40, skyAccess = true)
    void saplingGrowsIntoTranslucentTreeAndIsHarvested(final GameTestHelper helper) {
        TreeBeaconGameTests.growAndHarvest(helper, TreeFeatures.OAK);
    }

    @GameTest(structure = TreeBeaconGameTests.STRUCTURE, maxTicks = 40, skyAccess = true)
    void saplingGrowsIntoTranslucentFancyOakAndIsHarvested(final GameTestHelper helper) {
        TreeBeaconGameTests.growAndHarvest(helper, TreeFeatures.FANCY_OAK);
    }

    @GameTest(structure = TreeBeaconGameTests.STRUCTURE, maxTicks = 40, skyAccess = true)
    void protectionCancelsTheWholeTranslucentTree(final GameTestHelper helper) {
        TreeBeaconGameTests.cancelWholeTree(helper, TreeFeatures.OAK);
    }

    @GameTest(structure = TreeBeaconGameTests.STRUCTURE, maxTicks = 40, skyAccess = true)
    void protectionCancelsTheWholeTranslucentFancyOak(final GameTestHelper helper) {
        TreeBeaconGameTests.cancelWholeTree(helper, TreeFeatures.FANCY_OAK);
    }

    private static void growAndHarvest(final GameTestHelper helper, final ResourceKey<ConfiguredFeature<?, ?>> tree) {
        helper.setBlock(TreeBeaconGameTests.BEACON, Blocks.BEACON);
        final BlockState stageOne = helper.getBlockState(TreeBeaconGameTests.SAPLING).setValue(SaplingBlock.STAGE, 1);
        helper.setBlock(TreeBeaconGameTests.SAPLING, stageOne);
        final TreeBeacon beacon = new TreeBeacon(helper, tree);

        helper.runAfterDelay(1, () -> {
            beacon.listen();
            TreeBeaconGameTests.randomTickSapling(helper, beacon);
        });
        // A block entity tick of the beacon that harvests a component of its tree
        helper.runAfterDelay(2, () -> {
            final BlockEntity blockEntity = helper.getBlockEntity(TreeBeaconGameTests.BEACON, BlockEntity.class);
            beacon.trace("block entity tick of the beacon at " + TreeBeaconGameTests.BEACON);
            TrackingUtil.tickTileEntity(blockEntity, beacon::harvest);
        });
        helper.runAfterDelay(3, () -> {
            beacon.stop();
            beacon.log();
            beacon.assertTraced();
            // The gameTestClient run keeps the tree standing, so that it can be looked at in the world
            if (!Boolean.getBoolean("sponge.gametest.keepBlocks")) {
                beacon.clear();
            }
            helper.succeed();
        });
    }

    /**
     * A player plants a sapling beside a protected region, east of the sapling, and the beacon turns it into a
     * translucent tree that reaches into the region. A protection plugin sees every change of the tree in one event,
     * made by the planter, and cancels it, which leaves the world as it was before the sapling grew.
     */
    private static void cancelWholeTree(final GameTestHelper helper, final ResourceKey<ConfiguredFeature<?, ?>> tree) {
        helper.setBlock(TreeBeaconGameTests.BEACON, Blocks.BEACON);
        final BlockState stageOne = helper.getBlockState(TreeBeaconGameTests.SAPLING).setValue(SaplingBlock.STAGE, 1);
        helper.setBlock(TreeBeaconGameTests.SAPLING, stageOne);
        final TreeBeacon beacon = new TreeBeacon(helper, tree);
        final UUID planter = UUID.randomUUID();
        final Protection protection = new Protection(helper, planter);

        helper.runAfterDelay(1, () -> {
            final BlockPos sapling = helper.absolutePos(TreeBeaconGameTests.SAPLING);
            ((LevelChunkBridge) helper.getLevel().getChunkAt(sapling)).bridge$setBlockCreator(sapling, planter);
            beacon.listen();
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            TreeBeaconGameTests.randomTickSapling(helper, beacon);
        });
        helper.runAfterDelay(2, () -> {
            beacon.stop();
            Sponge.eventManager().unregisterListeners(protection);
            beacon.log();
            GameTestAssertions.assertTrue(
                helper,
                beacon.cancelledGrowth,
                "The handler never cancelled the sapling's growth"
            );
            GameTestAssertions.assertValueEqual(helper, protection.events, 1, "events with the tree's changes");
            GameTestAssertions.assertValueEqual(
                helper,
                protection.changes,
                beacon.components.size(),
                "changes in the cancelled event"
            );
            GameTestAssertions.assertTrue(helper, protection.inRegion > 0, "The tree never reached into the region");
            helper.assertBlockPresent(Blocks.OAK_SAPLING, TreeBeaconGameTests.SAPLING);
            for (final BlockPos pos : beacon.components.keySet()) {
                final BlockState state = helper.getLevel().getBlockState(pos);
                GameTestAssertions.assertTrue(
                    helper,
                    state.isAir() || pos.equals(helper.absolutePos(TreeBeaconGameTests.SAPLING)),
                    "Expected the world before the growth at "
                        + TreeBeaconGameTests.relative(helper, pos)
                        + " but was "
                        + TreeBeaconGameTests.name(state)
                );
            }
            helper.succeed();
        });
    }

    // The sapling's random tick, as the server gives it once past the light check and the 1 in 7 roll
    private static void randomTickSapling(final GameTestHelper helper, final TreeBeacon beacon) {
        final ServerLevel level = helper.getLevel();
        final BlockPos sapling = helper.absolutePos(TreeBeaconGameTests.SAPLING);
        final BlockState state = level.getBlockState(sapling);
        beacon.trace("random tick of " + TreeBeaconGameTests.name(state) + " at " + TreeBeaconGameTests.SAPLING);
        TrackingUtil.randomTickBlock(
            (TrackedWorldBridge) level,
            state,
            sapling,
            level.getRandom(),
            () -> ((SaplingBlock) state.getBlock()).advanceTree(level, sapling, state, level.getRandom())
        );
    }

    // Back to the structure's own coordinates, undoing the rotation the test was placed with
    private static BlockPos relative(final GameTestHelper helper, final BlockPos pos) {
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        final Rotation inverse = Rotation.values()[(4 - helper.getTestRotation().ordinal()) % 4];
        return StructureTemplate.transform(pos, Mirror.NONE, inverse, origin).subtract(origin);
    }

    private static String name(final BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
    }

    private static boolean isTreePart(final BlockState state) {
        return state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES);
    }

    /**
     * Astral's {@code BlockUtil#captureLevelChanges} for a change that is reverted. It snapshots every captured
     * position as it is after the change, then restores the captured snapshots in the order they were captured.
     */
    private static List<BlockSnapshot> captureLevelChanges(final ServerLevel level, final Runnable change) {
        final boolean wasCapturing = level.captureBlockSnapshots;
        final List<BlockSnapshot> previous = new ArrayList<>(level.capturedBlockSnapshots);
        level.capturedBlockSnapshots.clear();
        level.captureBlockSnapshots = true;

        change.run();
        final List<BlockSnapshot> changes = new ArrayList<>(level.capturedBlockSnapshots.size());
        level.capturedBlockSnapshots.stream()
            .map(BlockSnapshot::getPos)
            .collect(Collectors.toSet())
            .forEach(pos -> changes.add(BlockSnapshot.create(level.dimension(), level, pos)));

        level.captureBlockSnapshots = false;
        level.restoringBlockSnapshots = true;
        level.capturedBlockSnapshots.forEach(snapshot -> snapshot.restore(Block.UPDATE_ALL));
        level.capturedBlockSnapshots.clear();
        level.restoringBlockSnapshots = false;

        level.captureBlockSnapshots = wasCapturing;
        level.capturedBlockSnapshots.addAll(previous);
        return changes;
    }

    private record SpongeChange(BlockPos pos, BlockState original, BlockState result, boolean valid, String cause) {

        @Override
        public String toString() {
            return TreeBeaconGameTests.name(this.original) + " -> " + TreeBeaconGameTests.name(this.result) + " at "
                + this.pos + (this.valid ? "" : " [invalid]") + " <- " + this.cause;
        }
    }

    private record SpongeSpawn(String entity, BlockPos pos, String cause) {}

    /** A protection plugin that cancels any change made by the planter that reaches into the region east of it */
    private static final class Protection implements EventListener<ChangeBlockEvent.All> {

        private final GameTestHelper helper;
        private final UUID planter;
        private final AABB area;
        private int events;
        private int changes;
        private int inRegion;

        Protection(final GameTestHelper helper, final UUID planter) {
            this.helper = helper;
            this.planter = planter;
            this.area = helper.getBounds();
        }

        @Override
        public void handle(final ChangeBlockEvent.All event) {
            if (!event.context().get(EventContextKeys.CREATOR).map(this.planter::equals).orElse(false)) {
                return;
            }
            final List<BlockPos> positions = event.transactions().stream()
                .map(transaction -> VecHelper.toBlockPos(transaction.original().position()))
                .filter(pos -> this.area.contains(Vec3.atCenterOf(pos)))
                .toList();
            if (positions.isEmpty()) {
                return;
            }
            this.events++;
            this.changes += positions.size();
            final long region = positions.stream()
                .filter(pos -> TreeBeaconGameTests.relative(this.helper, pos).getX()
                    > TreeBeaconGameTests.SAPLING.getX())
                .count();
            this.inRegion += (int) region;
            if (region > 0) {
                event.setCancelled(true);
            }
        }
    }

    /** The tree beacon's handler and harvest, and what Sponge's events show of them, in order */
    private static final class TreeBeacon {

        private final GameTestHelper helper;
        private final ResourceKey<ConfiguredFeature<?, ?>> tree;
        private final BlockPos sapling;
        private final BlockPos beaconPos;
        private final AABB area;
        private final List<String> trace = new ArrayList<>();
        // The state each translucent block stands for, as the beacon's tree components
        private final Map<BlockPos, BlockState> components = new LinkedHashMap<>();
        private final List<SpongeChange> changes = new ArrayList<>();
        private final List<SpongeSpawn> spawns = new ArrayList<>();
        private final Consumer<BlockGrowFeatureEvent> pick = this::pickTree;
        private final Consumer<BlockGrowFeatureEvent> growth = this::onGrow;
        private final EventListener<ChangeBlockEvent.All> blockChanges = this::onBlockChanges;
        private final EventListener<SpawnEntityEvent> entitySpawns = this::onEntitySpawns;
        // Astral's flag that keeps the handler out of the growth it simulates
        private boolean simulating;
        private boolean cancelledGrowth;
        private @Nullable BlockPos harvested;

        TreeBeacon(final GameTestHelper helper, final ResourceKey<ConfiguredFeature<?, ?>> tree) {
            this.helper = helper;
            this.tree = tree;
            this.sapling = helper.absolutePos(TreeBeaconGameTests.SAPLING);
            this.beaconPos = helper.absolutePos(TreeBeaconGameTests.BEACON);
            this.area = helper.getBounds();
        }

        void listen() {
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockGrowFeatureEvent.class, this.pick);
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockGrowFeatureEvent.class, this.growth);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, this.blockChanges);
            SpongeGameTests.listen(SpawnEntityEvent.class, this.entitySpawns);
        }

        void stop() {
            NeoForge.EVENT_BUS.unregister(this.pick);
            NeoForge.EVENT_BUS.unregister(this.growth);
            Sponge.eventManager().unregisterListeners(this.blockChanges);
            Sponge.eventManager().unregisterListeners(this.entitySpawns);
        }

        void trace(final String step) {
            this.trace.add(step);
        }

        void log() {
            TreeBeaconGameTests.LOGGER.info("Tree beacon trace:");
            this.trace.forEach(step -> TreeBeaconGameTests.LOGGER.info("  {}", step));
        }

        // Picks the tree that the test names, in place of the sapling's random pick between the oak and the fancy oak
        private void pickTree(final BlockGrowFeatureEvent event) {
            if (event.getPos().equals(this.sapling)) {
                event.setFeature(this.tree);
            }
        }

        // TileTreeBeacon#setupTreeGrowthHandler, run by TreeGrowUtil#onGrow for a sapling in range
        private void onGrow(final BlockGrowFeatureEvent event) {
            if (this.simulating
                || !(event.getLevel() instanceof final ServerLevel level)
                || !event.getPos().equals(this.sapling)
            ) {
                return;
            }
            this.simulating = true;
            try {
                this.trace("NeoForge BlockGrowFeatureEvent at " + this.relative(event.getPos())
                    + ", the handler simulates the tree");
                final List<BlockSnapshot> simulated = TreeBeaconGameTests.captureLevelChanges(
                    level,
                    () -> TreeGrower.OAK.growTree(
                        level,
                        level.getChunkSource().getGenerator(),
                        event.getPos(),
                        level.getBlockState(event.getPos()),
                        event.getRandom()
                    )
                );
                final long leftOver = simulated.stream()
                    .filter(snapshot -> !level.getBlockState(snapshot.getPos()).isAir())
                    .count();
                this.trace("simulated " + simulated.size() + " positions, of which " + leftOver
                    + " are not air after the revert");
                for (final BlockSnapshot snapshot : simulated) {
                    final BlockState grown = snapshot.getState();
                    // Reset blocks the beacon does not capture
                    if (level.getBlockEntity(snapshot.getPos()) != null || !TreeBeaconGameTests.isTreePart(grown)) {
                        level.setBlock(snapshot.getPos(), grown, Block.UPDATE_CLIENTS);
                        this.trace("real " + TreeBeaconGameTests.name(grown) + " set at "
                            + this.relative(snapshot.getPos()));
                        continue;
                    }
                    level.setBlock(snapshot.getPos(), TreeBeaconGameTests.TRANSLUCENT, Block.UPDATE_CLIENTS);
                    this.components.put(snapshot.getPos(), grown);
                }
                this.trace(this.components.size() + " translucent blocks set, growth cancelled");
                event.setCanceled(true);
                this.cancelledGrowth = true;
            } finally {
                this.simulating = false;
            }
        }

        // TileTreeBeacon#doHavestCycle for one component, with the drops of TileTreeBeacon#doHarvest
        void harvest() {
            final ServerLevel level = this.helper.getLevel();
            final Optional<Map.Entry<BlockPos, BlockState>> log = this.components.entrySet().stream()
                .filter(component -> component.getValue().is(BlockTags.LOGS))
                .findFirst();
            if (log.isEmpty()) {
                this.trace("nothing to harvest");
                return;
            }
            final BlockPos pos = log.get().getKey();
            for (final ItemStack drop : Block.getDrops(log.get().getValue(), level, pos, null)) {
                Block.popResource(level, this.beaconPos.above(2), drop);
            }
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            this.components.remove(pos);
            this.harvested = pos;
            this.trace("harvested the " + TreeBeaconGameTests.name(log.get().getValue()) + " at " + this.relative(pos));
        }

        boolean watches(final BlockPos pos) {
            return this.area.contains(Vec3.atCenterOf(pos));
        }

        private void onBlockChanges(final ChangeBlockEvent.All event) {
            for (final BlockTransaction transaction : event.transactions()) {
                final BlockPos pos = VecHelper.toBlockPos(transaction.original().position());
                if (!this.watches(pos)) {
                    continue;
                }
                final SpongeChange change = new SpongeChange(
                    this.relative(pos),
                    (BlockState) (Object) transaction.original().state(),
                    (BlockState) (Object) transaction.finalReplacement().state(),
                    transaction.isValid(),
                    this.describe(event.cause())
                );
                this.changes.add(change);
                this.trace("Sponge ChangeBlockEvent.All: " + change);
            }
        }

        private void onEntitySpawns(final SpawnEntityEvent event) {
            for (final Entity entity : event.entities()) {
                final BlockPos pos = VecHelper.toBlockPos(entity.location().blockPosition());
                if (!this.watches(pos)) {
                    continue;
                }
                final net.minecraft.world.entity.Entity spawned = (net.minecraft.world.entity.Entity) entity;
                final SpongeSpawn spawn = new SpongeSpawn(
                    BuiltInRegistries.ENTITY_TYPE.getKey(spawned.getType()).getPath(),
                    this.relative(pos),
                    this.describe(event.cause())
                );
                this.spawns.add(spawn);
                final Class<?> api = event.getClass().getInterfaces()[0];
                final String type = api.getName().substring(api.getPackageName().length() + 1).replace('$', '.');
                this.trace("Sponge " + type + ": " + spawn.entity() + " at " + spawn.pos()
                    + " <- " + spawn.cause());
            }
        }

        // The block entity or block whose tick caused the event, as Sponge's cause has them
        private String describe(final Cause cause) {
            final Optional<org.spongepowered.api.block.entity.BlockEntity> blockEntity =
                cause.first(org.spongepowered.api.block.entity.BlockEntity.class);
            if (blockEntity.isPresent()) {
                final BlockEntity source = (BlockEntity) blockEntity.get();
                return "block entity " + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(source.getType()).getPath()
                    + " at " + this.relative(source.getBlockPos());
            }
            return cause.first(LocatableBlock.class)
                .map(block -> "block " + TreeBeaconGameTests.name((BlockState) (Object) block.blockState()) + " at "
                    + this.relative(VecHelper.toBlockPos(block.blockPosition())))
                .orElseGet(() -> cause.root().getClass().getSimpleName());
        }

        private BlockPos relative(final BlockPos pos) {
            return TreeBeaconGameTests.relative(this.helper, pos);
        }

        void assertTraced() {
            final ServerLevel level = this.helper.getLevel();
            GameTestAssertions.assertTrue(
                this.helper,
                this.cancelledGrowth,
                "The handler never cancelled the sapling's growth"
            );
            GameTestAssertions.assertTrue(
                this.helper,
                this.components.values().stream().anyMatch(state -> state.is(BlockTags.LEAVES)),
                "The simulated tree had no leaves"
            );
            GameTestAssertions.assertTrue(this.helper, this.harvested != null, "The beacon harvested no log");
            GameTestAssertions.assertFalse(
                this.helper,
                level.captureBlockSnapshots || level.restoringBlockSnapshots || !level.capturedBlockSnapshots.isEmpty(),
                "The capture was left on or not empty"
            );
            // Sponge sees no block of the simulated tree, only the blocks the handler set once the capture was over
            for (final SpongeChange change : this.changes) {
                GameTestAssertions.assertFalse(
                    this.helper,
                    TreeBeaconGameTests.isTreePart(change.result()),
                    "Sponge logged a block of the simulated tree: " + change
                );
                GameTestAssertions.assertTrue(this.helper, change.valid(), "Sponge invalidated " + change);
            }
            final String saplingTick = "block oak_sapling at " + TreeBeaconGameTests.SAPLING;
            for (final BlockPos pos : this.components.keySet()) {
                final BlockPos relative = this.relative(pos);
                GameTestAssertions.assertTrue(
                    this.helper,
                    this.watches(pos),
                    "The tree grew out of the structure at " + relative
                );
                GameTestAssertions.assertTrue(
                    this.helper,
                    this.changes.stream().anyMatch(change -> change.pos().equals(relative)
                        && change.result() == TreeBeaconGameTests.TRANSLUCENT
                        && change.cause().equals(saplingTick)),
                    "No translucent block at " + relative + " was logged for the sapling's random tick"
                );
                GameTestAssertions.assertTrue(
                    this.helper,
                    level.getBlockState(pos) == TreeBeaconGameTests.TRANSLUCENT,
                    "Expected a translucent block at " + relative
                );
            }
            final String beaconTick = "block entity beacon at " + TreeBeaconGameTests.BEACON;
            final BlockPos harvested = this.relative(this.harvested);
            GameTestAssertions.assertTrue(
                this.helper,
                this.changes.stream().anyMatch(change -> change.pos().equals(harvested)
                    && change.original() == TreeBeaconGameTests.TRANSLUCENT
                    && change.result().isAir()
                    && change.cause().equals(beaconTick)),
                "The harvested translucent block was not logged for the beacon's tick"
            );
            GameTestAssertions.assertTrue(
                this.helper,
                this.spawns.stream().anyMatch(spawn -> spawn.cause().equals(beaconTick)),
                "The harvest's drops were not logged for the beacon's tick"
            );
        }

        void clear() {
            final ServerLevel level = this.helper.getLevel();
            for (final BlockPos pos : this.components.keySet()) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
    }
}
