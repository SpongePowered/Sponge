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
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.event.entity.player.BonemealEvent;
import net.minecraftforge.event.level.BlockEvent;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.event.Event;
import org.spongepowered.api.event.EventContextKeys;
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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Tests that what mods do on a click still works on SpongeForge as it does on plain Forge. The click is a player's, or
 * one that a mod makes with a fake player of its own. The tests centre on the block snapshots that Forge captures for
 * an item use and restores when its place event is cancelled. Each test emulates a pattern found in released mods,
 * names the plain Forge result and asserts it. Sponge leaves the capture, the place event and the restore to Forge.
 *
 * <p>Code that a mod runs inside the use of its item is run by {@link ItemUseProbe} from the head of an axe's
 * {@code useOn}, so no test item has to be registered. It runs in the phase of the click and inside Forge's hook around
 * the use, as the code of a mod's item does. A listener of a Forge event would not do, because Sponge runs every such
 * listener in a phase of its own.</p>
 *
 * <p>Every test uses the empty 3x3x3 structure. A beacon at the south east corner stands in for a mod's block entity,
 * whose tick the fake player tests run in. Forge 1.21.10 has no fake player type, so a mod's fake player is a mock
 * player that the test calls directly instead of through a packet. A player is given its items in the test's first tick
 * and clicks in the next one, for the reason that {@link InteractSecondaryGameTests} gives. A test registers its
 * listeners right before its click and removes them right after it. A listener for place events writes each one down as
 * its block and its position relative to the test, such as {@code stone at (1, 1, 1)}, with {@code multi} in front of a
 * multi place event.</p>
 *
 * <p>Forge's event bus posts a multi place event only to the listeners of that event, and not to those of the place
 * event. A listener for place events is therefore registered with both buses.</p>
 */
@GameTestGroup("interaction_mods")
public final class InteractionModGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = InteractionModGameTests.FLOOR.above();
    private static final BlockPos BESIDE = new BlockPos(0, 1, 1);
    private static final BlockPos FLOOR_BESIDE = InteractionModGameTests.BESIDE.below();
    private static final BlockPos BLOCK_ENTITY = new BlockPos(2, 1, 2);

    // Modular Routers, Cyclic, Actually Additions and others use an item on a block with their own fake player from a
    // block entity's tick. Plain Forge places the block, fires one place event for that player and leaves capture off.
    @GameTest(structure = InteractionModGameTests.EMPTY)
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
            final var placesRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(places);
            final Consumer<BlockEvent.EntityMultiPlaceEvent> multiPlaces = places::accept;
            final var multiPlacesRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiPlaces);
            final AtomicReference<InteractionResult> result = new AtomicReference<>();
            try {
                // Runs the use inside the tick of the beacon's block entity, as a mod's fake player places blocks
                final BlockEntity beacon = helper.getBlockEntity(
                    InteractionModGameTests.BLOCK_ENTITY,
                    BlockEntity.class
                );
                TrackingUtil.tickTileEntity(beacon, () -> {
                    result.set(fakePlayer.gameMode.useItemOn(
                        fakePlayer,
                        level,
                        fakePlayer.getMainHandItem(),
                        InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0), Direction.UP, floor, false)
                    ));
                });
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(placesRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiPlacesRegistration);
            }

            // The tick swallows what its body throws, and runs nothing when the block entity does not tick
            GameTestAssertions.assertTrue(
                helper,
                result.get() != null,
                "Expected the beacon's tick to run the use to its end"
            );
            GameTestAssertions.assertTrue(
                helper,
                result.get().consumesAction(),
                "Expected the use to succeed, was " + result.get()
            );
            helper.assertBlockPresent(Blocks.STONE, InteractionModGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                fakePlayer.getMainHandItem().getCount(),
                1,
                "stone left in hand"
            );
            GameTestAssertions.assertValueEqual(helper, placeEvents, List.of("stone at (1, 1, 1)"), "place events");
            GameTestAssertions.assertValueEqual(helper, placers, List.of(fakePlayer), "entities of the place events");
            GameTestAssertions.assertFalse(helper, level.captureBlockSnapshots, "Expected the capture to be off");
            GameTestAssertions.assertValueEqual(helper, level.capturedBlockSnapshots, List.of(), "captured snapshots");
            helper.succeed();
        });
    }

    // A mod's block entity such as the Industrial Foregoing block placer puts its own slot's stack in its fake player's
    // hand, places through Forge's hook in its tick and never reads the hand back. When a claim mod cancels the place
    // event, plain Forge leaves a copy of the stack from before the use in the hand, and the slot's stack as the use
    // left it. So the block entity loses a block with every cancelled placement, on plain Forge and here. Plain
    // NeoForge puts the count of that very stack back instead.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void cancelledFakePlayerPlacementLeavesACopyOfTheStackInTheHand(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionModGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer fakePlayer = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        final BlockPos floor = helper.absolutePos(InteractionModGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final ItemStack slot = new ItemStack(Items.STONE, 2);
            fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, slot);
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> true;
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            final AtomicReference<InteractionResult> result = new AtomicReference<>();
            try {
                final BlockEntity beacon = helper.getBlockEntity(
                    InteractionModGameTests.BLOCK_ENTITY,
                    BlockEntity.class
                );
                TrackingUtil.tickTileEntity(beacon, () -> {
                    result.set(ForgeHooks.onPlaceItemIntoWorld(new UseOnContext(
                        fakePlayer,
                        InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0), Direction.UP, floor, false)
                    )));
                });
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
            }

            GameTestAssertions.assertTrue(
                helper,
                result.get() != null,
                "Expected the beacon's tick to run the hook to its end"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                result.get(),
                InteractionResult.FAIL,
                "result of the placement"
            );
            GameTestAssertions.assertValueEqual(helper, slot.getCount(), 1, "stone left in the slot's stack");
            GameTestAssertions.assertTrue(
                helper,
                fakePlayer.getMainHandItem() != slot,
                "Expected a copy of the slot's stack in the hand"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                fakePlayer.getMainHandItem().getCount(),
                2,
                "stone in the copy in the hand"
            );
            helper.assertBlockPresent(Blocks.AIR, InteractionModGameTests.CENTER);
            helper.succeed();
        });
    }

    // On plain Forge the cancelled block is gone before the hook returns, since Forge restores the snapshots that it
    // captured. A mod that looks at the spot right after the hook finds it empty.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void cancelledFakePlayerPlacementIsGoneBeforeTheHookReturns(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionModGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer fakePlayer = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        final BlockPos floor = helper.absolutePos(InteractionModGameTests.FLOOR);
        final BlockPos center = helper.absolutePos(InteractionModGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> true;
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            final AtomicReference<BlockState> centerAfterTheHook = new AtomicReference<>();
            try {
                final BlockEntity beacon = helper.getBlockEntity(
                    InteractionModGameTests.BLOCK_ENTITY,
                    BlockEntity.class
                );
                TrackingUtil.tickTileEntity(beacon, () -> {
                    ForgeHooks.onPlaceItemIntoWorld(new UseOnContext(
                        fakePlayer,
                        InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0), Direction.UP, floor, false)
                    ));
                    centerAfterTheHook.set(level.getBlockState(center));
                });
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
            }

            GameTestAssertions.assertTrue(
                helper,
                centerAfterTheHook.get() != null,
                "Expected the beacon's tick to run the hook to its end"
            );
            GameTestAssertions.assertTrue(
                helper,
                centerAfterTheHook.get().isAir(),
                "Expected the center to be air as soon as the hook returned, was " + centerAfterTheHook.get()
            );
            helper.succeed();
        });
    }

    // A claim mod cancels the placement of TNT beside a redstone block. On plain Forge the cancelled TNT never primes,
    // nothing is placed and the player keeps the TNT. The second placement is let through as the control, and it shows
    // that TNT placed there does prime.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void cancelledPlacementOfPoweredTntLeavesNoPrimedTnt(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionModGameTests.BESIDE, Blocks.REDSTONE_BLOCK);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.TNT, 2));
        helper.runAfterDelay(1, () -> {
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> true;
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.FLOOR);
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
            }
            final List<PrimedTnt> primed = helper.getLevel()
                .getEntitiesOfClass(PrimedTnt.class, helper.getBounds().inflate(2.0));
            final int primedCount = primed.size();
            // No primed TNT may stay behind, because it would blow up among the other tests of the batch
            primed.forEach(Entity::discard);

            GameTestAssertions.assertValueEqual(helper, primedCount, 0, "number of primed TNT");
            helper.assertBlockPresent(Blocks.AIR, InteractionModGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "TNT left in hand");

            Clicks.rightClickTopOf(helper, player, InteractionModGameTests.FLOOR);
            final List<PrimedTnt> control = helper.getLevel()
                .getEntitiesOfClass(PrimedTnt.class, helper.getBounds().inflate(2.0));
            final int controlCount = control.size();
            control.forEach(Entity::discard);

            GameTestAssertions.assertValueEqual(
                helper,
                controlCount,
                1,
                "number of primed TNT after the control placement"
            );
            helper.succeed();
        });
    }

    // Plain Forge holds back the TNT's onPlace until its place event has passed, so the event names TNT and not the
    // air that the primed TNT leaves behind. A mod that restricts placements by their block recognises the TNT.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void placeEventOfPoweredTntNamesTheTnt(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionModGameTests.BESIDE, Blocks.REDSTONE_BLOCK);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.TNT, 2));
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        helper.runAfterDelay(1, () -> {
            final List<String> placeEvents = new ArrayList<>();
            // Cancels the placement as well, so that no primed TNT stays behind among the other tests
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> {
                final String multi = event instanceof BlockEvent.EntityMultiPlaceEvent ? "multi " : "";
                final String block = BuiltInRegistries.BLOCK.getKey(event.getPlacedBlock().getBlock()).getPath();
                placeEvents.add(multi + block + " at (" + event.getPos().subtract(origin).toShortString() + ")");
                return true;
            };
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.FLOOR);
            } finally {
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
            }

            GameTestAssertions.assertValueEqual(helper, placeEvents, List.of("tnt at (1, 1, 1)"), "place events");
            helper.succeed();
        });
    }

    // Exchangers switches the capture off inside its item use, exchanges, and switches it back on as it believes Forge
    // had it. Plain Forge switches the capture off once the item use returns.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void captureSwitchedOnInsideAnItemUseIsOffAfterIt(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.CENTER, Blocks.OAK_LOG);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos beside = helper.absolutePos(InteractionModGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> {
                level.captureBlockSnapshots = false;
                level.setBlock(beside, Blocks.STONE.defaultBlockState(), 3);
                level.captureBlockSnapshots = true;
            };
            final boolean capturingAfter;
            final int capturedAfter;
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
                capturingAfter = level.captureBlockSnapshots;
                capturedAfter = level.capturedBlockSnapshots.size();
                // Turns a leaked capture off again, since every later test in the batch shares the level
                level.captureBlockSnapshots = false;
                level.capturedBlockSnapshots.clear();
            }

            // The stone shows that the exchanger ran inside the item use
            helper.assertBlockPresent(Blocks.STONE, InteractionModGameTests.BESIDE);
            helper.assertBlockPresent(Blocks.STRIPPED_OAK_LOG, InteractionModGameTests.CENTER);
            GameTestAssertions.assertFalse(helper, capturingAfter, "Expected the capture to be off after the item use");
            GameTestAssertions.assertValueEqual(helper, capturedAfter, 0, "snapshots left in the list");
            helper.succeed();
        });
    }

    // A mod's item can change its own stack inside its use, such as one that takes a component off once it is spent.
    // Plain Forge leaves the stack as the use left it once the place event has passed. The use here takes the axe's
    // name away, and the axe must not have it back after the click.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void componentRemovedInsideAnItemUseStaysRemoved(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.CENTER, Blocks.OAK_LOG);
        final ItemStack axe = new ItemStack(Items.IRON_AXE);
        axe.set(DataComponents.CUSTOM_NAME, Component.literal("named"));
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, axe);
        helper.runAfterDelay(1, () -> {
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> player.getMainHandItem().remove(DataComponents.CUSTOM_NAME);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
            }

            // The stripped log shows that the use ran and that its place event passed
            helper.assertBlockPresent(Blocks.STRIPPED_OAK_LOG, InteractionModGameTests.CENTER);
            GameTestAssertions.assertFalse(
                helper,
                player.getMainHandItem().has(DataComponents.CUSTOM_NAME),
                "Expected the axe to stay without the name that its use removed"
            );
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "axe damage");
            helper.succeed();
        });
    }

    // A claim mod cancels the place event of an item whose use has put a component on its own stack. Plain Forge leaves
    // a copy of the stack from before the use in the hand, without that component.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void componentAddedInsideACancelledItemUseIsTakenBack(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.CENTER, Blocks.OAK_LOG);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger named = new AtomicInteger();
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> {
                player.getMainHandItem().set(DataComponents.CUSTOM_NAME, Component.literal("used"));
                named.incrementAndGet();
            };
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> true;
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
            }

            GameTestAssertions.assertValueEqual(helper, named.get(), 1, "number of uses that named the axe");
            // The log shows that the place event was cancelled and the stripped log rolled back
            helper.assertBlockPresent(Blocks.OAK_LOG, InteractionModGameTests.CENTER);
            GameTestAssertions.assertFalse(
                helper,
                player.getMainHandItem().has(DataComponents.CUSTOM_NAME),
                "Expected the axe to be without the name that its cancelled use added"
            );
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 0, "axe damage");
            helper.succeed();
        });
    }

    // The control for the two tests below. A change that a mod's item makes inside its use with the capture left on is
    // part of the use, so plain Forge fires one multi place event for it and the stripped log.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void changesMadeInsideAnItemUseJoinThePlaceEvent(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.CENTER, Blocks.OAK_LOG);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        final BlockPos beside = helper.absolutePos(InteractionModGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> level.setBlock(beside, Blocks.STONE.defaultBlockState(), 3);
            final List<String> placeEvents = new ArrayList<>();
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> {
                final String multi = event instanceof BlockEvent.EntityMultiPlaceEvent ? "multi " : "";
                final String block = BuiltInRegistries.BLOCK.getKey(event.getPlacedBlock().getBlock()).getPath();
                placeEvents.add(multi + block + " at (" + event.getPos().subtract(origin).toShortString() + ")");
            };
            final var placesRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(places);
            final Consumer<BlockEvent.EntityMultiPlaceEvent> multiPlaces = places::accept;
            final var multiPlacesRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiPlaces);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
                BlockEvent.EntityPlaceEvent.BUS.removeListener(placesRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiPlacesRegistration);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                placeEvents,
                List.of("multi stone at (0, 1, 1)"),
                "place events"
            );
            helper.assertBlockPresent(Blocks.STONE, InteractionModGameTests.BESIDE);
            helper.assertBlockPresent(Blocks.STRIPPED_OAK_LOG, InteractionModGameTests.CENTER);
            helper.succeed();
        });
    }

    // JustDireThings, SuperPipeSlide and locks-reforged switch the capture off around changes inside an item use, so
    // that Forge neither reports nor rolls them back. Plain Forge fires one place event for the stripped log alone.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void changesMadeWithTheCaptureOffStayOutOfThePlaceEvent(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.CENTER, Blocks.OAK_LOG);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        final BlockPos beside = helper.absolutePos(InteractionModGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> {
                final boolean capturing = level.captureBlockSnapshots;
                level.captureBlockSnapshots = false;
                try {
                    level.setBlock(beside, Blocks.STONE.defaultBlockState(), 3);
                } finally {
                    level.captureBlockSnapshots = capturing;
                }
            };
            final List<String> placeEvents = new ArrayList<>();
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> {
                final String multi = event instanceof BlockEvent.EntityMultiPlaceEvent ? "multi " : "";
                final String block = BuiltInRegistries.BLOCK.getKey(event.getPlacedBlock().getBlock()).getPath();
                placeEvents.add(multi + block + " at (" + event.getPos().subtract(origin).toShortString() + ")");
            };
            final var placesRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(places);
            final Consumer<BlockEvent.EntityMultiPlaceEvent> multiPlaces = places::accept;
            final var multiPlacesRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiPlaces);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
                BlockEvent.EntityPlaceEvent.BUS.removeListener(placesRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiPlacesRegistration);
            }

            // The stone shows that the mod's code ran inside the item use
            helper.assertBlockPresent(Blocks.STONE, InteractionModGameTests.BESIDE);
            GameTestAssertions.assertValueEqual(
                helper,
                placeEvents,
                List.of("stripped_oak_log at (1, 1, 1)"),
                "place events"
            );
            helper.succeed();
        });
    }

    // Cancelling that place event rolls back the stripped log alone on plain Forge, and the mod's own change stays.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void cancelledPlaceEventKeepsChangesMadeWithTheCaptureOff(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.CENTER, Blocks.OAK_LOG);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos beside = helper.absolutePos(InteractionModGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> {
                final boolean capturing = level.captureBlockSnapshots;
                level.captureBlockSnapshots = false;
                try {
                    level.setBlock(beside, Blocks.STONE.defaultBlockState(), 3);
                } finally {
                    level.captureBlockSnapshots = capturing;
                }
            };
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> true;
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
            }

            helper.assertBlockPresent(Blocks.OAK_LOG, InteractionModGameTests.CENTER);
            helper.assertBlockPresent(Blocks.STONE, InteractionModGameTests.BESIDE);
            helper.succeed();
        });
    }

    // A mod that uses another item inside an item use runs Forge's hook again. On plain Forge the inner hook fires the
    // only place event and switches the capture off, so the outer stripped log is not reported.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void nestedItemUseFiresOnePlaceEvent(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.CENTER, Blocks.OAK_LOG);
        helper.setBlock(InteractionModGameTests.FLOOR_BESIDE, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        final BlockPos floorBeside = helper.absolutePos(InteractionModGameTests.FLOOR_BESIDE);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            // Runs inside the axe's use, before the axe strips the log
            ItemUseProbe.insideAxeUse = () -> {
                final ItemStack stone = new ItemStack(Items.STONE);
                stone.useOn(new BlockPlaceContext(
                    level,
                    player,
                    InteractionHand.MAIN_HAND,
                    stone,
                    new BlockHitResult(
                        Vec3.atCenterOf(floorBeside).add(0.0, 0.5, 0.0),
                        Direction.UP,
                        floorBeside,
                        false
                    )
                ));
            };
            final List<String> placeEvents = new ArrayList<>();
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> {
                final String multi = event instanceof BlockEvent.EntityMultiPlaceEvent ? "multi " : "";
                final String block = BuiltInRegistries.BLOCK.getKey(event.getPlacedBlock().getBlock()).getPath();
                placeEvents.add(multi + block + " at (" + event.getPos().subtract(origin).toShortString() + ")");
            };
            final var placesRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(places);
            final Consumer<BlockEvent.EntityMultiPlaceEvent> multiPlaces = places::accept;
            final var multiPlacesRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiPlaces);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
                BlockEvent.EntityPlaceEvent.BUS.removeListener(placesRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiPlacesRegistration);
            }

            GameTestAssertions.assertValueEqual(helper, placeEvents, List.of("stone at (0, 1, 1)"), "place events");
            helper.succeed();
        });
    }

    // A mod's item can change a block and then pass, as one does that leaves the click to whatever comes next. Plain
    // Forge fires no place event for a use that did not succeed and rolls nothing back, so the block stays, without
    // the side effects that Forge held back. Sponge logs the block with the click that changed it.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void changeOfAnItemUseThatPassesStaysAndIsLoggedWithTheClick(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.CENTER, Blocks.STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos beside = helper.absolutePos(InteractionModGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            // Runs inside the axe's use, which then passes because stone cannot be stripped
            ItemUseProbe.insideAxeUse = () -> level.setBlock(beside, Blocks.GLASS.defaultBlockState(), 3);
            final AtomicInteger placeEvents = new AtomicInteger();
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> placeEvents.incrementAndGet();
            final var placesRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(places);
            final Consumer<BlockEvent.EntityMultiPlaceEvent> multiPlaces = places::accept;
            final var multiPlacesRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiPlaces);
            final List<String> changes = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> changes.addAll(
                InteractionModGameTests.blockChangesAmongChildren(event)
            );
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
                BlockEvent.EntityPlaceEvent.BUS.removeListener(placesRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiPlacesRegistration);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, placeEvents.get(), 0, "number of place events");
            helper.assertBlockPresent(Blocks.GLASS, InteractionModGameTests.BESIDE);
            helper.assertBlockPresent(Blocks.STONE, InteractionModGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                changes,
                List.of("air -> glass"),
                "block changes among the children of the click"
            );
            GameTestAssertions.assertFalse(helper, level.captureBlockSnapshots, "Expected the capture to be off");
            GameTestAssertions.assertValueEqual(helper, level.capturedBlockSnapshots, List.of(), "captured snapshots");
            helper.succeed();
        });
    }

    // A mod that grows crops its own way changes blocks from a listener of Forge's bone meal event. The listener
    // runs inside the item's use, so Forge captures what it changes, and plain Forge fires one multi place event
    // for the mod's block and the grown crop. Sponge runs the listener in a phase of its own, which ends before
    // Forge replays its capture. The block that this phase kept is handed to the click, and it is logged there
    // once Forge replays it. A Sponge listener for block changes is registered, so that the crop grows in a
    // growing phase and is not among the children of the click.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void changeOfABonemealListenerIsLoggedWithTheClick(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(InteractionModGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        final BlockPos center = helper.absolutePos(InteractionModGameTests.CENTER);
        final BlockPos beside = helper.absolutePos(InteractionModGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            final Consumer<BonemealEvent> grower = event -> {
                if (event.getPos().equals(center)) {
                    level.setBlock(beside, Blocks.GLASS.defaultBlockState(), 3);
                }
            };
            final List<String> placeEvents = new ArrayList<>();
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> {
                final String multi = event instanceof BlockEvent.EntityMultiPlaceEvent ? "multi " : "";
                final String block = BuiltInRegistries.BLOCK.getKey(event.getPlacedBlock().getBlock()).getPath();
                placeEvents.add(multi + block + " at (" + event.getPos().subtract(origin).toShortString() + ")");
            };
            final List<String> changes = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> changes.addAll(
                InteractionModGameTests.blockChangesAmongChildren(event)
            );
            final List<String> growths = new ArrayList<>();
            final EventListener<ChangeBlockEvent.All> anyPlugin = event -> {
                if (event.context().containsKey(EventContextKeys.GROWTH_ORIGIN)) {
                    growths.add(event.transactions().size() + " grown");
                }
            };
            final var growerRegistration = BonemealEvent.BUS.addListener(grower);
            final var placesRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(places);
            final Consumer<BlockEvent.EntityMultiPlaceEvent> multiPlaces = places::accept;
            final var multiPlacesRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiPlaces);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, anyPlugin);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.CENTER);
            } finally {
                BonemealEvent.BUS.removeListener(growerRegistration);
                BlockEvent.EntityPlaceEvent.BUS.removeListener(placesRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiPlacesRegistration);
                Sponge.eventManager().unregisterListeners(post);
                Sponge.eventManager().unregisterListeners(anyPlugin);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                placeEvents,
                List.of("multi glass at (0, 1, 1)"),
                "place events"
            );
            helper.assertBlockPresent(Blocks.GLASS, InteractionModGameTests.BESIDE);
            GameTestAssertions.assertValueEqual(
                helper,
                changes,
                List.of("air -> glass"),
                "block changes among the children of the click"
            );
            GameTestAssertions.assertValueEqual(helper, growths, List.of("1 grown"), "growth events");
            helper.succeed();
        });
    }

    // Lists the block changes among the children of a click's composite event, each as its original block and the
    // block that it ended as, such as "air -> glass"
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
