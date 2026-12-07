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
package org.spongepowered.forge.mixin.tracker.server.level;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.util.Tristate;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.common.event.tracking.context.transaction.GameTransaction;
import org.spongepowered.common.event.tracking.context.transaction.ResultingTransactionBySideEffect;
import org.spongepowered.common.event.tracking.context.transaction.TransactionalCaptureSupplier;
import org.spongepowered.common.event.tracking.context.transaction.block.ChangeBlock;
import org.spongepowered.common.event.tracking.context.transaction.effect.ProcessingSideEffect;
import org.spongepowered.common.event.tracking.context.transaction.inventory.PlayerInventoryTransaction;

import java.util.List;

@Mixin(ServerPlayerGameMode.class)
public abstract class ServerPlayerGameModeMixin_Forge_Tracker {

    // @formatter:off
    @Shadow @Final protected ServerPlayer player;
    // @formatter:on

    /**
     * Logs the wear of the tool as a side effect of the block change of the break, as on SpongeVanilla, so that a
     * plugin that cancels the change also gives the tool back as it was. Forge uses the tool before it removes the
     * block, so the wear is logged here, once the removal has logged its change. Of the two calls, this is the one for
     * a survival player, the only one who uses a tool. When the call removed nothing, the wear is logged on its own.
     */
    @WrapOperation(
        method = "destroyBlock",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayerGameMode;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z",
            ordinal = 1,
            remap = false
        )
    )
    private boolean forgeTracker$logToolWearUnderRemoval(
        final ServerPlayerGameMode gameMode,
        final BlockPos pos,
        final boolean canHarvest,
        final Operation<Boolean> original
    ) {
        final ServerLevel level = this.player.serverLevel();
        final TransactionalCaptureSupplier transactor = PhaseTracker.getWorldInstance(level)
            .getPhaseContext()
            .getTransactor();
        final ResourceKey world = ((ServerWorld) level).key();
        final @Nullable ChangeBlock earlier = transactor.latestChange(world, pos);
        final boolean removed = original.call(gameMode, pos, canHarvest);
        final @Nullable ChangeBlock removal = transactor.latestChange(world, pos);
        final @Nullable EffectTransactor underRemoval = removal == null || removal == earlier
            ? null
            : transactor.pushEffect(new ResultingTransactionBySideEffect(ProcessingSideEffect.INVENTORY), removal);
        try (underRemoval) {
            transactor.logPlayerInventoryChange(this.player, PlayerInventoryTransaction.EventCreator.STANDARD);
            this.player.inventoryMenu.broadcastChanges();
        }
        return removed;
    }

    /**
     * Logs the experience of a broken block as a drop of that block, so that it is cancelled with the change of the
     * break like the block's items. Forge takes the amount from its BreakEvent and pops it here, after the items and
     * outside of Block#dropResources, where the experience of a block is logged on SpongeVanilla.
     */
    @WrapOperation(
        method = "destroyBlock",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/Block;popExperience(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;I)V"
        )
    )
    private void forgeTracker$logExperienceAsBlockDrop(
        final Block block,
        final ServerLevel level,
        final BlockPos pos,
        final int amount,
        final Operation<Void> original,
        @Local(ordinal = 0) final BlockState state,
        @Local final @Nullable BlockEntity blockEntity
    ) {
        final PhaseContext<@NonNull ?> context = PhaseTracker.getWorldInstance(level).getPhaseContext();
        try (final EffectTransactor ignored = context.getTransactor().logBlockDrops(level, pos, state, blockEntity)) {
            original.call(block, level, pos, amount);
        }
    }

    /**
     * Runs the item's use before the block's as a side effect of the click, so that what the item changes there are
     * children of the click as well. A plugin that denied the item's use denied this one too, and the click then goes
     * on to the block's use.
     *
     * <p>The block changes that the use makes directly and the entities that it spawns directly are kept for the
     * inventory change of the click, as they are for the item's later use on the block.</p>
     */
    @WrapOperation(
        method = "useItemOn",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;onItemUseFirst(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;",
            remap = false
        )
    )
    private InteractionResult forgeTracker$useItemFirstAsSideEffect(
        final ItemStack stack,
        final UseOnContext useOnContext,
        final Operation<InteractionResult> original,
        @Share(value = "useItem", namespace = "sponge") final LocalRef<Tristate> useItemRef,
        @Share(value = "context", namespace = "sponge") final LocalRef<PhaseContext<?>> contextRef,
        @Share(value = "resulting", namespace = "sponge") final LocalRef<List<GameTransaction<?>>> resultingRef
    ) {
        if (useItemRef.get() == Tristate.FALSE) {
            return InteractionResult.PASS;
        }
        final TransactionalCaptureSupplier transactor = contextRef.get().getTransactor();
        try (final EffectTransactor ignored = transactor.pushEffect(
            new ResultingTransactionBySideEffect(ProcessingSideEffect.USE_ITEM_AT)
        )) {
            final TransactionalCaptureSupplier.Mark mark = transactor.mark();
            final InteractionResult result = original.call(stack, useOnContext);
            resultingRef.get().addAll(transactor.resultingSince(mark));
            return result;
        }
    }
}
