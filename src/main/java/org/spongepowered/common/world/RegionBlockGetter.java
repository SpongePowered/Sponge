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
package org.spongepowered.common.world;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.world.volume.game.Region;

import java.util.Objects;

/**
 * A view of a {@link Region} that vanilla's blocks can read their surroundings from. We build it from the Region API
 * alone, so a Region that is not a Minecraft level can still answer redstone queries the way vanilla does.
 *
 * <p>Positions outside the region read as air. Sponge's block states and block entities are Minecraft's own, so we use
 * the objects the region returns as they are.</p>
 */
public final class RegionBlockGetter implements BlockGetter {

    private final Region<?> region;

    public RegionBlockGetter(final Region<?> region) {
        this.region = Objects.requireNonNull(region, "region");
    }

    @Override
    public BlockState getBlockState(final BlockPos pos) {
        if (!this.region.contains(pos.getX(), pos.getY(), pos.getZ())) {
            return Blocks.AIR.defaultBlockState();
        }
        return (BlockState) (Object) this.region.block(pos.getX(), pos.getY(), pos.getZ());
    }

    @Override
    public @Nullable BlockEntity getBlockEntity(final BlockPos pos) {
        if (!this.region.contains(pos.getX(), pos.getY(), pos.getZ())) {
            return null;
        }
        return this.region.blockEntity(pos.getX(), pos.getY(), pos.getZ())
            .filter(BlockEntity.class::isInstance)
            .map(BlockEntity.class::cast)
            .orElse(null);
    }

    @Override
    public FluidState getFluidState(final BlockPos pos) {
        return this.getBlockState(pos).getFluidState();
    }

    @Override
    public int getHeight() {
        return this.region.max().y() - this.region.min().y() + 1;
    }

    @Override
    public int getMinBuildHeight() {
        return this.region.min().y();
    }

    @Override
    public String toString() {
        return "RegionBlockGetter{" + this.region + "}";
    }
}
