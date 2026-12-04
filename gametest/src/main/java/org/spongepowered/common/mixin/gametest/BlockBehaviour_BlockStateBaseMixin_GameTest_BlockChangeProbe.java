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
package org.spongepowered.common.mixin.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.test.gametest.BlockChangeTrace;

/**
 * Records the block callbacks and shape updates that a block change makes for {@link BlockChangeTrace}: the old
 * state's neighbor updates after its removal, the new state's onPlace and the shape updates around the changed block.
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockBehaviour_BlockStateBaseMixin_GameTest_BlockChangeProbe {

    @Inject(method = "affectNeighborsAfterRemoval", at = @At("HEAD"))
    private void gameTest$recordRemoval(
        final ServerLevel level,
        final BlockPos pos,
        final boolean movedByPiston,
        final CallbackInfo ci
    ) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("affectNeighborsAfterRemoval "
                + BlockChangeTrace.describe((BlockState) (Object) this)
                + (movedByPiston ? " moving" : ""));
        }
    }

    @Inject(method = "onPlace", at = @At("HEAD"))
    private void gameTest$recordPlace(
        final Level level,
        final BlockPos pos,
        final BlockState oldState,
        final boolean movedByPiston,
        final CallbackInfo ci
    ) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("onPlace "
                + BlockChangeTrace.describe((BlockState) (Object) this)
                + " <- "
                + BlockChangeTrace.describe(oldState)
                + (movedByPiston ? " moving" : ""));
        }
    }

    @Inject(
        method = "updateNeighbourShapes(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;II)V",
        at = @At("HEAD")
    )
    private void gameTest$recordShapes(
        final LevelAccessor level,
        final BlockPos pos,
        final int flags,
        final int recursionLeft,
        final CallbackInfo ci
    ) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("updateNeighbourShapes "
                + BlockChangeTrace.describe((BlockState) (Object) this)
                + " flags="
                + flags
                + " limit="
                + recursionLeft);
        }
    }

    @Inject(
        method = "updateIndirectNeighbourShapes(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;II)V",
        at = @At("HEAD")
    )
    private void gameTest$recordIndirectShapes(
        final LevelAccessor level,
        final BlockPos pos,
        final int flags,
        final int recursionLeft,
        final CallbackInfo ci
    ) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("updateIndirectNeighbourShapes "
                + BlockChangeTrace.describe((BlockState) (Object) this)
                + " flags="
                + flags
                + " limit="
                + recursionLeft);
        }
    }
}
