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
package org.spongepowered.common.mixin.inventory.event.world.inventory;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerListener;
import net.minecraft.world.inventory.ContainerSynchronizer;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.RemoteSlot;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BundleItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.data.Keys;
import org.spongepowered.api.event.SpongeEventFactory;
import org.spongepowered.api.item.inventory.Container;
import org.spongepowered.api.item.inventory.ItemStackSnapshot;
import org.spongepowered.api.item.inventory.transaction.SlotTransaction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.SpongeCommon;
import org.spongepowered.common.bridge.world.inventory.AbstractContainerMenu_InventoryBridge;
import org.spongepowered.common.bridge.world.inventory.container.MenuBridge;
import org.spongepowered.common.bridge.world.inventory.container.TrackedContainerBridge;
import org.spongepowered.common.bridge.world.level.LevelBridge;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.common.event.tracking.context.transaction.ResultingTransactionBySideEffect;
import org.spongepowered.common.event.tracking.context.transaction.TransactionalCaptureSupplier;
import org.spongepowered.common.event.tracking.context.transaction.effect.ProcessingSideEffect;
import org.spongepowered.common.event.tracking.phase.tick.TileEntityTickContext;
import org.spongepowered.common.inventory.adapter.InventoryAdapter;
import org.spongepowered.common.inventory.custom.SpongeInventoryMenu;
import org.spongepowered.common.item.util.ItemStackUtil;

import java.util.ArrayList;
import java.util.List;

@Mixin(AbstractContainerMenu.class)
public abstract class AbstractContainerMenuMixin_Inventory implements TrackedContainerBridge, InventoryAdapter, AbstractContainerMenu_InventoryBridge {

    //@formatter:off
    @Final @Shadow private NonNullList<ItemStack> lastSlots;
    @Final @Shadow public NonNullList<Slot> slots;
    @Final @Shadow private List<ContainerListener> containerListeners;
    @Shadow private boolean suppressRemoteUpdates;
    @Final @Shadow private List<DataSlot> dataSlots;
    @Shadow @Final private NonNullList<RemoteSlot> remoteSlots;
    @Shadow @Nullable private ContainerSynchronizer synchronizer;

    @Shadow protected abstract void shadow$doClick(int param0, int param1, ContainerInput param2, Player param3);
    @Shadow protected abstract void shadow$updateDataSlotListeners(int $$0, int $$1);
    @Shadow protected abstract void shadow$synchronizeDataSlotToRemote(int $$0, int $$1);
    @Shadow protected abstract void shadow$synchronizeCarriedToRemote();
    @Shadow public abstract void shadow$sendAllDataToRemote();
    //@formatter:on

    private boolean impl$isClicking; // Menu Callbacks are only called when clicking in a container
    // Detects if a mod overrides detectAndSendChanges
    private boolean impl$captureSuccess = false;
    private boolean impl$dirty;

    @Override
    public void bridge$setIsClicking(final boolean isClicking) {
        this.impl$isClicking = isClicking;
    }

    @Override
    public boolean bridge$capturePossible() {
        return this.impl$captureSuccess;
    }

    // Injects/Redirects -------------------------------------------------------------------------

    @Redirect(method = "doClick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Inventory;setItem(ILnet/minecraft/world/item/ItemStack;)V"
        ),
        slice = @Slice(
            from = @At(value = "FIELD",
                target = "Lnet/minecraft/world/inventory/ContainerInput;SWAP:Lnet/minecraft/world/inventory/ContainerInput;"
            ),
            to = @At(value = "FIELD",
                target = "Lnet/minecraft/world/inventory/ContainerInput;CLONE:Lnet/minecraft/world/inventory/ContainerInput;"
            )
        )
    )
    private void impl$handleUnviewedSlotSwap(final Inventory inv, final int index, final ItemStack newStack) {
        if (!PhaseTracker.getWorldInstance().onSidedThread() || inv.player.inventoryMenu == inv.player.containerMenu ||  Inventory.isHotbarSlot(index)) {
            inv.setItem(index, newStack);
        } else {
            final ItemStackSnapshot oldItem = ItemStackUtil.snapshotOf(inv.getItem(index));
            final ItemStackSnapshot newItem = ItemStackUtil.snapshotOf(newStack);
            inv.setItem(index, newStack);
            impl$captureSwap(index, inv, oldItem, newItem);
        }
    }
    @Redirect(method = "doClick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/ItemStack;split(I)Lnet/minecraft/world/item/ItemStack;"
            ),
            slice = @Slice(
                    from = @At(value = "FIELD",
                            target = "Lnet/minecraft/world/inventory/ContainerInput;SWAP:Lnet/minecraft/world/inventory/ContainerInput;"
                    ),
                    to = @At(value = "FIELD",
                            target = "Lnet/minecraft/world/inventory/ContainerInput;CLONE:Lnet/minecraft/world/inventory/ContainerInput;"
                    )
            )
    )
    private ItemStack impl$handleUnviewedSlotSwap2(final ItemStack origin, final int splitOff, int $$0, int index, ContainerInput $$2, Player $$3) {
        Inventory inv = $$3.getInventory();
        if (!PhaseTracker.getWorldInstance().onSidedThread() || inv.player.inventoryMenu == inv.player.containerMenu || Inventory.isHotbarSlot(index)) {
            return origin.split(splitOff);
        } else {
            final ItemStackSnapshot oldItem = ItemStackUtil.snapshotOf(origin);
            final ItemStack newStack = origin.split(splitOff);
            final ItemStackSnapshot newItem = ItemStackUtil.snapshotOf(newStack);
            impl$captureSwap(index, inv, oldItem, newItem);
            return newStack;
        }
    }

    @Redirect(method = "doClick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/inventory/Slot;safeTake(IILnet/minecraft/world/entity/player/Player;)Lnet/minecraft/world/item/ItemStack;",
            ordinal = 0
        ),
        slice = @Slice(
            from = @At(value = "FIELD",
                target = "Lnet/minecraft/world/inventory/ContainerInput;THROW:Lnet/minecraft/world/inventory/ContainerInput;"
            ),
            to = @At(value = "FIELD",
                target = "Lnet/minecraft/world/inventory/ContainerInput;PICKUP_ALL:Lnet/minecraft/world/inventory/ContainerInput;"
            )
        )
    )
    private ItemStack impl$verifyReadOnlyMenu(final Slot slot, final int param0, final int param1, final Player param2) {
        if (!((LevelBridge) param2.level()).bridge$isFake()) {
            if (((MenuBridge) this).bridge$isReadonlyMenu(slot)) {
                ((AbstractContainerMenu_InventoryBridge) this).bridge$markDirty();
                return ItemStack.EMPTY;
            }
        }
        return slot.safeTake(param0, param1, param2);
    }

    // ClickType.QUICK_MOVE (for Crafting) -------------------------
    // Called when Shift-Crafting - 2 Injection points
    // Crafting continues until the returned ItemStack is empty OR the returned ItemStack is not the same as the item in the output slot
    @Redirect(method = "doClick",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;quickMoveStack(Lnet/minecraft/world/entity/player/Player;I)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack impl$transferStackInSlot(final AbstractContainerMenu thisContainer, final Player player, final int slotId) {
        final ItemStack result = thisContainer.quickMoveStack(player, slotId);
        // Crafting on Serverside?
        if (((LevelBridge) player.level()).bridge$isFake() || player.level().isClientSide() || !(thisContainer.getSlot(slotId) instanceof ResultSlot)) {
            return result;
        }
        this.bridge$detectAndSendChanges(true, true);
        final PhaseContext<@NonNull ?> context = PhaseTracker.getWorldInstance((ServerLevel) player.level()).getPhaseContext();
        TrackingUtil.processBlockCaptures(context); // ClickContainerEvent -> CraftEvent -> PreviewEvent
        // result is modified by the ClickMenuTransaction
        return result;
    }

    @Redirect(
            method = "clicked",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;doClick(IILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V"))
    private void inventory$wrapDoClickWithTransaction(
            final AbstractContainerMenu menu, final int slotId, final int dragType,
            final ContainerInput clickType,
            final Player player
    ) {
        if (((LevelBridge) player.level()).bridge$isFake() || player.level().isClientSide()) {
            this.shadow$doClick(slotId, dragType, clickType, player);
            return;
        }
        final PhaseContext<@NonNull ?> context = PhaseTracker.getWorldInstance((ServerLevel) player.level()).getPhaseContext();
        final TransactionalCaptureSupplier transactor = context.getTransactor();
        try (final EffectTransactor ignored = transactor.logClickContainer(menu, slotId, dragType, clickType, player)) {
            this.shadow$doClick(slotId, dragType, clickType, player);
        }
        if (this.impl$dirty) {
            this.shadow$sendAllDataToRemote();
        }
    }

    @Inject(method = "broadcastFullState", at = @At("HEAD"), cancellable = true)
    private void impl$broadcastFullStateWithTransactions(final CallbackInfo ci) {
        if (!PhaseTracker.getWorldInstance().onSidedThread()) {
            return;
        }
        this.bridge$detectAndSendChanges(false, false);
        this.impl$broadcastDataSlots(false);
        this.shadow$sendAllDataToRemote();
        this.impl$captureSuccess = true; // Detect mod overrides
        ci.cancel();
    }

    @WrapOperation(method = "setSelectedBundleItemIndex", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/BundleItem;toggleSelectedItem(Lnet/minecraft/world/item/ItemStack;I)V"))
    private void impl$captureBundleSelectedIndexChange(final ItemStack stack, final int bundleIndex, final Operation<Void> operation, @Local(argsOnly = true, index = 1) int slotIndex) {
        if (!PhaseTracker.getWorldInstance().onSidedThread() || !stack.has(DataComponents.BUNDLE_CONTENTS)) {
            operation.call(stack, bundleIndex);
            return;
        }

        final var originalStack = ItemStackUtil.cloneDefensive(stack);
        operation.call(stack, bundleIndex);
        final SpongeInventoryMenu menu = ((MenuBridge) this).bridge$getMenu();
        if (menu != null) {
            if (!menu.onChange(ItemStackUtil.cloneDefensiveNative(stack), ItemStackUtil.cloneDefensiveNative(originalStack), (Container) this, slotIndex, this.slots.get(slotIndex))) {
                BundleItem.toggleSelectedItem(stack, BundleContents.NO_SELECTED_ITEM_INDEX);
                if (synchronizer != null) {
                    this.synchronizer.sendSlotChange((AbstractContainerMenu) (Object) this, slotIndex, stack);
                }
                return;
            }
        }

        final var transaction = new SlotTransaction(
            this.inventoryAdapter$getSlot(slotIndex).orElseThrow(),
            ItemStackUtil.snapshotOf(originalStack),
            ItemStackUtil.snapshotOf(stack)
        );
        final var event = SpongeEventFactory.createChangeInventoryEventValueChange(
            PhaseTracker.getInstance().currentCause(),
            List.of(Keys.SLOT_INDEX),
            (Container) this,
            List.of(transaction)
        );

        if (SpongeCommon.post(event)) {
            BundleItem.toggleSelectedItem(stack, BundleContents.NO_SELECTED_ITEM_INDEX);
            if (synchronizer != null) {
                this.synchronizer.sendSlotChange((AbstractContainerMenu) (Object) this, slotIndex, stack);
            }
            return;
        }

        transaction.custom().ifPresent(custom -> transaction.slot().set(custom));
    }

    // broadcastChanges

    /**
     * We inject at head and cancel for the server side, but on client side, we
     * are still the same class, so we must consider that when we're on the
     * client thread, don't perform any logic.
     *
     * @author gabizou
     */
    @Inject(method = "broadcastChanges", at = @At("HEAD"), cancellable = true)
    private void impl$broadcastChangesWithTransactions(final CallbackInfo ci) {
        if (!PhaseTracker.getWorldInstance().onSidedThread()) {
            return;
        }
        this.bridge$detectAndSendChanges(false, true);
        this.impl$captureSuccess = true; // Detect mod overrides
        ci.cancel();
    }


    @Override
    public void bridge$detectAndSendChanges(final boolean capture, final boolean synchronize) {
        // Code-Flow changed from vanilla completely!

        final PhaseContext<?> phaseContext = PhaseTracker.getWorldInstance().getPhaseContext();
        if (phaseContext.captureModifiedContainer((AbstractContainerMenu) (Object) this)) {
            return;
        }

        final SpongeInventoryMenu menu = ((MenuBridge)this).bridge$getMenu();
        // We first collect all differences and check if cancelled for readonly menu changes
        final List<Integer> changes = new ArrayList<>();

        for (int i = 0; i < this.slots.size(); ++i) {
            final Slot slot = this.slots.get(i);
            final ItemStack newStack = slot.getItem();
            final ItemStack oldStack = this.lastSlots.get(i);
            if (!ItemStack.matches(oldStack, newStack)) {
                changes.add(i);
            }
        }

        // For each change
        for (final Integer i : changes) {
            final Slot slot = this.slots.get(i);
            final ItemStack newStack = slot.getItem();
            ItemStack oldStack = this.lastSlots.get(i);

            // Only call Menu Callbacks when clicking
            if (this.impl$isClicking && menu != null && !menu.onChange(newStack, oldStack, (org.spongepowered.api.item.inventory.Container) this, i, slot)) {
                // revert changes
                oldStack = oldStack.copy();
                slot.set(oldStack);
                this.lastSlots.set(i, oldStack);
                this.impl$sendSlotContents(i, oldStack); // Send reverted slots to clients
            } else {
                this.impl$capture(i, newStack, oldStack); // Capture changes for inventory events

                if (capture) {
                    continue;
                }
                // Perform vanilla logic - updating inventory stack - notify listeners
                oldStack = newStack.isEmpty() ? ItemStack.EMPTY : newStack.copy();
                this.lastSlots.set(i, oldStack);
                // TODO forge checks !itemstack1.equals(itemstack, true) before doing this
                for (final ContainerListener listener : this.containerListeners) {
                    listener.slotChanged(((AbstractContainerMenu) (Object) this), i, oldStack);
                }
                if (synchronize) {
                    final RemoteSlot remoteStack = this.remoteSlots.get(i);
                    if (!remoteStack.matches(oldStack)) {
                        remoteStack.force(oldStack);
                        if (this.synchronizer != null) {
                            this.synchronizer.sendSlotChange(((AbstractContainerMenu) (Object) this), i, newStack);
                        }
                    }
                }
            }
        }

        if (synchronize) {
            this.shadow$synchronizeCarriedToRemote();
            this.impl$broadcastDataSlots(true);
        }
    }

    private void impl$sendSlotContents(final Integer i, final ItemStack oldStack) {
        for (final ContainerListener listener : this.containerListeners) {
            boolean isChangingQuantityOnly = true;
            if (listener instanceof ServerPlayer) {
                isChangingQuantityOnly = this.suppressRemoteUpdates;
                this.suppressRemoteUpdates = false;
            }
            listener.slotChanged(((AbstractContainerMenu) (Object) this), i, oldStack);
            if (listener instanceof ServerPlayer) {
                this.suppressRemoteUpdates = isChangingQuantityOnly;
            }
        }
    }

    private void impl$broadcastDataSlots(final boolean synchronize) {
        for(int j = 0; j < this.dataSlots.size(); ++j) {
            final DataSlot dataSlot = this.dataSlots.get(j);
            if (dataSlot.checkAndClearUpdateFlag()) {
                this.shadow$updateDataSlotListeners(j, dataSlot.get());
            }
            if (synchronize) {
                this.shadow$synchronizeDataSlotToRemote(j, dataSlot.get());
            }
        }
    }

    private void impl$capture(final Integer index, final ItemStack newStack, final ItemStack oldStack) {
        final PhaseTracker phaseTracker = PhaseTracker.getWorldInstance();
        final PhaseContext<?> phaseContext = phaseTracker.getPhaseContext();
        if (phaseTracker.onSidedThread() &&
                 !(phaseContext.isRestoring() // do not capture when block restoring & initial sync on inventory open
                || phaseContext instanceof TileEntityTickContext)) { // do not capture for open inventories when ticking BlockEntities
            final ItemStackSnapshot oldItem = ItemStackUtil.snapshotOf(oldStack);
            final ItemStackSnapshot newItem = ItemStackUtil.snapshotOf(newStack);
            try {
                final org.spongepowered.api.item.inventory.Slot adapter = this.inventoryAdapter$getSlot(index).get();
                final SlotTransaction newTransaction = new SlotTransaction(adapter, oldItem, newItem);
                phaseContext.getTransactor().logSlotTransaction(phaseContext, newTransaction, (AbstractContainerMenu) (Object) this);
            } catch (final IndexOutOfBoundsException e) {
                SpongeCommon.logger().error("SlotIndex out of LensBounds! Did the Container change after creation?", e);
            }
        }
    }

    private void impl$captureSwap(int index, Inventory inv, ItemStackSnapshot oldItem, ItemStackSnapshot newItem) {
        final PhaseContext<@NonNull ?> phaseContext = PhaseTracker.getWorldInstance().getPhaseContext();
        final TransactionalCaptureSupplier transactor = phaseContext.getTransactor();
        final org.spongepowered.api.item.inventory.Slot adapter = ((InventoryAdapter) inv.player.getInventory()).inventoryAdapter$getSlot(index).get();
        final SlotTransaction newTransaction = new SlotTransaction(adapter, oldItem, newItem);
        transactor.logSlotTransaction(phaseContext, newTransaction, (AbstractContainerMenu) (Object) this);
        transactor.pushEffect(new ResultingTransactionBySideEffect(ProcessingSideEffect.INVENTORY));
    }

    @Override
    public void bridge$markDirty() {
        if (this.impl$isClicking) {
            this.impl$dirty = true;
            return;
        }
        this.shadow$sendAllDataToRemote();
    }
}
