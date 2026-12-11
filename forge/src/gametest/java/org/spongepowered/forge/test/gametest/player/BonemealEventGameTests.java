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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.BonemealEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.block.transaction.BlockTransaction;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.test.gametest.player.BonemealRollbackGameTests;
import org.spongepowered.common.test.gametest.player.Clicks;
import org.spongepowered.common.util.VecHelper;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Tests that the crop and the bone meal stay in step when mods take part in the use of bone meal on Forge. The tests of
 * what a plugin does to the growth are in {@link BonemealRollbackGameTests}, and they run on Forge as well.
 *
 * <p>Every test uses the empty 3x3x3 structure, with young wheat on farmland in its center and the player of
 * {@link Clicks} at its north edge. The player is given the bone meal in the test's first tick and clicks in the next
 * one. Each test listens for block changes, as a plugin on any real server does, since Sponge only tracks growth on its
 * own then.</p>
 */
@GameTestGroup("bonemeal_events")
public final class BonemealEventGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final BlockPos FLOOR = new BlockPos(1, 0, 1);
    private static final BlockPos CENTER = BonemealEventGameTests.FLOOR.above();
    private static final BlockPos BESIDE = new BlockPos(0, 1, 1);

    // A mod cancels Forge's bone meal event. Plain Forge then neither grows the crop nor takes the bone meal, and
    // Sponge has nothing to post for a growth that did not happen.
    @GameTest(structure = BonemealEventGameTests.EMPTY)
    void cancellingTheBonemealEventKeepsCropAndBoneMeal(final GameTestHelper helper) {
        helper.setBlock(BonemealEventGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(BonemealEventGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        final BlockPos center = helper.absolutePos(BonemealEventGameTests.CENTER);
        helper.runAfterDelay(1, () -> {
            final AtomicInteger denied = new AtomicInteger();
            final Consumer<BonemealEvent> denial = event -> {
                if (event.getPos().equals(center)) {
                    event.setCanceled(true);
                    denied.incrementAndGet();
                }
            };
            final AtomicInteger growths = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> growth = event -> {
                if (event.context().containsKey(EventContextKeys.GROWTH_ORIGIN)) {
                    growths.incrementAndGet();
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BonemealEvent.class, denial);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, growth);
            try {
                Clicks.rightClickTopOf(helper, player, BonemealEventGameTests.CENTER);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(denial);
                Sponge.eventManager().unregisterListeners(growth);
            }

            GameTestAssertions.assertValueEqual(helper, denied.get(), 1, "number of cancelled bone meal events");
            GameTestAssertions.assertValueEqual(helper, growths.get(), 0, "number of growth events");
            helper.assertBlockProperty(BonemealEventGameTests.CENTER, CropBlock.AGE, 0);
            GameTestAssertions.assertValueEqual(
                helper,
                player.getMainHandItem().getCount(),
                2,
                "bone meal left in hand"
            );
            helper.succeed();
        });
    }

    // A mod that grows crops its own way sets a block from a listener of Forge's bone meal event, and the crop grows as
    // well. A protection plugin invalidates only the mod's block. The grown crop stays, so the player does not get the
    // bone meal back.
    @GameTest(structure = BonemealEventGameTests.EMPTY)
    void invalidatingABonemealListenersBlockKeepsTheBoneMealUsed(final GameTestHelper helper) {
        helper.setBlock(BonemealEventGameTests.FLOOR, Blocks.FARMLAND);
        helper.setBlock(BonemealEventGameTests.CENTER, Blocks.WHEAT);
        final ServerPlayer player = Clicks.survivalPlayerAtTheNorthEdge(helper, new ItemStack(Items.BONE_MEAL, 2));
        final BlockPos center = helper.absolutePos(BonemealEventGameTests.CENTER);
        final BlockPos beside = helper.absolutePos(BonemealEventGameTests.BESIDE);
        helper.runAfterDelay(1, () -> {
            final ServerLevel level = helper.getLevel();
            final AtomicInteger grown = new AtomicInteger();
            final Consumer<BonemealEvent> grower = event -> {
                if (event.getPos().equals(center)) {
                    level.setBlock(beside, Blocks.GLASS.defaultBlockState(), 3);
                    grown.incrementAndGet();
                }
            };
            final AtomicInteger invalidated = new AtomicInteger();
            final EventListener<ChangeBlockEvent.All> protection = event -> {
                for (final BlockTransaction transaction : event.transactions()) {
                    if (transaction.original().position().equals(VecHelper.toVector3i(beside))) {
                        transaction.invalidate();
                        invalidated.incrementAndGet();
                    }
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BonemealEvent.class, grower);
            SpongeGameTests.listen(ChangeBlockEvent.All.class, protection);
            try {
                Clicks.rightClickTopOf(helper, player, BonemealEventGameTests.CENTER);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(grower);
                Sponge.eventManager().unregisterListeners(protection);
            }

            GameTestAssertions.assertValueEqual(
                helper,
                grown.get(),
                1,
                "number of bone meal events that the mod handled"
            );
            GameTestAssertions.assertValueEqual(helper, invalidated.get(), 1, "number of invalidated transactions");
            helper.assertBlockPresent(Blocks.AIR, BonemealEventGameTests.BESIDE);
            GameTestAssertions.assertTrue(
                helper,
                helper.getBlockState(BonemealEventGameTests.CENTER).getValue(CropBlock.AGE) > 0,
                "Expected the wheat to stay grown"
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
}
