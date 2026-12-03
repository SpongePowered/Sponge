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
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.common.bridge.world.level.LevelBridge;
import org.spongepowered.common.event.tracking.BlockChangeFlagManager;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.common.event.tracking.context.transaction.ResultingTransactionBySideEffect;
import org.spongepowered.common.event.tracking.context.transaction.block.ChangeBlock;
import org.spongepowered.common.event.tracking.context.transaction.effect.ProcessingSideEffect;
import org.spongepowered.common.util.Constants;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

@Mixin(ServerExplosion.class)
public abstract class ServerExplosionMixin_Tracker {

    /**
     * Logs the change of each exploded block before vanilla breaks it, so that everything the block does while it
     * explodes is logged as its child: the experience and entities from spawnAfterBreak, and what wasExploded does,
     * such as priming TNT. Vanilla's own onExplosionHit decides whether the block drops and with which explosion
     * radius, and its Level#setBlock call adopts the logged change instead of logging another one.
     */
    @WrapOperation(
        method = "interactWithBlocks",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;onExplosionHit(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/Explosion;Ljava/util/function/BiConsumer;)V"
        )
    )
    private void tracker$logExplodedBlock(
        final BlockState state,
        final ServerLevel level,
        final BlockPos pos,
        final Explosion explosion,
        final BiConsumer<ItemStack, BlockPos> dropConsumer,
        final Operation<Void> original,
        @Share("exploded") final LocalRef<@Nullable Map<BlockPos, ChangeBlock>> explodedRef
    ) {
        final PhaseTracker tracker = PhaseTracker.getWorldInstance(level);
        if (((LevelBridge) level).bridge$isFake()
            || state.isAir()
            || explosion.getBlockInteraction() == Explosion.BlockInteraction.TRIGGER_BLOCK
            || !tracker.onSidedThread()
            || !tracker.getPhaseContext().recordsBlockChanges()
        ) {
            original.call(state, level, pos, explosion, dropConsumer);
            return;
        }
        final PhaseContext<@NonNull ?> context = tracker.getPhaseContext();
        final ChangeBlock change = context.getTransactor().logPendingBlockChange(
            context,
            level,
            pos,
            state,
            Blocks.AIR.defaultBlockState(),
            BlockChangeFlagManager.fromNativeInt(Block.UPDATE_ALL),
            Constants.World.DEFAULT_BLOCK_CHANGE_LIMIT,
            state.hasBlockEntity() ? level.getBlockEntity(pos) : null
        );
        @Nullable Map<BlockPos, ChangeBlock> exploded = explodedRef.get();
        if (exploded == null) {
            exploded = new HashMap<>();
            explodedRef.set(exploded);
        }
        exploded.put(pos.immutable(), change);
        final @Nullable ChangeBlock enclosing = tracker.swapAdoptableChange(change);
        try (final EffectTransactor ignored = context.getTransactor().pushEffect(
            new ResultingTransactionBySideEffect(ProcessingSideEffect.EXPLODE_BLOCK),
            change
        )) {
            original.call(state, level, pos, explosion, dropConsumer);
        } finally {
            tracker.swapAdoptableChange(enclosing);
            context.getTransactor().demoteIfPending(change);
        }
    }

    /**
     * Logs the drops that vanilla pops after the explosion as children of the change at the position they pop at.
     * Vanilla merges equal drops of several blocks into one stack at the position of the first of those blocks.
     */
    @WrapOperation(
        method = "interactWithBlocks",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/Block;popResource(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/item/ItemStack;)V"
        )
    )
    private void tracker$scopeExplosionDrops(
        final Level level,
        final BlockPos pos,
        final ItemStack stack,
        final Operation<Void> original,
        @Share("exploded") final LocalRef<@Nullable Map<BlockPos, ChangeBlock>> explodedRef
    ) {
        final @Nullable Map<BlockPos, ChangeBlock> exploded = explodedRef.get();
        final @Nullable ChangeBlock change = exploded == null ? null : exploded.get(pos);
        if (change == null) {
            original.call(level, pos, stack);
            return;
        }
        try (final EffectTransactor ignored = PhaseTracker.getWorldInstance(level).getPhaseContext()
            .getTransactor()
            .pushOrResumeEffect(ProcessingSideEffect.SPAWN_DESTRUCT_BLOCKS, change)) {
            original.call(level, pos, stack);
        }
    }
}
