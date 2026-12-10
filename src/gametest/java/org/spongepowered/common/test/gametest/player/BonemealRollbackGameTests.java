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

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.api.event.block.InteractBlockEvent;
import org.spongepowered.api.event.item.inventory.ChangeInventoryEvent;
import org.spongepowered.api.util.Tristate;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tests that the growth of a player's bone meal and the bone meal's use are rolled back together. The growth is thrown
 * by a phase of its own inside the click, ahead of the click's other events, so nothing but the inventory change of the
 * use ties it to the bone meal. A plugin that takes the growth back gives the bone meal back, and a plugin that keeps
 * the bone meal with the player takes the growth back.
 *
 * <p>Every test uses the empty 3x3x3 structure, with young wheat on farmland in its center and the player of
 * {@link Clicks} at its north edge. The player is given the bone meal in the test's first tick and clicks in the next
 * one, for the reason that {@link InteractSecondaryGameTests} gives. Each test listens for block changes, as a plugin
 * on any real server does, since Sponge only tracks growth on its own then.</p>
 */
@GameTestGroup("bonemeal_rollback")
public final class BonemealRollbackGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = BonemealRollbackGameTests.FLOOR.above();

    // The control for the tests below. The wheat grows and one bone meal is used.
    @GameTest(structure = BonemealRollbackGameTests.EMPTY)
    void boneMealGrowsTheWheatAndIsUsed(final GameTestHelper helper) {
        helper.setBlock(BonemealRollbackGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(BonemealRollbackGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger growths = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> growth = event -> {
                if (event.context().containsKey(EventContextKeys.GROWTH_ORIGIN)) {
                    growths.incrementAndGet();
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, growth);
            try {
                Clicks.rightClickTopOf(helper, player, BonemealRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(growth);
            }

            GameTestAssertions.assertValueEqual(helper, growths.get(), 1, "number of growth events");
            GameTestAssertions.assertTrue(
                helper,
                helper.getBlockState(BonemealRollbackGameTests.CENTER).getValue(CropBlock.AGE) > 0,
                "Expected the wheat to have grown"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                1,
                "bone meal left in hand"
            );
            helper.succeed();
        });
    }

    // A protection plugin invalidates what the bone meal grew. Nothing that resulted from the bone meal's use is left
    // then, so the player gets it back, as the player keeps the stone of a placement whose block was invalidated.
    @GameTest(structure = BonemealRollbackGameTests.EMPTY)
    void invalidatingTheGrowthGivesTheBoneMealBack(final GameTestHelper helper) {
        helper.setBlock(BonemealRollbackGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(BonemealRollbackGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger invalidated = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.context().containsKey(EventContextKeys.GROWTH_ORIGIN)) {
                    event.transactions().forEach(BlockTransaction::invalidate);
                    invalidated.incrementAndGet();
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, BonemealRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, invalidated.get(), 1, "number of invalidated growth events");
            helper.assertBlockProperty(BonemealRollbackGameTests.CENTER, CropBlock.AGE, 0);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "bone meal left in hand"
            );
            helper.succeed();
        });
    }

    // A protection plugin cancels the event of what the bone meal grew. Nothing that resulted from the bone meal's use
    // is left then, so the player gets it back, as after an invalidated growth.
    @GameTest(structure = BonemealRollbackGameTests.EMPTY)
    void cancellingTheGrowthGivesTheBoneMealBack(final GameTestHelper helper) {
        helper.setBlock(BonemealRollbackGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(BonemealRollbackGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger cancelled = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                if (event.context().containsKey(EventContextKeys.GROWTH_ORIGIN)) {
                    event.setCancelled(true);
                    cancelled.incrementAndGet();
                }
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, BonemealRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(helper, cancelled.get(), 1, "number of cancelled growth events");
            helper.assertBlockProperty(BonemealRollbackGameTests.CENTER, CropBlock.AGE, 0);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "bone meal left in hand"
            );
            helper.succeed();
        });
    }

    // The plugin denies the item's use, and the wheat has no use of its own, so the click grows nothing and the player
    // keeps the bone meal
    @GameTest(structure = BonemealRollbackGameTests.EMPTY)
    void deniedItemUseOfBoneMealGrowsNothing(final GameTestHelper helper) {
        helper.setBlock(BonemealRollbackGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(BonemealRollbackGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger denied = new AtomicInteger();
            final EventListener<InteractBlockEvent.Secondary.Pre> denial = event -> {
                event.setUseItemResult(Tristate.FALSE);
                denied.incrementAndGet();
            };
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, denial);
            try {
                Clicks.rightClickTopOf(helper, player, BonemealRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(denial);
            }

            GameTestAssertions.assertValueEqual(helper, denied.get(), 1, "number of clicks the plugin denied");
            helper.assertBlockProperty(BonemealRollbackGameTests.CENTER, CropBlock.AGE, 0);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "bone meal left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels only the change of the inventory keeps the bone meal with the player, so the growth is
    // taken back as well. The growth has been posted by then, so a plugin that listens for it has seen it as valid.
    @GameTest(structure = BonemealRollbackGameTests.EMPTY)
    void cancellingTheSlotChangeOfBoneMealUndoesTheGrowth(final GameTestHelper helper) {
        helper.setBlock(BonemealRollbackGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(BonemealRollbackGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger validGrowths = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> growth = event -> {
                if (event.context().containsKey(EventContextKeys.GROWTH_ORIGIN)
                    && event.transactions().stream().allMatch(BlockTransaction::isValid)
                ) {
                    validGrowths.incrementAndGet();
                }
            };
            final AtomicInteger slotChanges = new AtomicInteger();
            final EventListener<ChangeInventoryEvent> cancellation = event -> {
                event.setCancelled(true);
                slotChanges.incrementAndGet();
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, growth);
            SpongeGameTests.listen(ChangeInventoryEvent.class, cancellation);
            try {
                Clicks.rightClickTopOf(helper, player, BonemealRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(growth);
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, validGrowths.get(), 1, "number of valid growth events");
            GameTestAssertions.assertValueEqual(helper, slotChanges.get(), 1, "number of cancelled slot changes");
            helper.assertBlockProperty(BonemealRollbackGameTests.CENTER, CropBlock.AGE, 0);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "bone meal left in hand"
            );
            helper.succeed();
        });
    }

    // A plugin that cancels the composite event of the click has the whole click undone. The bone meal is given back,
    // so the growth that resulted from its use is taken back with it.
    @GameTest(structure = BonemealRollbackGameTests.EMPTY)
    void cancellingTheInteractionOfBoneMealUndoesTheGrowth(final GameTestHelper helper) {
        helper.setBlock(BonemealRollbackGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(BonemealRollbackGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        helper.runAfterDelay(1, () -> {
            final AtomicInteger growths = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> growth = event -> {
                if (event.context().containsKey(EventContextKeys.GROWTH_ORIGIN)) {
                    growths.incrementAndGet();
                }
            };
            final AtomicInteger posts = new AtomicInteger();
            final EventListener<InteractBlockEvent.Secondary.Post> cancellation = event -> {
                event.setCancelled(true);
                posts.incrementAndGet();
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, growth);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, cancellation);
            try {
                Clicks.rightClickTopOf(helper, player, BonemealRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(growth);
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, growths.get(), 1, "number of growth events");
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of cancelled post events");
            helper.assertBlockProperty(BonemealRollbackGameTests.CENTER, CropBlock.AGE, 0);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "bone meal left in hand"
            );
            helper.succeed();
        });
    }

    // The control for the test below. A creative player's bone meal grows the wheat, and the count of the stack stays,
    // because vanilla puts it back after the use.
    @GameTest(structure = BonemealRollbackGameTests.EMPTY)
    void creativeBoneMealGrowsTheWheatAndIsKept(final GameTestHelper helper) {
        helper.setBlock(BonemealRollbackGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(BonemealRollbackGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        player.setGameMode(GameType.CREATIVE);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger growths = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> growth = event -> {
                if (event.context().containsKey(EventContextKeys.GROWTH_ORIGIN)) {
                    growths.incrementAndGet();
                }
            };
            final AtomicInteger posts = new AtomicInteger();
            final EventListener<InteractBlockEvent.Secondary.Post> post = event -> posts.incrementAndGet();
            SpongeGameTests.listen(ChangeBlockEvent.All.class, growth);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, post);
            try {
                Clicks.rightClickTopOf(helper, player, BonemealRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(growth);
                Sponge.eventManager().unregisterListeners(post);
            }

            GameTestAssertions.assertValueEqual(helper, growths.get(), 1, "number of growth events");
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of post events");
            GameTestAssertions.assertTrue(
                helper,
                helper.getBlockState(BonemealRollbackGameTests.CENTER).getValue(CropBlock.AGE) > 0,
                "Expected the wheat to have grown"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "bone meal left in hand"
            );
            helper.succeed();
        });
    }

    // A creative player's click changes no slot, so no inventory change is posted that could take the growth back. A
    // plugin that cancels the composite event of the click still has the whole click undone, and the growth with it.
    @GameTest(structure = BonemealRollbackGameTests.EMPTY)
    void cancellingTheInteractionOfCreativeBoneMealUndoesTheGrowth(final GameTestHelper helper) {
        helper.setBlock(BonemealRollbackGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(BonemealRollbackGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        player.setGameMode(GameType.CREATIVE);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger growths = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> growth = event -> {
                if (event.context().containsKey(EventContextKeys.GROWTH_ORIGIN)) {
                    growths.incrementAndGet();
                }
            };
            final AtomicInteger posts = new AtomicInteger();
            final EventListener<InteractBlockEvent.Secondary.Post> cancellation = event -> {
                event.setCancelled(true);
                posts.incrementAndGet();
            };
            SpongeGameTests.listen(ChangeBlockEvent.All.class, growth);
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Post.class, cancellation);
            try {
                Clicks.rightClickTopOf(helper, player, BonemealRollbackGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(growth);
                Sponge.eventManager().unregisterListeners(cancellation);
            }

            GameTestAssertions.assertValueEqual(helper, growths.get(), 1, "number of growth events");
            GameTestAssertions.assertValueEqual(helper, posts.get(), 1, "number of cancelled post events");
            helper.assertBlockProperty(BonemealRollbackGameTests.CENTER, CropBlock.AGE, 0);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "bone meal left in hand"
            );
            helper.succeed();
        });
    }
}
