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

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.test.gametest.BlockChangeTrace;

/**
 * Records the block entities that a block change adds to or removes from a chunk for {@link BlockChangeTrace}, and
 * the side effects of a removed block entity. Block entities override those side effects, sometimes without calling
 * the base method, so they are recorded where LevelChunk#setBlockState calls them.
 */
@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin_GameTest_BlockChangeProbe {

    @Inject(method = "addAndRegisterBlockEntity", at = @At("HEAD"))
    private void gameTest$recordAdd(final BlockEntity blockEntity, final CallbackInfo ci) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(blockEntity.getBlockPos());
        if (trace != null) {
            trace.add("chunk.addAndRegisterBlockEntity "
                + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType()).getPath());
        }
    }

    @WrapOperation(
        method = "setBlockState",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/entity/BlockEntity;preRemoveSideEffects(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"
        )
    )
    private void gameTest$recordRemoveSideEffects(
        final BlockEntity blockEntity,
        final BlockPos pos,
        final BlockState state,
        final Operation<Void> original
    ) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("preRemoveSideEffects "
                + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType()).getPath());
        }
        original.call(blockEntity, pos, state);
    }

    @Inject(method = "removeBlockEntity", at = @At("HEAD"))
    private void gameTest$recordRemove(final BlockPos pos, final CallbackInfo ci) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("chunk.removeBlockEntity");
        }
    }
}
