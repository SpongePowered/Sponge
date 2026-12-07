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
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.InteractBlockEvent;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.test.gametest.player.InteractSecondaryGameTests;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Tests that the Forge events a player's interaction fires on plain Forge still fire on SpongeForge, once, and that
 * cancelling them on either side leaves the world and the inventory as plain Forge or SpongeVanilla would. A test that
 * asserts what plain Forge does says so in its comment. The other tests assert what Sponge adds around the Forge
 * events, such as the order of its own events.
 *
 * <p>Every test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge facing
 * south. The player is given the items in the test's first tick and clicks in the next one, for the reason that
 * {@link InteractSecondaryGameTests} gives. A test registers its listeners right before its click and removes them
 * right after it.</p>
 */
@GameTestGroup("interaction_events")
public final class InteractionEventGameTests {

    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = InteractionEventGameTests.FLOOR.above();

    // Sponge's event comes first and Forge's still fires once, so the lever is pulled once
    @GameTest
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
            final Consumer<PlayerInteractEvent.RightClickBlock> forge = event -> order.add("forge");
            SpongeGameTests.listen(InteractBlockEvent.Secondary.Pre.class, sponge);
            MinecraftForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                PlayerInteractEvent.RightClickBlock.class,
                forge
            );
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                Sponge.eventManager().unregisterListeners(sponge);
                MinecraftForge.EVENT_BUS.unregister(forge);
            }

            helper.assertValueEqual(order, List.of("sponge", "forge"), "events in order");
            helper.assertBlockProperty(InteractionEventGameTests.CENTER, LeverBlock.POWERED, true);
            helper.succeed();
        });
    }

    // Plain Forge skips the whole click when a mod cancels RightClickBlock, so the lever is not pulled
    @GameTest
    void cancellingRightClickBlockLeavesTheLever(final GameTestHelper helper) {
        helper.setBlock(InteractionEventGameTests.FLOOR, Blocks.SMOOTH_STONE);
        helper.setBlock(
            InteractionEventGameTests.CENTER,
            Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR)
        );
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, ItemStack.EMPTY);
        helper.runAfterDelay(1, () -> {
            final Consumer<PlayerInteractEvent.RightClickBlock> denial = event -> event.setCanceled(true);
            MinecraftForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                PlayerInteractEvent.RightClickBlock.class,
                denial
            );
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(denial);
            }

            helper.assertBlockProperty(InteractionEventGameTests.CENTER, LeverBlock.POWERED, false);
            helper.succeed();
        });
    }

    // Plain Forge fires one tool modification event that is not a simulation when an axe strips a log, and one place
    // event for the stripped log
    @GameTest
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
            MinecraftForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                BlockEvent.BlockToolModificationEvent.class,
                tools
            );
            MinecraftForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                BlockEvent.EntityPlaceEvent.class,
                places
            );
            try {
                Clicks.rightClickTopOf(helper, player, InteractionEventGameTests.CENTER);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(tools);
                MinecraftForge.EVENT_BUS.unregister(places);
            }

            helper.assertValueEqual(toolEvents.get(), 1, "number of tool modification events");
            helper.assertValueEqual(placed, List.of(Blocks.STRIPPED_OAK_LOG), "blocks of the place events");
            helper.assertBlockPresent(Blocks.STRIPPED_OAK_LOG, InteractionEventGameTests.CENTER);
            helper.assertValueEqual(player.getMainHandItem().getDamageValue(), 1, "axe damage");
            helper.succeed();
        });
    }
}
