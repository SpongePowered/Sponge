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
package org.spongepowered.forge.mixin.tracker.world.level.block;


import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.common.bridge.RegistryBackedTrackableBridge;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.forge.mixin.tracker.world.level.block.state.BlockBehaviorMixin_Forge_Tracker;

import java.util.Optional;

@Mixin(Block.class)
public abstract class BlockMixin_Forge_Tracker extends BlockBehaviorMixin_Forge_Tracker implements RegistryBackedTrackableBridge<Block> {

    //@formatter:off
    @Shadow public abstract BlockState defaultBlockState();
    //@formatter:on

    @Override
    protected void forgeTracker$initializeTrackingState(CallbackInfoReturnable<Optional<ResourceKey<LootTable>>> cir) {
        // TODO Not the best check but the tracker options only matter during block ticks...
        if (this.isRandomlyTicking(this.defaultBlockState())) {
            this.bridge$refreshTrackerStates();
        }
    }

    /**
     * Logs the drops of a block that a player destroyed as drops of that block, so that they are cancelled with the
     * change of the break. Forge makes Block#playerDestroy call its own overload of dropResources, which leaves the
     * experience to ServerPlayerGameMode#destroyBlock, and the common mixin only wraps the overloads of vanilla.
     */
    @WrapOperation(
        method = "playerDestroy",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/Block;dropResources(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;Z)V",
            remap = false
        )
    )
    private void forgeTracker$logDropsOfPlayerDestroy(
        final BlockState state,
        final Level level,
        final BlockPos pos,
        final @Nullable BlockEntity blockEntity,
        final @Nullable Entity breaker,
        final ItemStack tool,
        final boolean dropExperience,
        final Operation<Void> original
    ) {
        final PhaseTracker tracker = PhaseTracker.getWorldInstance(level);
        if (!tracker.onSidedThread()) {
            original.call(state, level, pos, blockEntity, breaker, tool, dropExperience);
            return;
        }
        final PhaseContext<@NonNull ?> context = tracker.getPhaseContext();
        if (context.isRestoring()) {
            return;
        }
        try (final EffectTransactor ignored = context.getTransactor().logBlockDrops(level, pos, state, blockEntity)) {
            original.call(state, level, pos, blockEntity, breaker, tool, dropExperience);
        }
    }
}
