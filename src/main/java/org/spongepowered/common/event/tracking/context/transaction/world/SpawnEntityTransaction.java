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
package org.spongepowered.common.event.tracking.context.transaction.world;

import com.google.common.collect.ImmutableList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.checkerframework.framework.qual.DefaultQualifier;
import org.spongepowered.api.entity.living.player.server.ServerPlayer;
import org.spongepowered.api.event.Cause;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.cause.entity.SpawnType;
import org.spongepowered.api.event.entity.SpawnEntityEvent;
import org.spongepowered.common.bridge.CreatorTrackedBridge;
import org.spongepowered.common.entity.PlayerTracker;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.context.transaction.GameTransaction;
import org.spongepowered.common.event.tracking.context.transaction.block.ChangeBlock;
import org.spongepowered.common.event.tracking.context.transaction.type.TransactionTypes;
import org.spongepowered.common.util.PrettyPrinter;

import java.util.List;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@DefaultQualifier(NonNull.class)
public final class SpawnEntityTransaction extends WorldBasedTransaction<SpawnEntityEvent> {

    public final Entity entityToSpawn;
    final Supplier<SpawnType> deducedSpawnType;
    // The block changes that the entity was spawned along with and cannot stay without
    private List<ChangeBlock> causes = List.of();

    public SpawnEntityTransaction(
        final Supplier<ServerLevel> worldSupplier, final Entity entityToSpawn,
        final Supplier<SpawnType> deducedSpawnType
    ) {
        super(TransactionTypes.SPAWN_ENTITY.get(), ((org.spongepowered.api.world.server.ServerWorld) worldSupplier.get()).key());
        this.entityToSpawn = entityToSpawn;
        this.deducedSpawnType = deducedSpawnType;
    }

    /**
     * Makes this spawn depend on block changes that the same code made, as the fish of a bucket of fish depends on the
     * water of that bucket. Once a plugin has rolled all of them back, the spawn is cancelled before its event is
     * thrown.
     *
     * @param causes The block changes that the entity cannot stay without
     */
    public void dependOn(final List<ChangeBlock> causes) {
        this.causes = causes;
    }

    @Override
    public Optional<BiConsumer<PhaseContext<@NonNull ?>, CauseStackManager.StackFrame>> getFrameMutator(
        final @Nullable GameTransaction<@NonNull ?> parent
    ) {
        return Optional.of((context, frame) -> {
            if (parent instanceof ChangeBlock) {
                frame.pushCause(((ChangeBlock) parent).original);
                frame.addContext(EventContextKeys.BLOCK_TARGET, ((ChangeBlock) parent).original);
            }
            frame.addContext(EventContextKeys.SPAWN_TYPE, this.deducedSpawnType);
        });
    }

    @Override
    public void addToPrinter(final PrettyPrinter printer) {

    }

    @Override
    protected boolean shouldBuildEventAndRestartBatch(
        final GameTransaction<@NonNull ?> pointer, final PhaseContext<@NonNull ?> context
    ) {
        return super.shouldBuildEventAndRestartBatch(pointer, context)
            || this.deducedSpawnType != ((SpawnEntityTransaction) pointer).deducedSpawnType;
    }

    @Override
    public Optional<AbsorbingFlowStep> parentAbsorber() {
        return Optional.of((ctx, tx) -> tx.absorbSpawnEntity(ctx, this));
    }

    @Override
    public Optional<SpawnEntityEvent> generateEvent(
        final PhaseContext<@NonNull ?> context,
        final @Nullable GameTransaction<@NonNull ?> parent,
        final ImmutableList<GameTransaction<SpawnEntityEvent>> gameTransactions, final Cause currentCause
    ) {
        final List<Entity> collect = gameTransactions.stream()
            .map(transaction -> ((SpawnEntityTransaction) transaction).entityToSpawn)
            .collect(Collectors.toList());
        return Optional.of(context.createSpawnEvent(parent, collect, currentCause));
    }

    // Once every block change that the spawn depends on is rolled back, the entity has nothing left to be in. The
    // entity was added to the world when the spawn was logged, so it is removed again when the spawn is restored.
    @Override
    protected boolean cancelIfCauseCancelled() {
        if (this.cancelled || this.causes.isEmpty()) {
            return false;
        }
        for (final ChangeBlock cause : this.causes) {
            if (!cause.isCancelled()) {
                return false;
            }
        }
        this.markCancelled();
        return true;
    }

    @Override
    public void restore(final PhaseContext<@NonNull ?> context, final SpawnEntityEvent event) {
        this.entityToSpawn.remove(Entity.RemovalReason.DISCARDED);
    }

    @Override
    public boolean markCancelledTransactions(final SpawnEntityEvent event,
        final ImmutableList<? extends GameTransaction<SpawnEntityEvent>> gameTransactions) {
        boolean cancelledAny = false;

        for (final GameTransaction<SpawnEntityEvent> gameTransaction : gameTransactions) {
            if (!event.entities().contains(((SpawnEntityTransaction) gameTransaction).entityToSpawn)) {
                gameTransaction.markCancelled();
                cancelledAny = true;
            }
        }

        return cancelledAny;
    }

    @Override
    public void postProcessEvent(final PhaseContext<@NonNull ?> context, final SpawnEntityEvent event) {
        Stream.of(
            context.getNotifier(),
            context.getCreator(),
            context.getSource(ServerPlayer.class).map(ServerPlayer::uniqueId)
        )
            .filter(Optional::isPresent)
            .map(Optional::get)
            .findFirst()
            .ifPresent(creator -> event.entities().forEach(entity -> ((CreatorTrackedBridge) entity).tracker$setTrackedUUID(PlayerTracker.Type.CREATOR, creator)));
    }

    @Override
    public String toString() {
        return new StringJoiner(", ", SpawnEntityTransaction.class.getSimpleName() + "[", "]")
            .add("worldKey=" + this.worldKey)
            .add("entityToSpawn=" + this.entityToSpawn)
            .toString();
    }
}
