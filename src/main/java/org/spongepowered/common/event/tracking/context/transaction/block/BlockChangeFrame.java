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
import net.minecraft.world.level.chunk.LevelChunk;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.EffectTransactor;
import org.spongepowered.common.event.tracking.context.transaction.ResultingTransactionBySideEffect;
import org.spongepowered.common.event.tracking.context.transaction.effect.ProcessingSideEffect;
import org.spongepowered.common.world.SpongeBlockChangeFlag;

/**
 * One call of Level#setBlock on a server level while it runs: the state it asked for, the flags it was given and the
 * {@link ChangeBlock} that its chunk write was logged as. Level#setBlock opens a frame around its call to
 * LevelChunk#setBlockState, and the chunk claims the frame when the write is the one the frame asked for. The side
 * effects that vanilla runs after the write are then scoped with that change as their parent.
 *
 * <p>Every call has its own frame, and the tracker's slot goes back to the enclosing frame when the call returns.
 * Block changes nest whenever a side effect changes another block, or the same block again, so nothing about a change
 * is ever kept where a nested change could overwrite it.</p>
 */
public final class BlockChangeFrame {

    private final LevelChunk chunk;
    private final BlockPos pos;
    private final BlockState newState;
    private final SpongeBlockChangeFlag flag;
    private final int limit;
    private final @Nullable PhaseContext<@NonNull ?> recording;
    private final @Nullable ChangeBlock adoptable;
    private boolean claimed;
    private @Nullable ChangeBlock change;

    /**
     * Creates the frame of one Level#setBlock call.
     *
     * @param chunk The chunk that the block is written into
     * @param pos The position of the block
     * @param newState The state that the call sets
     * @param flag The flags of the call
     * @param limit The recursion limit of the call
     * @param recording The context that logs the change, or null when the change is not logged
     * @param adoptable A change that was logged ahead of this write and waits to be adopted, if any
     */
    public BlockChangeFrame(
        final LevelChunk chunk,
        final BlockPos pos,
        final BlockState newState,
        final SpongeBlockChangeFlag flag,
        final int limit,
        final @Nullable PhaseContext<@NonNull ?> recording,
        final @Nullable ChangeBlock adoptable
    ) {
        this.chunk = chunk;
        this.pos = pos.immutable();
        this.newState = newState;
        this.flag = flag;
        this.limit = limit;
        this.recording = recording;
        this.adoptable = adoptable;
    }

    /**
     * Claims the frame of the Level#setBlock call that a chunk write belongs to. A write only belongs to the innermost
     * open frame, and only if that frame asked for exactly this write and no write has claimed it yet. A mod that
     * writes into a chunk directly, even from a side effect of a frame, therefore never takes that frame over.
     *
     * @param tracker The tracker whose slot holds the open frame
     * @param chunk The chunk that is written into
     * @param pos The position that is written
     * @param state The state that is written
     * @return The claimed frame, or null if the write belongs to no frame
     */
    public static @Nullable BlockChangeFrame claim(
        final PhaseTracker tracker,
        final LevelChunk chunk,
        final BlockPos pos,
        final BlockState state
    ) {
        if (!tracker.onSidedThread()) {
            return null;
        }
        final @Nullable BlockChangeFrame frame = tracker.getBlockChangeFrame();
        if (frame == null
            || frame.claimed
            || frame.chunk != chunk
            || frame.newState != state
            || !frame.pos.equals(pos)
        ) {
            return null;
        }
        frame.claimed = true;
        return frame;
    }

    /**
     * Gets whether this frame logs its change, which is the case when the context it was opened in records block
     * changes.
     *
     * @return True if the change is logged
     */
    public boolean records() {
        return this.recording != null;
    }

    /**
     * Records that the chunk write replaced the old state. The change that was logged ahead of the write is adopted
     * when it is the one waiting for it, and a new change is logged otherwise.
     *
     * @param level The level that the block is in
     * @param oldState The state that the write replaced
     * @param existing The block entity that was there before the write
     */
    public void written(final ServerLevel level, final BlockState oldState, final @Nullable BlockEntity existing) {
        if (this.recording == null) {
            return;
        }
        if (this.adoptable != null && this.adoptable.adopt(oldState, this.newState)) {
            this.change = this.adoptable;
            return;
        }
        this.change = this.recording.getTransactor().logBlockChange(
            this.recording,
            level,
            this.pos,
            oldState,
            this.newState,
            this.flag,
            this.limit,
            existing
        );
    }

    /**
     * Opens a new side effect of the logged change, so that everything logged while it runs becomes its child.
     * Nothing is opened when no change was logged, and closing a null transactor in a try-with-resources is a no-op.
     *
     * @param label The side effect that is about to run
     * @return The transactor to close once the side effect has run, or null
     */
    public @Nullable EffectTransactor scope(final ProcessingSideEffect label) {
        if (this.change == null || this.recording == null) {
            return null;
        }
        return this.recording.getTransactor().pushEffect(new ResultingTransactionBySideEffect(label), this.change);
    }

    /**
     * Opens the side effect of the logged change like {@link #scope(ProcessingSideEffect)}, but resumes the change's
     * last side effect when it has the same label. Vanilla makes some side effects with several calls in a row.
     *
     * @param label The side effect that is about to run
     * @return The transactor to close once the side effect has run, or null
     */
    public @Nullable EffectTransactor resume(final ProcessingSideEffect label) {
        if (this.change == null || this.recording == null) {
            return null;
        }
        return this.recording.getTransactor().pushOrResumeEffect(label, this.change);
    }

    /**
     * Gets whether this frame belongs to the Level#setBlock call that sets the state at the position.
     *
     * @param pos The position of the call
     * @param state The state that the call sets
     * @return True if this frame was opened for that call
     */
    public boolean isFor(final BlockPos pos, final BlockState state) {
        return this.newState == state && this.pos.equals(pos);
    }

    /**
     * Gets the flags of the Level#setBlock call.
     *
     * @return The flags
     */
    public SpongeBlockChangeFlag flag() {
        return this.flag;
    }
}
