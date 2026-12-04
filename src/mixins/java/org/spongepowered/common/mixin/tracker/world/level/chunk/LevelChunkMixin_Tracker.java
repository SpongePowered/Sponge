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
package org.spongepowered.common.mixin.tracker.world.level.chunk;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.ticks.LevelChunkTicks;
import org.checkerframework.checker.nullness.qual.MonotonicNonNull;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.bridge.CreatorTrackedBridge;
import org.spongepowered.common.bridge.world.level.chunk.ActiveChunkReferantBridge;
import org.spongepowered.common.bridge.world.level.chunk.LevelChunkBridge;
import org.spongepowered.common.entity.PlayerTracker;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhasePrinter;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.common.event.tracking.context.transaction.block.BlockChangeFrame;
import org.spongepowered.common.event.tracking.context.transaction.effect.ProcessingSideEffect;
import org.spongepowered.common.event.tracking.phase.generation.ChunkLoadContext;
import org.spongepowered.common.event.tracking.phase.generation.GenerationPhase;



@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin_Tracker extends ChunkAccessMixin_Tracker implements LevelHeightAccessor {
    // @formatter:off
    @Shadow @Final net.minecraft.world.level.Level level;

    @Shadow public abstract @Nullable BlockEntity shadow$getBlockEntity(BlockPos pos, LevelChunk.EntityCreationType creationMode);
    @Shadow public abstract BlockState getBlockState(BlockPos pos);
    // @formatter:on
    private @MonotonicNonNull PhaseContext<@NonNull ?> tracker$postProcessContext = null;

    /**
     * Logs the change that a Level#setBlock call makes, right after its write into the chunk section and before any
     * of the side effects that vanilla runs after the write. The block entity is read before the write, since reading
     * it can promote pending block entity data, which builds the block entity from the state that is there.
     *
     * <p>A write that no open frame asked for, such as a mod writing into the chunk directly, runs as vanilla code and
     * is not logged.</p>
     */
    @WrapOperation(
        method = "setBlockState",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/level/block/state/BlockState;"
        )
    )
    private BlockState tracker$logChangeAfterSectionWrite(
        final LevelChunkSection section,
        final int x,
        final int y,
        final int z,
        final BlockState state,
        final Operation<BlockState> original,
        final BlockPos pos,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = BlockChangeFrame.claim(
            PhaseTracker.getWorldInstance(this.level),
            (LevelChunk) (Object) this,
            pos,
            state
        );
        if (frame == null) {
            return original.call(section, x, y, z, state);
        }
        frameRef.set(frame);
        final @Nullable BlockEntity existing = frame.records()
            ? this.shadow$getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK)
            : null;
        final BlockState old = original.call(section, x, y, z, state);
        if (old != state) {
            frame.written((ServerLevel) this.level, old, existing);
        }
        return old;
    }

    // Skips the sky light source update and the light check when the change was made without lighting updates.
    // NeoForge calls its own overload that also takes the chunk and the position, so exactly one of the two is found.
    @ModifyExpressionValue(
        method = "setBlockState",
        at = {
            @At(
                value = "INVOKE",
                target = "Lnet/minecraft/world/level/lighting/LightEngine;hasDifferentLightProperties(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)Z"
            ),
            @At(
                value = "INVOKE",
                target = "Lnet/minecraft/world/level/lighting/LightEngine;hasDifferentLightProperties(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)Z"
            )
        },
        require = 1,
        allow = 1
    )
    private boolean tracker$skipLightingUpdates(
        final boolean differs,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = frameRef.get();
        return differs && (frame == null || frame.flag().updateLighting());
    }

    /**
     * Runs the side effects of the old block entity's removal as a side effect of the logged change, so that whatever
     * they do, such as dropping a container's items, is logged as a child of the change. Vanilla skips them for a
     * change made without block destruction, but still removes the block entity.
     */
    @WrapOperation(
        method = "setBlockState",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/entity/BlockEntity;preRemoveSideEffects(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"
        )
    )
    private void tracker$scopePreRemoveSideEffects(
        final BlockEntity blockEntity,
        final BlockPos pos,
        final BlockState oldState,
        final Operation<Void> original,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = frameRef.get();
        try (final @Nullable EffectTransactor ignored = frame == null
            ? null
            : frame.scope(ProcessingSideEffect.OLD_BLOCK_ON_REPLACE)) {
            original.call(blockEntity, pos, oldState);
        }
    }

    /**
     * Runs the old state's neighbor updates after its removal in the same side effect as the removal of its block
     * entity, so that what they change in turn, such as an attached block breaking, is logged as a child of the
     * change.
     */
    @WrapOperation(
        method = "setBlockState",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;affectNeighborsAfterRemoval(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Z)V"
        )
    )
    private void tracker$scopeNeighborsAfterRemoval(
        final BlockState oldState,
        final ServerLevel level,
        final BlockPos pos,
        final boolean movedByPiston,
        final Operation<Void> original,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = frameRef.get();
        try (final @Nullable EffectTransactor ignored = frame == null
            ? null
            : frame.resume(ProcessingSideEffect.OLD_BLOCK_ON_REPLACE)) {
            original.call(oldState, level, pos, movedByPiston);
        }
    }

    /**
     * Runs the new state's onPlace as a side effect of the logged change, so that what it changes in turn is logged
     * as a child of the change. A change made without block physics skips onPlace.
     */
    @WrapOperation(
        method = "setBlockState",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;onPlace(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Z)V"
        )
    )
    private void tracker$scopeOnPlace(
        final BlockState newState,
        final net.minecraft.world.level.Level level,
        final BlockPos pos,
        final BlockState oldState,
        final boolean movedByPiston,
        final Operation<Void> original,
        @Share("frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        final @Nullable BlockChangeFrame frame = frameRef.get();
        if (frame == null) {
            original.call(newState, level, pos, oldState, movedByPiston);
            return;
        }
        if (!frame.flag().performBlockPhysics()) {
            return;
        }
        try (final @Nullable EffectTransactor ignored = frame.scope(ProcessingSideEffect.BLOCK_ADDED)) {
            original.call(newState, level, pos, oldState, movedByPiston);
        }
    }

    @Inject(method = "postProcessGeneration", at = @At("HEAD"))
    private void tracker$startChunkPostProcess(final CallbackInfo ci) {
        final PhaseTracker phaseTracker = PhaseTracker.getWorldInstance((ServerLevel) this.level);
        if (this.tracker$postProcessContext != null) {
            PhasePrinter.printMessageWithCaughtException(phaseTracker, "Expected to not have a chunk post process", "Chunk Post Process has not completed!", GenerationPhase.State.CHUNK_LOADING, this.tracker$postProcessContext, new NullPointerException("spongecommon.ChunkMixin_Tracker:tracker$postProcessContext is Null"));
            this.tracker$postProcessContext.close();
        }
        this.tracker$postProcessContext = GenerationPhase.State.CHUNK_LOADING.createPhaseContext(phaseTracker)
            .chunk((LevelChunk) (Object) this)
            .world((ServerLevel) this.level)
            .buildAndSwitch();
    }

    @Inject(method = "postProcessGeneration", at = @At("RETURN"))
    private void tracker$endChunkPostProcess(final CallbackInfo ci) {
        if (this.tracker$postProcessContext == null) {
            PhasePrinter.printMessageWithCaughtException(PhaseTracker.getInstance(), "Expected to complete Chunk Post Process", "Chunk Post Process has a null PhaseContext", new NullPointerException("spongecommon.ChunkMixin_Tracker:tracker$postProcessContext is Null"));
        }
        this.tracker$postProcessContext.close();
        this.tracker$postProcessContext = null;
    }

    @Redirect(method = "removeBlockEntity",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/BlockEntity;setRemoved()V"))
    private void tracker$resetTileEntityActiveChunk(final BlockEntity tileEntityIn) {
        ((ActiveChunkReferantBridge) tileEntityIn).bridge$setActiveChunk(null);
        tileEntityIn.setRemoved();
    }

    @Inject(
        method = "setBlockEntity",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/BlockEntity;clearRemoved()V"))
    private void tracker$SetActiveChunkOnTileEntityAdd(final BlockEntity tileEntityIn, final CallbackInfo ci) {
        ((ActiveChunkReferantBridge) tileEntityIn).bridge$setActiveChunk((LevelChunkBridge) this);
        // Make sure to set creator/notifier for TE if any chunk data exists
        // Failure to do this during chunk load will cause TE's to not have proper user tracking
        ((CreatorTrackedBridge) tileEntityIn).tracker$setTrackedUUID(PlayerTracker.Type.CREATOR, ((LevelChunkBridge) this).bridge$getBlockCreatorUUID(tileEntityIn.getBlockPos()).orElse(null));
        ((CreatorTrackedBridge) tileEntityIn).tracker$setTrackedUUID(PlayerTracker.Type.NOTIFIER, ((LevelChunkBridge) this).bridge$getBlockNotifierUUID(tileEntityIn.getBlockPos()).orElse(null));
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Redirect(method = "unpackTicks", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/ticks/LevelChunkTicks;unpack(J)V"))
    private void tracker$wrapRescheduledTicks(final LevelChunkTicks instance, final long gameTime) {
        final PhaseTracker phaseTracker = PhaseTracker.getWorldInstance((ServerLevel) this.level);
        if (!phaseTracker.onSidedThread()) {
            return;
        }
        try (final ChunkLoadContext context = GenerationPhase.State.CHUNK_LOADING.createPhaseContext(phaseTracker)) {
            context.chunk((LevelChunk) (Object) this);
            context.buildAndSwitch();
            instance.unpack(gameTime);
        }
    }
}
