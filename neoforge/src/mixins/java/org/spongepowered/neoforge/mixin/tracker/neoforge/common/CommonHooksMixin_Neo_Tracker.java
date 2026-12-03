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

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.objectweb.asm.Opcodes;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.common.bridge.world.level.LevelBridge;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.TransactionalCaptureSupplier;
import org.spongepowered.common.event.tracking.context.transaction.block.ChangeBlock;
import org.spongepowered.neoforge.accessor.neoforge.common.util.BlockSnapshotAccessor_Neo;

import java.util.ArrayList;
import java.util.List;

@Mixin(CommonHooks.class)
public abstract class CommonHooksMixin_Neo_Tracker {

    /**
     * Leaves NeoForge's block snapshot capture off while an item is used where Sponge logs block changes, so that the
     * blocks it places are logged with their side effects as on SpongeVanilla. The place events that NeoForge fires
     * from the captured snapshots are fired from the logged changes instead. A capture that is already on, such as a
     * mod's own, is left to NeoForge, and so is an item used where Sponge does not log block changes.
     */
    @WrapOperation(
        method = "onPlaceItemIntoWorld",
        at = @At(
            value = "FIELD",
            opcode = Opcodes.PUTFIELD,
            target = "Lnet/minecraft/world/level/Level;captureBlockSnapshots:Z"
        )
    )
    private static void neoTracker$leaveCaptureOffWhileLogging(
        final Level level,
        final boolean capturing,
        final Operation<Void> original,
        @Share("logging") final LocalBooleanRef logging
    ) {
        if (capturing) {
            logging.set(!level.captureBlockSnapshots
                && !((LevelBridge) level).bridge$isFake()
                && PhaseTracker.getWorldInstance(level).onSidedThread()
                && PhaseTracker.getWorldInstance(level).getPhaseContext().recordsBlockChanges());
        }
        if (!logging.get()) {
            original.call(level, capturing);
        }
    }

    /**
     * Fires NeoForge's place events for the block changes that the item made directly, as NeoForge fires them for the
     * snapshots it captures: a place event for one block and a multi place event for several, with the item in hand
     * as it was before its use. Cancelling the event gives the item back, as NeoForge does, and vetoes the changes,
     * which Sponge then restores along with their side effects.
     */
    @WrapOperation(
        method = "onPlaceItemIntoWorld",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/item/Item;useOn(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;"
        )
    )
    private static InteractionResult neoTracker$firePlaceEvents(
        final Item item,
        final UseOnContext context,
        final Operation<InteractionResult> original,
        @Share("logging") final LocalBooleanRef logging
    ) {
        if (!logging.get()) {
            return original.call(item, context);
        }
        final TransactionalCaptureSupplier transactor = PhaseTracker.getWorldInstance(context.getLevel())
            .getPhaseContext()
            .getTransactor();
        final TransactionalCaptureSupplier.Mark mark = transactor.mark();
        final ItemStack preUse = context.getItemInHand().copy();
        final InteractionResult result = original.call(item, context);
        final Level level = context.getLevel();
        if (!result.consumesAction() || !(level instanceof final ServerWorld world)) {
            return result;
        }
        final List<ChangeBlock> changes = new ArrayList<>();
        final List<BlockSnapshot> snapshots = new ArrayList<>();
        for (final ChangeBlock change : transactor.blockChangesSince(mark)) {
            // NeoForge only captures the blocks changed in the level that the item is used in
            if (!change.original.world().equals(world.key())) {
                continue;
            }
            changes.add(change);
            snapshots.add(BlockSnapshotAccessor_Neo.invoker$new(
                level.dimension(),
                level,
                change.original.getBlockPos(),
                change.original.nativeState(),
                change.original.getCompound().map(CompoundTag::copy).orElse(null),
                change.getBlockChangeFlag().rawFlag()
            ));
        }
        if (snapshots.isEmpty()) {
            return result;
        }
        final @Nullable Player player = context.getPlayer();
        final InteractionHand hand = context.getHand();
        final @Nullable ItemStack postUse = player == null ? null : player.getItemInHand(hand);
        if (player != null) {
            player.setItemInHand(hand, preUse);
        }
        final boolean cancelled = snapshots.size() > 1
            ? EventHooks.onMultiBlockPlace(player, snapshots, context.getClickedFace())
            : EventHooks.onBlockPlace(player, snapshots.get(0), context.getClickedFace());
        if (cancelled) {
            changes.forEach(ChangeBlock::veto);
            return InteractionResult.FAIL;
        }
        if (player != null) {
            player.setItemInHand(hand, postUse);
        }
        return result;
    }
}
