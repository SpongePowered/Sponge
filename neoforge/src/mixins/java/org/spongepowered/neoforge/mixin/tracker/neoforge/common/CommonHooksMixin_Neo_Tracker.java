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
package org.spongepowered.neoforge.mixin.tracker.neoforge.common;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.common.CommonHooks;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.common.event.tracking.context.transaction.block.BlockChangeFrame;
import org.spongepowered.common.event.tracking.context.transaction.block.CaptureReplay;
import org.spongepowered.common.event.tracking.context.transaction.effect.ProcessingSideEffect;

/**
 * Logs the blocks that an item places when NeoForge replays them. NeoForge captures the block changes of an item's
 * use, fires its place event for them, and then either restores them or runs their side effects. All of that is left
 * to NeoForge, so its event names each block before onPlace has run, a cancelled placement is gone when the hook
 * returns, and the used stack is handled as on plain NeoForge. Sponge keeps the blocks from before the capture and logs
 * each change when NeoForge replays it, see {@link CaptureReplay}.
 */
@Mixin(CommonHooks.class)
public abstract class CommonHooksMixin_Neo_Tracker {

    /**
     * Opens the replay for this use of an item, and ends it once NeoForge has replayed or restored what it captured.
     *
     * <p>NeoForge has no cleanup for a use that throws, so its capture would stay on and take in every later block
     * change of the level. The capture is put back to what it was before this use, which leaves a capture that a mod
     * runs around the use on. The snapshots that this use added are taken out of the list, and those of the mod's
     * capture stay. The blocks stay as the use left them, without their side effects, as NeoForge leaves the blocks of
     * a use that fails, and the end of the replay logs them as it does for such a use. The exception goes on to the
     * caller.</p>
     */
    @WrapMethod(method = "onPlaceItemIntoWorld")
    private static InteractionResult neoTracker$replayCapturedChanges(
        final UseOnContext context,
        final Operation<InteractionResult> original,
        @Share("replay") final LocalRef<CaptureReplay> replayRef
    ) {
        final Level level = context.getLevel();
        final CaptureReplay replay = new CaptureReplay(level);
        replayRef.set(replay);
        final boolean capturing = level.captureBlockSnapshots;
        final int captured = level.capturedBlockSnapshots.size();
        boolean replayed = false;
        try {
            final InteractionResult result = original.call(context);
            replayed = result.consumesAction();
            return result;
        } catch (final Throwable thrown) {
            level.captureBlockSnapshots = capturing;
            // A nested use that ended inside this one has emptied the list, so it can be shorter than it was
            if (level.capturedBlockSnapshots.size() > captured) {
                level.capturedBlockSnapshots.subList(captured, level.capturedBlockSnapshots.size()).clear();
            }
            throw thrown;
        } finally {
            replay.end(replayed);
        }
    }

    // Logs the change of a captured block right before NeoForge replays its onPlace, which runs as its side effect
    @WrapOperation(
        method = "onPlaceItemIntoWorld",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;onPlace(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Z)V"
        )
    )
    private static void neoTracker$logReplayedChange(
        final BlockState state,
        final Level level,
        final BlockPos pos,
        final BlockState oldState,
        final boolean movedByPiston,
        final Operation<Void> original,
        @Share("replay") final LocalRef<CaptureReplay> replayRef,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = level instanceof final ServerLevel serverLevel
            ? replayRef.get().change(serverLevel, pos, state)
            : null;
        frameRef.set(frame);
        try (final @Nullable EffectTransactor ignored = frame == null
            ? null
            : frame.scope(ProcessingSideEffect.BLOCK_ADDED)) {
            original.call(state, level, pos, oldState, movedByPiston);
        }
    }

    // Hands the frame of the replayed change to Level#markAndNotifyBlock, which runs the other side effects
    @WrapOperation(
        method = "onPlaceItemIntoWorld",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;markAndNotifyBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;II)V"
        )
    )
    private static void neoTracker$handReplayedChangeToNotify(
        final Level level,
        final BlockPos pos,
        final @Nullable LevelChunk chunk,
        final BlockState oldState,
        final BlockState newState,
        final int flags,
        final int limit,
        final Operation<Void> original,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = frameRef.get();
        if (frame == null) {
            original.call(level, pos, chunk, oldState, newState, flags, limit);
            return;
        }
        final PhaseTracker tracker = PhaseTracker.getWorldInstance(level);
        final @Nullable BlockChangeFrame enclosing = tracker.swapNotifyFrame(frame);
        try {
            original.call(level, pos, chunk, oldState, newState, flags, limit);
        } finally {
            tracker.swapNotifyFrame(enclosing);
        }
    }
}
