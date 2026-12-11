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
package org.spongepowered.common.mixin.core.world.level.block;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.spongepowered.api.entity.living.Living;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.cause.entity.damage.DamageTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import org.spongepowered.common.bridge.explosives.FusedExplosiveBridge;
import org.spongepowered.common.bridge.world.entity.item.PrimedTntBridge;
import org.spongepowered.common.bridge.world.level.LevelBridge;
import org.spongepowered.common.event.ShouldFire;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.TransactionalCaptureSupplier;
import org.spongepowered.common.event.tracking.context.transaction.world.SpawnEntityTransaction;
import org.spongepowered.common.mixin.core.block.BlockMixin;

import java.util.function.BooleanSupplier;

@Mixin(TntBlock.class)
public abstract class TntBlockMixin extends BlockMixin {

    @Unique
    private boolean impl$primeCancelled;

    @Unique
    private boolean impl$onRemove(Level world, BlockPos pos, boolean isMoving) {
        final boolean removed = !this.impl$primeCancelled
            && TntBlockMixin.impl$removePrimed(world, () -> world.removeBlock(pos, isMoving));
        this.impl$primeCancelled = false;
        return removed;
    }

    /**
     * Runs the removal of a TNT block that has just primed, and ties the change of that removal to the spawn of the
     * primed TNT, which was logged right ahead of it. The TNT is in the world once, as its block or as its entity, so
     * a plugin that rolls one of the two back has the other one rolled back with it.
     *
     * @param level The level that the TNT is in
     * @param removal The removal of the TNT block
     * @return What the removal returned
     */
    @Unique
    private static boolean impl$removePrimed(final Level level, final BooleanSupplier removal) {
        if (((LevelBridge) level).bridge$isFake() || !PhaseTracker.getWorldInstance(level).onSidedThread()) {
            return removal.getAsBoolean();
        }
        final PhaseContext<@NonNull ?> context = PhaseTracker.getWorldInstance(level).getPhaseContext();
        if (!context.recordsBlockChanges()) {
            return removal.getAsBoolean();
        }
        final TransactionalCaptureSupplier.Mark mark = context.getTransactor().mark();
        final boolean removed = removal.getAsBoolean();
        if (mark.last() instanceof final SpawnEntityTransaction spawn && spawn.entityToSpawn instanceof PrimedTnt) {
            context.getTransactor().blockChangesSince(mark).forEach(change -> change.turnInto(spawn));
        }
        return removed;
    }

    @Inject(method = "prime(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;)Z",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"),
        cancellable = true
    )
    private static void impl$ThrowPrimeAndMaybeCancel(
        final Level level, final BlockPos pos, final LivingEntity igniter, final net.minecraft.world.item.ItemStack ignitedWith,
        final CallbackInfoReturnable<Boolean> cir,
        @Local final PrimedTnt tnt) {
        ((PrimedTntBridge) tnt).bridge$setDetonator(igniter);
        if (ShouldFire.PRIME_EXPLOSIVE_EVENT_PRE) {
            try (final CauseStackManager.StackFrame frame = PhaseTracker.getInstance().pushCauseFrame()) {
                if (igniter != null) {
                    frame.addContext(EventContextKeys.IGNITER, (Living) igniter);
                }
                if (!((FusedExplosiveBridge) tnt).bridge$shouldPrime()) {
                    cir.setReturnValue(false);
                }
            }
        }
    }

    @Inject(
        method = "wasExploded",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"),
        locals = LocalCapture.CAPTURE_FAILSOFT,
        cancellable = true
    )
    private void impl$CheckIfCanPrimeFromExplosion(
        final ServerLevel worldIn, final BlockPos pos, final Explosion explosionIn, final CallbackInfo ci, final PrimedTnt tnt) {
        if (ShouldFire.PRIME_EXPLOSIVE_EVENT_PRE) {
            try (final CauseStackManager.StackFrame frame = PhaseTracker.getInstance().pushCauseFrame()) {
                frame.addContext(EventContextKeys.DAMAGE_TYPE, DamageTypes.EXPLOSION);
                if (!((FusedExplosiveBridge) tnt).bridge$shouldPrime()) {
                    ci.cancel();
                }
            }
        }

    }

    @Redirect(method = "onPlace", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"))
    private boolean impl$removePostSetAir(final Level world, final BlockPos pos, final boolean isMoving) {
        // Called when TNT is placed next to a charge
        return this.impl$onRemove(world, pos, isMoving);
    }

    @Redirect(method = "neighborChanged", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"))
    private boolean impl$removeNeighbor(final Level world, final BlockPos pos, final boolean isMoving) {
        // Called when TNT receives charge
        return this.impl$onRemove(world, pos, isMoving);
    }

    @Redirect(method = "useItemOn", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private boolean impl$removeActivated(final Level world, final BlockPos pos, final BlockState state, final int flag) {
        // Called when player manually ignites TNT
        final boolean removed = !this.impl$primeCancelled
            && TntBlockMixin.impl$removePrimed(world, () -> world.setBlock(pos, state, flag));
        this.impl$primeCancelled = false;
        return removed;
    }

    @Redirect(method = "onProjectileHit", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"))
    private boolean impl$removeonCollide(final Level world, final BlockPos pos, final boolean isMoving) {
        // Called when the TNT is hit with a flaming arrow
        return this.impl$onRemove(world, pos, isMoving);
    }

}
