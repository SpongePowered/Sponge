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
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.transaction.Operations;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * A straw bed in the overworld is destroyed when the sleeper gets up. We check that the bed is broken through a
 * {@link ChangeBlockEvent.All} with a break operation, and that cancelling the event keeps the bed.
 *
 * <p>{@code sponge:straw_bed/bed}: a 3x4 bedrock floor with a straw bed in the middle. The foot is at (1,1,1) and
 * the head is at (1,1,2).</p>
 */
@GameTestGroup("straw_bed")
public final class StrawBedGameTests {

    private static final String BED = "sponge:straw_bed/bed";
    private static final BlockPos FOOT = new BlockPos(1, 1, 1);
    private static final BlockPos HEAD = new BlockPos(1, 1, 2);

    @GameTest(structure = StrawBedGameTests.BED)
    void wakingUpBreaksTheBed(final GameTestHelper helper) {
        StrawBedGameTests.sleepAndWake(helper, false, Blocks.AIR);
    }

    @GameTest(structure = StrawBedGameTests.BED)
    void cancelledBreakKeepsTheBed(final GameTestHelper helper) {
        StrawBedGameTests.sleepAndWake(helper, true, Blocks.STRAW_BED);
    }

    /**
     * Puts a player to sleep in the bed and wakes them up. The head of the bed must be broken once, and both halves
     * must be {@code left} afterwards.
     */
    private static void sleepAndWake(final GameTestHelper helper, final boolean cancel, final Block left) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        final BlockPos head = helper.absolutePos(StrawBedGameTests.HEAD);
        final Vector3i headPos = VecHelper.toVector3i(head);
        GameTestAssertions.assertTrue(helper, player.startSleeping(head), "The player could not sleep in the bed");

        final AtomicInteger breaks = new AtomicInteger();
        final EventListener<ChangeBlockEvent.All> listener = event -> {
            final long broken = event.transactions(Operations.BREAK.get())
                .filter(transaction -> transaction.original().position().equals(headPos))
                .count();
            if (broken > 0) {
                breaks.addAndGet((int) broken);
                event.setCancelled(cancel);
            }
        };
        SpongeGameTests.listen(ChangeBlockEvent.All.class, listener);
        player.stopSleepInBed(true, true);

        // The event is thrown when the tick's block changes are processed, so we look one tick later.
        helper.startSequence()
            .thenIdle(1)
            .thenExecute(() -> {
                Sponge.eventManager().unregisterListeners(listener);
                GameTestAssertions.assertValueEqual(helper, breaks.get(), 1, "break transactions for the head of the bed");
                helper.assertBlockPresent(left, StrawBedGameTests.HEAD);
                helper.assertBlockPresent(left, StrawBedGameTests.FOOT);
            })
            .thenSucceed();
    }
}
