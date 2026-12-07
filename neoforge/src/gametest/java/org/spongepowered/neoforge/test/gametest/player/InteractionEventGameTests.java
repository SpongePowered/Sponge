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

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.UseItemOnBlockEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.InteractBlockEvent;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.test.gametest.player.InteractSecondaryGameTests;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Tests that the NeoForge events a player's interaction fires on plain NeoForge still fire on SpongeNeo, once, and that
 * cancelling them on either side leaves the world and the inventory as plain NeoForge or SpongeVanilla would. A test
 * that asserts what plain NeoForge does says so in its comment. The other tests assert what Sponge adds around the
 * NeoForge events, such as the order of its own events.
 *
 * <p>Every test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge facing
 * south. The player is given the items in the test's first tick and clicks in the next one, for the reason that
 * {@link InteractSecondaryGameTests} gives. A test registers its listeners right before its click and removes them
 * right after it.</p>
 */
@GameTestGroup("interaction_events")
public final class InteractionEventGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = InteractionEventGameTests.FLOOR.above();

    // Sponge's event comes first and NeoForge's still fires once, so the lever is pulled once
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void rightClickBlockFiresOnceAfterSpongesEvent(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(
            InteractionEventGameTests.CENTER,
            Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR)
        );
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        helper.runAfterDelay(1, () -> {
            final List<String> order = new ArrayList<>();
            final EventListener<InteractBlockEvent.Secondary.Pre> sponge = event -> order.add("sponge");
            final Consumer<PlayerInteractEvent.RightClickBlock> neo = event -> order.add("neo");
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, sponge);
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, PlayerInteractEvent.RightClickBlock.class, neo);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(sponge);
                NeoForge.EVENT_BUS.unregister(neo);
            }

            GameTestAssertions.assertValueEqual(helper, order, List.of("sponge", "neo"), "events in order");
            helper.assertBlockProperty(InteractionEventGameTests.CENTER, LeverBlock.POWERED, true);
            helper.succeed();
        });
    }

    // Plain NeoForge skips the whole click when a mod cancels RightClickBlock, so the lever is not pulled
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void cancellingRightClickBlockLeavesTheLever(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(
            InteractionEventGameTests.CENTER,
            Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR)
        );
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        helper.runAfterDelay(1, () -> {
            final Consumer<PlayerInteractEvent.RightClickBlock> denial = event -> event.setCanceled(true);
            NeoForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                PlayerInteractEvent.RightClickBlock.class,
                denial
            );
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(denial);
            }

            helper.assertBlockProperty(InteractionEventGameTests.CENTER, LeverBlock.POWERED, false);
            helper.succeed();
        });
    }

    // Plain NeoForge fires one tool modification event that is not a simulation when an axe strips a log, and one place
    // event for the stripped log
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void strippingALogFiresOneToolEventAndOnePlaceEvent(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.CENTER, Blocks.OAK_LOG);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos center = helper.absolutePos(InteractionEventGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger toolEvents = new AtomicInteger();
            final List<Block> placed = new ArrayList<>();
            final Consumer<BlockEvent.BlockToolModificationEvent> tools = event -> {
                if (event.getPos().equals(center) && !event.isSimulated()) {
                    toolEvents.incrementAndGet();
                }
            };
            final Consumer<BlockEvent.EntityPlaceEvent> places = event -> {
                if (event.getPos().equals(center)) {
                    placed.add(event.getPlacedBlock().getBlock());
                }
            };
            NeoForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                BlockEvent.BlockToolModificationEvent.class,
                tools
            );
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, places);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                NeoForge.EVENT_BUS.unregister(tools);
                NeoForge.EVENT_BUS.unregister(places);
            }

            GameTestAssertions.assertValueEqual(helper, toolEvents.get(), 1, "number of tool modification events");
            GameTestAssertions.assertValueEqual(
                helper,
                placed,
                List.of(Blocks.STRIPPED_OAK_LOG),
                "blocks of the place events"
            );
            helper.assertBlockPresent(Blocks.STRIPPED_OAK_LOG, InteractionEventGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getDamageValue(), 1, "axe damage");
            helper.succeed();
        });
    }

    // Plain NeoForge fires each use phase once for an item used on a block: the item before the block, the block, and
    // the item after it
    @GameTest(structure = InteractionEventGameTests.EMPTY)
    void placingABlockFiresEachUsePhaseOnce(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.STONE, 2));
        final BlockPos floor = helper.absolutePos(InteractionEventGameTests.FLOOR);
        helper.runAfterDelay(1, () -> {
            final List<UseItemOnBlockEvent.UsePhase> phases = new ArrayList<>();
            final Consumer<UseItemOnBlockEvent> uses = event -> {
                if (event.getPos().equals(floor)) {
                    phases.add(event.getUsePhase());
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, UseItemOnBlockEvent.class, uses);
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.FLOOR);
            } finally {
                NeoForge.EVENT_BUS.unregister(uses);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                phases,
                List.of(
                    UseItemOnBlockEvent.UsePhase.ITEM_BEFORE_BLOCK,
                    UseItemOnBlockEvent.UsePhase.BLOCK,
                    UseItemOnBlockEvent.UsePhase.ITEM_AFTER_BLOCK
                ),
                "use phases"
            );
            helper.assertBlockPresent(Blocks.STONE, InteractionEventGameTests.CENTER);
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "stone left in hand");
            helper.succeed();
        });
    }
}
