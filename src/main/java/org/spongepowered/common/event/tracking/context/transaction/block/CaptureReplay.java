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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.common.block.SpongeBlockSnapshot;
import org.spongepowered.common.bridge.world.level.LevelBridge;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.TransactionalCaptureSupplier;
import org.spongepowered.common.event.tracking.phase.block.GrowablePhaseContext;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The replay of the block changes that Forge or NeoForge captured around the use of an item. Both platforms hold the
 * side effects of those changes back until their place event has passed. They then run onPlace and
 * Level#markAndNotifyBlock for each captured block, or restore the blocks when the event was cancelled.
 *
 * <p>Sponge leaves the capture to the platform and keeps each block as it was before the capture, see
 * {@link TransactionalCaptureSupplier#keepCaptureOriginal}. A change is logged here when the platform replays it, from
 * the block that was kept, so that the side effects of the replay become its children. A change that the platform
 * restores is never replayed, so it is never logged.</p>
 *
 * <p>Some blocks update their neighbors themselves while they are placed, as a bed does from its foot. Such an update
 * is delivered under the capture and kept, see {@link TransactionalCaptureSupplier#logNeighborNotification}. It becomes
 * a child of the change of its block when that change is logged here.</p>
 *
 * <p>The blocks that bone meal grew under the capture were kept by the phase of that growth, which ended before the
 * replay. They are logged in a new phase of the same growth, which stays open until the replay ends.</p>
 */
public final class CaptureReplay {

    private final @Nullable PhaseContext<@NonNull ?> context;
    // The frame of each change that was logged, since the platform can replay a position more than once
    private final Map<BlockPos, BlockChangeFrame> frames = new HashMap<>();
    private GrowablePhaseContext.@Nullable Deferred growth;
    private @Nullable GrowablePhaseContext growing;

    /**
     * Creates the replay for one use of an item, before the platform turns its capture on.
     *
     * @param level The level that the item is used in
     */
    public CaptureReplay(final Level level) {
        if (((LevelBridge) level).bridge$isFake() || !PhaseTracker.getWorldInstance(level).onSidedThread()) {
            this.context = null;
            return;
        }
        final PhaseContext<@NonNull ?> context = PhaseTracker.getWorldInstance(level).getPhaseContext();
        this.context = context.recordsBlockChanges() ? context : null;
    }

    /**
     * Logs the change of a captured block that the platform is about to replay, and opens its frame. The side effects
     * that the replay runs are scoped with that frame, as they are for a change that is not captured.
     *
     * <p>Nothing is logged for a position where no block was kept, such as a block that was captured in a phase that
     * logs no block changes, or for a block that is the same as before the capture. A position that is replayed again
     * gets the frame of its first replay.</p>
     *
     * @param level The level that the block is in
     * @param pos The position of the block
     * @param state The block that the capture left there
     * @return The frame of the logged change, or null if nothing is logged for the position
     */
    public @Nullable BlockChangeFrame change(final ServerLevel level, final BlockPos pos, final BlockState state) {
        if (this.context == null) {
            return null;
        }
        final @Nullable BlockChangeFrame replayed = this.frames.get(pos);
        if (replayed != null) {
            return replayed;
        }
        final ResourceKey world = ((ServerWorld) level).key();
        final TransactionalCaptureSupplier kept = this.context.getTransactor();
        final @Nullable SpongeBlockSnapshot original = kept.captureOriginal(world, pos);
        if (original == null) {
            return null;
        }
        if (original.nativeState() == state) {
            kept.takeCaptureOriginal(world, pos);
            return null;
        }
        final GrowablePhaseContext.@Nullable Deferred growth = kept.captureGrowth(world, pos);
        if (growth != this.growth) {
            this.endGrowth();
            this.growth = growth;
            this.growing = growth == null ? null : growth.resume(PhaseTracker.getWorldInstance(level));
        }
        if (this.growing != null) {
            kept.handCaptureOriginal(world, pos, this.growing.getTransactor());
        }
        final BlockChangeFrame frame = new BlockChangeFrame(
            level.getChunkAt(pos),
            pos,
            state,
            original.getChangeFlag(),
            Block.UPDATE_LIMIT,
            this.growing == null ? this.context : this.growing,
            null
        );
        // The capture's write is long done, so the block that this change replaces in the world is the captured one
        frame.written(level, state, null);
        final @Nullable ChangeBlock change = (this.growing == null ? this.context : this.growing).getTransactor()
            .latestChange(world, pos);
        if (change != null) {
            kept.attachCaptureNotifications(world, pos, change);
        }
        this.frames.put(pos.immutable(), frame);
        return frame;
    }

    /**
     * Ends the replay once the platform's hook around the item's use returns. What happened in the world while the
     * platform captured, and is still there, is logged behind the replayed changes: the block ticks that were scheduled
     * and still have their block, and the neighbor notifications that were delivered and belong to no replayed change.
     * When the platform replayed nothing, a notification is only logged if it left something behind.
     *
     * <p>The platform neither replays nor restores what it captured for a use that did not succeed, so a block that
     * such a use changed stays without its side effects. It is logged here, as a change of the item's use.</p>
     *
     * @param replayed Whether the platform replayed its capture, which it does for a use that was not cancelled
     */
    public void end(final boolean replayed) {
        if (this.context == null) {
            return;
        }
        this.context.getTransactor().logCaptureTicks(this.growing == null ? this.context : this.growing);
        this.context.getTransactor().logCaptureNotifications(replayed);
        this.endGrowth();
        this.context.getTransactor().logCaptureLeftovers(this.context);
    }

    // Closes the growing phase that the replayed blocks of a growth were logged in, which throws their events. The
    // changes are kept for the phase of the item's use, since they resulted from that use.
    private void endGrowth() {
        if (this.growing != null) {
            final List<ChangeBlock> grown = this.growing.getTransactor().blockChangesSince(
                new TransactionalCaptureSupplier.Mark(null, null, 0)
            );
            this.growing.close();
            this.growing = null;
            this.growth = null;
            this.frames.clear();
            this.context.getTransactor().keepGrowth(grown);
        }
    }
}
