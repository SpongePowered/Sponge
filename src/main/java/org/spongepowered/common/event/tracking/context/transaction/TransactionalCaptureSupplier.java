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
package org.spongepowered.common.event.tracking.context.transaction;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMultimap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.checkerframework.checker.nullness.qual.MonotonicNonNull;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.Cancellable;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.event.Event;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.common.SpongeCommon;
import org.spongepowered.common.block.SpongeBlockSnapshot;
import org.spongepowered.common.event.tracking.BlockChangeFlagManager;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.event.tracking.context.ICaptureSupplier;
import org.spongepowered.common.event.tracking.context.transaction.block.ChangeBlock;
import org.spongepowered.common.event.tracking.context.transaction.block.PrepareBlockDropsTransaction;
import org.spongepowered.common.event.tracking.context.transaction.effect.ProcessingSideEffect;
import org.spongepowered.common.event.tracking.context.transaction.type.TransactionType;
import org.spongepowered.common.world.SpongeBlockChangeFlag;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.StringJoiner;
import java.util.function.BiConsumer;

@SuppressWarnings("rawtypes")
public final class TransactionalCaptureSupplier implements ICaptureSupplier, TransactionSink, Iterable<GameTransaction<@NonNull ?>> {

    // We made BlockTransaction a Node and this is a pseudo LinkedList due to the nature of needing
    // to be able to track what block states exist at the time of the transaction while other transactions
    // are processing (because future transactions performing logic based on what exists at that state,
    // will potentially get contaminated information based on the last transaction prior to transaction
    // processing). Example: When starting to perform neighbor notifications during piston movement, one
    // can feasibly see that the block state is changed already without being able to get the appropriate
    // block state.
    private @Nullable GameTransaction<@NonNull ?> tail;
    private @Nullable GameTransaction<@NonNull ?> head;
    private @Nullable ResultingTransactionBySideEffect effect;
    private final PhaseContext<@NonNull ?> context;
    // The latest block change logged at each position, which a neighbor notification from there is about
    private final Map<Position, ChangeBlock> latestChanges = new HashMap<>();
    // Each position that a platform capture changed, as it was before the capture, until a change logged here takes it
    private final Map<Position, SpongeBlockSnapshot> captureOriginals = new HashMap<>();

    private record Position(ResourceKey world, BlockPos pos) {}

    public TransactionalCaptureSupplier(final PhaseContext<@NonNull ?> context) {
        this.context = context;
    }


    /**
     * Returns {@code true} if there are no captured objects: no transaction is logged, and no block is kept from
     * before a platform capture, which is still to be logged as a change when the transactions are processed.
     *
     * @return {@code true} if empty
     */
    @Override
    public boolean isEmpty() {
        return this.head == null && this.captureOriginals.isEmpty();
    }

    /**
     * Returns {@code true} if a transaction is logged that a side effect can be pushed onto. A block kept from before
     * a platform capture makes this supplier non-empty without being a transaction yet.
     *
     * @return {@code true} if a transaction is logged
     */
    public boolean hasTransactions() {
        return this.head != null;
    }

    /*
    Begin the more enhanced block tracking. This is only used by states that absolutely need to be able to track certain changes
    that involve more "physics" related transactions, such as neighbor notification tracking, tile entity tracking, and
    normally, intermediary transaction tracking. Because of these states, we need to envelop the information relating to:
    - The most recent block change, if it has been a change that was applied
    - The most recent tile entity being captured
    - The most recent neighbor notification in the order in which it is being applied to in comparison with the most recent block change

    In some rare cases, some block changes may take place after a neighbor notification is submitted, or a tile entity is being replaced.
    To acommodate this, when such cases arise, we attempt to snapshot any potential transactions that may take place prior to their
    blocks being changed, allowing us to take full snapshots of tile entities in the event a complete restoration is required.
    This is achieved through captureNeighborNotification and logTileChange.
     */

    @Override
    public EffectTransactor pushEffect(final ResultingTransactionBySideEffect effect) {
        final GameTransaction<@NonNull ?> parentTransaction = Optional.ofNullable(this.effect)
            .map(child -> (GameTransaction) child.tail)
            .orElse(Objects.requireNonNull(this.tail, "Somehow pushing a new effect without an owning Transaction"));
        return this.pushEffect(effect, parentTransaction);
    }

    @Override
    public EffectTransactor pushEffect(final ResultingTransactionBySideEffect effect, final GameTransaction<?> parentTransaction) {
        final EffectTransactor effectTransactor = new EffectTransactor(effect, parentTransaction, this.effect, this);
        this.effect = effect;
        parentTransaction.addLast(effect);
        return effectTransactor;
    }

    void popEffect(final EffectTransactor transactor) {
        this.effect = transactor.previousEffect;
    }

    /**
     * Pushes an effect with the given label onto the parent, or resumes the parent's last effect when it has the same
     * label. Vanilla makes some side effects with several calls in a row, such as the neighbor update followed by the
     * comparator update, and resuming keeps their children in one effect, so they are batched into one event.
     *
     * @param label The side effect that the children are caused by
     * @param parent The transaction that the side effect belongs to
     * @return The transactor to close once the side effect has run
     */
    public EffectTransactor pushOrResumeEffect(
        final ProcessingSideEffect label,
        final GameTransaction<@NonNull ?> parent
    ) {
        final @Nullable ResultingTransactionBySideEffect last = parent.sideEffects == null
            ? null
            : parent.sideEffects.peekLast();
        if (last != null && last.effect == label) {
            final EffectTransactor transactor = new EffectTransactor(last, parent, this.effect, this);
            this.effect = last;
            return transactor;
        }
        return this.pushEffect(new ResultingTransactionBySideEffect(label), parent);
    }

    /**
     * Demotes a change logged ahead of its block write when the write never adopted it. It no longer names itself as
     * the cause of later neighbor notifications from its position, and a block it took from before a platform capture
     * is kept again for the next change there, since the capture's change is still in the world. It replaces what a
     * write under the capture kept there in the meantime, such as the write that was never adopted, since that block
     * only existed during the capture.
     *
     * @param change The change logged ahead of its write
     */
    public void demoteIfPending(final ChangeBlock change) {
        if (!change.isPendingAdoption()) {
            return;
        }
        change.demote();
        final Position position = new Position(change.original.world(), change.original.getBlockPos());
        this.latestChanges.remove(position, change);
        if (change.original.nativeState() != change.getReplacedState()) {
            this.captureOriginals.put(position, change.original);
        }
    }

    /**
     * Marks the end of what is logged at the current depth, the side effect that is running or the top level, so that
     * the block changes logged there afterwards can be listed with {@link #blockChangesSince(Mark)}.
     *
     * @return The mark
     */
    public Mark mark() {
        return new Mark(this.effect, this.effect == null ? this.tail : this.effect.tail);
    }

    /**
     * Lists the block changes logged at the depth of the mark since it was made, in the order they were logged. These
     * are the changes made directly by the code that ran since then, such as an item placing its blocks, without the
     * changes that their side effects logged under them and without changes that were demoted.
     *
     * @param mark The mark made before the code ran
     * @return The block changes, empty if the transactions were processed since the mark
     */
    public List<ChangeBlock> blockChangesSince(final Mark mark) {
        final List<ChangeBlock> changes = new ArrayList<>();
        @Nullable GameTransaction<@NonNull ?> pointer;
        if (mark.last != null) {
            pointer = mark.last.next;
        } else {
            pointer = mark.effect == null ? this.head : mark.effect.head;
        }
        while (pointer != null) {
            if (pointer instanceof final ChangeBlock change && !change.isDemoted()) {
                changes.add(change);
            }
            pointer = pointer.next;
        }
        return changes;
    }

    /**
     * Where the next transaction at a depth goes: after the last transaction logged at that depth when the mark was
     * made, or at the head of the depth if nothing was logged there yet.
     *
     * @param effect The side effect that was running, or null at the top level
     * @param last The last transaction logged at that depth, if any
     */
    public record Mark(@Nullable ResultingTransactionBySideEffect effect, @Nullable GameTransaction<@NonNull ?> last) {}

    @SuppressWarnings("DeprecatedIsStillUsed")
    @Deprecated
    @Override
    public @Nullable EffectTransactor logTransaction(final StatefulTransaction transaction) {
        if (transaction instanceof final ChangeBlock change) {
            this.latestChanges.put(new Position(change.original.world(), change.original.getBlockPos()), change);
        }
        // todo - abstract the rest of this out into StatefulTransaction
        if (this.head == null) {
            final GameTransaction<@NonNull ?> gameTransaction = transaction.recordState();
            this.head = gameTransaction;
            this.tail = gameTransaction;
            return null;
        }
        final Optional<TransactionFlow.AbsorbingFlowStep> absorbingFlowStep = transaction.parentAbsorber();
        if (absorbingFlowStep.isPresent()) {
            final TransactionFlow.AbsorbingFlowStep absorber = absorbingFlowStep.get();
            final Iterator<GameTransaction<@NonNull ?>> iterator = this.descendingIterator();
            while (iterator.hasNext()) {
                final GameTransaction<@NonNull ?> next = iterator.next();
                if (absorber.absorb(this.context, next)) {
                    return absorber.absorbChildren(this.context, next);
                }
            }
        }
        if (transaction.shouldHaveBeenAbsorbed()) {
            SpongeCommon.logger().warn("Logged transaction without event transaction!", new Exception(transaction.getClass().getName()));
        }
        // Finally, mark the transaction as recorded, does any setup handling with regards to capturing details
        // that otherwise would've been expensive to perform possibly later.
        final GameTransaction<@NonNull ?> gameTransaction = transaction.recordState();
        if (this.effect != null) {
            this.effect.addChild(this.context, gameTransaction);
        } else {
            gameTransaction.previous = this.tail;
            if (this.tail != null) {
                this.tail.next = gameTransaction;
            }
            this.tail = gameTransaction;
        }
        // Vanilla drops some blocks before it removes them, such as a rail that lost its support or a torch that water
        // washes away, so the drops are logged first, right beside the removal
        if (transaction instanceof final ChangeBlock change
            && gameTransaction.previous instanceof final PrepareBlockDropsTransaction drops
            && change.removes(drops)
        ) {
            gameTransaction.takeSideEffectsFrom(drops);
        }
        return null;
    }

    public void clear() {
        this.head = null;
        this.tail = null;
        this.effect = null;
        this.latestChanges.clear();
        this.captureOriginals.clear();
    }

    /**
     * Keeps a block as it is before a write that a platform capture makes, such as a mod simulating changes with
     * Forge's block snapshots or restoring the ones it captured, unless an earlier write under a capture kept it
     * already. Those writes are left to the mod and are not logged, but the first block change logged here at the
     * position afterwards restores to the world before the capture, and a position the capture left changed is logged
     * when the transactions are processed, so a plugin can still cancel everything the mod did.
     *
     * @param level The level that the block is in
     * @param pos The position of the block
     * @param state The block before the write
     * @param blockEntity The block entity before the write, if any
     * @param flag The flags of the write
     * @param limit The recursion limit of the write
     */
    public void keepCaptureOriginal(
        final ServerLevel level,
        final BlockPos pos,
        final BlockState state,
        final @Nullable BlockEntity blockEntity,
        final SpongeBlockChangeFlag flag,
        final int limit
    ) {
        this.captureOriginals.computeIfAbsent(new Position(((ServerWorld) level).key(), pos.immutable()), position -> {
            final WeakReference<ServerLevel> ref = new WeakReference<>(level);
            return TrackingUtil.createPooledSnapshot(
                state,
                position.pos(),
                flag,
                limit,
                blockEntity,
                () -> Objects.requireNonNull(ref.get(), "ServerWorld dereferenced"),
                Optional::empty,
                Optional::empty
            );
        });
    }

    @Override
    public @Nullable SpongeBlockSnapshot takeCaptureOriginal(final ResourceKey world, final BlockPos pos) {
        return this.captureOriginals.isEmpty() ? null : this.captureOriginals.remove(new Position(world, pos));
    }

    // A position that a platform capture left different from the world before it, which no change logged here took,
    // such as a capture its mod kept or a restore that missed a block, is logged as a change from before the capture
    private void logCaptureLeftovers(final PhaseContext<@NonNull ?> context) {
        for (final SpongeBlockSnapshot original : List.copyOf(this.captureOriginals.values())) {
            final @Nullable ServerLevel level = original.getServerWorld().orElse(null);
            if (level == null) {
                continue;
            }
            final BlockPos pos = original.getBlockPos();
            final BlockState current = level.getBlockState(pos);
            if (current == original.nativeState()) {
                continue;
            }
            this.logBlockChange(
                context,
                level,
                pos,
                current,
                current,
                BlockChangeFlagManager.fromNativeInt(Block.UPDATE_ALL),
                Block.UPDATE_LIMIT,
                level.getChunkAt(pos).getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK)
            );
        }
        this.captureOriginals.clear();
    }

    @Override
    public @Nullable ChangeBlock latestChange(final ResourceKey world, final BlockPos pos) {
        return this.latestChanges.get(new Position(world, pos));
    }

    @SuppressWarnings("unchecked")
    public boolean processTransactions(final PhaseContext<@NonNull ?> context) {
        this.logCaptureLeftovers(context);
        // Only kept blocks were captured, and the platform capture restored them all, so nothing was cancelled
        if (this.head == null) {
            return true;
        }
        final ImmutableMultimap.Builder<TransactionType, ? extends Event> builder = ImmutableMultimap.builder();
        final ImmutableList<EventByTransaction<@NonNull ?>> batched = TransactionalCaptureSupplier.batchTransactions(
            this.head, null, context, builder
        );
        boolean cancelledAny = false;
        for (final EventByTransaction<@NonNull ?> eventWithTransactions : batched) {
            final Event event = eventWithTransactions.event();
            final boolean parentOrDeciderCancelled = eventWithTransactions.isParentOrDeciderCancelled();
            // Only a cancellation so far can have cancelled what caused these
            if (cancelledAny && !parentOrDeciderCancelled) {
                eventWithTransactions.transactions().forEach(GameTransaction::cancelIfCauseCancelled);
            }
            if (parentOrDeciderCancelled || eventWithTransactions.transactions().stream().allMatch(transaction -> transaction.cancelled)) {
                cancelledAny = true;
                eventWithTransactions.markCancelled();
                continue;
            }
            Sponge.eventManager().post(event);
            if (event instanceof Cancellable
                && ((Cancellable) event).isCancelled()
                && eventWithTransactions.decider().isEventCancellable()
            ) {
                eventWithTransactions.markCancelled();
                cancelledAny = true;
            }
            if (((GameTransaction) eventWithTransactions.decider()).markCancelledTransactions(event, eventWithTransactions.transactions())) {
                cancelledAny = true;
            }
            for (final GameTransaction<@NonNull ?> transaction : eventWithTransactions.transactions()) {
                if (transaction.cancelled) {
                    ((GameTransaction) transaction).markEventAsCancelledIfNecessary(eventWithTransactions.event());
                }
                if (!transaction.cancelled) {
                    ((GameTransaction) transaction).postProcessEvent(context, event);
                }
            }
        }
        if (cancelledAny) {
            for (final EventByTransaction<@NonNull ?> eventByTransaction : batched.reverse()) {
                if (eventByTransaction.decider().cancelled) {
                    ((GameTransaction) eventByTransaction.decider()).markEventAsCancelledIfNecessary(eventByTransaction.event());
                }
                for (final GameTransaction<@NonNull ?> gameTransaction : eventByTransaction.transactions().reverse()) {
                    if (gameTransaction.cancelled) {
                        ((GameTransaction) gameTransaction).restore(context, eventByTransaction.event());
                    }
                }
            }
        }
        builder.build().asMap()
            .forEach((transactionType, events) -> transactionType.createAndProcessPostEvents(context, events));
        return !cancelledAny;
    }

    @SuppressWarnings("unchecked")
    static ImmutableList<EventByTransaction<@NonNull ?>> batchTransactions(
        final GameTransaction head,
        @Nullable final GameTransaction parent,
        final PhaseContext<@NonNull ?> context,
        final ImmutableMultimap.Builder<TransactionType, ? extends Event> transactionPostEventBuilder
    ) {
        final ImmutableList.Builder<EventByTransaction<@NonNull ?>> builder = ImmutableList.builder();
        @Nullable GameTransaction pointer = head;
        ImmutableList.Builder<GameTransaction> accumilator = ImmutableList.builder();
        @MonotonicNonNull GameTransaction batchDecider = null;
        while (pointer != null) {
            if (batchDecider == null) {
                batchDecider = pointer;
            }
            if (batchDecider.shouldBuildEventAndRestartBatch(pointer, context)) {
                final ImmutableList<GameTransaction> transactions = accumilator.build();
                accumilator = ImmutableList.builder();
                TransactionalCaptureSupplier.generateEventForTransaction(
                    batchDecider,
                    parent,
                    context,
                    builder,
                    (ImmutableList) transactions,
                    transactionPostEventBuilder
                );
                // accumilator.add(pointer);
                batchDecider = pointer;
                continue;
            } else if (pointer.hasAnyPrimaryChildrenTransactions() || pointer.isUnbatchable() || pointer.next == null) {
                accumilator.add(pointer);
                final ImmutableList<GameTransaction> transactions = accumilator.build();
                accumilator = ImmutableList.builder();
                batchDecider = pointer.next;
                TransactionalCaptureSupplier.generateEventForTransaction(
                    pointer,
                    parent,
                    context,
                    builder,
                    (ImmutableList) transactions,
                    transactionPostEventBuilder
                );
            } else {
                accumilator.add(pointer);
            }
            pointer = pointer.next;
        }
        final ImmutableList<GameTransaction> remaining = accumilator.build();
        if (!remaining.isEmpty()) {
            TransactionalCaptureSupplier.generateEventForTransaction(
                Objects.requireNonNull(batchDecider, "BatchDeciding Transaction was null"),
                parent,
                context,
                builder,
                (ImmutableList) remaining,
                transactionPostEventBuilder
            );
        }
        return builder.build();
    }

    @SuppressWarnings("unchecked")
    private static <E extends Event & Cancellable> void generateEventForTransaction(
        final @NonNull GameTransaction<E> pointer,
        final @Nullable GameTransaction<@NonNull ?> parent,
        final PhaseContext<@NonNull ?> context,
        final ImmutableList.Builder<EventByTransaction<@NonNull ?>> builder,
        final ImmutableList<GameTransaction<E>> transactions,
        final ImmutableMultimap.Builder<TransactionType, ? extends Event> transactionPostEventBuilder
    ) {
        final Optional<BiConsumer<PhaseContext<@NonNull ?>, CauseStackManager.StackFrame>> frameMutator = pointer.getFrameMutator(parent);
        final PhaseTracker instance = PhaseTracker.getInstance();
        try (
            final CauseStackManager.StackFrame frame = frameMutator
                .map(mutator -> {
                    final CauseStackManager.StackFrame transactionFrame = instance.pushCauseFrame();
                    mutator.accept(context, transactionFrame);
                    return transactionFrame;
                })
                .orElseGet(instance::pushCauseFrame)
        ) {
            final Optional<E> generatedEvent = pointer.generateEvent(context, parent, transactions, instance.currentCause());
            generatedEvent
                // It's not guaranteed that a transaction has a valid world or some other artifact,
                // and in those cases, we don't want to treat the transaction as being "cancellable"
                .ifPresent(e -> {
                    final EventByTransaction<E> element = new EventByTransaction<>(e, transactions, parent, pointer);
                    builder.add(element);
                    ((ImmutableMultimap.Builder) transactionPostEventBuilder).put(pointer.getTransactionType(), e);

                });

            for (final GameTransaction<E> transaction : transactions) {
                if (transaction.sideEffects == null || transaction.sideEffects.isEmpty()) {
                    continue;
                }
                generatedEvent.ifPresent(frame::pushCause);
                for (final ResultingTransactionBySideEffect sideEffect : transaction.sideEffects) {
                    if (sideEffect.head == null) {
                        continue;
                    }
                    // Each side effect is judged against the transaction that caused it, not the batch decider
                    builder.addAll(TransactionalCaptureSupplier.batchTransactions(
                        sideEffect.head,
                        transaction,
                        context,
                        transactionPostEventBuilder
                    ));
                }
            }
        }
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(this.head);
    }

    @Override
    public boolean equals(final @Nullable Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj == null || this.getClass() != obj.getClass()) {
            return false;
        }
        final TransactionalCaptureSupplier other = (TransactionalCaptureSupplier) obj;
        return Objects.equals(this.head, other.head);
    }

    @Override
    public String toString() {
        return new StringJoiner(", ", TransactionalCaptureSupplier.class.getSimpleName() + "[", "]")
            .add("tail=" + this.tail)
            .add("head=" + this.head)
            .add("effect=" + this.effect)
            .toString();
    }

    public void reset() {
        this.latestChanges.clear();
        this.captureOriginals.clear();
        if (this.head != null) {
            this.head = null;
            this.tail = null;
        }
        if (this.effect != null) {
            this.effect = null;
        }
    }

    @Override
    public Iterator<GameTransaction<@NonNull ?>> iterator() {
        return this.head != null ? new DeepIterator(this.head) : Collections.emptyIterator();
    }

    @Override
    public Spliterator<GameTransaction<@NonNull ?>> spliterator() {
        return Spliterators.spliteratorUnknownSize(this.iterator(), Spliterator.ORDERED | Spliterator.NONNULL);
    }

    public Iterator<GameTransaction<@NonNull ?>> descendingIterator() {
        return this.tail != null ? new ReverseDeepIterator(this.tail) : Collections.emptyIterator();
    }

}
