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
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.level.BlockEvent;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.ItemUseProbe;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.test.gametest.player.InteractSecondaryGameTests;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * Tests for the stack in a player's hand after a mod used another item inside the use of the held one. The code of the
 * mod is run by {@link ItemUseProbe} from the head of an axe's use, as in {@link InteractionModGameTests}.
 *
 * <p>The test uses the empty 3x3x3 structure, with the player of {@link Clicks} standing at its north edge facing
 * south. The player is given the axe in the test's first tick and clicks in the next one, for the reason that
 * {@link InteractSecondaryGameTests} gives.</p>
 *
 * <p>Forge's event bus posts a multi place event only to the listeners of that event, and not to those of the place
 * event. A listener for place events is therefore registered with both buses.</p>
 */
@GameTestGroup("nested_item_use")
public final class NestedItemUseGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos CENTER = new BlockPos(1, 1, 1);
    private static final BlockPos BESIDE = new BlockPos(0, 1, 1);
    private static final BlockPos FLOOR_BESIDE = NestedItemUseGameTests.BESIDE.below();

    // A mod places a stone of its own inside the use of an axe, and a claim mod cancels the place event of that stone.
    // Plain Forge 60.0.1 puts a copy of the stack from before a use in the player's hand for its place event, and only
    // puts the used stack back when the event passed. The hook of the stone finds the axe in the hand, replaces it with
    // a copy of the stone and leaves that copy there when the event is cancelled. The hook of the axe then reads the
    // hand again and keeps what it found. So the player ends with the stone in the hand and the axe is gone, on plain
    // Forge and here. NeoForge never swaps the hand, so the axe stays there.
    @GameTest(structure = NestedItemUseGameTests.EMPTY)
    void cancelledNestedItemUseLeavesACopyOfItsStackInTheHand(final GameTestHelper helper) {
        helper.setBlock(NestedItemUseGameTests.CENTER, Blocks.OAK_LOG);
        helper.setBlock(NestedItemUseGameTests.FLOOR_BESIDE, Blocks.SMOOTH_STONE);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.IRON_AXE));
        final BlockPos floorBeside = helper.absolutePos(NestedItemUseGameTests.FLOOR_BESIDE);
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
            final AtomicInteger claimed = new AtomicInteger();
            final Predicate<BlockEvent.EntityPlaceEvent> claim = event -> {
                claimed.incrementAndGet();
                return true;
            };
            final var claimRegistration = BlockEvent.EntityPlaceEvent.BUS.addListener(claim);
            final Predicate<BlockEvent.EntityMultiPlaceEvent> multiClaim = claim::test;
            final var multiClaimRegistration = BlockEvent.EntityMultiPlaceEvent.BUS.addListener(multiClaim);
            try {
                Clicks.rightClickTopOf(helper, player, NestedItemUseGameTests.CENTER);
            } finally {
                ItemUseProbe.insideAxeUse = null;
                BlockEvent.EntityPlaceEvent.BUS.removeListener(claimRegistration);
                BlockEvent.EntityMultiPlaceEvent.BUS.removeListener(multiClaimRegistration);
            }

            GameTestAssertions.assertValueEqual(helper, claimed.get(), 1, "number of cancelled place events");
            helper.assertBlockPresent(Blocks.AIR, NestedItemUseGameTests.BESIDE);
            // The stripped log shows that the axe's use went on after the cancelled use of the stone
            helper.assertBlockPresent(Blocks.STRIPPED_OAK_LOG, NestedItemUseGameTests.CENTER);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getItem(),
                Items.STONE,
                "item in the hand"
            );
            GameTestAssertions.assertValueEqual(helper, player.getMainHandItem().getCount(), 1, "stone in the hand");
            helper.succeed();
        });
    }
}
