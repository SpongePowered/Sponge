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

import com.google.common.collect.ImmutableList;
import net.minecraft.world.entity.player.Player;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.spongepowered.api.event.item.inventory.ChangeInventoryEvent;
import org.spongepowered.api.item.inventory.Inventory;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.context.transaction.GameTransaction;

/**
 * The slot changes that closing a menu makes, in the menu and in the player's inventory.
 *
 * <p>Cancelling or invalidating the event changes nothing, because the menu has already handed its items back by then
 * and the player has left it.</p>
 */
public final class ClosingMenuInventoryTransaction extends PlayerInventoryTransaction {

    public ClosingMenuInventoryTransaction(final Player player, final Inventory menu) {
        super(player, menu, PlayerInventoryTransaction.EventCreator.STANDARD);
    }

    @Override
    protected boolean isEventCancellable() {
        return false;
    }

    @Override
    public boolean markCancelledTransactions(
        final ChangeInventoryEvent event,
        final ImmutableList<? extends GameTransaction<ChangeInventoryEvent>> gameTransactions
    ) {
        return false;
    }

    @Override
    public void postProcessEvent(final PhaseContext<@NonNull ?> context, final ChangeInventoryEvent event) {
        // The parent restores cancelled and invalid transactions, so both are reset and only custom values are applied
        event.setCancelled(false);
        event.transactions().forEach(transaction -> transaction.setValid(true));
        super.postProcessEvent(context, event);
    }
}
