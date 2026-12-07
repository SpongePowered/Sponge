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
package org.spongepowered.neoforge.test.gametest.player;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.data.Keys;
import org.spongepowered.api.event.Event;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.block.InteractBlockEvent;
import org.spongepowered.api.event.item.inventory.ChangeInventoryEvent;
import org.spongepowered.api.event.item.inventory.InteractItemEvent;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.test.gametest.EventRecorder;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.test.gametest.player.InteractSecondaryGameTests;
import org.spongepowered.common.util.VecHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Tests that what mods do on a click still works on SpongeNeo as it does on plain NeoForge. The click is a player's, or
 * a fake player's that a mod made. The tests centre on the block snapshots that NeoForge captures for an item use and
 * restores when its place event is cancelled. Each test emulates a pattern found in released mods and names the plain
 * NeoForge result. It asserts that result, unless its comment says that Sponge differs on purpose.
 *
 * <p>Every test uses the empty 3x3x3 structure. A beacon at the south east corner stands in for a mod's block entity,
 * whose tick the fake player tests run in. Their fake player comes from NeoForge's factory and stands at the north edge
 * of the structure. A player is given its items in the test's first tick and clicks in the next one, for the reason
 * that {@link InteractSecondaryGameTests} gives. A test registers its listeners right before its click and removes them
 * right after it. A listener for place events writes each one down as its block and its position relative to the test,
 * such as {@code stone at (1, 1, 1)}, with {@code multi} in front of a multi place event.</p>
 */
@GameTestGroup("interaction_mods")
public final class InteractionModGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = InteractionModGameTests.FLOOR.above();
    private static final BlockPos BESIDE = new BlockPos(0, 1, 1);
    private static final BlockPos BLOCK_ENTITY = new BlockPos(2, 1, 2);
    private static final BlockPos NORTH_EDGE = new BlockPos(1, 1, 0);

    // Modular Routers, Cyclic, Actually Additions and others use an item on a block with their own fake player from a
    // block entity's tick. Plain NeoForge places the block, fires one place event for that player and leaves capture
    // off.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void fakePlayerPlacesFromABlockEntityTick(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionModGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer fakePlayer = FakePlayerFactory.get(
            helper.getLevel(),
            new GameProfile(UUID.randomUUID(), "[fake]")
        );
        fakePlayer.snapTo(Vec3.atBottomCenterOf(helper.absolutePos(InteractionModGameTests.NORTH_EDGE)));
        fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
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
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, places);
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
                NeoForge.EVENT_BUS.unregister(places);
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

    // Plugins tell the click of a mod's fake player from a player's by the fake player context. Every event of a fake
    // player's click carries that context, and none of them names the fake player as a cause.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void fakePlayerClickIsReportedAsFake(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionModGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer fakePlayer = FakePlayerFactory.get(
            helper.getLevel(),
            new GameProfile(UUID.randomUUID(), "[fake]")
        );
        fakePlayer.snapTo(Vec3.atBottomCenterOf(helper.absolutePos(InteractionModGameTests.NORTH_EDGE)));
        fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        final BlockPos floor = helper.absolutePos(InteractionModGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final List<String> inContext = new ArrayList<>();
            final List<String> asCause = new ArrayList<>();
            final EventListener<Event> clicks = event -> {
                if (event.context().get(EventContextKeys.FAKE_PLAYER).orElse(null) == fakePlayer) {
                    inContext.add(EventRecorder.apiName(event));
                }
                if (event.cause().contains(fakePlayer)) {
                    asCause.add(EventRecorder.apiName(event));
                }
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, clicks);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, clicks);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, clicks);
            SpongeGameTests.listen(ChangeInventoryEvent.class, clicks);
            try {
                final BlockEntity beacon = helper.getBlockEntity(
                    InteractionModGameTests.BLOCK_ENTITY,
                    BlockEntity.class
                );
                TrackingUtil.tickTileEntity(beacon, () -> {
                    fakePlayer.gameMode.useItemOn(
                        fakePlayer,
                        helper.getLevel(),
                        fakePlayer.getMainHandItem(),
                        InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0), Direction.UP, floor, false)
                    );
                });
            } finally {
                Sponge.eventManager().unregisterListeners(clicks);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                inContext,
                List.of(
                    "InteractBlockEvent.Secondary.Pre",
                    "InteractBlockEvent.Secondary.Post",
                    "ChangeBlockEvent.All",
                    "ChangeInventoryEvent"
                ),
                "events with the fake player in the fake player context"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                asCause,
                List.of(),
                "events with the fake player as a cause"
            );
            helper.succeed();
        });
    }

    // Plugins look up who placed a block to decide who may change it. A block that a mod's fake player places
    // belongs to the owner of the ticking block entity, as the blocks do that its tick places without a player.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void fakePlayerPlacementBelongsToTheOwnerOfTheBlockEntity(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionModGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final UUID owner = UUID.randomUUID();
        final BlockEntity beacon = helper.getBlockEntity(InteractionModGameTests.BLOCK_ENTITY, BlockEntity.class);
        ((org.spongepowered.api.block.entity.BlockEntity) beacon).offer(Keys.CREATOR, owner);
        ((org.spongepowered.api.block.entity.BlockEntity) beacon).offer(Keys.NOTIFIER, owner);
        final ServerPlayer fakePlayer = FakePlayerFactory.get(
            helper.getLevel(),
            new GameProfile(UUID.randomUUID(), "[fake]")
        );
        fakePlayer.snapTo(Vec3.atBottomCenterOf(helper.absolutePos(InteractionModGameTests.NORTH_EDGE)));
        fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        final BlockPos floor = helper.absolutePos(InteractionModGameTests.FLOOR);
        final BlockPos center = helper.absolutePos(InteractionModGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            TrackingUtil.tickTileEntity(beacon, () -> {
                fakePlayer.gameMode.useItemOn(
                    fakePlayer,
                    helper.getLevel(),
                    fakePlayer.getMainHandItem(),
                    InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0), Direction.UP, floor, false)
                );
            });

            helper.assertBlockPresent(Blocks.STONE, InteractionModGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                ((ServerWorld) helper.getLevel()).location(VecHelper.toVector3i(center)).get(Keys.CREATOR),
                Optional.of(owner),
                "creator of the placed stone"
            );
            helper.succeed();
        });
    }

    // Modular Routers and Cyclic also use an item at no block with their own fake player from a block entity's tick.
    // They call the game mode for it and no packet is handled. Sponge posts the composite event of that use as it does
    // for a player's click, with the fake player in its context and with the same children.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void fakePlayerUsesAnItemFromABlockEntityTick(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer fakePlayer = FakePlayerFactory.get(
            helper.getLevel(),
            new GameProfile(UUID.randomUUID(), "[fake]")
        );
        fakePlayer.snapTo(Vec3.atBottomCenterOf(helper.absolutePos(InteractionModGameTests.NORTH_EDGE)));
        fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final List<List<String>> childrenOfPosts = new ArrayList<>();
            final List<Object> fakePlayers = new ArrayList<>();
            final EventListener<InteractItemEvent.Secondary.Post> posts = event -> {
                childrenOfPosts.add(event.children().stream().map(EventRecorder::apiName).toList());
                fakePlayers.add(event.context().get(EventContextKeys.FAKE_PLAYER).orElse(null));
            };
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, posts);
            try {
                final BlockEntity beacon = helper.getBlockEntity(
                    InteractionModGameTests.BLOCK_ENTITY,
                    BlockEntity.class
                );
                TrackingUtil.tickTileEntity(beacon, () -> {
                    fakePlayer.gameMode.useItem(
                        fakePlayer,
                        helper.getLevel(),
                        fakePlayer.getMainHandItem(),
                        InteractionHand.MAIN_HAND
                    );
                });
            } finally {
                Sponge.eventManager().unregisterListeners(posts);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                childrenOfPosts,
                List.of(List.of("SpawnEntityEvent", "ChangeInventoryEvent")),
                "children of each post event"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                fakePlayers,
                List.of(fakePlayer),
                "fake players in the context of the post events"
            );
            helper.assertEntityPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                fakePlayer.getMainHandItem().getCount(),
                1,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the composite event of a fake player's use at no block has the thrown snowball removed,
    // and the mod's fake player keeps the snowball
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void cancelledItemUseOfAFakePlayerGivesTheItemBack(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer fakePlayer = FakePlayerFactory.get(
            helper.getLevel(),
            new GameProfile(UUID.randomUUID(), "[fake]")
        );
        fakePlayer.snapTo(Vec3.atBottomCenterOf(helper.absolutePos(InteractionModGameTests.NORTH_EDGE)));
        fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            final EventListener<InteractItemEvent.Secondary.Post> cancellation = event -> {
                posts.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, cancellation);
            try {
                Clicks.useHeldItemInTickOf(helper, fakePlayer, InteractionModGameTests.BLOCK_ENTITY);
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            helper.assertEntityNotPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                fakePlayer.getMainHandItem().getCount(),
                2,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // Plugins look up who made an entity to decide what it may do. A snowball that a mod's fake player throws
    // belongs to the owner of the ticking block entity, as the blocks do that the fake player places.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void fakePlayerThrownSnowballBelongsToTheOwnerOfTheBlockEntity(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final UUID owner = UUID.randomUUID();
        final BlockEntity beacon = helper.getBlockEntity(InteractionModGameTests.BLOCK_ENTITY, BlockEntity.class);
        ((org.spongepowered.api.block.entity.BlockEntity) beacon).offer(Keys.CREATOR, owner);
        ((org.spongepowered.api.block.entity.BlockEntity) beacon).offer(Keys.NOTIFIER, owner);
        final ServerPlayer fakePlayer = FakePlayerFactory.get(
            helper.getLevel(),
            new GameProfile(UUID.randomUUID(), "[fake]")
        );
        fakePlayer.snapTo(Vec3.atBottomCenterOf(helper.absolutePos(InteractionModGameTests.NORTH_EDGE)));
        fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            Clicks.useHeldItemInTickOf(helper, fakePlayer, InteractionModGameTests.BLOCK_ENTITY);

            final List<Optional<UUID>> creators = helper.getEntities(EntityType.SNOWBALL).stream()
                .map(snowball -> ((org.spongepowered.api.entity.Entity) snowball).get(Keys.CREATOR))
                .toList();
            GameTestAssertions.assertValueEqual(
                helper,
                creators,
                List.of(Optional.of(owner)),
                "creators of the thrown snowballs"
            );
            helper.succeed();
        });
    }

    // A mod's fake player drops what it cannot hold, such as a filled bucket when its inventory is full. Plain
    // NeoForge spawns the dropped item at the player.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void fakePlayerDropsAnItem(final GameTestHelper helper) {
        final ServerPlayer fakePlayer = FakePlayerFactory.get(
            helper.getLevel(),
            new GameProfile(UUID.randomUUID(), "[fake]")
        );
        fakePlayer.snapTo(Vec3.atBottomCenterOf(helper.absolutePos(InteractionModGameTests.NORTH_EDGE)));
        final @Nullable ItemEntity dropped = fakePlayer.drop(new ItemStack(Items.STONE, 2), false);

        GameTestAssertions.assertTrue(helper, dropped != null, "Expected the drop to make an item entity");
        helper.assertItemEntityCountIs(Items.STONE, InteractionModGameTests.NORTH_EDGE, 2.0, 2);
        helper.succeed();
    }

    // A claim mod cancels the placement of TNT beside a redstone block. On plain NeoForge the cancelled TNT never
    // primes, nothing is placed and the player keeps the TNT. The second placement is let through as the control, and
    // it shows that TNT placed there does prime.
    @GameTest(structure = InteractionModGameTests.EMPTY)
    void cancelledPlacementOfPoweredTntLeavesNoPrimedTnt(final GameTestHelper helper) {
        helper.setBlock(InteractionModGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractionModGameTests.BESIDE, Blocks.REDSTONE_BLOCK);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.TNT, 2));
        helper.runAfterDelay(1, () -> {
            final Consumer<BlockEvent.EntityPlaceEvent> claim = event -> event.setCanceled(true);
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, claim);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionModGameTests.FLOOR);
            } finally {
                NeoForge.EVENT_BUS.unregister(claim);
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
}
