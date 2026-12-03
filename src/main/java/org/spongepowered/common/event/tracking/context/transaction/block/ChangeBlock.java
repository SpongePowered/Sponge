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

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.checkerframework.framework.qual.DefaultQualifier;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.event.block.ChangeBlockEvent;
import org.spongepowered.common.block.SpongeBlockSnapshot;
import org.spongepowered.common.bridge.world.level.block.state.BlockStateBridge;
import org.spongepowered.common.event.tracking.BlockChangeFlagManager;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.common.event.tracking.context.transaction.GameTransaction;
import org.spongepowered.common.event.tracking.context.transaction.ResultingTransactionBySideEffect;
import org.spongepowered.common.event.tracking.context.transaction.effect.PrepareBlockDrops;
import org.spongepowered.common.util.Constants;
import org.spongepowered.common.util.PrettyPrinter;
import org.spongepowered.common.world.BlockChange;
import org.spongepowered.common.world.SpongeBlockChangeFlag;

import java.lang.ref.WeakReference;
import java.util.Objects;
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

    /**
     * Logs a block change that has just been written into a chunk section. The snapshot keeps the replaced state and
     * the block entity that was there before the write, with its data, since onRemove and the block entity updates
     * that follow the write may change or remove it.
     *
     * @param context The context to log the change in
     * @param level The level that the block is in
     * @param pos The position of the block
     * @param oldState The state that the write replaced
     * @param newState The state that the write put there
     * @param flag The flags that the change was made with
     * @param limit The recursion limit that the change was made with
     * @param existing The block entity that was there before the write
     * @return The logged change
     */
    public static ChangeBlock log(
        final PhaseContext<@NonNull ?> context,
        final ServerLevel level,
        final BlockPos pos,
        final BlockState oldState,
        final BlockState newState,
        final SpongeBlockChangeFlag flag,
        final int limit,
        final @Nullable BlockEntity existing
    ) {
        final WeakReference<ServerLevel> ref = new WeakReference<>(level);
        final SpongeBlockSnapshot snapshot = TrackingUtil.createPooledSnapshot(
            oldState,
            pos,
            flag,
            limit,
            existing,
            () -> Objects.requireNonNull(ref.get(), "ServerWorld dereferenced"),
            Optional::empty,
            Optional::empty
        );
        final ChangeBlock transaction = context.createTransaction(snapshot, newState, flag);
        snapshot.blockChange = context.associateBlockChangeWithSnapshot(newState, oldState);
        if (((BlockStateBridge) snapshot.state()).bridge$hasTileEntity()
            && (snapshot.blockChange == BlockChange.BREAK || snapshot.blockChange == BlockChange.MODIFY)
        ) {
            transaction.queuedRemoval = existing;
        }
        return transaction;
    }

    /**
     * Logs a block change before its block is written, so that what happens first, such as the drops of a destroyed
     * block, is logged as part of it. The nested Level#setBlock that makes the write adopts the change instead of
     * logging another one, and a change that is never adopted is demoted.
     *
     * @return The logged change, waiting to be adopted
     */
    public static ChangeBlock logPending(
        final PhaseContext<@NonNull ?> context,
        final ServerLevel level,
        final BlockPos pos,
        final BlockState oldState,
        final BlockState newState,
        final SpongeBlockChangeFlag flag,
        final int limit,
        final @Nullable BlockEntity existing
    ) {
        final ChangeBlock change = ChangeBlock.log(context, level, pos, oldState, newState, flag, limit, existing);
        change.pendingAdoption = true;
        return change;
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
        if (!this.pendingAdoption || this.originalState != oldState || this.newState != newState) {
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

    public ChangeBlock(
        final SpongeBlockSnapshot attachedSnapshot, final BlockState newState,
        final SpongeBlockChangeFlag blockChange
    ) {
        super(attachedSnapshot.getBlockPos(), (BlockState) attachedSnapshot.state(), attachedSnapshot.world());
        this.original = attachedSnapshot;
        this.newState = newState;
        this.blockChangeFlag = blockChange;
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
        return context.getTransactor().pushEffect(new ResultingTransactionBySideEffect(PrepareBlockDrops.getInstance()), this);
    }
}
