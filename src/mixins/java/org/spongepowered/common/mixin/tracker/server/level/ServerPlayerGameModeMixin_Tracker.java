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
package org.spongepowered.common.mixin.tracker.server.level;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Cancellable;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.api.block.BlockSnapshot;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.block.InteractBlockEvent;
import org.spongepowered.api.event.item.inventory.InteractItemEvent;
import org.spongepowered.api.util.Tristate;
import org.spongepowered.api.world.server.ServerLocation;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.common.accessor.server.level.ServerPlayerAccessor;
import org.spongepowered.common.bridge.server.level.ServerPlayerGameModeBridge;
import org.spongepowered.common.bridge.world.entity.PlatformEntityBridge;
import org.spongepowered.common.bridge.world.level.LevelBridge;
import org.spongepowered.common.event.SpongeCommonEventFactory;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.common.event.tracking.context.transaction.GameTransaction;
import org.spongepowered.common.event.tracking.context.transaction.ResultingTransactionBySideEffect;
import org.spongepowered.common.event.tracking.context.transaction.TransactionalCaptureSupplier;
import org.spongepowered.common.event.tracking.context.transaction.block.ChangeBlock;
import org.spongepowered.common.event.tracking.context.transaction.effect.ProcessingSideEffect;
import org.spongepowered.common.event.tracking.context.transaction.inventory.InteractItemWithBlockTransaction;
import org.spongepowered.common.event.tracking.context.transaction.inventory.PlayerInventoryTransaction;
import org.spongepowered.common.event.tracking.phase.packet.PacketContext;
import org.spongepowered.common.event.tracking.phase.player.PlayerInteractContext;
import org.spongepowered.common.event.tracking.phase.player.PlayerPhase;
import org.spongepowered.common.registry.provider.DirectionFacingProvider;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3d;
import org.spongepowered.math.vector.Vector3i;

import java.util.ArrayList;
import java.util.List;

@Mixin(ServerPlayerGameMode.class)
public abstract class ServerPlayerGameModeMixin_Tracker {

    // @formatter:off
    @Shadow @Final protected ServerPlayer player;
    @Shadow private GameType gameModeForPlayer;
    // @formatter:on

    /**
     * Fires the pre event of a use of the held item at no block, and runs the use with its composite transaction. A
     * use that a plugin cancelled with the pre event fails before anything is logged, so that no composite event is
     * posted for it. A spectator uses no item, so vanilla passes at once and neither event is posted.
     *
     * <p>The use is wrapped here and not where the packet of a click calls it, because mods call it as well, for their
     * own player and from a block entity's tick. The packet of a click runs in a phase that captures the slot changes
     * of the player, and the transactions of the use belong to that phase. Any other call runs in a phase of its own,
     * as a click on a block does. The phase around it may capture no slot changes, as the tick of a block entity does
     * not, and then the item could not be given back when a plugin cancels the use. Nothing is logged in a level that
     * Sponge does not track.</p>
     */
    @WrapMethod(method = "useItem")
    private InteractionResult impl$wrapHeldItemUse(
        final ServerPlayer player,
        final Level level,
        final ItemStack stack,
        final InteractionHand hand,
        final Operation<InteractionResult> original
    ) {
        if (this.gameModeForPlayer == GameType.SPECTATOR) {
            return original.call(player, level, stack, hand);
        }
        final InteractItemEvent.Secondary.Pre event = SpongeCommonEventFactory.callInteractItemEventSecondary(
            player,
            stack,
            hand
        );
        if (event.isCancelled()) {
            player.inventoryMenu.sendAllDataToRemote();
            return InteractionResult.FAIL;
        }
        if (((LevelBridge) level).bridge$isFake()) {
            return original.call(player, level, stack, hand);
        }
        final PhaseTracker tracker = PhaseTracker.getWorldInstance((ServerLevel) level);
        final PhaseContext<?> enclosing = tracker.getPhaseContext();
        if (enclosing instanceof PacketContext<?>) {
            return this.tracker$useHeldItem(enclosing.getTransactor(), player, level, stack, hand, original);
        }
        try (final PlayerInteractContext context = PlayerPhase.State.PLAYER_INTERACT.createPhaseContext(tracker)) {
            // A mod's fake player proxies the owner that the enclosing phase names
            if (((PlatformEntityBridge) player).bridge$isFakePlayer()) {
                context.parentContext(enclosing.getState(), enclosing);
                enclosing.getCreator().ifPresent(context::creator);
                enclosing.getNotifier().ifPresent(context::notifier);
            } else {
                context.creator(player.getUUID()).notifier(player.getUUID());
            }
            context.buildAndSwitch();
            return this.tracker$useHeldItem(context.getTransactor(), player, level, stack, hand, original);
        }
    }

    /**
     * Runs a use of the held item at no block as a side effect of the use's composite transaction, so that what the
     * item changes are its children. The player's inventory change is logged and sent right behind those changes, with
     * the block changes and the entity spawns that resulted from the use.
     */
    private InteractionResult tracker$useHeldItem(
        final TransactionalCaptureSupplier transactor,
        final ServerPlayer player,
        final Level level,
        final ItemStack stack,
        final InteractionHand hand,
        final Operation<InteractionResult> original
    ) {
        try (final EffectTransactor ignored = transactor.logSecondaryInteractItemTransaction(player, stack);
             final EffectTransactor useItem = transactor.pushEffect(
                 new ResultingTransactionBySideEffect(ProcessingSideEffect.USE_ITEM)
             )) {
            final TransactionalCaptureSupplier.Mark mark = transactor.mark();
            final InteractionResult result = original.call(player, level, stack, hand);
            transactor.logPlayerInventoryChange(
                player,
                PlayerInventoryTransaction.EventCreator.STANDARD,
                transactor.resultingSince(mark),
                transactor.takeGrowth()
            );
            try (final EffectTransactor broadcast = transactor.pushEffect(
                new ResultingTransactionBySideEffect(ProcessingSideEffect.BROADCAST_INVENTORY_CHANGES)
            )) {
                player.containerMenu.broadcastChanges();
            }
            return result;
        }
    }

    /**
     * Fires the pre event of a click on a block and runs the click in its own phase, with the composite transaction
     * that the changes of the click become children of. Each use that vanilla, Forge or NeoForge then makes is wrapped
     * where it is called, so their own checks and the injections of other mods around those calls still run.
     *
     * <p>A block's use can feed the player, as a cake does, and the food is in no transaction. So the food from before
     * the click is put back once the click has thrown its events, if a plugin has rolled back every block change that
     * the block's use made. The block was not used then, and a protected cake would feed without end otherwise.</p>
     */
    @WrapMethod(method = "useItemOn")
    private InteractionResult impl$wrapItemUse(
        final ServerPlayer player,
        final Level level,
        final ItemStack stack,
        final InteractionHand hand,
        final BlockHitResult blockHit,
        final Operation<InteractionResult> original,
        @Share(value = "useItem", namespace = "sponge") final LocalRef<Tristate> useItemRef,
        @Share("useBlock") final LocalRef<Tristate> useBlockRef,
        @Share("useBlockCancelled") final LocalBooleanRef useBlockCancelledRef,
        @Share(value = "context", namespace = "sponge") final LocalRef<PhaseContext<?>> contextRef,
        @Share(value = "resulting", namespace = "sponge") final LocalRef<List<GameTransaction<?>>> resultingRef,
        @Share("blockUse") final LocalRef<List<ChangeBlock>> blockUseRef
    ) {
        final Vector3i blockPos = VecHelper.toVector3i(blockHit.getBlockPos());
        final BlockSnapshot snapshot = ((ServerWorld) level).createSnapshot(blockPos);
        final Vector3d hitVec = VecHelper.toVector3d(blockHit.getLocation());
        final org.spongepowered.api.util.Direction direction = DirectionFacingProvider.INSTANCE.getKey(blockHit.getDirection()).get();
        final InteractBlockEvent.Secondary.Pre event = SpongeCommonEventFactory.callInteractBlockEventSecondary(player, stack, hitVec, snapshot, direction, hand);

        ((ServerPlayerGameModeBridge) this).bridge$setInteractBlockRightClickCancelled(event.isCancelled());
        if (event.isCancelled()) {
            // A mod's fake player can have no connection, so it has no client to update
            if (this.player.connection == null) {
                return InteractionResult.FAIL;
            }
            this.player.inventoryMenu.sendAllDataToRemote();
            // Eating a cake increases the food level on client-side
            final FoodData foodData = player.getFoodData();
            this.player.connection.send(new ClientboundSetHealthPacket(player.getHealth(), foodData.getFoodLevel(), foodData.getSaturationLevel()));
            return InteractionResult.FAIL;
        }

        final PhaseTracker tracker = PhaseTracker.getWorldInstance((ServerLevel) level);
        final int foodLevel = player.getFoodData().getFoodLevel();
        final float saturation = player.getFoodData().getSaturationLevel();
        blockUseRef.set(new ArrayList<>());
        try (final CauseStackManager.StackFrame frame = tracker.pushCauseFrame();
             final PlayerInteractContext context = PlayerPhase.State.PLAYER_INTERACT.createPhaseContext(tracker)
                 .containerLocation(ServerLocation.of((ServerWorld) level, blockPos))) {
            // A mod's fake player proxies the owner that the enclosing phase names
            if (((PlatformEntityBridge) player).bridge$isFakePlayer()) {
                final PhaseContext<?> enclosing = tracker.getPhaseContext();
                context.parentContext(enclosing.getState(), enclosing);
            } else {
                context.creator(player.getUUID()).notifier(player.getUUID());
            }
            context.buildAndSwitch();
            final TransactionalCaptureSupplier transactor = context.getTransactor();
            final InteractItemWithBlockTransaction interaction = transactor.logSecondaryInteractionTransaction(
                player,
                hitVec,
                snapshot,
                direction,
                event
            );
            contextRef.set(context);

            useItemRef.set(event.useItemResult());
            useBlockRef.set(event.useBlockResult());
            resultingRef.set(new ArrayList<>());

            frame.pushCause(event);
            frame.addContext(EventContextKeys.BLOCK_HIT, snapshot);

            final InteractionResult result = original.call(player, level, stack, hand, blockHit);
            // What the item grew was thrown by the phase of its growth and is no child of the click. The inventory
            // change puts it back when it is restored. The click is told of it as well, because a creative player's
            // click changes no slot, and a cancelled click still has to put the growth back then.
            final List<ChangeBlock> grown = transactor.takeGrowth();
            interaction.setGrown(grown);
            // The inventory is read once the whole click has run, because vanilla, Forge and NeoForge put the count of
            // a creative player's stack back after the item's use, and the change has to hold that count. The change is
            // logged behind the uses, with the block changes and the entity spawns that resulted from them, so that it
            // is thrown after them and can give the item back once a plugin has rolled them back.
            try (final EffectTransactor ignored = transactor.pushEffect(
                new ResultingTransactionBySideEffect(ProcessingSideEffect.BROADCAST_INVENTORY_CHANGES)
            )) {
                transactor.logPlayerInventoryChange(
                    player,
                    PlayerInventoryTransaction.EventCreator.STANDARD,
                    resultingRef.get(),
                    grown
                );
                player.containerMenu.broadcastChanges();
            }
            // The click is marked as cancelled when the plugin denied the block's use and nothing else happened
            if (useBlockCancelledRef.get() && result == InteractionResult.PASS) {
                ((ServerPlayerGameModeBridge) this).bridge$setInteractBlockRightClickCancelled(true);
            }
            return result;
        } finally {
            // The phase of the click is closed here, so its events have been thrown and the cancelled changes are known
            if (!blockUseRef.get().isEmpty() && blockUseRef.get().stream().allMatch(ChangeBlock::isCancelled)) {
                player.getFoodData().setFoodLevel(foodLevel);
                player.getFoodData().setSaturation(saturation);
            }
        }
    }

    /**
     * Runs the block's use of the held item as a side effect of the click, unless the plugin denied the block's use.
     * The block changes that the use makes directly are kept, see the wrap of the whole click.
     *
     * <p>A block can use up or wear the held item for what it does, as TNT wears flint and steel when it primes. The
     * inventory change then takes what that use changes and spawns directly, as for the item's own use on the block, so
     * a plugin that rolls all of it back gives the item back. A block entity can take the item before its block
     * changes, as a jukebox takes its disc. The change is rolled back to the block entity as it was then, which still
     * holds the item. So the inventory change takes nothing from a use that changes a block with a block entity, and
     * the item is never given back while a block holds it.</p>
     */
    @WrapOperation(
        method = "useItemOn",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;useItemOn(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"
        )
    )
    private InteractionResult tracker$useItemOnBlockAsSideEffect(
        final BlockState state,
        final ItemStack stack,
        final Level level,
        final Player player,
        final InteractionHand hand,
        final BlockHitResult blockHit,
        final Operation<InteractionResult> original,
        @Share("useBlock") final LocalRef<Tristate> useBlockRef,
        @Share("useBlockCancelled") final LocalBooleanRef useBlockCancelledRef,
        @Share(value = "context", namespace = "sponge") final LocalRef<PhaseContext<?>> contextRef,
        @Share(value = "resulting", namespace = "sponge") final LocalRef<List<GameTransaction<?>>> resultingRef,
        @Share("blockUse") final LocalRef<List<ChangeBlock>> blockUseRef
    ) {
        if (useBlockRef.get() == Tristate.FALSE) {
            useBlockCancelledRef.set(true);
            return InteractionResult.FAIL;
        }
        final TransactionalCaptureSupplier transactor = contextRef.get().getTransactor();
        final ItemStack held = stack.copy();
        try (final EffectTransactor ignored = transactor.pushEffect(
            new ResultingTransactionBySideEffect(ProcessingSideEffect.INTERACTION_USE_ITEM_ON_BLOCK)
        )) {
            final TransactionalCaptureSupplier.Mark mark = transactor.mark();
            final InteractionResult result = original.call(state, stack, level, player, hand, blockHit);
            final List<ChangeBlock> changes = transactor.blockChangesSince(mark);
            blockUseRef.get().addAll(changes);
            if (!ItemStack.matches(held, player.getItemInHand(hand))
                && changes.stream().noneMatch(change -> change.original.nativeState().hasBlockEntity())
            ) {
                resultingRef.get().addAll(transactor.resultingSince(mark));
            }
            return result;
        }
    }

    /**
     * Runs the block's use without an item as a side effect of the click. The click fails when the block asked for a
     * container that was then not opened, such as when a plugin cancelled the opening. The block changes that the use
     * makes directly are kept, see the wrap of the whole click.
     */
    @WrapOperation(
        method = "useItemOn",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;useWithoutItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"
        )
    )
    private InteractionResult tracker$useBlockWithoutItemAsSideEffect(
        final BlockState state,
        final Level level,
        final Player player,
        final BlockHitResult blockHit,
        final Operation<InteractionResult> original,
        @Share(value = "context", namespace = "sponge") final LocalRef<PhaseContext<?>> contextRef,
        @Share("blockUse") final LocalRef<List<ChangeBlock>> blockUseRef,
        @Cancellable final CallbackInfoReturnable<InteractionResult> cir
    ) {
        final AbstractContainerMenu lastOpenContainer = player.containerMenu;
        final int containerCounter = ((ServerPlayerAccessor) player).accessor$containerCounter();
        final InteractionResult result;
        final TransactionalCaptureSupplier transactor = contextRef.get().getTransactor();
        try (final EffectTransactor ignored = transactor.pushEffect(
            new ResultingTransactionBySideEffect(ProcessingSideEffect.INTERACTION_ITEM)
        )) {
            final TransactionalCaptureSupplier.Mark mark = transactor.mark();
            result = original.call(state, level, player, blockHit);
            blockUseRef.get().addAll(transactor.blockChangesSince(mark));
        }

        if (result.consumesAction() && lastOpenContainer == player.containerMenu && containerCounter != ((ServerPlayerAccessor) player).accessor$containerCounter()) {
            cir.setReturnValue(InteractionResult.FAIL);
        }
        return result;
    }

    /**
     * Runs the item's use on the block as a side effect of the click, for a creative player as well, with the context
     * that the caller made. A use that the plugin denied passes instead and marks the click as cancelled. This call
     * comes after the block's use on vanilla, Forge and NeoForge, so denying the item leaves the block's use alone.
     *
     * <p>The block changes that the use makes directly and the entities that it spawns directly are kept for the
     * inventory change of the click, which gives the item back when all of them are rolled back, and which has them
     * rolled back when a plugin cancels it.</p>
     */
    @WrapOperation(
        method = "useItemOn",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;useOn(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;"
        )
    )
    private InteractionResult tracker$useItemAtAsSideEffect(
        final ItemStack stack,
        final UseOnContext useOnContext,
        final Operation<InteractionResult> original,
        @Share(value = "useItem", namespace = "sponge") final LocalRef<Tristate> useItemRef,
        @Share(value = "context", namespace = "sponge") final LocalRef<PhaseContext<?>> contextRef,
        @Share(value = "resulting", namespace = "sponge") final LocalRef<List<GameTransaction<?>>> resultingRef
    ) {
        if (useItemRef.get() == Tristate.FALSE) {
            ((ServerPlayerGameModeBridge) this).bridge$setInteractBlockRightClickCancelled(true);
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
