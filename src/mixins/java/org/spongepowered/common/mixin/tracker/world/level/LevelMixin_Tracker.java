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
package org.spongepowered.common.mixin.tracker.world.level;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.common.bridge.world.level.LevelBridge;
import org.spongepowered.common.event.ShouldFire;
import org.spongepowered.common.event.SpongeCommonEventFactory;
import org.spongepowered.common.event.tracking.BlockChangeFlagManager;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.block.BlockChangeFrame;
import org.spongepowered.common.event.tracking.context.transaction.block.ChangeBlock;
import org.spongepowered.common.hooks.PlatformHooks;
import org.spongepowered.common.util.Constants;

import java.util.List;
import java.util.function.Predicate;

@Mixin(Level.class)
public abstract class LevelMixin_Tracker implements LevelBridge, LevelAccessor {

    // @formatter:off
    @Shadow @Final public RandomSource random;

    @Shadow public abstract LevelChunk shadow$getChunkAt(BlockPos pos);
    @Shadow @Nullable public abstract BlockEntity shadow$getBlockEntity(BlockPos pos);
    @Shadow public abstract BlockState shadow$getBlockState(BlockPos pos);
    @Shadow public abstract boolean shadow$isDebug();
    @Shadow public abstract FluidState shadow$getFluidState(BlockPos p_204610_1_);
    // @formatter:on


    @Inject(method = {
        "getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;",
        "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;",
    }, at = @At("RETURN"))
    private void tracker$ThrowCollisionEvent(final @Coerce Object entityIn, final AABB aabb, final Predicate<?> filter, final CallbackInfoReturnable<List<Entity>> cir) {
        if (this.bridge$isFake() || !PhaseTracker.getInstance().getPhaseContext().allowsEntityCollisionEvents()) {
            return;
        }
        final List<Entity> ret = cir.getReturnValue();
        if (ret == null || ret.isEmpty()) {
            return;
        }

        if (!ShouldFire.COLLIDE_ENTITY_EVENT) {
            return;
        }

        final @org.checkerframework.checker.nullness.qual.Nullable Entity entity = entityIn instanceof Entity ? ((Entity) entityIn) : null;
        if (SpongeCommonEventFactory.callCollideEntityEvent(entity, ret).isCancelled()) {
            ret.clear();
        }
    }


    /**
     * Opens the frame of this Level#setBlock call around its write into the chunk, so that the chunk can log the
     * change and scope its side effects with the flags of this call. The frame is shared with the world side hooks
     * of the same call, and the tracker's slot goes back to the enclosing frame once the write returns, since the
     * side effects of the write nest block changes of their own.
     *
     * <p>A change that is not logged and has none of Sponge's own flags runs without a frame, as vanilla code. So does
     * a change that the platform captures, such as a mod simulating changes with Forge's block snapshots, which stays
     * the mod's to keep or restore. The block before it is kept, so that whatever the mod leaves in the world is still
     * logged as a change from before the capture.</p>
     */
    @WrapOperation(
        method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/LevelChunk;setBlockState(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Lnet/minecraft/world/level/block/state/BlockState;"
        )
    )
    private @Nullable BlockState tracker$openBlockChangeFrame(
        final LevelChunk chunk,
        final BlockPos pos,
        final BlockState state,
        final int chunkFlags,
        final Operation<BlockState> original,
        final BlockPos setPos,
        final BlockState setState,
        final int flags,
        final int limit,
        @Share(namespace = "sponge", value = "frame") final LocalRef<@Nullable BlockChangeFrame> frameRef
    ) {
        if (this.bridge$isFake()) {
            return original.call(chunk, pos, state, chunkFlags);
        }
        if (PlatformHooks.INSTANCE.getWorldHooks().isCapturingBlockSnapshots((Level) (Object) this)) {
            if ((Object) this instanceof final ServerLevel level
                && PhaseTracker.getWorldInstance(level).onSidedThread()
            ) {
                final PhaseContext<@NonNull ?> context = PhaseTracker.getWorldInstance(level).getPhaseContext();
                if (context.recordsBlockChanges()) {
                    context.getTransactor().keepCaptureOriginal(
                        level,
                        pos,
                        chunk.getBlockState(pos),
                        chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK),
                        BlockChangeFlagManager.fromNativeInt(flags),
                        limit
                    );
                }
            }
            return original.call(chunk, pos, state, chunkFlags);
        }
        final PhaseTracker tracker = PhaseTracker.getWorldInstance(this);
        if (!tracker.onSidedThread()) {
            throw new UnsupportedOperationException(
                "Cannot perform a tracked Block Change on a ServerWorld while not on the main thread!"
            );
        }
        final PhaseContext<@NonNull ?> context = tracker.getPhaseContext();
        final boolean records = context.recordsBlockChanges();
        if (!records && (flags & Constants.BlockChangeFlags.SPONGE_ONLY) == 0) {
            return original.call(chunk, pos, state, chunkFlags);
        }
        final BlockChangeFrame frame = new BlockChangeFrame(
            chunk,
            pos,
            state,
            BlockChangeFlagManager.fromNativeInt(flags),
            limit,
            records ? context : null,
            tracker.takeAdoptableChange(pos, state)
        );
        frameRef.set(frame);
        final @Nullable BlockChangeFrame enclosing = tracker.swapBlockChangeFrame(frame);
        try {
            return original.call(chunk, pos, state, chunkFlags);
        } finally {
            tracker.swapBlockChangeFrame(enclosing);
        }
    }

    /**
     * Logs the change of a destroyed block before its drops, so that the drops are logged as its children while the
     * block and its block entity are still in the world, the way vanilla computes them. The Level#setBlock call that
     * removes the block afterwards adopts the change instead of logging another one.
     */
    @WrapOperation(
        method = "destroyBlock",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/Block;dropResources(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;)V"
        )
    )
    private void tracker$logBreakBeforeDrops(
        final BlockState state,
        final Level level,
        final BlockPos pos,
        final @Nullable BlockEntity blockEntity,
        final @Nullable Entity breaker,
        final ItemStack tool,
        final Operation<Void> original,
        @Local(argsOnly = true) final int limit,
        @Share("breakChange") final LocalRef<@Nullable ChangeBlock> pending
    ) {
        final PhaseTracker tracker = PhaseTracker.getWorldInstance(level);
        if (!this.bridge$isFake() && tracker.onSidedThread()) {
            final PhaseContext<@NonNull ?> context = tracker.getPhaseContext();
            final BlockState replacement = level.getFluidState(pos).createLegacyBlock();
            if (context.recordsBlockChanges() && replacement != state) {
                pending.set(context.getTransactor().logPendingBlockChange(
                    context,
                    (ServerLevel) level,
                    pos,
                    state,
                    replacement,
                    BlockChangeFlagManager.fromNativeInt(Block.UPDATE_ALL),
                    limit,
                    blockEntity
                ));
            }
        }
        original.call(state, level, pos, blockEntity, breaker, tool);
    }

    /**
     * Offers the change logged before the drops to the Level#setBlock call that removes the destroyed block. When
     * that call does not make the write the change was logged for, the change is demoted, so it neither shows in an
     * event nor names itself as the cause of later neighbor notifications.
     */
    @WrapOperation(
        method = "destroyBlock",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z"
        )
    )
    private boolean tracker$adoptBreak(
        final Level level,
        final BlockPos pos,
        final BlockState state,
        final int flags,
        final int limit,
        final Operation<Boolean> original,
        @Share("breakChange") final LocalRef<@Nullable ChangeBlock> pending
    ) {
        final @Nullable ChangeBlock change = pending.get();
        if (change == null) {
            return original.call(level, pos, state, flags, limit);
        }
        final PhaseTracker tracker = PhaseTracker.getWorldInstance(level);
        final @Nullable ChangeBlock enclosing = tracker.swapAdoptableChange(change);
        try {
            return original.call(level, pos, state, flags, limit);
        } finally {
            tracker.swapAdoptableChange(enclosing);
            tracker.getPhaseContext().getTransactor().demoteIfPending(change);
        }
    }

    /**
     * Logs the removal of a block entity before vanilla removes it from its chunk. A removal that a block change
     * causes is absorbed by that change, and any other removal is logged as a transaction of its own. We leave a
     * removal untracked while a mod captures or restores block changes, since those changes belong to the mod.
     */
    @WrapOperation(
        method = "removeBlockEntity",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/LevelChunk;removeBlockEntity(Lnet/minecraft/core/BlockPos;)V"
        )
    )
    private void tracker$logBlockEntityRemoval(
        final LevelChunk chunk,
        final BlockPos pos,
        final Operation<Void> original
    ) {
        final PhaseTracker tracker = PhaseTracker.getWorldInstance(this);
        if (!this.bridge$isFake()
            && tracker.onSidedThread()
            && !PlatformHooks.INSTANCE.getWorldHooks().isCapturingBlockSnapshots((Level) (Object) this)
        ) {
            final PhaseContext<@NonNull ?> context = tracker.getPhaseContext();
            final @Nullable BlockEntity blockEntity = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
            if (blockEntity != null && context.recordsBlockChanges()) {
                context.getTransactor().logTileRemoval(blockEntity, () -> (ServerLevel) (Object) this);
            }
        }
        original.call(chunk, pos);
    }

    /**
     * Logs a block entity that replaces the one at its position before vanilla adds it to its chunk, such as the
     * block entity of a block that a piston has finished moving.
     */
    @WrapOperation(
        method = "setBlockEntity",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/LevelChunk;addAndRegisterBlockEntity(Lnet/minecraft/world/level/block/entity/BlockEntity;)V"
        )
    )
    private void tracker$logBlockEntityReplacement(
        final LevelChunk chunk,
        final BlockEntity proposed,
        final Operation<Void> original
    ) {
        final PhaseTracker tracker = PhaseTracker.getWorldInstance(this);
        if (!this.bridge$isFake() && tracker.onSidedThread()) {
            final PhaseContext<@NonNull ?> context = tracker.getPhaseContext();
            if (context.doesBlockEventTracking() && context.recordsBlockChanges()) {
                // The snapshot of the proposed block entity is taken while logging, so it needs its level first
                if (proposed.getLevel() != (Object) this) {
                    proposed.setLevel((Level) (Object) this);
                }
                final BlockPos pos = proposed.getBlockPos().immutable();
                context.getTransactor().logTileReplacement(
                    pos,
                    chunk.getBlockEntity(pos),
                    proposed,
                    () -> (ServerLevel) (Object) this
                );
            }
        }
        original.call(chunk, proposed);
    }
}
