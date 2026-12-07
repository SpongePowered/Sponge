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
package org.spongepowered.common.event.tracking.context.transaction.inventory;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.spongepowered.api.entity.Entity;
import org.spongepowered.api.event.Cause;
import org.spongepowered.api.event.SpongeEventFactory;
import org.spongepowered.api.event.item.inventory.ChangeInventoryEvent;
import org.spongepowered.api.item.inventory.Inventory;
import org.spongepowered.api.item.inventory.transaction.SlotTransaction;
import org.spongepowered.common.SpongeCommon;
import org.spongepowered.common.event.tracking.BlockChangeFlagManager;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.context.transaction.GameTransaction;
import org.spongepowered.common.event.tracking.context.transaction.block.ChangeBlock;
import org.spongepowered.common.event.tracking.phase.packet.PacketPhaseUtil;
import org.spongepowered.common.util.Constants;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class PlayerInventoryTransaction extends InventoryBasedTransaction {

    private final ServerPlayer player;
    private final EventCreator eventCreator;
    private List<? extends GameTransaction<@NonNull ?>> resulting;
    // The block changes that the item grew also result from its use. They were thrown by the phase of their growth
    // before this change was logged, so this change puts them back itself when it is restored.
    private List<ChangeBlock> grown;

    public PlayerInventoryTransaction(final Player player, final EventCreator eventCreator) {
        this(player, eventCreator, List.of(), List.of());
    }

    /**
     * Creates the inventory change of a player who used an item.
     *
     * @param player The player
     * @param eventCreator The creator of the event that the change is thrown as
     * @param resulting The block changes and the entity spawns that the item's use made directly
     * @param grown The block changes of what the item grew, which the phase of that growth has thrown already
     */
    public PlayerInventoryTransaction(
        final Player player,
        final EventCreator eventCreator,
        final List<? extends GameTransaction<@NonNull ?>> resulting,
        final List<ChangeBlock> grown
    ) {
        super((Inventory) player.getInventory());
        this.player = (ServerPlayer) player;
        this.eventCreator = eventCreator;
        this.resulting = resulting;
        this.grown = grown;
    }

    @Override
    Optional<ChangeInventoryEvent> createInventoryEvent(final List<SlotTransaction> slotTransactions,
            final List<Entity> entities, final PhaseContext<@NonNull ?> context,
            final Cause cause) {
        if (!entities.isEmpty()) {
            SpongeCommon.logger().warn("Entities are being captured but not being processed");
        }
        if (slotTransactions.isEmpty()) {
            return Optional.empty();
        }
        final ChangeInventoryEvent event = this.eventCreator.create(cause, this.inventory, slotTransactions);
        return Optional.of(event);
    }

    // The item goes back to the player, so what it grew is put back as well. The growth was thrown by its own phase,
    // and a plugin that listened to it saw it as valid.
    @Override
    public void restore(final PhaseContext<@NonNull ?> context, final ChangeInventoryEvent event) {
        PacketPhaseUtil.handleSlotRestore(this.player, null, event.transactions(), event.isCancelled());
        for (final ChangeBlock change : this.grown) {
            if (!change.isCancelled()) {
                change.cancelAfterEvent();
                change.original.restore(
                    true,
                    BlockChangeFlagManager.fromNativeInt(Constants.BlockChangeFlags.FORCED_RESTORE)
                );
            }
        }
    }

    @Override
    public void postProcessEvent(final PhaseContext<@NonNull ?> context, final ChangeInventoryEvent event) {
        PacketPhaseUtil.handleSlotRestore(this.player, null, event.transactions(), event.isCancelled());
    }

    // Once a plugin has rolled back every block change and every entity spawn that the item's use made, and all that
    // the item grew, the item was never used, so the player gets it back. While one of them stays, the item stays used.
    // A block change that a platform event vetoed is left alone, because the platform gave the item back when its event
    // was cancelled.
    @Override
    protected boolean cancelIfCauseCancelled() {
        if (this.cancelled || (this.resulting.isEmpty() && this.grown.isEmpty())) {
            return false;
        }
        for (final GameTransaction<@NonNull ?> made : this.resulting) {
            if (!made.isCancelled() || made instanceof final ChangeBlock change && change.isVetoed()) {
                return false;
            }
        }
        for (final ChangeBlock change : this.grown) {
            if (!change.isCancelled()) {
                return false;
            }
        }
        this.markCancelled();
        return true;
    }

    // An inventory change is cancelled along with a cancelled transaction that it directly follows, because nothing
    // else says what it belongs to. This change knows what resulted from the item's use and decides for itself. The
    // fish of a bucket of fish is logged right ahead of it, and a plugin that cancels only the fish has left the water.
    @Override
    protected boolean hasUnknownChainRequiringCancellation() {
        return this.resulting.isEmpty() && this.grown.isEmpty();
    }

    // A plugin that cancels this inventory change keeps the item with the player, so the block changes and the entity
    // spawns that resulted from its use are rolled back as well. Their events have been thrown by then, so a plugin
    // that listened to them saw them as valid. ChangeBlockEvent.Post lists the changes that stayed and leaves them out.
    // A spawned entity is in the world by then and is removed from it.
    @Override
    protected void cancelDependents() {
        this.resulting.forEach(GameTransaction::cancelAfterEvent);
    }

    @Override
    public Optional<AbsorbingFlowStep> parentAbsorber() {
        return Optional.of((ctx, tx) -> tx.absorbPlayerInventoryChange(ctx, this));
    }

    @Override
    public boolean absorbPlayerInventoryChange(
        final PhaseContext<@NonNull ?> context, final PlayerInventoryTransaction playerInventoryTransaction
    ) {
        if (playerInventoryTransaction.player != this.player
            || this.eventCreator != playerInventoryTransaction.eventCreator
        ) {
            return false;
        }
        // The absorbed change is thrown as part of this one, so this one takes over its resulting transactions. An item
        // that puts another stack in the hand, as a bucket does, has logged its inventory change by the time the change
        // of the whole click is logged with the block changes of the item.
        if (!playerInventoryTransaction.resulting.isEmpty()) {
            final List<GameTransaction<@NonNull ?>> all = new ArrayList<>(this.resulting);
            all.addAll(playerInventoryTransaction.resulting);
            this.resulting = all;
        }
        if (!playerInventoryTransaction.grown.isEmpty()) {
            final List<ChangeBlock> all = new ArrayList<>(this.grown);
            all.addAll(playerInventoryTransaction.grown);
            this.grown = all;
        }
        return true;
    }

    public interface EventCreator {
        EventCreator STANDARD = SpongeEventFactory::createChangeInventoryEvent;
        EventCreator PICKUP = SpongeEventFactory::createChangeInventoryEventPickup;
        EventCreator SWAP_HAND = SpongeEventFactory::createChangeInventoryEventSwapHand;
        ChangeInventoryEvent create(final Cause cause, final Inventory inventory, final List<SlotTransaction> slotTransactions);
    }

}
