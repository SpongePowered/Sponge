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
package org.spongepowered.forge.mixin.tracker.world.level;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.bridge.world.level.LevelBridge;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.common.event.tracking.context.transaction.block.BlockChangeFrame;
import org.spongepowered.common.event.tracking.context.transaction.effect.NotifyNeighborSideEffect;
import org.spongepowered.common.event.tracking.context.transaction.effect.UpdateConnectingBlocksEffect;
import org.spongepowered.common.event.tracking.context.transaction.effect.WorldBlockChangeCompleteEffect;
import org.spongepowered.common.util.Constants;

/**
 * Scopes the side effects that Forge runs after a chunk write, with the change that the write was logged as
 * their parent. Forge moves them out of Level#setBlock into Level#markAndNotifyBlock, so the frame of the
 * Level#setBlock call is handed over to that call and bound once at its start.
 *
 * <p>Forge can also capture block snapshots instead of notifying, and replay the notifications later. Sponge
 * logs the change itself, so the capture stays off on server levels, as it was while Sponge replaced setBlock.</p>
 */
@Mixin(Level.class)
public abstract class LevelMixin_Forge_Tracker implements LevelBridge {

    // Hands the frame of this Level#setBlock call to the Level#markAndNotifyBlock call that runs its side effects
    @WrapOperation(
        method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;markAndNotifyBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;II)V"
        )
    )
    private void forgeTracker$handFrameToNotify(
        final Level level,
        final BlockPos pos,
        final @Nullable LevelChunk chunk,
        final BlockState oldState,
        final BlockState newState,
        final int flags,
        final int limit,
        final Operation<Void> original,
        @Share(namespace = "sponge", value = "frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = frameRef.get();
        if (frame == null) {
            original.call(level, pos, chunk, oldState, newState, flags, limit);
            return;
        }
        final PhaseTracker tracker = PhaseTracker.SERVER;
        final @Nullable BlockChangeFrame enclosing = tracker.swapNotifyFrame(frame);
        try {
            original.call(level, pos, chunk, oldState, newState, flags, limit);
        } finally {
            tracker.swapNotifyFrame(enclosing);
        }
    }

    // Binds the frame handed over by Level#setBlock, if this call is the one it was handed to
    @Inject(method = "markAndNotifyBlock", at = @At("HEAD"))
    private void forgeTracker$bindFrame(
        final BlockPos pos,
        final @Nullable LevelChunk chunk,
        final BlockState oldState,
        final BlockState newState,
        final int flags,
        final int limit,
        final CallbackInfo ci,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        if (!this.bridge$isFake() && PhaseTracker.SERVER.onSidedThread()) {
            frameRef.set(PhaseTracker.SERVER.takeNotifyFrame(pos, newState));
        }
    }

    // Runs the neighbor update as a side effect of the change, together with the comparator update that follows it
    @WrapOperation(
        method = "markAndNotifyBlock",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;blockUpdated(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V"
        )
    )
    private void forgeTracker$scopeNeighborUpdate(
        final Level level,
        final BlockPos pos,
        final Block block,
        final Operation<Void> original,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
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
        method = "markAndNotifyBlock",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;updateNeighbourForOutputSignal(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V"
        )
    )
    private void forgeTracker$scopeOutputSignal(
        final Level level,
        final BlockPos pos,
        final Block block,
        final Operation<Void> original,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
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
        method = "markAndNotifyBlock",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;updateIndirectNeighbourShapes(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;II)V"
        ),
        expect = 2
    )
    private void forgeTracker$scopeIndirectShapes(
        final BlockState state,
        final LevelAccessor level,
        final BlockPos pos,
        final int flags,
        final int limit,
        final Operation<Void> original,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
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
        method = "markAndNotifyBlock",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;updateNeighbourShapes(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;II)V"
        )
    )
    private void forgeTracker$scopeShapes(
        final BlockState state,
        final LevelAccessor level,
        final BlockPos pos,
        final int flags,
        final int limit,
        final Operation<Void> original,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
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
        method = "markAndNotifyBlock",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;onBlockStateChange(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V"
        )
    )
    private boolean forgeTracker$skipPathfindingUpdates(
        final Level level,
        final BlockPos pos,
        final BlockState oldState,
        final BlockState newState,
        @Local(argsOnly = true, ordinal = 0) final int flags
    ) {
        return (flags & Constants.BlockChangeFlags.PATHFINDING_UPDATES) == 0;
    }

    /**
     * Runs Forge's block state change hook as the last side effect of the change, since mods can change blocks
     * from it. A change made without block physics, such as a restore of a cancelled change, skips the hook so that
     * no mod code runs while Sponge undoes a change.
     */
    @WrapOperation(
        method = "markAndNotifyBlock",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;onBlockStateChange(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"
        )
    )
    private void forgeTracker$scopeBlockStateChangeHook(
        final BlockState state,
        final LevelReader level,
        final BlockPos pos,
        final BlockState oldState,
        final Operation<Void> original,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = frameRef.get();
        if (frame == null) {
            original.call(state, level, pos, oldState);
            return;
        }
        if (!frame.flag().performBlockPhysics()) {
            return;
        }
        try (final @Nullable EffectTransactor ignored = frame.scope(WorldBlockChangeCompleteEffect.getInstance())) {
            original.call(state, level, pos, oldState);
        }
    }

    // Keeps Forge's block snapshot capture off on server levels, since Sponge logs the change instead
    @ModifyExpressionValue(
        method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/world/level/Level;captureBlockSnapshots:Z"
        )
    )
    private boolean forgeTracker$keepSnapshotCaptureOff(final boolean capturing) {
        return capturing && this.bridge$isFake();
    }

    /**
     * Skips the comparator update that Forge adds after removing a block entity while Sponge restores a cancelled
     * change. A restore must not run physics, and comparators reading the restored block entity would schedule ticks.
     */
    @WrapWithCondition(
        method = "removeBlockEntity",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;updateNeighbourForOutputSignal(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V"
        )
    )
    private boolean forgeTracker$skipOutputSignalWhileRestoring(
        final Level level,
        final BlockPos pos,
        final Block block
    ) {
        return this.bridge$isFake()
            || !PhaseTracker.SERVER.onSidedThread()
            || !PhaseTracker.SERVER.getPhaseContext().isRestoring();
    }
}
