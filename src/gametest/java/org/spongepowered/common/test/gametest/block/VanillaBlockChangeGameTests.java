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
package org.spongepowered.common.test.gametest.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.projectile.LargeFireball;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.entity.vehicle.MinecartTNT;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.phys.AABB;
import org.spongepowered.api.Platform;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.data.DataHolder;
import org.spongepowered.api.data.Keys;
import org.spongepowered.common.test.gametest.BlockChangeTrace;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.util.ArrayList;
import java.util.List;

/**
 * Tests that a block change on a server level makes the same side effect calls as vanilla 1.21.1's Level#setBlock,
 * LevelChunk#setBlockState and Level#destroyBlock, in the same order and with the same arguments, and leaves the same
 * results behind.
 *
 * <p>The expected calls are written from vanilla's source, one builder call per vanilla statement, because a Sponge
 * server cannot run vanilla's own bodies to compare against. {@link BlockChangeTrace} records the actual calls through
 * probe mixins on the methods that both vanilla and Sponge's pipeline call. A failure therefore means that the server
 * calls something vanilla does not, skips something vanilla calls, or calls it with other arguments or in another
 * order. Every test uses the empty 3x3x3 structure and changes the block at its center unless it says otherwise.</p>
 */
@GameTestGroup("vanilla_block_change")
public final class VanillaBlockChangeGameTests {

    private static final BlockPos CENTER = new BlockPos(1, 1, 1);
    // Level#setBlock passes its flags without UPDATE_NEIGHBORS and UPDATE_SUPPRESS_DROPS to the shape updates
    private static final int SHAPE_FLAGS = Block.UPDATE_CLIENTS;
    // The shape updates get one less than the recursion limit that the change itself got
    private static final int SHAPE_LIMIT = Block.UPDATE_LIMIT - 1;

    // Vanilla runs every statement of both methods once for air to stone with UPDATE_ALL
    @GameTest
    void placeStone(final GameTestHelper helper) {
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);
        final BlockState air = change.oldState;
        final BlockState stone = Blocks.STONE.defaultBlockState();
        final boolean light = change.lightDiffers(stone);

        final Result result = change.set(stone, Block.UPDATE_ALL, Block.UPDATE_LIMIT);

        BlockChangeTrace.assertCalls(new Calls()
            .section(stone)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(air, stone, false)
            .onPlace(stone, air, false)
            .setBlocksDirty()
            .sendBlockUpdated(change, Block.UPDATE_ALL)
            .blockUpdated(air.getBlock())
            .shapes(air, stone, VanillaBlockChangeGameTests.SHAPE_FLAGS, VanillaBlockChangeGameTests.SHAPE_LIMIT)
            .onBlockStateChange(air, stone)
            .list(), result.calls(), "air to stone with UPDATE_ALL");
        helper.assertValueEqual(result.returned(), true, "what Level#setBlock returned");
        helper.succeed();
    }

    // Without UPDATE_NEIGHBORS vanilla skips blockUpdated but still updates the neighbors' shapes
    @GameTest
    void placeStoneWithoutNeighborUpdates(final GameTestHelper helper) {
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);
        final BlockState air = change.oldState;
        final BlockState stone = Blocks.STONE.defaultBlockState();
        final boolean light = change.lightDiffers(stone);

        final Result result = change.set(stone, Block.UPDATE_CLIENTS, Block.UPDATE_LIMIT);

        BlockChangeTrace.assertCalls(new Calls()
            .section(stone)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(air, stone, false)
            .onPlace(stone, air, false)
            .setBlocksDirty()
            .sendBlockUpdated(change, Block.UPDATE_CLIENTS)
            .shapes(air, stone, VanillaBlockChangeGameTests.SHAPE_FLAGS, VanillaBlockChangeGameTests.SHAPE_LIMIT)
            .onBlockStateChange(air, stone)
            .list(), result.calls(), "air to stone with UPDATE_CLIENTS");
        helper.succeed();
    }

    // With UPDATE_KNOWN_SHAPE vanilla skips the three shape updates and nothing else
    @GameTest
    void placeStoneWithKnownShape(final GameTestHelper helper) {
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);
        final BlockState air = change.oldState;
        final BlockState stone = Blocks.STONE.defaultBlockState();
        final boolean light = change.lightDiffers(stone);
        final int flags = Block.UPDATE_ALL | Block.UPDATE_KNOWN_SHAPE;

        final Result result = change.set(stone, flags, Block.UPDATE_LIMIT);

        BlockChangeTrace.assertCalls(new Calls()
            .section(stone)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(air, stone, false)
            .onPlace(stone, air, false)
            .setBlocksDirty()
            .sendBlockUpdated(change, flags)
            .blockUpdated(air.getBlock())
            .onBlockStateChange(air, stone)
            .list(), result.calls(), "air to stone with UPDATE_ALL and UPDATE_KNOWN_SHAPE");
        helper.succeed();
    }

    // UPDATE_MOVE_BY_PISTON reaches onRemove and onPlace, and stays in the flags that the shape updates get
    @GameTest
    void placeStoneMovedByPiston(final GameTestHelper helper) {
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);
        final BlockState air = change.oldState;
        final BlockState stone = Blocks.STONE.defaultBlockState();
        final boolean light = change.lightDiffers(stone);
        final int flags = Block.UPDATE_ALL | Block.UPDATE_MOVE_BY_PISTON;

        final Result result = change.set(stone, flags, Block.UPDATE_LIMIT);

        BlockChangeTrace.assertCalls(new Calls()
            .section(stone)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(air, stone, true)
            .onPlace(stone, air, true)
            .setBlocksDirty()
            .sendBlockUpdated(change, flags)
            .blockUpdated(air.getBlock())
            .shapes(
                air,
                stone,
                Block.UPDATE_CLIENTS | Block.UPDATE_MOVE_BY_PISTON,
                VanillaBlockChangeGameTests.SHAPE_LIMIT
            )
            .onBlockStateChange(air, stone)
            .list(), result.calls(), "air to stone with UPDATE_ALL and UPDATE_MOVE_BY_PISTON");
        helper.succeed();
    }

    // The shape updates get one less than the recursion limit that Level#setBlock got
    @GameTest
    void placeStoneWithRecursionLimitOne(final GameTestHelper helper) {
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);
        final BlockState air = change.oldState;
        final BlockState stone = Blocks.STONE.defaultBlockState();
        final boolean light = change.lightDiffers(stone);

        final Result result = change.set(stone, Block.UPDATE_ALL, 1);

        BlockChangeTrace.assertCalls(new Calls()
            .section(stone)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(air, stone, false)
            .onPlace(stone, air, false)
            .setBlocksDirty()
            .sendBlockUpdated(change, Block.UPDATE_ALL)
            .blockUpdated(air.getBlock())
            .shapes(air, stone, VanillaBlockChangeGameTests.SHAPE_FLAGS, 0)
            .onBlockStateChange(air, stone)
            .list(), result.calls(), "air to stone with a recursion limit of 1");
        helper.succeed();
    }

    // A recursion limit of 0 skips the shape updates
    @GameTest
    void placeStoneWithRecursionLimitZero(final GameTestHelper helper) {
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);
        final BlockState air = change.oldState;
        final BlockState stone = Blocks.STONE.defaultBlockState();
        final boolean light = change.lightDiffers(stone);

        final Result result = change.set(stone, Block.UPDATE_ALL, 0);

        BlockChangeTrace.assertCalls(new Calls()
            .section(stone)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(air, stone, false)
            .onPlace(stone, air, false)
            .setBlocksDirty()
            .sendBlockUpdated(change, Block.UPDATE_ALL)
            .blockUpdated(air.getBlock())
            .onBlockStateChange(air, stone)
            .list(), result.calls(), "air to stone with a recursion limit of 0");
        helper.succeed();
    }

    // Vanilla still writes the same state into the section, sees the write change nothing and returns false
    @GameTest
    void setSameState(final GameTestHelper helper) {
        final BlockState stone = Blocks.STONE.defaultBlockState();
        helper.setBlock(VanillaBlockChangeGameTests.CENTER, stone);
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);

        final Result result = change.set(stone, Block.UPDATE_ALL, Block.UPDATE_LIMIT);

        BlockChangeTrace.assertCalls(new Calls()
            .section(stone)
            .list(), result.calls(), "stone to stone");
        helper.assertValueEqual(result.returned(), false, "what Level#setBlock returned");
        helper.succeed();
    }

    // Stone and dirt have the same light properties, so vanilla neither updates sky light sources nor checks light
    @GameTest
    void replaceStoneWithDirt(final GameTestHelper helper) {
        helper.setBlock(VanillaBlockChangeGameTests.CENTER, Blocks.STONE);
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);
        final BlockState stone = change.oldState;
        final BlockState dirt = Blocks.DIRT.defaultBlockState();
        final boolean light = change.lightDiffers(dirt);

        final Result result = change.set(dirt, Block.UPDATE_ALL, Block.UPDATE_LIMIT);

        BlockChangeTrace.assertCalls(new Calls()
            .section(dirt)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(stone, dirt, false)
            .onPlace(dirt, stone, false)
            .setBlocksDirty()
            .sendBlockUpdated(change, Block.UPDATE_ALL)
            .blockUpdated(stone.getBlock())
            .shapes(stone, dirt, VanillaBlockChangeGameTests.SHAPE_FLAGS, VanillaBlockChangeGameTests.SHAPE_LIMIT)
            .onBlockStateChange(stone, dirt)
            .list(), result.calls(), "stone to dirt");
        helper.succeed();
    }

    // A new block entity is added after onPlace, and a block with an analog output updates comparators after its
    // neighbors
    @GameTest
    void placeFurnace(final GameTestHelper helper) {
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);
        final BlockState air = change.oldState;
        final BlockState furnace = Blocks.FURNACE.defaultBlockState();
        final boolean light = change.lightDiffers(furnace);

        final Result result = change.set(furnace, Block.UPDATE_ALL, Block.UPDATE_LIMIT);

        BlockChangeTrace.assertCalls(new Calls()
            .section(furnace)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(air, furnace, false)
            .onPlace(furnace, air, false)
            .addBlockEntity(BlockEntityType.FURNACE)
            .setBlocksDirty()
            .sendBlockUpdated(change, Block.UPDATE_ALL)
            .blockUpdated(air.getBlock())
            .outputSignal(Blocks.FURNACE)
            .shapes(air, furnace, VanillaBlockChangeGameTests.SHAPE_FLAGS, VanillaBlockChangeGameTests.SHAPE_LIMIT)
            .onBlockStateChange(air, furnace)
            .list(), result.calls(), "air to furnace");
        helper.succeed();
    }

    // Turning a chest is a change within one block: its block entity stays, keeps its items and gets the new state
    @GameTest
    void turnChest(final GameTestHelper helper) {
        final BlockState north = Blocks.CHEST.defaultBlockState();
        helper.setBlock(VanillaBlockChangeGameTests.CENTER, north);
        final ChestBlockEntity chest = helper.getBlockEntity(VanillaBlockChangeGameTests.CENTER);
        chest.setItem(0, new ItemStack(Items.DIAMOND, 5));
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);
        final BlockState east = north.rotate(Rotation.CLOCKWISE_90);
        final boolean light = change.lightDiffers(east);

        final Result result = change.set(east, Block.UPDATE_ALL, Block.UPDATE_LIMIT);

        BlockChangeTrace.assertCalls(new Calls()
            .section(east)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(north, east, false)
            .onPlace(east, north, false)
            .setBlocksDirty()
            .sendBlockUpdated(change, Block.UPDATE_ALL)
            .blockUpdated(Blocks.CHEST)
            .outputSignal(Blocks.CHEST)
            .shapes(north, east, VanillaBlockChangeGameTests.SHAPE_FLAGS, VanillaBlockChangeGameTests.SHAPE_LIMIT)
            .onBlockStateChange(north, east)
            .list(), result.calls(), "a chest turned from north to east");
        final BlockEntity after = change.level.getBlockEntity(change.pos);
        helper.assertTrue(after == chest, "The chest's block entity was replaced by " + after);
        helper.assertValueEqual(chest.getBlockState(), east, "the chest block entity's state");
        helper.assertValueEqual(chest.getItem(0).getCount(), 5, "diamonds in the chest");
        helper.succeed();
    }

    // Replacing a chest drops its items and updates comparators from inside the chest's onRemove, then removes its
    // block entity, all before onPlace of the new block
    @GameTest
    void replaceChestWithStone(final GameTestHelper helper) {
        helper.setBlock(VanillaBlockChangeGameTests.CENTER, Blocks.CHEST);
        final ChestBlockEntity chest = helper.getBlockEntity(VanillaBlockChangeGameTests.CENTER);
        chest.setItem(0, new ItemStack(Items.DIAMOND, 5));
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);
        final BlockState old = change.oldState;
        final BlockState stone = Blocks.STONE.defaultBlockState();
        final boolean light = change.lightDiffers(stone);

        final Result result = change.set(stone, Block.UPDATE_ALL, Block.UPDATE_LIMIT);

        BlockChangeTrace.assertCalls(new Calls()
            .section(stone)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(old, stone, false)
            .outputSignal(Blocks.CHEST)
            .removeBlockEntity(Blocks.STONE)
            .onPlace(stone, old, false)
            .setBlocksDirty()
            .sendBlockUpdated(change, Block.UPDATE_ALL)
            .blockUpdated(Blocks.CHEST)
            .shapes(old, stone, VanillaBlockChangeGameTests.SHAPE_FLAGS, VanillaBlockChangeGameTests.SHAPE_LIMIT)
            .onBlockStateChange(old, stone)
            .list(), result.calls(), "a chest with items to stone");
        helper.assertTrue(change.level.getBlockEntity(change.pos) == null, "The chest's block entity is still there");
        helper.succeedWhen(() -> {
            final int diamonds = change.level.getEntitiesOfClass(ItemEntity.class, new AABB(change.pos).inflate(1.0))
                .stream()
                .map(ItemEntity::getItem)
                .filter(stack -> stack.is(Items.DIAMOND))
                .mapToInt(ItemStack::getCount)
                .sum();
            helper.assertValueEqual(diamonds, 5, "diamonds dropped from the replaced chest");
        });
    }

    // Level#destroyBlock plays the break effect and computes the drops while the block entity still exists, so a
    // shulker box drops with its items inside. Only then does it set the block to air and emit the destroy event
    @GameTest
    void destroyShulkerBox(final GameTestHelper helper) {
        helper.setBlock(VanillaBlockChangeGameTests.CENTER, Blocks.SHULKER_BOX);
        final ShulkerBoxBlockEntity box = helper.getBlockEntity(VanillaBlockChangeGameTests.CENTER);
        box.setItem(0, new ItemStack(Items.DIAMOND, 5));
        final Change change = new Change(helper, VanillaBlockChangeGameTests.CENTER);
        final BlockState shulker = change.oldState;
        final BlockState air = Blocks.AIR.defaultBlockState();
        final boolean light = change.lightDiffers(air);

        final Result result = change.destroy();

        BlockChangeTrace.assertCalls(new Calls()
            .levelEvent(2001)
            .dropResources(shulker, BlockEntityType.SHULKER_BOX)
            .section(air)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(shulker, air, false)
            .removeBlockEntity(Blocks.AIR)
            .outputSignal(Blocks.SHULKER_BOX)
            .onPlace(air, shulker, false)
            .setBlocksDirty()
            .sendBlockUpdated(change, Block.UPDATE_ALL)
            .blockUpdated(Blocks.SHULKER_BOX)
            .shapes(shulker, air, VanillaBlockChangeGameTests.SHAPE_FLAGS, VanillaBlockChangeGameTests.SHAPE_LIMIT)
            .onBlockStateChange(shulker, air)
            .gameEvent("block_destroy")
            .list(), result.calls(), "a shulker box with items destroyed with drops");
        helper.assertValueEqual(result.returned(), true, "what Level#destroyBlock returned");
        helper.succeed();
    }

    // A shulker box destroyed with drops drops itself with its items inside, since the drops are computed from its
    // block entity
    @GameTest
    void destroyShulkerBoxDropsItsContents(final GameTestHelper helper) {
        helper.setBlock(VanillaBlockChangeGameTests.CENTER, Blocks.SHULKER_BOX);
        final ShulkerBoxBlockEntity box = helper.getBlockEntity(VanillaBlockChangeGameTests.CENTER);
        box.setItem(0, new ItemStack(Items.DIAMOND, 5));
        final BlockPos pos = helper.absolutePos(VanillaBlockChangeGameTests.CENTER);
        final ServerLevel level = helper.getLevel();

        level.destroyBlock(pos, true);

        helper.succeedWhen(() -> {
            final List<ItemStack> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1.0))
                .stream()
                .map(ItemEntity::getItem)
                .toList();
            final List<ItemStack> boxes = drops.stream().filter(stack -> stack.is(Items.SHULKER_BOX)).toList();
            helper.assertValueEqual(boxes.size(), 1, "dropped shulker boxes, among " + drops);
            final int inside = boxes.getFirst()
                .getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY)
                .nonEmptyStream()
                .filter(stack -> stack.is(Items.DIAMOND))
                .mapToInt(ItemStack::getCount)
                .sum();
            helper.assertValueEqual(inside, 5, "diamonds inside the dropped shulker box");
        });
    }

    // A rail placed beside another rail turns toward it from its onPlace, through a nested Level#setBlock at the same
    // position. The outer Level#setBlock then finds a state other than the one it set, so vanilla skips all of its
    // world updates: the nested change already made them for the state that is really there.
    //
    // Uses rails on stone at (0,1,1) and (1,1,1), and records the one placed at (0,1,1).
    @GameTest
    void placeRailThatTurns(final GameTestHelper helper) {
        helper.setBlock(new BlockPos(0, 0, 1), Blocks.STONE);
        helper.setBlock(new BlockPos(1, 0, 1), Blocks.STONE);
        helper.setBlock(new BlockPos(1, 1, 1), Blocks.RAIL);
        final Change change = new Change(helper, new BlockPos(0, 1, 1));
        final BlockState air = change.oldState;
        final BlockState northSouth = Blocks.RAIL.defaultBlockState();
        final BlockState eastWest = northSouth.setValue(RailBlock.SHAPE, RailShape.EAST_WEST);
        final boolean light = change.lightDiffers(northSouth);
        final boolean turnLight = LightEngine.hasDifferentLightProperties(
            change.level.getChunkAt(change.pos),
            change.pos,
            northSouth,
            eastWest
        );

        final Result result = change.set(northSouth, Block.UPDATE_ALL, Block.UPDATE_LIMIT);

        BlockChangeTrace.assertCalls(new Calls()
            .section(northSouth)
            .heightmaps()
            .sectionStatus(change)
            .light(light)
            .onRemove(air, northSouth, false)
            .onPlace(northSouth, air, false)
            .section(eastWest)
            .heightmaps()
            .light(turnLight)
            .onRemove(northSouth, eastWest, false)
            .onPlace(eastWest, northSouth, false)
            .setBlocksDirty()
            .sendBlockUpdated(change, Block.UPDATE_ALL)
            .blockUpdated(Blocks.RAIL)
            .shapes(
                northSouth,
                eastWest,
                VanillaBlockChangeGameTests.SHAPE_FLAGS,
                VanillaBlockChangeGameTests.SHAPE_LIMIT
            )
            .onBlockStateChange(northSouth, eastWest)
            .list(), result.calls(), "a rail that turns toward its neighbor while it is placed");
        helper.assertValueEqual(result.returned(), true, "what the outer Level#setBlock returned");
        helper.assertBlockState(
            new BlockPos(0, 1, 1),
            state -> state == eastWest,
            () -> "the placed rail is not east-west"
        );
        helper.succeed();
    }

    // LevelChunk#setBlockState is public, and some mods write through it directly. Vanilla sets the block and returns
    // the state it replaced
    @GameTest
    void writeChunkDirectly(final GameTestHelper helper) {
        final BlockPos pos = helper.absolutePos(VanillaBlockChangeGameTests.CENTER);
        final ServerLevel level = helper.getLevel();
        final BlockState air = level.getBlockState(pos);

        final BlockState replaced = level.getChunkAt(pos).setBlockState(pos, Blocks.STONE.defaultBlockState(), false);

        helper.assertTrue(replaced == air, "LevelChunk#setBlockState returned " + replaced + " instead of " + air);
        helper.assertBlockPresent(Blocks.STONE, VanillaBlockChangeGameTests.CENTER);
        helper.succeed();
    }

    // An explosion removes a TNT block without dropping it, because TntBlock#dropFromExplosion is false, and primes it
    // through TntBlock#wasExploded instead. The explosion here comes from Level#explode with BLOCK interaction, as a
    // bed or respawn anchor explodes. The primed TNT is removed before its fuse runs out.
    @GameTest
    void blockExplosionPrimesTnt(final GameTestHelper helper) {
        helper.setBlock(VanillaBlockChangeGameTests.CENTER, Blocks.TNT);
        final BlockPos pos = helper.absolutePos(VanillaBlockChangeGameTests.CENTER);
        final ServerLevel level = helper.getLevel();
        final AABB area = new AABB(pos).inflate(1.0);

        level.explode(
            null,
            pos.getX() + 0.5,
            pos.getY() + 0.5,
            pos.getZ() + 0.5,
            1.0F,
            Level.ExplosionInteraction.BLOCK
        );

        helper.startSequence()
            .thenExecuteAfter(2, () -> {
                final List<PrimedTnt> primed = level.getEntitiesOfClass(PrimedTnt.class, area);
                primed.forEach(Entity::discard);
                final long dropped = level.getEntitiesOfClass(ItemEntity.class, area)
                    .stream()
                    .filter(item -> item.getItem().is(Items.TNT))
                    .count();
                helper.assertBlockPresent(Blocks.AIR, VanillaBlockChangeGameTests.CENTER);
                helper.assertTrue(
                    dropped == 0 && primed.size() == 1,
                    "Expected no TNT item and one primed TNT, but the explosion dropped "
                        + dropped
                        + " TNT items and primed "
                        + primed.size()
                        + " TNT"
                );
            })
            .thenSucceed();
    }

    // An explosion with BLOCK interaction decays its drops while the blockExplosionDropDecay rule is on, as it is by
    // default.
    //
    // Fills the structure with white wool around an explosion of power 2 at its center.
    @GameTest
    void blockExplosionDecaysDrops(final GameTestHelper helper) {
        final List<BlockPos> wool = VanillaBlockChangeGameTests.fillWithWool(helper);
        final BlockPos center = helper.absolutePos(VanillaBlockChangeGameTests.CENTER);
        final ServerLevel level = helper.getLevel();
        helper.assertTrue(
            level.getGameRules().getBoolean(GameRules.RULE_BLOCK_EXPLOSION_DROP_DECAY),
            "The blockExplosionDropDecay rule is off"
        );

        level.explode(
            null,
            center.getX() + 0.5,
            center.getY() + 0.5,
            center.getZ() + 0.5,
            2.0F,
            Level.ExplosionInteraction.BLOCK
        );

        helper.startSequence()
            .thenExecuteAfter(2, () -> VanillaBlockChangeGameTests.assertDropsDecayed(helper, wool))
            .thenSucceed();
    }

    // Primed TNT explodes with TNT interaction, which does not decay drops while the tntExplosionDropDecay rule is off,
    // as it is by default. Vanilla then gives the loot no explosion radius, so every destroyed wool block drops.
    //
    // Fills the structure with white wool around the primed TNT at its center.
    @GameTest(maxTicks = 40)
    void primedTntExplosionDropsEverything(final GameTestHelper helper) {
        final List<BlockPos> wool = VanillaBlockChangeGameTests.fillWithWool(helper);
        final BlockPos center = helper.absolutePos(VanillaBlockChangeGameTests.CENTER);
        final ServerLevel level = helper.getLevel();
        helper.assertFalse(
            level.getGameRules().getBoolean(GameRules.RULE_TNT_EXPLOSION_DROP_DECAY),
            "The tntExplosionDropDecay rule is on"
        );
        final PrimedTnt tnt = new PrimedTnt(level, center.getX() + 0.5, center.getY(), center.getZ() + 0.5, null);
        tnt.setFuse(1);
        VanillaBlockChangeGameTests.limitExplosionRadius(helper, tnt);

        level.addFreshEntity(tnt);

        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(tnt.isRemoved(), "The TNT has not exploded"))
            .thenExecuteAfter(2, () -> VanillaBlockChangeGameTests.assertDroppedEverything(helper, wool))
            .thenSucceed();
    }

    // A TNT minecart explodes with TNT interaction like primed TNT, so every destroyed wool block drops while the
    // tntExplosionDropDecay rule is off. A primed minecart explodes once vanilla's fuse of 80 ticks has run out.
    //
    // Fills the structure with white wool around the primed minecart at its center.
    @GameTest(maxTicks = 120)
    void tntMinecartExplosionDropsEverything(final GameTestHelper helper) {
        final List<BlockPos> wool = VanillaBlockChangeGameTests.fillWithWool(helper);
        final BlockPos center = helper.absolutePos(VanillaBlockChangeGameTests.CENTER);
        final ServerLevel level = helper.getLevel();
        helper.assertFalse(
            level.getGameRules().getBoolean(GameRules.RULE_TNT_EXPLOSION_DROP_DECAY),
            "The tntExplosionDropDecay rule is on"
        );
        final MinecartTNT minecart = new MinecartTNT(level, center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
        VanillaBlockChangeGameTests.limitExplosionRadius(helper, minecart);

        level.addFreshEntity(minecart);
        minecart.primeFuse();

        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(minecart.isRemoved(), "The TNT minecart has not exploded"))
            .thenExecuteAfter(2, () -> VanillaBlockChangeGameTests.assertDroppedEverything(helper, wool))
            .thenSucceed();
    }

    // An end crystal that is hurt explodes with BLOCK interaction, so its drops decay while the blockExplosionDropDecay
    // rule is on, as it is by default.
    //
    // Fills the structure with white wool around the crystal at its center.
    @GameTest
    void endCrystalExplosionDecaysDrops(final GameTestHelper helper) {
        final List<BlockPos> wool = VanillaBlockChangeGameTests.fillWithWool(helper);
        final BlockPos center = helper.absolutePos(VanillaBlockChangeGameTests.CENTER);
        final ServerLevel level = helper.getLevel();
        helper.assertTrue(
            level.getGameRules().getBoolean(GameRules.RULE_BLOCK_EXPLOSION_DROP_DECAY),
            "The blockExplosionDropDecay rule is off"
        );
        final EndCrystal crystal = new EndCrystal(level, center.getX() + 0.5, center.getY() + 0.5, center.getZ() + 0.5);
        VanillaBlockChangeGameTests.limitExplosionRadius(helper, crystal);
        level.addFreshEntity(crystal);

        crystal.hurt(level.damageSources().generic(), 1.0F);

        helper.startSequence()
            .thenExecuteAfter(2, () -> VanillaBlockChangeGameTests.assertDropsDecayed(helper, wool))
            .thenSucceed();
    }

    // An ignited creeper explodes with MOB interaction once it has swelled for 30 ticks, so its drops decay while the
    // mobGriefing and mobExplosionDropDecay rules are on, as they are by default.
    //
    // Fills the structure with white wool around the creeper at its center.
    @GameTest(maxTicks = 60)
    void creeperExplosionDecaysDrops(final GameTestHelper helper) {
        final List<BlockPos> wool = VanillaBlockChangeGameTests.fillWithWool(helper);
        final BlockPos center = helper.absolutePos(VanillaBlockChangeGameTests.CENTER);
        final ServerLevel level = helper.getLevel();
        helper.assertTrue(
            level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)
                && level.getGameRules().getBoolean(GameRules.RULE_MOB_EXPLOSION_DROP_DECAY),
            "The mobGriefing or mobExplosionDropDecay rule is off"
        );
        final Creeper creeper = new Creeper(EntityType.CREEPER, level);
        creeper.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
        VanillaBlockChangeGameTests.limitExplosionRadius(helper, creeper);
        // As GameTestHelper#spawn does: a creeper far from every player would despawn before it explodes
        creeper.setPersistenceRequired();

        level.addFreshEntity(creeper);
        creeper.ignite();

        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(creeper.isRemoved(), "The creeper has not exploded"))
            .thenExecuteAfter(2, () -> VanillaBlockChangeGameTests.assertDropsDecayed(helper, wool))
            .thenSucceed();
    }

    // A large fireball, as a ghast shoots, explodes with MOB interaction where it hits a block, so its drops decay
    // while the mobGriefing and mobExplosionDropDecay rules are on, as they are by default.
    //
    // Fills the structure with white wool around the fireball at its center, moving down onto the wool below it.
    @GameTest
    void largeFireballExplosionDecaysDrops(final GameTestHelper helper) {
        final List<BlockPos> wool = VanillaBlockChangeGameTests.fillWithWool(helper);
        final BlockPos center = helper.absolutePos(VanillaBlockChangeGameTests.CENTER);
        final ServerLevel level = helper.getLevel();
        helper.assertTrue(
            level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)
                && level.getGameRules().getBoolean(GameRules.RULE_MOB_EXPLOSION_DROP_DECAY),
            "The mobGriefing or mobExplosionDropDecay rule is off"
        );
        final LargeFireball fireball = new LargeFireball(EntityType.FIREBALL, level);
        fireball.moveTo(center.getX() + 0.5, center.getY() + 0.5, center.getZ() + 0.5);
        fireball.setDeltaMovement(0.0, -1.0, 0.0);
        VanillaBlockChangeGameTests.limitExplosionRadius(helper, fireball);

        level.addFreshEntity(fireball);

        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(fireball.isRemoved(), "The fireball has not exploded"))
            .thenExecuteAfter(2, () -> VanillaBlockChangeGameTests.assertDropsDecayed(helper, wool))
            .thenSucceed();
    }

    // A wither skull explodes with MOB interaction where it hits a block, so its drops decay while the mobGriefing and
    // mobExplosionDropDecay rules are on, as they are by default.
    //
    // Fills the structure with white wool around the skull at its center, moving down onto the wool below it.
    @GameTest
    void witherSkullExplosionDecaysDrops(final GameTestHelper helper) {
        final List<BlockPos> wool = VanillaBlockChangeGameTests.fillWithWool(helper);
        final BlockPos center = helper.absolutePos(VanillaBlockChangeGameTests.CENTER);
        final ServerLevel level = helper.getLevel();
        helper.assertTrue(
            level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)
                && level.getGameRules().getBoolean(GameRules.RULE_MOB_EXPLOSION_DROP_DECAY),
            "The mobGriefing or mobExplosionDropDecay rule is off"
        );
        final WitherSkull skull = new WitherSkull(EntityType.WITHER_SKULL, level);
        skull.moveTo(center.getX() + 0.5, center.getY() + 0.5, center.getZ() + 0.5);
        skull.setDeltaMovement(0.0, -1.0, 0.0);
        VanillaBlockChangeGameTests.limitExplosionRadius(helper, skull);

        level.addFreshEntity(skull);

        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(skull.isRemoved(), "The wither skull has not exploded"))
            .thenExecuteAfter(2, () -> VanillaBlockChangeGameTests.assertDropsDecayed(helper, wool))
            .thenSucceed();
    }

    /** Fills the structure with white wool around its center and returns the relative positions of the wool */
    private static List<BlockPos> fillWithWool(final GameTestHelper helper) {
        final List<BlockPos> wool = new ArrayList<>();
        BlockPos.betweenClosed(BlockPos.ZERO, new BlockPos(2, 2, 2)).forEach(relative -> {
            if (!relative.equals(VanillaBlockChangeGameTests.CENTER)) {
                helper.setBlock(relative, Blocks.WHITE_WOOL);
                wool.add(relative.immutable());
            }
        });
        return wool;
    }

    /** Counts the wool blocks that are gone from the structure and the wool items lying around it */
    private static WoolOutcome woolOutcome(final GameTestHelper helper, final List<BlockPos> wool) {
        final ServerLevel level = helper.getLevel();
        final AABB around = new AABB(helper.absolutePos(VanillaBlockChangeGameTests.CENTER)).inflate(3.0);
        final long destroyed = wool.stream()
            .filter(relative -> !level.getBlockState(helper.absolutePos(relative)).is(Blocks.WHITE_WOOL))
            .count();
        final int dropped = level.getEntitiesOfClass(ItemEntity.class, around)
            .stream()
            .map(ItemEntity::getItem)
            .filter(stack -> stack.is(Items.WHITE_WOOL))
            .mapToInt(ItemStack::getCount)
            .sum();
        return new WoolOutcome(destroyed, dropped);
    }

    /**
     * Gives the explosive Sponge's explosion radius key of 2, so that its explosion stays inside the structure. The
     * game rules that decide whether the drops decay do not depend on the radius.
     */
    private static void limitExplosionRadius(final GameTestHelper helper, final Entity explosive) {
        helper.assertTrue(
            ((DataHolder.Mutable) explosive).offer(Keys.EXPLOSION_RADIUS, 2).isSuccessful(),
            "The explosion radius of " + explosive + " was not set"
        );
    }

    /**
     * Asserts that the explosion decayed its drops. Vanilla gives the loot an explosion radius, so each wool block
     * survives as an item with a chance of one in the radius, which is one in two here. The chance that every
     * destroyed block still drops is at most 1 in 256 once eight or more are destroyed.
     */
    private static void assertDropsDecayed(final GameTestHelper helper, final List<BlockPos> wool) {
        final WoolOutcome outcome = VanillaBlockChangeGameTests.woolOutcome(helper, wool);
        helper.assertTrue(
            outcome.destroyed() >= 8,
            "The explosion destroyed only " + outcome.destroyed() + " wool blocks"
        );
        helper.assertTrue(
            outcome.dropped() < outcome.destroyed(),
            "Every one of the "
                + outcome.destroyed()
                + " destroyed wool blocks dropped, so the explosion did not decay its drops"
        );
    }

    /** Asserts that the explosion destroyed wool and that every destroyed wool block dropped */
    private static void assertDroppedEverything(final GameTestHelper helper, final List<BlockPos> wool) {
        final WoolOutcome outcome = VanillaBlockChangeGameTests.woolOutcome(helper, wool);
        helper.assertTrue(outcome.destroyed() > 0, "The explosion destroyed no wool");
        helper.assertValueEqual(outcome.dropped(), (int) outcome.destroyed(), "wool items dropped by the explosion");
    }

    /** The calls that a change made at its position, and what the changing method returned */
    private record Result(List<String> calls, boolean returned) {
    }

    /** The wool blocks that an explosion destroyed and the wool items that it dropped */
    private record WoolOutcome(long destroyed, int dropped) {
    }

    /**
     * A block change about to happen at one position. It reads the conditions that vanilla checks while the change
     * runs, so that a test can tell which of vanilla's optional calls to expect.
     */
    private static final class Change {

        private final ServerLevel level;
        private final BlockPos pos;
        private final BlockState oldState;
        private final boolean sectionWasEmpty;
        private final boolean blockTicking;

        Change(final GameTestHelper helper, final BlockPos relative) {
            this.level = helper.getLevel();
            this.pos = helper.absolutePos(relative);
            this.oldState = this.level.getBlockState(this.pos);
            this.sectionWasEmpty = this.section().hasOnlyAir();
            this.blockTicking = this.level.getChunkAt(this.pos)
                .getFullStatus()
                .isOrAfter(FullChunkStatus.BLOCK_TICKING);
        }

        /** Gets whether vanilla checks light for the new state, from LightEngine#hasDifferentLightProperties */
        boolean lightDiffers(final BlockState newState) {
            return LightEngine.hasDifferentLightProperties(
                this.level.getChunkAt(this.pos),
                this.pos,
                this.oldState,
                newState
            );
        }

        /** Sets the new state through Level#setBlock and returns the calls it made at the position */
        Result set(final BlockState newState, final int flags, final int limit) {
            final boolean[] returned = new boolean[1];
            final List<String> calls = BlockChangeTrace.record(
                this.pos,
                () -> returned[0] = this.level.setBlock(this.pos, newState, flags, limit)
            );
            return new Result(calls, returned[0]);
        }

        /** Destroys the block with drops through Level#destroyBlock and returns the calls it made at the position */
        Result destroy() {
            final boolean[] returned = new boolean[1];
            final List<String> calls = BlockChangeTrace.record(
                this.pos,
                () -> returned[0] = this.level.destroyBlock(this.pos, true)
            );
            return new Result(calls, returned[0]);
        }

        /** Gets the chunk section that holds the position */
        LevelChunkSection section() {
            final LevelChunk chunk = this.level.getChunkAt(this.pos);
            return chunk.getSection(chunk.getSectionIndex(this.pos.getY()));
        }
    }

    /**
     * The calls that vanilla makes at the changed position, added in the order of the vanilla statements that make
     * them. Each method says which statement it stands for, and adds exactly what the probe mixins record for it.
     */
    private static final class Calls {

        private final List<String> calls = new ArrayList<>();

        /** Adds LevelChunk#setBlockState's write into the chunk section */
        Calls section(final BlockState state) {
            this.calls.add("section.setBlockState " + BlockChangeTrace.describe(state));
            return this;
        }

        /** Adds the four heightmap updates that LevelChunk#setBlockState makes after a write that changed something */
        Calls heightmaps() {
            for (int i = 0; i < 4; i++) {
                this.calls.add("heightmap.update");
            }
            return this;
        }

        /**
         * Adds the light engine's section status update. LevelChunk#setBlockState makes it when the write filled an
         * empty section or emptied one, which the change tells after it ran.
         */
        Calls sectionStatus(final Change change) {
            final boolean empty = change.section().hasOnlyAir();
            if (empty != change.sectionWasEmpty) {
                this.calls.add("lightEngine.updateSectionStatus empty=" + empty);
            }
            return this;
        }

        /** Adds the sky light source update and light check that vanilla makes when the light properties differ */
        Calls light(final boolean differ) {
            if (differ) {
                this.calls.add("skyLightSources.update");
                this.calls.add("lightEngine.checkBlock");
            }
            return this;
        }

        /** Adds the old state's onRemove, which LevelChunk#setBlockState calls on a server for every write */
        Calls onRemove(final BlockState oldState, final BlockState newState, final boolean moving) {
            this.calls.add("onRemove "
                + BlockChangeTrace.describe(oldState)
                + " -> "
                + BlockChangeTrace.describe(newState)
                + (moving ? " moving" : ""));
            return this;
        }

        /** Adds the new state's onPlace, which LevelChunk#setBlockState calls once the new block is still there */
        Calls onPlace(final BlockState newState, final BlockState oldState, final boolean moving) {
            this.calls.add("onPlace "
                + BlockChangeTrace.describe(newState)
                + " <- "
                + BlockChangeTrace.describe(oldState)
                + (moving ? " moving" : ""));
            return this;
        }

        /** Adds the new block entity that LevelChunk#setBlockState creates when the position has none */
        Calls addBlockEntity(final BlockEntityType<?> type) {
            this.calls.add("chunk.addAndRegisterBlockEntity "
                + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type).getPath());
            return this;
        }

        /**
         * Adds the removal of a block entity from the chunk, as Level#removeBlockEntity makes it. Forge and NeoForge
         * patch that method to update the comparators around the position afterwards, with the block now there.
         */
        Calls removeBlockEntity(final Block now) {
            this.calls.add("chunk.removeBlockEntity");
            if (!"spongevanilla".equals(Sponge.platform().container(Platform.Component.IMPLEMENTATION).metadata().id())) {
                this.outputSignal(now);
            }
            return this;
        }

        /** Adds an update of the comparators around the position */
        Calls outputSignal(final Block block) {
            this.calls.add("updateNeighbourForOutputSignal " + BuiltInRegistries.BLOCK.getKey(block).getPath());
            return this;
        }

        /** Adds Level#setBlock's setBlocksDirty, which it calls when the block it finds differs from the old one */
        Calls setBlocksDirty() {
            this.calls.add("setBlocksDirty");
            return this;
        }

        /** Adds the client update, which Level#setBlock sends with UPDATE_CLIENTS once the chunk ticks blocks */
        Calls sendBlockUpdated(final Change change, final int flags) {
            if (change.blockTicking) {
                this.calls.add("sendBlockUpdated flags=" + flags);
            }
            return this;
        }

        /** Adds Level#setBlock's neighbor update for the old block, which it makes with UPDATE_NEIGHBORS */
        Calls blockUpdated(final Block oldBlock) {
            this.calls.add("blockUpdated " + BuiltInRegistries.BLOCK.getKey(oldBlock).getPath());
            return this;
        }

        /**
         * Adds Level#setBlock's three shape updates: the old state's indirect neighbors, then the new state's direct
         * and indirect neighbors.
         */
        Calls shapes(final BlockState oldState, final BlockState newState, final int flags, final int limit) {
            final String arguments = " flags=" + flags + " limit=" + limit;
            this.calls.add("updateIndirectNeighbourShapes " + BlockChangeTrace.describe(oldState) + arguments);
            this.calls.add("updateNeighbourShapes " + BlockChangeTrace.describe(newState) + arguments);
            this.calls.add("updateIndirectNeighbourShapes " + BlockChangeTrace.describe(newState) + arguments);
            return this;
        }

        /** Adds Level#setBlock's last call, which updates points of interest on a server */
        Calls onBlockStateChange(final BlockState oldState, final BlockState newState) {
            this.calls.add("onBlockStateChange "
                + BlockChangeTrace.describe(oldState)
                + " -> "
                + BlockChangeTrace.describe(newState));
            return this;
        }

        /** Adds a level event, such as the 2001 break effect of Level#destroyBlock */
        Calls levelEvent(final int type) {
            this.calls.add("levelEvent " + type);
            return this;
        }

        /** Adds Level#destroyBlock's drop computation, with the block entity it read the drops from */
        Calls dropResources(final BlockState state, final BlockEntityType<?> type) {
            this.calls.add("dropResources "
                + BlockChangeTrace.describe(state)
                + " from "
                + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type).getPath());
            return this;
        }

        /** Adds a game event emitted at the position */
        Calls gameEvent(final String event) {
            this.calls.add("gameEvent " + event);
            return this;
        }

        List<String> list() {
            return List.copyOf(this.calls);
        }
    }
}
