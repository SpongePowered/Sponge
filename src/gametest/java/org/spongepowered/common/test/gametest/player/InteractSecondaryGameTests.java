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
package org.spongepowered.common.test.gametest.player;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cod;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.block.transaction.BlockTransactionReceipt;
import org.spongepowered.api.entity.Entity;
import org.spongepowered.api.event.CompositeEvent;
import org.spongepowered.api.event.Event;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.block.InteractBlockEvent;
import org.spongepowered.api.event.entity.SpawnEntityEvent;
import org.spongepowered.api.event.item.inventory.ChangeInventoryEvent;
import org.spongepowered.api.event.item.inventory.InteractItemEvent;
import org.spongepowered.api.event.item.inventory.UseItemStackEvent;
import org.spongepowered.api.item.inventory.transaction.SlotTransaction;
import org.spongepowered.api.registry.RegistryTypes;
import org.spongepowered.api.util.Ticks;
import org.spongepowered.api.util.Tristate;
import org.spongepowered.common.bridge.server.level.ServerPlayerGameModeBridge;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.test.gametest.EventRecorder;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tests that a player's right click keeps the shape that Sponge's interaction tracking gives it. A click on a block
 * posts one {@link InteractBlockEvent.Secondary.Pre} before anything runs and one composite
 * {@link InteractBlockEvent.Secondary.Post} after it. The children of the composite are the events of what the click
 * changed. A click with an item does the same with {@link InteractItemEvent.Secondary}. Cancelling the composite undoes
 * the whole click and gives the item back. The injections that wrap each use of a click have to keep all of this.
 *
 * <p>Every test uses the empty 3x3x3 structure. The player of {@link Clicks} stands at its north edge facing south, and
 * uses the held item on a floor block below the center, or on a lever standing on that floor. The player is given the
 * items in the test's first tick and clicks in the next one. Sponge sends a changed inventory when the plugin phase
 * that each test tick runs in closes, and a click before that would find a menu that never knew the player held the
 * items.</p>
 *
 * <p>A test registers its listeners right before its click and removes them right after it. The click runs to its end
 * in between, so the listeners see the events of that click and of nothing else.</p>
 *
 * <p>A test that looks into a composite writes down all of its children in the order the composite holds them. The
 * change of the player's inventory is the last child, behind what the item's use changed, and each of those tests has
 * that order in its one list of expected children.</p>
 */
@GameTestGroup("interact_secondary")
public final class InteractSecondaryGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = InteractSecondaryGameTests.FLOOR.above();
    private static final BlockPos ABOVE = InteractSecondaryGameTests.CENTER.above();
    private static final BlockPos BLOCK_ENTITY = new BlockPos(2, 1, 2);
    private static final BlockState LEVER = Blocks.LEVER.defaultBlockState()
        .setValue(LeverBlock.FACE, AttachFace.FLOOR);

    // Vanilla places the stone on top of the clicked floor block and takes one stone from the hand
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void placingABlockPostsOneInteractionWithItsChange(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<String> pres = new ArrayList<>();
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            final EventListener<Event> pre = event -> pres.add(event instanceof InteractBlockEvent ? "block" : "item");
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, pre);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Pre.class, pre);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(pre);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, pres, List.of("block"), "pre events");
            GameTestAssertions.assertValueEqual(helper, posts, List.of("block"), "post events");
            // The slot change is the last child, behind what the item's use changed
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("air -> stone at (1,1,1)", "NotifyNeighborBlockEvent", "slot 2 stone -> 1 stone"),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.STONE, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "stone left in hand");
            helper.succeed();
        });
    }

    // A plugin that cancels the composite event of the click has the placement undone and the stone given back
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheInteractionUndoesThePlacement(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            // Cancels the composite event of the click, whether it is the block's or the item's
            final EventListener<CompositeEvent<?>> cancellation = event -> {
                posts.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, cancellation);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, cancellation);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "stone left in hand");
            helper.succeed();
        });
    }

    // A protection plugin that only invalidates the placed block expects the player to keep the item, as a cancelled
    // Forge place event does. The composite is posted ahead of its children, so it still holds the placement and the
    // slot change as the click made them.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void invalidatingThePlacedBlockGivesTheItemBack(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        final BlockPos center = helper.absolutePos(InteractSecondaryGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            final AtomicInteger invalidated = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                for (final BlockTransaction transaction : event.transactions()) {
                    if (transaction.original().position().equals(VecHelper.toVector3i(center))) {
                        transaction.invalidate();
                        invalidated.incrementAndGet();
                    }
                }
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(post);
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, posts, List.of("block"), "post events");
            // The slot change is the last child, behind what the item's use changed
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("air -> stone at (1,1,1)", "NotifyNeighborBlockEvent", "slot 2 stone -> 1 stone"),
                "children of the post event in order"
            );
            GameTestAssertions.assertValueEqual(helper, invalidated.get(), 1, "number of invalidated transactions");
            helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "stone left in hand");
            helper.succeed();
        });
    }

    // A plugin that cancels only the change of the inventory keeps the stone in the hand, so the placed block is taken
    // back as well. The block change is posted ahead of the inventory change, so a plugin that listens for it has seen
    // it as valid by then. ChangeBlockEvent.Post lists the changes that stayed, and it leaves the placement out.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSlotChangeOfAPlacementUndoesThePlacement(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        final BlockPos center = helper.absolutePos(InteractSecondaryGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final List<String> events = new ArrayList<>();
            final EventListener<ChangeBlockEvent.All> changes = event -> {
                for (final BlockTransaction transaction : event.transactions()) {
                    if (transaction.original().position().equals(VecHelper.toVector3i(center))) {
                        events.add(transaction.isValid() ? "valid block change" : "invalid block change");
                    }
                }
            };
            final EventListener<ChangeInventoryEvent> cancellation = event -> {
                events.add("slot change");
                event.setCancelled(true);
            };
            final EventListener<ChangeBlockEvent.Post> stayed = event -> {
                for (final BlockTransactionReceipt receipt : event.receipts()) {
                    if (receipt.originalBlock().position().equals(VecHelper.toVector3i(center))) {
                        events.add("block change that stayed");
                    }
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, changes);
            SpongeGameTests.listen(ChangeInventoryEvent.class, cancellation);
            SpongeGameTests.listen(ChangeBlockEvent.Post.class, stayed);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(changes);
                Sponge.eventManager().unregisterListeners(cancellation);
                Sponge.eventManager().unregisterListeners(stayed);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                events,
                List.of("valid block change", "slot change"),
                "events of the placement in order"
            );
            helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "stone left in hand");
            helper.succeed();
        });
    }

    // A cancelled pre event skips only its own click, so the second click places the stone
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingThePreSkipsOnlyThatInteraction(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final List<String> pres = new ArrayList<>();
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            // Cancels the first click on a block and lets every later one through
            final EventListener<InteractBlockEvent.Secondary.Pre> blockPre = event -> {
                if (pres.isEmpty()) {
                    event.setCancelled(true);
                }
                pres.add("block");
            };
            final EventListener<InteractItemEvent.Secondary.Pre> itemPre = event -> pres.add("item");
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, blockPre);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Pre.class, itemPre);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
                helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
                GameTestAssertions.assertValueEqual(
                    helper,
                    player.getMainHandItem().getCount(),
                    2,
                    "stone left after the cancelled click"
                );
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(blockPre);
                Sponge.eventManager().unregisterListeners(itemPre);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, pres, List.of("block", "block"), "pre events");
            GameTestAssertions.assertValueEqual(helper, posts, List.of("block"), "post events");
            // The slot change is the last child, behind what the item's use changed
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("air -> stone at (1,1,1)", "NotifyNeighborBlockEvent", "slot 2 stone -> 1 stone"),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.STONE, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "stone left in hand");
            helper.succeed();
        });
    }

    // The plugin denies the lever's use, so the lever stays off and the stone is placed against it instead
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void deniedBlockUseStillUsesTheItem(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractSecondaryGameTests.CENTER, InteractSecondaryGameTests.LEVER);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final EventListener<InteractBlockEvent.Secondary.Pre> denial = event -> {
                event.setUseBlockResult(Tristate.FALSE);
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, denial);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(denial);
            }

            helper.assertBlockProperty(InteractSecondaryGameTests.CENTER, LeverBlock.POWERED, false);
            helper.assertBlockPresent(Blocks.STONE, InteractSecondaryGameTests.ABOVE);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "stone left in hand");
            helper.succeed();
        });
    }

    // The plugin denies the item's use, which leaves the lever's own use alone. Vanilla pulls the lever and never gets
    // to the stone with or without the denial, so the test also counts the clicks that the plugin denied the item for.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void deniedItemUseStillUsesTheBlock(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractSecondaryGameTests.CENTER, InteractSecondaryGameTests.LEVER);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger denied = new AtomicInteger();
            final EventListener<InteractBlockEvent.Secondary.Pre> denial = event -> {
                event.setUseItemResult(Tristate.FALSE);
                denied.incrementAndGet();
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, denial);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(denial);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                denied.get(),
                1,
                "number of clicks the plugin denied the item for"
            );
            helper.assertBlockProperty(InteractSecondaryGameTests.CENTER, LeverBlock.POWERED, true);
            helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.ABOVE);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "stone left in hand");
            helper.succeed();
        });
    }

    // The floor has no use of its own, so a click whose item use the plugin denied changes nothing
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void deniedItemUseSkipsThePlacement(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        helper.runAfterDelay(1, () -> {
            final EventListener<InteractBlockEvent.Secondary.Pre> denial = event -> {
                event.setUseItemResult(Tristate.FALSE);
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, denial);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(denial);
            }

            helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "stone left in hand");
            helper.succeed();
        });
    }

    // When the plugin denied the block and nothing else happened, Sponge marks the click as cancelled, so that the
    // packet handler sends the held item back to the client. The click is made without the packet, because the packet
    // handler clears the mark once it has read it.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void deniedBlockUseWithAnEmptyHandIsMarkedCancelled(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractSecondaryGameTests.CENTER, InteractSecondaryGameTests.LEVER);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        final BlockPos center = helper.absolutePos(InteractSecondaryGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final EventListener<InteractBlockEvent.Secondary.Pre> denial = event -> {
                event.setUseBlockResult(Tristate.FALSE);
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, denial);
            try {
                player.gameMode.useItemOn(
                    player,
                    helper.getLevel(),
                    ItemStack.EMPTY,
                    InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(center), Direction.UP, center, false)
                );
            } finally {
                Sponge.eventManager().unregisterListeners(denial);
            }

            helper.assertBlockProperty(InteractSecondaryGameTests.CENTER, LeverBlock.POWERED, false);
            GameTestAssertions.assertTrue(
                helper,
                ((ServerPlayerGameModeBridge) player.gameMode).bridge$isInteractBlockRightClickCancelled(),
                "Expected the click to be marked cancelled"
            );
            helper.succeed();
        });
    }

    // A mod's fake player can have no connection. A plugin that cancels its click fails the use,
    // and Sponge must not try to update a client that is not there.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheClickOfAPlayerWithoutAConnectionFailsQuietly(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerLevel level = helper.getLevel();
        final BlockPos floor = helper.absolutePos(InteractSecondaryGameTests.FLOOR);
        final ServerPlayer fakePlayer = new ServerPlayer(
            level.getServer(),
            level,
            new GameProfile(UUID.randomUUID(), "[fake]"),
            ClientInformation.createDefault()
        );
        fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
        final EventListener<InteractBlockEvent.Secondary.Pre> denial = event -> event.setCancelled(true);
        SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, denial);
        final InteractionResult result;
        try {
            result = fakePlayer.gameMode.useItemOn(
                fakePlayer,
                level,
                fakePlayer.getMainHandItem(),
                InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0), Direction.UP, floor, false)
            );
        } finally {
            Sponge.eventManager().unregisterListeners(denial);
        }

        GameTestAssertions.assertValueEqual(helper, result, InteractionResult.FAIL, "result of the use");
        helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
        GameTestAssertions.assertValueEqual(helper, fakePlayer.getMainHandItem().getCount(), 2, "stone left in hand");
        helper.succeed();
    }

    // A creative player's stack keeps its count, because vanilla puts it back after the use, and the click still posts
    // one composite event. Nothing is left to change in the inventory, so the composite holds no slot change.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void creativePlacementKeepsTheStack(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        player.setGameMode(GameType.CREATIVE);
        helper.runAfterDelay(1, () -> {
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, posts, List.of("block"), "post events");
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("air -> stone at (1,1,1)", "NotifyNeighborBlockEvent"),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.STONE, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "stone left in hand");
            helper.succeed();
        });
    }

    // A spawn egg puts its mob on top of the clicked floor block and takes one egg from the hand. The egg is used on
    // the block, so the click posts the block's composite event, and the spawn of the mob is a child of it.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void usingASpawnEggPostsOneInteractionWithItsSpawn(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.PIG_SPAWN_EGG, 2));
        helper.runAfterDelay(1, () -> {
            final List<String> pres = new ArrayList<>();
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            final EventListener<Event> pre = event -> pres.add(event instanceof InteractBlockEvent ? "block" : "item");
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, pre);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Pre.class, pre);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(pre);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, pres, List.of("block"), "pre events");
            GameTestAssertions.assertValueEqual(helper, posts, List.of("block"), "post events");
            // The slot change is the last child, behind what the item's use changed
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("spawn pig", "slot 2 pig_spawn_egg -> 1 pig_spawn_egg"),
                "children of the post event in order"
            );
            helper.assertEntitiesPresent(EntityType.PIG, 1);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "eggs left in hand");
            // The pig is removed, so that it cannot walk in among the other tests of the batch
            helper.getEntities(EntityType.PIG).forEach(pig -> pig.discard());
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of a spawn egg's mob leaves nothing that resulted from the egg's use, so the
    // player keeps the egg.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSpawnOfASpawnEggGivesTheEggBack(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.PIG_SPAWN_EGG, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<SpawnEntityEvent> cancellation = event -> {
                cancelled.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(SpawnEntityEvent.class, cancellation);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled spawns");
            helper.assertEntityNotPresent(EntityType.PIG);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "eggs left in hand");
            helper.succeed();
        });
    }

    // A plugin that cancels only the change of the inventory keeps both eggs in the hand, so the mob is removed from
    // the world
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSlotChangeOfASpawnEggRemovesTheMob(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.PIG_SPAWN_EGG, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ChangeInventoryEvent> cancellation = event -> {
                cancelled.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(ChangeInventoryEvent.class, cancellation);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled inventory changes");
            helper.assertEntityNotPresent(EntityType.PIG);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "eggs left in hand");
            helper.succeed();
        });
    }

    // A plugin that cancels the composite event of the click has the mob removed and the egg given back
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheInteractionOfASpawnEggUndoesTheSpawn(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.PIG_SPAWN_EGG, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            // Cancels the composite event of the click, whether it is the block's or the item's
            final EventListener<CompositeEvent<?>> cancellation = event -> {
                posts.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, cancellation);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, cancellation);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            helper.assertEntityNotPresent(EntityType.PIG);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "eggs left in hand");
            helper.succeed();
        });
    }

    // A plugin that cancels the pre event of the mob's spawn keeps the mob out of the world. Vanilla takes the egg from
    // the hand all the same. The use resulted in nothing but that cancelled spawn, so the change of the inventory is
    // cancelled and the player keeps the egg. The composite is posted ahead of its children, so it still holds the slot
    // change as the click made it.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSpawnPreOfASpawnEggKeepsTheEgg(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.PIG_SPAWN_EGG, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger refused = new AtomicInteger();
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            final EventListener<SpawnEntityEvent.Pre> refusal = event -> {
                refused.incrementAndGet();
                event.setCancelled(true);
            };
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(SpawnEntityEvent.Pre.class, refusal);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(refusal);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, refused.get(), 1, "number of refused spawns");
            GameTestAssertions.assertValueEqual(helper, posts, List.of("block"), "post events");
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("slot 2 pig_spawn_egg -> 1 pig_spawn_egg"),
                "children of the post event"
            );
            helper.assertEntityNotPresent(EntityType.PIG);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "eggs left in hand");
            helper.succeed();
        });
    }

    // An armor stand is put on top of the clicked floor block as the mob of a spawn egg is, and one is taken from the
    // hand. Its spawn is a child of the block's composite event as well.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void placingAnArmorStandPostsOneInteractionWithItsSpawn(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.ARMOR_STAND, 2));
        helper.runAfterDelay(1, () -> {
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, posts, List.of("block"), "post events");
            // The slot change is the last child, behind what the item's use changed
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("spawn armor_stand", "slot 2 armor_stand -> 1 armor_stand"),
                "children of the post event in order"
            );
            helper.assertEntitiesPresent(EntityType.ARMOR_STAND, 1);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                1,
                "armor stands left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of the armor stand leaves nothing of it in the world, so the player keeps it
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSpawnOfAnArmorStandGivesItBack(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.ARMOR_STAND, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<SpawnEntityEvent> cancellation = event -> {
                cancelled.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(SpawnEntityEvent.class, cancellation);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled spawns");
            helper.assertEntityNotPresent(EntityType.ARMOR_STAND);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "armor stands left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels only the change of the inventory keeps both armor stands in the hand, so the placed one is
    // removed from the world, or the player would have it twice
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSlotChangeOfAnArmorStandRemovesIt(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.ARMOR_STAND, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ChangeInventoryEvent> cancellation = event -> {
                cancelled.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(ChangeInventoryEvent.class, cancellation);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled inventory changes");
            helper.assertEntityNotPresent(EntityType.ARMOR_STAND);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "armor stands left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the composite event of the click has the armor stand removed and given back
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheInteractionOfAnArmorStandUndoesTheSpawn(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.ARMOR_STAND, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            // Cancels the composite event of the click, whether it is the block's or the item's
            final EventListener<CompositeEvent<?>> cancellation = event -> {
                posts.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, cancellation);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, cancellation);
            try {
                Clicks.rightClickTopOf(helper, player, InteractSecondaryGameTests.FLOOR);
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            helper.assertEntityNotPresent(EntityType.ARMOR_STAND);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "armor stands left in hand"
            );
            helper.succeed();
        });
    }

    // Vanilla throws the snowball and takes one from the hand. A click at no block posts only the item's events.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void throwingASnowballPostsOneInteractionWithItsSpawn(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final List<String> pres = new ArrayList<>();
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            final EventListener<Event> pre = event -> pres.add(event instanceof InteractBlockEvent ? "block" : "item");
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, pre);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Pre.class, pre);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                // The player throws straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                Sponge.eventManager().unregisterListeners(pre);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, pres, List.of("item"), "pre events");
            GameTestAssertions.assertValueEqual(helper, posts, List.of("item"), "post events");
            // The slot change is the last child, behind what the item's use changed
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("spawn snowball", "slot 2 snowball -> 1 snowball"),
                "children of the post event in order"
            );
            helper.assertEntityPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                1,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the composite event of the throw has the snowball removed and given back
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheItemInteractionKeepsTheSnowball(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            // Cancels the composite event of the click, whether it is the block's or the item's
            final EventListener<CompositeEvent<?>> cancellation = event -> {
                posts.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, cancellation);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, cancellation);
            try {
                // The player throws straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            helper.assertEntityNotPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A cancelled pre event of the item skips the throw, so no snowball is spawned and none is taken
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheItemPreSkipsTheUse(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final EventListener<InteractItemEvent.Secondary.Pre> denial = event -> event.setCancelled(true);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Pre.class, denial);
            try {
                // The player throws straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                Sponge.eventManager().unregisterListeners(denial);
            }

            helper.assertEntityNotPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A cancelled pre event of the item skips only its own click and posts no composite event for it, since no item
    // was used. The second click throws its snowball and posts the only composite event.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheItemPreSkipsOnlyThatInteraction(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final List<String> pres = new ArrayList<>();
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            // Cancels the first click with an item and lets every later one through
            final EventListener<InteractItemEvent.Secondary.Pre> itemPre = event -> {
                if (pres.isEmpty()) {
                    event.setCancelled(true);
                }
                pres.add("item");
            };
            final EventListener<InteractBlockEvent.Secondary.Pre> blockPre = event -> pres.add("block");
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractItemEvent.Secondary.Pre.class, itemPre);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, blockPre);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                // The player throws straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
                GameTestAssertions.assertValueEqual(helper, posts, List.of(), "post events of the cancelled click");
                helper.assertEntityNotPresent(EntityType.SNOWBALL);
                GameTestAssertions.assertValueEqual(
                    helper,
                    player.getMainHandItem().getCount(),
                    2,
                    "snowballs after the cancelled click"
                );
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                Sponge.eventManager().unregisterListeners(itemPre);
                Sponge.eventManager().unregisterListeners(blockPre);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, pres, List.of("item", "item"), "pre events");
            GameTestAssertions.assertValueEqual(helper, posts, List.of("item"), "post events");
            // The slot change is the last child, behind what the item's use changed
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("spawn snowball", "slot 2 snowball -> 1 snowball"),
                "children of the post event in order"
            );
            helper.assertEntityPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                1,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels only the change of the inventory keeps both snowballs in the hand, so the thrown one is
    // removed from the world.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSlotChangeOfASnowballRemovesTheSnowball(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ChangeInventoryEvent> cancellation = event -> {
                cancelled.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(ChangeInventoryEvent.class, cancellation);
            try {
                // The player throws straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled inventory changes");
            helper.assertEntityNotPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of the thrown snowball leaves nothing of the throw in the world, so the player
    // keeps the snowball
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSpawnOfASnowballGivesItBack(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<SpawnEntityEvent> cancellation = event -> {
                cancelled.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(SpawnEntityEvent.class, cancellation);
            try {
                // The player throws straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled spawns");
            helper.assertEntityNotPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the pre event of the snowball's spawn keeps the snowball out of the world. Vanilla takes
    // one from the hand all the same. The use resulted in nothing but that cancelled spawn, so the change of the
    // inventory is cancelled without being posted, and the player keeps the snowball. The composite is posted ahead of
    // its children, so it still holds the slot change as the click made it.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSpawnPreOfASnowballKeepsTheSnowball(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger refused = new AtomicInteger();
            final AtomicInteger slotChanges = new AtomicInteger();
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            final EventListener<SpawnEntityEvent.Pre> refusal = event -> {
                refused.incrementAndGet();
                event.setCancelled(true);
            };
            final EventListener<ChangeInventoryEvent> slotChange = event -> slotChanges.incrementAndGet();
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(SpawnEntityEvent.Pre.class, refusal);
            SpongeGameTests.listen(ChangeInventoryEvent.class, slotChange);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                // The player throws straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                Sponge.eventManager().unregisterListeners(refusal);
                Sponge.eventManager().unregisterListeners(slotChange);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, refused.get(), 1, "number of refused spawns");
            GameTestAssertions.assertValueEqual(helper, posts, List.of("item"), "post events");
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("slot 2 snowball -> 1 snowball"),
                "children of the post event"
            );
            GameTestAssertions.assertValueEqual(helper, slotChanges.get(), 0, "number of posted inventory changes");
            helper.assertEntityNotPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // Vanilla puts water on top of the floor block and leaves an empty bucket. A bucket is used as an item, so the
    // click posts the item's composite event and none for the block.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void emptyingABucketPostsOneInteractionWithItsChange(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.WATER_BUCKET));
        final BlockPos floor = helper.absolutePos(InteractSecondaryGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                // The player empties the bucket onto the top of the floor block
                Clicks.rightClickLookingAt(player, Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0));
            } finally {
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, posts, List.of("item"), "post events");
            // The slot change is the last child, behind what the item's use changed
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of(
                    "air -> water at (1,1,1)",
                    "ScheduleBlockUpdateEvent",
                    "NotifyNeighborBlockEvent",
                    "slot 1 water_bucket -> 1 bucket"
                ),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.WATER, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getItem(),
                Items.BUCKET,
                "item in hand"
            );
            // The water is removed, so that it cannot flow on among the other tests of the batch
            helper.setBlock(InteractSecondaryGameTests.CENTER, Blocks.AIR);
            helper.succeed();
        });
    }

    // A plugin that cancels the composite event of the bucket has the water removed and the full bucket given back
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheBucketInteractionKeepsTheWater(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.WATER_BUCKET));
        final BlockPos floor = helper.absolutePos(InteractSecondaryGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            // Cancels the composite event of the click, whether it is the block's or the item's
            final EventListener<CompositeEvent<?>> cancellation = event -> {
                posts.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, cancellation);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, cancellation);
            try {
                // The player empties the bucket onto the top of the floor block
                Clicks.rightClickLookingAt(player, Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0));
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getItem(),
                Items.WATER_BUCKET,
                "item in hand"
            );
            helper.succeed();
        });
    }

    // A protection plugin that only invalidates the water of an emptied bucket expects the player to keep the full
    // bucket, as the player keeps the stone of a placement whose block was invalidated
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void invalidatingTheWaterOfABucketGivesTheBucketBack(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.WATER_BUCKET));
        final BlockPos floor = helper.absolutePos(InteractSecondaryGameTests.FLOOR);
        final BlockPos center = helper.absolutePos(InteractSecondaryGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger invalidated = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                for (final BlockTransaction transaction : event.transactions()) {
                    if (transaction.original().position().equals(VecHelper.toVector3i(center))) {
                        transaction.invalidate();
                        invalidated.incrementAndGet();
                    }
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                // The player empties the bucket onto the top of the floor block
                Clicks.rightClickLookingAt(player, Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0));
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, invalidated.get(), 1, "number of invalidated transactions");
            helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getItem(),
                Items.WATER_BUCKET,
                "item in hand"
            );
            helper.succeed();
        });
    }

    // A bucket of fish puts its water on top of the floor block, puts its fish into the water and leaves an empty
    // bucket. The fish is spawned by the same use as the water, so its event is a child of the composite as well.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void emptyingABucketOfFishPostsOneInteractionWithItsChanges(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.COD_BUCKET));
        final BlockPos floor = helper.absolutePos(InteractSecondaryGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                // The player empties the bucket onto the top of the floor block
                Clicks.rightClickLookingAt(player, Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0));
            } finally {
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, posts, List.of("item"), "post events");
            // The slot change is the last child, behind what the item's use changed
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of(
                    "air -> water at (1,1,1)",
                    "ScheduleBlockUpdateEvent",
                    "NotifyNeighborBlockEvent",
                    "spawn cod",
                    "slot 1 cod_bucket -> 1 bucket"
                ),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.WATER, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                helper.findEntities(EntityType.COD, 1, 1, 1, 3.0).size(),
                1,
                "number of cod"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getItem(),
                Items.BUCKET,
                "item in hand"
            );
            // The fish and the water are removed, so that they cannot get among the other tests of the batch
            helper.findEntities(EntityType.COD, 1, 1, 1, 3.0).forEach(cod -> cod.discard());
            helper.setBlock(InteractSecondaryGameTests.CENTER, Blocks.AIR);
            helper.succeed();
        });
    }

    // The fish of a bucket of fish is only put out with its water. A plugin that invalidates the water has the fish
    // taken back with it before the spawn is posted, and then nothing of what the bucket held is left in the world, so
    // the player keeps the full bucket.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void invalidatingTheWaterOfABucketOfFishGivesTheBucketBack(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.COD_BUCKET));
        final BlockPos floor = helper.absolutePos(InteractSecondaryGameTests.FLOOR);
        final BlockPos center = helper.absolutePos(InteractSecondaryGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger invalidated = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                for (final BlockTransaction transaction : event.transactions()) {
                    if (transaction.original().position().equals(VecHelper.toVector3i(center))) {
                        transaction.invalidate();
                        invalidated.incrementAndGet();
                    }
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                // The player empties the bucket onto the top of the floor block
                Clicks.rightClickLookingAt(player, Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0));
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, invalidated.get(), 1, "number of invalidated transactions");
            helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
            helper.assertEntityNotPresent(EntityType.COD);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getItem(),
                Items.COD_BUCKET,
                "item in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels only the spawn of the fish leaves the water of the bucket in the world. That water still
    // resulted from the bucket's use, so the player is left with the empty bucket and gets nothing back.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSpawnOfABucketOfFishKeepsTheWater(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.COD_BUCKET));
        final BlockPos floor = helper.absolutePos(InteractSecondaryGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<SpawnEntityEvent> cancellation = event -> {
                if (event.entities().stream().anyMatch(entity -> entity instanceof Cod)) {
                    cancelled.incrementAndGet();
                    event.setCancelled(true);
                }
            };
            SpongeGameTests.listen(SpawnEntityEvent.class, cancellation);
            try {
                // The player empties the bucket onto the top of the floor block
                Clicks.rightClickLookingAt(player, Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0));
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled spawns");
            helper.assertBlockPresent(Blocks.WATER, InteractSecondaryGameTests.CENTER);
            helper.assertEntityNotPresent(EntityType.COD);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getItem(),
                Items.BUCKET,
                "item in hand"
            );
            // The water is removed, so that it cannot flow on among the other tests of the batch
            helper.setBlock(InteractSecondaryGameTests.CENTER, Blocks.AIR);
            helper.succeed();
        });
    }

    // A plugin that cancels only the change of the inventory keeps the bucket of fish in the hand, so the water and the
    // fish are taken back as well, or the player would have the fish twice. The fish is in the world by then, so it is
    // removed from it.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSlotChangeOfABucketOfFishUndoesTheWaterAndTheFish(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.COD_BUCKET));
        final BlockPos floor = helper.absolutePos(InteractSecondaryGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ChangeInventoryEvent> cancellation = event -> {
                cancelled.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(ChangeInventoryEvent.class, cancellation);
            try {
                // The player empties the bucket onto the top of the floor block
                Clicks.rightClickLookingAt(player, Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0));
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled inventory changes");
            helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
            helper.assertEntityNotPresent(EntityType.COD);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getItem(),
                Items.COD_BUCKET,
                "item in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels only the change of the inventory keeps the full bucket in the hand, so the water that it
    // poured is taken back as well.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSlotChangeOfABucketUndoesTheWater(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.WATER_BUCKET));
        final BlockPos floor = helper.absolutePos(InteractSecondaryGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ChangeInventoryEvent> cancellation = event -> {
                cancelled.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(ChangeInventoryEvent.class, cancellation);
            try {
                // The player empties the bucket onto the top of the floor block
                Clicks.rightClickLookingAt(player, Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0));
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled inventory changes");
            helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getItem(),
                Items.WATER_BUCKET,
                "item in hand"
            );
            helper.succeed();
        });
    }

    // Mods use an item through a player's game mode from the tick of a block entity, where no packet of a client is
    // being handled. That use posts the same composite event as a click does, with the same children. The tick of a
    // block entity captures no slot changes, so Sponge runs the use in a phase of its own, as it runs a click on a
    // block.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void usingAnItemWithoutAPacketPostsOneInteractionWithItsSpawn(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            final EventListener<CompositeEvent<?>> post = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                Clicks.useHeldItemInTickOf(helper, player, InteractSecondaryGameTests.BLOCK_ENTITY);
            } finally {
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, posts, List.of("item"), "post events");
            // The slot change is the last child, behind what the item's use changed
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("spawn snowball", "slot 2 snowball -> 1 snowball"),
                "children of the post event in order"
            );
            helper.assertEntityPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                1,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the composite event of a use without a packet has the snowball removed and given back, as
    // it has for a click
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheInteractionOfAUseWithoutAPacketKeepsTheSnowball(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            final EventListener<InteractItemEvent.Secondary.Post> cancellation = event -> {
                posts.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, cancellation);
            try {
                Clicks.useHeldItemInTickOf(helper, player, InteractSecondaryGameTests.BLOCK_ENTITY);
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            helper.assertEntityNotPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the spawn of a snowball thrown without a packet leaves nothing of the throw in the world,
    // so the player keeps the snowball
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSpawnOfAUseWithoutAPacketGivesTheSnowballBack(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<SpawnEntityEvent> cancellation = event -> {
                cancelled.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(SpawnEntityEvent.class, cancellation);
            try {
                Clicks.useHeldItemInTickOf(helper, player, InteractSecondaryGameTests.BLOCK_ENTITY);
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled spawns");
            helper.assertEntityNotPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels only the change of the inventory of a use without a packet keeps both snowballs in the
    // hand, so the thrown one is removed from the world
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSlotChangeOfAUseWithoutAPacketRemovesTheSnowball(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ChangeInventoryEvent> cancellation = event -> {
                cancelled.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(ChangeInventoryEvent.class, cancellation);
            try {
                Clicks.useHeldItemInTickOf(helper, player, InteractSecondaryGameTests.BLOCK_ENTITY);
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled inventory changes");
            helper.assertEntityNotPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the pre event of the spawn of a snowball thrown without a packet keeps the snowball out of
    // the world, and the player keeps it in the hand, as after a click
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheSpawnPreOfAUseWithoutAPacketKeepsTheSnowball(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger refused = new AtomicInteger();
            final EventListener<SpawnEntityEvent.Pre> refusal = event -> {
                refused.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(SpawnEntityEvent.Pre.class, refusal);
            try {
                Clicks.useHeldItemInTickOf(helper, player, InteractSecondaryGameTests.BLOCK_ENTITY);
            } finally {
                Sponge.eventManager().unregisterListeners(refusal);
            }

            GameTestAssertions.assertValueEqual(helper, refused.get(), 1, "number of refused spawns");
            helper.assertEntityNotPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A cancelled pre event of a use without a packet skips only that use and posts no composite event for it. The
    // second use throws its snowball and posts the only composite event.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheItemPreOfAUseWithoutAPacketSkipsOnlyThatUse(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.SNOWBALL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger pres = new AtomicInteger();
            final AtomicInteger posts = new AtomicInteger();
            // Cancels the first use of an item and lets every later one through
            final EventListener<InteractItemEvent.Secondary.Pre> pre = event -> {
                if (pres.getAndIncrement() == 0) {
                    event.setCancelled(true);
                }
            };
            final EventListener<InteractItemEvent.Secondary.Post> post = event -> posts.incrementAndGet();
            SpongeGameTests.listen(InteractItemEvent.Secondary.Pre.class, pre);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, post);
            try {
                Clicks.useHeldItemInTickOf(helper, player, InteractSecondaryGameTests.BLOCK_ENTITY);
                GameTestAssertions.assertValueEqual(
                    helper,
                    posts.get(),
                    0,
                    "number of post events of the cancelled use"
                );
                helper.assertEntityNotPresent(EntityType.SNOWBALL);
                GameTestAssertions.assertValueEqual(
                    helper,
                    player.getMainHandItem().getCount(),
                    2,
                    "snowballs after the cancelled use"
                );
                Clicks.useHeldItemInTickOf(helper, player, InteractSecondaryGameTests.BLOCK_ENTITY);
            } finally {
                Sponge.eventManager().unregisterListeners(pre);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, pres.get(), 2, "number of pre events");
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            helper.assertEntityPresent(EntityType.SNOWBALL);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                1,
                "snowballs left in hand"
            );
            helper.succeed();
        });
    }

    // A mod also uses an item on a block for its fake player from a block entity's tick. That click has always run in a
    // phase of its own, so it posts the same composite event with the same children as a player's click. A plugin that
    // cancels the composite event has the placement undone and the stone given back.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheInteractionOfAPlacementWithoutAPacketUndoesThePlacement(final GameTestHelper helper) {
        helper.setBlock(InteractSecondaryGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(InteractSecondaryGameTests.BLOCK_ENTITY, Blocks.BEACON);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        final BlockPos floor = helper.absolutePos(InteractSecondaryGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final List<String> posts = new ArrayList<>();
            final List<String> children = new ArrayList<>();
            // Cancels the composite event of the click, whether it is the block's or the item's
            final EventListener<CompositeEvent<?>> cancellation = event -> {
                posts.add(event instanceof InteractBlockEvent ? "block" : "item");
                children.addAll(InteractSecondaryGameTests.children(helper, event.children()));
                event.setCancelled(true);
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, cancellation);
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, cancellation);
            try {
                // Runs the click inside the tick of the beacon's block entity, as a mod's fake player places blocks
                final BlockEntity beacon = helper.getBlockEntity(
                    InteractSecondaryGameTests.BLOCK_ENTITY,
                    BlockEntity.class
                );
                TrackingUtil.tickTileEntity(beacon, () -> {
                    player.gameMode.useItemOn(
                        player,
                        helper.getLevel(),
                        player.getMainHandItem(),
                        InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(floor).add(0.0, 0.5, 0.0), Direction.UP, floor, false)
                    );
                });
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, posts, List.of("block"), "post events");
            // The slot change is the last child, behind what the item's use changed
            GameTestAssertions.assertValueEqual(
                helper,
                children,
                List.of("air -> stone at (1,1,1)", "NotifyNeighborBlockEvent", "slot 2 stone -> 1 stone"),
                "children of the post event in order"
            );
            helper.assertBlockPresent(Blocks.AIR, InteractSecondaryGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "stone left in hand");
            helper.succeed();
        });
    }

    // A plugin that cancels the start of the use the click asks for leaves the player with nothing in use
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheUseStartStartsNoUse(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.APPLE, 2));
        player.getFoodData().setFoodLevel(10);
        helper.runAfterDelay(1, () -> {
            final EventListener<UseItemStackEvent.Start> denial = event -> event.setCancelled(true);
            SpongeGameTests.listen(UseItemStackEvent.Start.class, denial);
            try {
                // The player tries to eat while looking straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                Sponge.eventManager().unregisterListeners(denial);
            }

            GameTestAssertions.assertFalse(helper, player.isUsingItem(), "Expected the player not to be eating");
            GameTestAssertions.assertTrue(helper, player.getUseItem().isEmpty(), "Expected no item in use");
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "apples left in hand");
            helper.succeed();
        });
    }

    // A plugin can set how long the use the click starts takes
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void useStartDurationCanBeSet(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.APPLE, 2));
        player.getFoodData().setFoodLevel(10);
        helper.runAfterDelay(1, () -> {
            final EventListener<UseItemStackEvent.Start> shorten = event -> event.setRemainingDuration(Ticks.of(10));
            SpongeGameTests.listen(UseItemStackEvent.Start.class, shorten);
            try {
                // The player starts eating while looking straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                Sponge.eventManager().unregisterListeners(shorten);
            }

            GameTestAssertions.assertTrue(helper, player.isUsingItem(), "Expected the player to be eating");
            GameTestAssertions.assertValueEqual(helper, player.getUseItemRemainingTicks(), 10, "ticks left to eat");
            helper.succeed();
        });
    }

    // A tick that a plugin cancels does not stop the use. The player keeps eating and the tick still counts down. An
    // uncancelled tick does the same, so the test also counts the ticks that the plugin cancelled.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingAUseTickKeepsTheCountdown(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.APPLE, 2));
        player.getFoodData().setFoodLevel(10);
        helper.runAfterDelay(1, () -> {
            // The player starts eating while looking straight ahead, to the south
            Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            GameTestAssertions.assertValueEqual(
                helper,
                player.getUseItemRemainingTicks(),
                32,
                "ticks left to eat after the click"
            );
            final AtomicInteger quieted = new AtomicInteger();
            final EventListener<UseItemStackEvent.Tick> quiet = event -> {
                event.setCancelled(true);
                quieted.incrementAndGet();
            };
            SpongeGameTests.listen(UseItemStackEvent.Tick.class, quiet);
            try {
                // The server ticks a player through its connection, and nothing ticks the connection of a mock player
                player.doTick();
            } finally {
                Sponge.eventManager().unregisterListeners(quiet);
            }

            GameTestAssertions.assertValueEqual(helper, quieted.get(), 1, "number of use ticks the plugin cancelled");
            GameTestAssertions.assertTrue(helper, player.isUsingItem(), "Expected the player to still be eating");
            GameTestAssertions.assertValueEqual(
                helper,
                player.getUseItemRemainingTicks(),
                31,
                "ticks left to eat after the tick"
            );
            helper.succeed();
        });
    }

    // The click on an apple only starts the meal, so its composite event holds no children. A plugin that cancels the
    // composite event has the meal stopped, and the player keeps both apples.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void cancellingTheItemInteractionOfAMealStopsTheMeal(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.APPLE, 2));
        player.getFoodData().setFoodLevel(10);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger posts = new AtomicInteger();
            final EventListener<InteractItemEvent.Secondary.Post> cancellation = event -> {
                posts.incrementAndGet();
                event.setCancelled(true);
            };
            SpongeGameTests.listen(InteractItemEvent.Secondary.Post.class, cancellation);
            try {
                // The player starts eating while looking straight ahead, to the south
                Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            } finally {
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertFalse(helper, player.isUsingItem(), "Expected the player not to be eating");
            GameTestAssertions.assertTrue(helper, player.getUseItem().isEmpty(), "Expected no item in use");
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 2, "apples left in hand");
            helper.succeed();
        });
    }

    // The meal ends in a later tick of the player, long after the click. The server ticks a player through its
    // connection, in a phase of the player's own, and that phase posts the change of the inventory once the apple is
    // eaten. A test that calls the player's tick itself runs it in the phase of the test, which posts no such event.
    @GameTest(structure = InteractSecondaryGameTests.EMPTY)
    void finishingAMealInThePlayersTickPostsItsSlotChange(final GameTestHelper helper) {
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.APPLE, 2));
        player.getFoodData().setFoodLevel(10);
        helper.runAfterDelay(1, () -> {
            // The player starts eating while looking straight ahead, to the south
            Clicks.rightClickLookingAt(player, player.getEyePosition().add(0.0, 0.0, 1.0));
            GameTestAssertions.assertValueEqual(
                helper,
                player.getUseItemRemainingTicks(),
                32,
                "ticks left to eat after the click"
            );
            final List<String> slots = new ArrayList<>();
            final EventListener<ChangeInventoryEvent> changes = event -> {
                slots.addAll(InteractSecondaryGameTests.children(helper, List.of(event)));
            };
            SpongeGameTests.listen(ChangeInventoryEvent.class, changes);
            try {
                // Ticks the player as the server does, until the meal is over
                for (int tick = 0; tick < 32; tick++) {
                    player.connection.tick();
                }
            } finally {
                Sponge.eventManager().unregisterListeners(changes);
            }

            GameTestAssertions.assertFalse(helper, player.isUsingItem(), "Expected the player to have finished eating");
            GameTestAssertions.assertValueEqual(
                helper,
                slots,
                List.of("slot 2 apple -> 1 apple"),
                "slot changes of the meal"
            );
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "apples left in hand");
            GameTestAssertions.assertValueEqual(
                helper,
                player.getFoodData().getFoodLevel(),
                14,
                "food level after the meal"
            );
            helper.succeed();
        });
    }

    // Describes the children of a composite event in order: "air -> stone at (1,1,1)" for a block change inside the
    // test, with the position relative to the test, "spawn snowball" for a spawned entity, "slot 2 stone -> 1 stone"
    // for a slot change, and the name of the event for any other child
    private static List<String> children(final GameTestHelper helper, final List<Event> children) {
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        final List<String> described = new ArrayList<>();
        for (final Event child : children) {
            if (child instanceof final ChangeBlockEvent.All all) {
                for (final BlockTransaction transaction : all.transactions()) {
                    final BlockPos pos = VecHelper.toBlockPos(transaction.original().position());
                    if (!helper.getBounds().contains(Vec3.atCenterOf(pos))) {
                        continue;
                    }
                    final BlockPos relative = pos.subtract(origin);
                    described.add(
                        transaction.original().state().type().key(RegistryTypes.BLOCK_TYPE).value()
                            + " -> "
                            + transaction.finalReplacement().state().type().key(RegistryTypes.BLOCK_TYPE).value()
                            + " at (" + relative.getX() + "," + relative.getY() + "," + relative.getZ() + ")"
                    );
                }
            } else if (child instanceof final SpawnEntityEvent spawn) {
                for (final Entity entity : spawn.entities()) {
                    described.add("spawn " + entity.type().key(RegistryTypes.ENTITY_TYPE).value());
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
}
