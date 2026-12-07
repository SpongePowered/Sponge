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
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.test.gametest.player.InteractSecondaryGameTests;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Tests that what mods do on a click still works on SpongeForge as it does on plain Forge. The click is a player's, or
 * a fake player's that a mod made. The tests centre on the block snapshots that Forge captures for an item use and
 * restores when its place event is cancelled. Each test emulates a pattern found in released mods and names the plain
 * Forge result. It asserts that result, unless its comment says that Sponge differs on purpose.
 *
 * <p>Every test uses the empty 3x3x3 structure. A beacon at the south east corner stands in for a mod's block entity,
 * whose tick the fake player tests run in. Forge 1.21.4 has no fake player type, so a mod's fake player is a mock
 * player that the test calls directly instead of through a packet. A player is given its items in the test's first tick
 * and clicks in the next one, for the reason that {@link InteractSecondaryGameTests} gives. A test registers its
 * listeners right before its click and removes them right after it. A listener for place events writes each one down as
 * its block and its position relative to the test, such as {@code stone at (1, 1, 1)}, with {@code multi} in front of a
 * multi place event.</p>
 */
@GameTestGroup("interaction_mods")
public final class InteractionModGameTests {

    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = InteractionModGameTests.FLOOR.above();
    private static final BlockPos BESIDE = new BlockPos(0, 1, 1);
    private static final BlockPos BLOCK_ENTITY = new BlockPos(2, 1, 2);

    // Modular Routers, Cyclic, Actually Additions and others use an item on a block with their own fake player from a
    // block entity's tick. Plain Forge places the block, fires one place event for that player and leaves capture off.
    @GameTest
    void fakePlayerPlacesFromABlockEntityTick(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionModGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer fakePlayer = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        final BlockPos floor = helper.absolutePos(InteractionModGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            final List<String> placeEvents = new ArrayList<>();
            final List<Entity> placers = new ArrayList<>();
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> {
                final String multi = event instanceof BlockEvent.EntityMultiPlaceEvent ? "multi " : "";
                final String block = BuiltInRegistries.BLOCK.getKey(event.getPlacedBlock().getBlock()).getPath();
                placeEvents.add(multi + block + " at (" + event.getPos().subtract(origin).toShortString() + ")");
                placers.add(event.getEntity());
            };
            MinecraftForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                BlockEvent.EntityPlaceEvent.class,
                places
            );
            final AtomicReference<InteractionResult> result = new AtomicReference<>();
            try {
                // Runs the use inside the tick of the beacon's block entity, as a mod's fake player places blocks
                TrackingUtil.tickTileEntity(helper.getBlockEntity(InteractionModGameTests.BLOCK_ENTITY), () -> {
                    result.set(fakePlayer.gameMode.useItemOn(
                        fakePlayer,
                        level,
                        fakePlayer.getMainHandItem(),
                        InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0), Direction.UP, floor, false)
                    ));
                });
            } finally {
                MinecraftForge.EVENT_BUS.unregister(places);
            }

            // The tick swallows what its body throws, and runs nothing when the block entity does not tick
            helper.assertTrue(result.get() != null, "Expected the beacon's tick to run the use to its end");
            helper.assertTrue(result.get().consumesAction(), "Expected the use to succeed, was " + result.get());
            helper.assertBlockPresent(Blocks.STONE, InteractionModGameTests.CENTER);
            helper.assertValueEqual(fakePlayer.getMainHandItem().getCount(), 1, "stone left in hand");
            helper.assertValueEqual(placeEvents, List.of("stone at (1, 1, 1)"), "place events");
            helper.assertValueEqual(placers, List.of(fakePlayer), "entities of the place events");
            helper.assertFalse(level.captureBlockSnapshots, "Expected the capture to be off");
            helper.assertValueEqual(level.capturedBlockSnapshots, List.of(), "captured snapshots");
            helper.succeed();
        });
    }

    // A claim mod cancels the placement of TNT beside a redstone block. On plain Forge the cancelled TNT never primes,
    // nothing is placed and the player keeps the TNT. The second placement is let through as the control, and it shows
    // that TNT placed there does prime.
    @GameTest
    void cancelledPlacementOfPoweredTntLeavesNoPrimedTnt(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionModGameTests.BESIDE, Blocks.REDSTONE_BLOCK);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.TNT, 2));
        helper.runAfterDelay(1, () -> {
            final Consumer<BlockEvent.EntityPlaceEvent> claim = event -> event.setCanceled(true);
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, claim);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.FLOOR);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(claim);
            }
            final List<PrimedTnt> primed = helper.getLevel()
                .getEntitiesOfClass(PrimedTnt.class, helper.getBounds().inflate(2.0));
            final int primedCount = primed.size();
            // No primed TNT may stay behind, because it would blow up among the other tests of the batch
            primed.forEach(Entity::discard);

            helper.assertValueEqual(primedCount, 0, "number of primed TNT");
            helper.assertBlockPresent(Blocks.AIR, InteractionModGameTests.CENTER);
            helper.assertValueEqual(player.getMainHandItem().getCount(), 2, "TNT left in hand");

            Clicks.rightClickTopOf(helper, player, InteractionModGameTests.FLOOR);
            final List<PrimedTnt> control = helper.getLevel()
                .getEntitiesOfClass(PrimedTnt.class, helper.getBounds().inflate(2.0));
            final int controlCount = control.size();
            control.forEach(Entity::discard);

            helper.assertValueEqual(controlCount, 1, "number of primed TNT after the control placement");
            helper.succeed();
        });
    }
}
