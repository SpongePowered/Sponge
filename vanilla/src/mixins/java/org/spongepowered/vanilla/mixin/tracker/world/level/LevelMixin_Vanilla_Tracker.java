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
package org.spongepowered.vanilla.mixin.tracker.world.level;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.common.event.tracking.context.transaction.block.BlockChangeFrame;
import org.spongepowered.common.event.tracking.context.transaction.effect.NotifyNeighborSideEffect;
import org.spongepowered.common.event.tracking.context.transaction.effect.UpdateConnectingBlocksEffect;
import org.spongepowered.common.util.Constants;

/**
 * Scopes the side effects that vanilla's Level#setBlock runs after the chunk write, with the change that the write
 * was logged as their parent. Forge and NeoForge move these calls into Level#markAndNotifyBlock, so the hooks are
 * specific to SpongeVanilla. The frame comes from the common hook around the chunk write of the same call.
 */
@Mixin(Level.class)
public abstract class LevelMixin_Vanilla_Tracker {

    // Runs the neighbor update as a side effect of the change, together with the comparator update that follows it
    @WrapOperation(
        method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;blockUpdated(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V"
        )
    )
    private void vanillaTracker$scopeNeighborUpdate(
        final Level level,
        final BlockPos pos,
        final Block block,
        final Operation<Void> original,
        @Share(namespace = "sponge", value = "frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = frameRef.get();
        try (final @Nullable EffectTransactor ignored = frame == null
            ? null
            : frame.resume(NotifyNeighborSideEffect.getInstance())) {
            original.call(level, pos, block);
        }
    }

    // Runs the comparator update in the same side effect as the neighbor update before it
    @WrapOperation(
        method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;updateNeighbourForOutputSignal(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V"
        )
    )
    private void vanillaTracker$scopeOutputSignal(
        final Level level,
        final BlockPos pos,
        final Block block,
        final Operation<Void> original,
        @Share(namespace = "sponge", value = "frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = frameRef.get();
        try (final @Nullable EffectTransactor ignored = frame == null
            ? null
            : frame.resume(NotifyNeighborSideEffect.getInstance())) {
            original.call(level, pos, block);
        }
    }

    // Runs the two indirect shape updates in one side effect with the direct shape update between them
    @WrapOperation(
        method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;updateIndirectNeighbourShapes(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;II)V"
        ),
        expect = 2
    )
    private void vanillaTracker$scopeIndirectShapes(
        final BlockState state,
        final LevelAccessor level,
        final BlockPos pos,
        final int flags,
        final int limit,
        final Operation<Void> original,
        @Share(namespace = "sponge", value = "frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = frameRef.get();
        try (final @Nullable EffectTransactor ignored = frame == null
            ? null
            : frame.resume(UpdateConnectingBlocksEffect.getInstance())) {
            original.call(state, level, pos, flags, limit);
        }
    }

    // Runs the direct shape update in the same side effect as the indirect ones around it
    @WrapOperation(
        method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;updateNeighbourShapes(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;II)V"
        )
    )
    private void vanillaTracker$scopeShapes(
        final BlockState state,
        final LevelAccessor level,
        final BlockPos pos,
        final int flags,
        final int limit,
        final Operation<Void> original,
        @Share(namespace = "sponge", value = "frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = frameRef.get();
        try (final @Nullable EffectTransactor ignored = frame == null
            ? null
            : frame.resume(UpdateConnectingBlocksEffect.getInstance())) {
            original.call(state, level, pos, flags, limit);
        }
    }

    // Skips the point of interest update when the change was made without pathfinding updates
    @WrapWithCondition(
        method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;onBlockStateChange(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V"
        )
    )
    private boolean vanillaTracker$skipPathfindingUpdates(
        final Level level,
        final BlockPos pos,
        final BlockState oldState,
        final BlockState newState,
        final BlockPos setPos,
        final BlockState setState,
        final int flags
    ) {
        return (flags & Constants.BlockChangeFlags.PATHFINDING_UPDATES) == 0;
    }
}
