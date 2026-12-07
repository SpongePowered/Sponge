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
package org.spongepowered.common.event.tracking.phase.block;


import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.api.item.inventory.ItemStackSnapshot;
import org.spongepowered.api.world.BlockChangeFlags;
import org.spongepowered.common.block.SpongeBlockSnapshot;
import org.spongepowered.common.bridge.world.level.chunk.LevelChunkBridge;
import org.spongepowered.common.event.tracking.IPhaseState;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.item.util.ItemStackUtil;
import org.spongepowered.common.util.Preconditions;
import org.spongepowered.common.util.VecHelper;

public class GrowablePhaseContext extends PhaseContext<GrowablePhaseContext> {

    protected PhaseContext<?> priorContext;
    ItemStackSnapshot usedItem;
    Level world;
    BlockState blockState;
    BlockPos pos;
    SpongeBlockSnapshot snapshot;

    protected GrowablePhaseContext(final IPhaseState<GrowablePhaseContext> state, final PhaseTracker tracker) {
        super(state, tracker);
    }

    public GrowablePhaseContext provideItem(final ItemStack stack) {
        this.usedItem = ItemStackUtil.snapshotOf(stack);
        return this;
    }

    public GrowablePhaseContext world(final Level worldIn) {
        this.world = worldIn;
        return this;
    }

    public GrowablePhaseContext block(final BlockState blockState) {
        this.blockState = blockState;
        return this;
    }

    public GrowablePhaseContext pos(final BlockPos pos) {
        this.pos = pos;
        return this;
    }

    @Override
    public GrowablePhaseContext buildAndSwitch() {
        Preconditions.checkState(this.pos != null, "BlockPos is null");
        Preconditions.checkState(this.blockState != null, "BlockState is null");
        if (this.usedItem == null) {
            this.usedItem = ItemStackSnapshot.empty(); // No used item when growing naturally
        }
        Preconditions.checkState(this.world != null, "World is null");
        this.priorContext = this.createdTracker.getPhaseContext();
        Preconditions.checkState(this.priorContext != null, "Prior context is null");
        // The growth belongs to whoever the prior context attributes it to, or else to whoever placed what is growing
        if (!this.priorContext.applyOwnerIfAvailable(this::creator)) {
            this.creator(() -> ((LevelChunkBridge) this.world.getChunkAt(this.pos)).bridge$getBlockCreatorUUID(this.pos));
        }
        this.priorContext.applyNotifierIfAvailable(this::notifier);
        final SpongeBlockSnapshot.BuilderImpl builder = SpongeBlockSnapshot.BuilderImpl.pooled()
                .world(((ServerLevel) this.world))
                .position(VecHelper.toVector3i(this.pos))
                .blockState(this.blockState)
                .flag(BlockChangeFlags.NONE.withPhysics(true).withUpdateNeighbors(true).withNotifyObservers(true));
        this.applyOwnerIfAvailable(builder::creator);
        this.applyNotifierIfAvailable(builder::notifier);
        this.snapshot = builder.build();
        return super.buildAndSwitch();
    }

    /**
     * Gets what this growth is about, so that it can be resumed for the blocks that it grew under a platform capture
     * once the platform replays them.
     *
     * @return What this growth is about
     */
    public Deferred defer() {
        return new Deferred(this.usedItem, this.world, this.blockState, this.pos);
    }

    /**
     * What a growth is about: the item that was used on the growing block, if any, and that block. Forge and NeoForge
     * capture the blocks that bone meal grows inside an item's use, and only run their side effects once their place
     * event has passed, which is after the phase of the growth has ended. The grown blocks are kept with this until
     * then, and are logged in a new phase of the same growth.
     *
     * @param usedItem The item that was used on the growing block, empty when it grew by itself
     * @param world The level that the growing block is in
     * @param blockState The growing block
     * @param pos The position of the growing block
     */
    public record Deferred(ItemStackSnapshot usedItem, Level world, BlockState blockState, BlockPos pos) {

        /**
         * Enters a new growing phase for the same growth.
         *
         * @param tracker The tracker to enter the phase on
         * @return The context of the phase, which the caller must close
         */
        public GrowablePhaseContext resume(final PhaseTracker tracker) {
            final GrowablePhaseContext context = BlockPhase.State.GROWING.createPhaseContext(tracker)
                .world(this.world)
                .block(this.blockState)
                .pos(this.pos);
            context.usedItem = this.usedItem;
            return context.buildAndSwitch();
        }
    }

    @Override
    protected void reset() {
        super.reset();
        this.priorContext = null;
        this.usedItem = null;
        this.world = null;
        this.blockState = null;
        this.pos = null;
        this.snapshot = null;
    }

    @Override
    protected GrowablePhaseContext defensiveCopy(PhaseTracker tracker) {
        final GrowablePhaseContext newCopy = super.defensiveCopy(tracker);
        return newCopy;
    }
}
