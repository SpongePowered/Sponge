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
package org.spongepowered.common.event.tracking.context.transaction.block;

import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.checkerframework.framework.qual.DefaultQualifier;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.common.block.SpongeBlockSnapshot;
import org.spongepowered.common.event.tracking.BlockChangeFlagManager;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.common.event.tracking.context.transaction.GameTransaction;
import org.spongepowered.common.event.tracking.context.transaction.ResultingTransactionBySideEffect;
import org.spongepowered.common.event.tracking.context.transaction.effect.ProcessingSideEffect;
import org.spongepowered.common.event.tracking.context.transaction.world.SpawnEntityTransaction;
import org.spongepowered.common.util.Constants;
import org.spongepowered.common.util.PrettyPrinter;
import org.spongepowered.common.world.BlockChange;
import org.spongepowered.common.world.SpongeBlockChangeFlag;

import java.util.Optional;
import java.util.StringJoiner;
import java.util.function.BiConsumer;

@DefaultQualifier(NonNull.class)
public final class ChangeBlock extends BlockEventBasedTransaction {

    public final SpongeBlockSnapshot original;
    final BlockState newState;
    final SpongeBlockChangeFlag blockChangeFlag;
    @Nullable public BlockEntity queuedRemoval;
    @Nullable public BlockEntity queuedAdd;
    // Logged ahead of its block write, such as a destroyed block's change before its drops, and not yet adopted by it
    private boolean pendingAdoption;
    // Logged ahead of a block write that never came, so it neither shows in events nor restores anything
    private boolean demoted;
    // What was in the world when the change was logged, which differs from the original when a platform capture
    // changed the block before, since the original is then the world before the capture
    private final BlockState replacedState;
    private @Nullable SpawnEntityTransaction entity;

    /**
     * Ties this change to the spawn of the entity that its block turned into, as the removal of powered TNT is tied to
     * the primed TNT. The block is in the world once, as itself or as the entity. So this change is cancelled ahead of
     * its event once a plugin has cancelled the spawn, and the entity is removed again when a plugin rolls this change
     * back.
     *
     * @param entity The spawn of the entity, which was logged ahead of this change
     */
    public void turnInto(final SpawnEntityTransaction entity) {
        this.entity = entity;
    }

    @Override
    protected boolean cancelIfCauseCancelled() {
        if (this.cancelled || this.entity == null || !this.entity.isCancelled()) {
            return false;
        }
        this.markCancelled();
        return true;
    }

    @Override
    protected void cancelDependents() {
        if (this.entity != null) {
            this.entity.cancelAfterEvent();
        }
    }

    /**
     * Adopts this change for a block write that replaced the old state with the new one, which is the write it was
     * logged ahead of.
     *
     * @param oldState The state that the write replaced
     * @param newState The state that the write put there
     * @return True if this change was waiting for exactly that write
     */
    public boolean adopt(final BlockState oldState, final BlockState newState) {
        if (!this.pendingAdoption || this.replacedState != oldState || this.newState != newState) {
            return false;
        }
        this.pendingAdoption = false;
        return true;
    }

    /**
     * Gets whether this change was logged ahead of its block write and is still waiting for it.
     *
     * @return True if no block write has adopted this change yet
     */
    public boolean isPendingAdoption() {
        return this.pendingAdoption;
    }

    /**
     * Demotes this change, which was logged ahead of a block write that did not happen. It keeps the children that
     * were logged under it, but shows in no event and restores nothing.
     */
    public void demote() {
        this.pendingAdoption = false;
        this.demoted = true;
    }

    /**
     * Vetoes this change for a platform event that was cancelled before Sponge's own event is thrown, such as Forge's
     * block place event. The change is invalid in Sponge's event and restored unless a listener makes it valid again.
     */
    public void veto() {
        this.vetoed = true;
    }

    /**
     * Gets whether this change was vetoed for a platform event that was cancelled, see {@link #veto()}.
     *
     * @return True if the change was vetoed
     */
    public boolean isVetoed() {
        return this.vetoed;
    }

    /**
     * Gets whether this change was demoted, since the block write it was logged ahead of did not happen.
     *
     * @return True if the change was demoted
     */
    public boolean isDemoted() {
        return this.demoted;
    }

    /**
     * Creates the change of a block write.
     *
     * @param attachedSnapshot The block before the change, which the change restores when it is cancelled
     * @param replacedState The state that was in the world when the change was logged
     * @param newState The state that the write puts there
     * @param blockChange The flags of the write
     * @param pendingAdoption Whether the change is logged ahead of its write, waiting to be adopted by it
     */
    public ChangeBlock(
        final SpongeBlockSnapshot attachedSnapshot,
        final BlockState replacedState,
        final BlockState newState,
        final SpongeBlockChangeFlag blockChange,
        final boolean pendingAdoption
    ) {
        super(attachedSnapshot.getBlockPos(), (BlockState) attachedSnapshot.state(), attachedSnapshot.world());
        this.original = attachedSnapshot;
        this.replacedState = replacedState;
        this.newState = newState;
        this.blockChangeFlag = blockChange;
        this.pendingAdoption = pendingAdoption;
    }

    public BlockState getReplacedState() {
        return this.replacedState;
    }

    public BlockState getNewState() {
        return this.newState;
    }

    public SpongeBlockChangeFlag getBlockChangeFlag() {
        return this.blockChangeFlag;
    }

    @Override
    public String toString() {
        return new StringJoiner(", ", ChangeBlock.class.getSimpleName() + "[", "]")
            .add("affectedPosition=" + this.affectedPosition)
            .add("originalState=" + this.originalState)
            .add("newState=" + this.newState)
            .add("blockChangeFlag=" + this.blockChangeFlag)
            .add("queuedRemoval=" + this.queuedRemoval)
            .add("queuedAdd=" + this.queuedAdd)
            .add("worldKey=" + this.worldKey)
            .add("cancelled=" + this.cancelled)
            .toString();
    }

    @Override
    public Optional<BiConsumer<PhaseContext<@NonNull ?>, CauseStackManager.StackFrame>> getFrameMutator(
        @Nullable GameTransaction<@NonNull ?> parent
    ) {
        return Optional.of(PhaseContext::addCreatorAndNotifierToCauseStack);
    }

    @Override
    public boolean acceptTileAddition(final BlockEntity tileEntity) {
        if (this.queuedAdd == tileEntity) {
            return true;
        }
        if (this.queuedAdd != null) {
            return false;
        }
        if (!this.affectedPosition.equals(tileEntity.getBlockPos())) {
            return false;
        }
        this.queuedAdd = tileEntity;
        return true;
    }

    @Override
    public boolean acceptTileRemoval(final @Nullable BlockEntity tileentity) {
        if (this.queuedRemoval == tileentity) {
            return true;
        }
        if (this.queuedRemoval != null) {
            return false;
        }
        if (!this.affectedPosition.equals(tileentity.getBlockPos())) {
            return false;
        }
        this.queuedRemoval = tileentity;
        return true;
    }

    @Override
    public boolean acceptTileReplacement(final @Nullable BlockEntity existing, final BlockEntity proposed) {
        return this.acceptTileRemoval(existing) && this.acceptTileAddition(proposed);
    }

    @Override
    public void restore(PhaseContext<?> context, ChangeBlockEvent.All event) {
        if (this.demoted) {
            return;
        }
        this.original.restore(true, BlockChangeFlagManager.fromNativeInt(Constants.BlockChangeFlags.FORCED_RESTORE));
    }

    @Override
    protected boolean actualBlockTransaction() {
        return !this.demoted;
    }

    @Override
    public void addToPrinter(final PrettyPrinter printer) {
        printer.add("ChangeBlock")
            .add(" %s : %s", "Original Block", this.original)
            .add(" %s : %s", "New State", this.newState)
            .add(" %s : %s", "RemovedTile", this.queuedRemoval)
            .add(" %s : %s", "AddedTile", this.queuedAdd)
            .add(" %s : %s", "ChangeFlag", this.blockChangeFlag);
    }

    @Override
    protected SpongeBlockSnapshot getResultingSnapshot() {
        final SpongeBlockSnapshot.BuilderImpl builder = SpongeBlockSnapshot.BuilderImpl.pooled()
                .position(this.original.position())
                .blockState((org.spongepowered.api.block.BlockState) this.newState);
        if (this.original.getServerWorld().isPresent()) {
            builder.world(this.original.getServerWorld().get());
        } else {
            builder.world(this.original.world());
        }
        return builder.build();
    }

    @Override
    protected SpongeBlockSnapshot getOriginalSnapshot() {
        return this.original;
    }

    @Override
    public boolean absorbBlockDropsPreparation(
        final PhaseContext<@NonNull ?> context, final PrepareBlockDropsTransaction transaction
    ) {
        return this.original.blockChange == BlockChange.BREAK
            && this.affectedPosition.equals(transaction.affectedPosition)
            && this.original.state() == transaction.getOriginalSnapshot().state();
    }

    @Override
    public EffectTransactor absorbBlockDropsPreparationChildren(final PhaseContext<@NonNull ?> context) {
        return context.getTransactor().pushEffect(
            new ResultingTransactionBySideEffect(ProcessingSideEffect.PREPARE_BLOCK_DROPS),
            this
        );
    }
}
