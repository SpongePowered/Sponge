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
package org.spongepowered.common.mixin.api.world.volume.game;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.api.util.Direction;
import org.spongepowered.api.world.SignalType;
import org.spongepowered.api.world.volume.game.Region;
import org.spongepowered.api.world.volume.game.SignalAwareVolume;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.common.util.DirectionUtil;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.common.world.RegionBlockGetter;
import org.spongepowered.common.world.SpongeSignalType;
import org.spongepowered.math.vector.Vector3i;

import java.util.Objects;

/**
 * Default implementations of {@link SignalAwareVolume} for every {@link Region}. They keep Region backwards compatible
 * after it gained these methods in API 12.1, since a Region that a plugin built against an earlier API lacks them.
 *
 * <p>We work from what the Region API offers, which is its blocks, positions and directions, and we apply vanilla's
 * redstone rules to them. The API does not model what a block itself does with a signal, so we ask the block's
 * Minecraft state for that and let it read the region through a {@link RegionBlockGetter}.</p>
 *
 * <p>Every Region that Sponge creates is a LevelReader, and it uses the native implementation in LevelReaderMixin_API
 * because LevelReader is the more specific interface. Neither implementation may live on SignalGetter. SignalGetter
 * is not a Region, so a level would then inherit two unrelated defaults that fail when called.</p>
 *
 * <p>We drop this mixin in API 18, where every Region has to implement these methods itself.</p>
 */
@Mixin(value = Region.class, remap = false)
public interface RegionMixin_API extends SignalAwareVolume {

    @Override
    default boolean canConductSignal(final int x, final int y, final int z) {
        return this.impl$conducts(new Vector3i(x, y, z));
    }

    @Override
    default boolean canEmitSignal(final SignalType type, final int x, final int y, final int z) {
        Objects.requireNonNull(type, "type");
        final BlockState state = this.impl$state(new Vector3i(x, y, z));
        if (type == SpongeSignalType.ANALOG) {
            return state.hasAnalogOutputSignal();
        }
        if (type == SpongeSignalType.DIRECT
            || type == SpongeSignalType.INDIRECT
            || type == SpongeSignalType.COMPOSITE
        ) {
            return state.isSignalSource();
        }
        throw SpongeSignalType.unsupported(type);
    }

    @Override
    default int signalFrom(final SignalType type, final int x, final int y, final int z, final Direction direction) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(direction, "direction");
        final Vector3i position = new Vector3i(x, y, z);
        if (type == SpongeSignalType.ANALOG) {
            return this.impl$analogSignal(position);
        }
        if (!direction.isCardinal()) {
            throw new IllegalArgumentException("Direction must be cardinal: " + direction);
        }
        if (type == SpongeSignalType.DIRECT) {
            return this.impl$weakSignal(position, direction);
        }
        if (type == SpongeSignalType.INDIRECT) {
            return this.impl$strongSignal(position, direction);
        }
        if (type == SpongeSignalType.COMPOSITE) {
            return this.impl$signal(position, direction);
        }
        throw SpongeSignalType.unsupported(type);
    }

    @Override
    default int highestSignalAt(final SignalType type, final int x, final int y, final int z) {
        Objects.requireNonNull(type, "type");
        final Vector3i position = new Vector3i(x, y, z);
        if (type == SpongeSignalType.INDIRECT) {
            return this.impl$strongSignalTo(position);
        }
        if (type != SpongeSignalType.ANALOG && type != SpongeSignalType.DIRECT && type != SpongeSignalType.COMPOSITE) {
            throw SpongeSignalType.unsupported(type);
        }
        int highest = 0;
        for (final Direction toward : Direction.values()) {
            if (!toward.isCardinal()) {
                continue;
            }
            // The neighbour's signal travels the opposite way to reach this position.
            final Vector3i neighbour = position.add(toward.asBlockOffset());
            final int signal;
            if (type == SpongeSignalType.ANALOG) {
                signal = this.impl$analogSignal(neighbour);
            } else if (type == SpongeSignalType.DIRECT) {
                signal = this.impl$weakSignal(neighbour, toward.opposite());
            } else {
                signal = this.impl$signal(neighbour, toward.opposite());
            }
            highest = Math.max(highest, signal);
            if (highest >= 15) {
                return 15;
            }
        }
        return highest;
    }

    // Gets the Minecraft state of the block at the position. Positions outside the region hold only air.
    private BlockState impl$state(final Vector3i position) {
        final Region<?> region = (Region<?>) this;
        if (!region.contains(position)) {
            return Blocks.AIR.defaultBlockState();
        }
        return (BlockState) (Object) region.block(position);
    }

    // Checks whether the block at the position conducts a signal through to its neighbours.
    private boolean impl$conducts(final Vector3i position) {
        return this.impl$state(position).isRedstoneConductor(
            new RegionBlockGetter((Region<?>) this),
            VecHelper.toBlockPos(position)
        );
    }

    // Gets the signal that the block itself sends out in the direction.
    private int impl$weakSignal(final Vector3i position, final Direction out) {
        return this.impl$state(position).getSignal(
            new RegionBlockGetter((Region<?>) this),
            VecHelper.toBlockPos(position),
            DirectionUtil.getFor(out.opposite())
        );
    }

    // Gets the strong signal that the block sends out in the direction. A strong signal powers through a conductor.
    private int impl$strongSignal(final Vector3i position, final Direction out) {
        return this.impl$state(position).getDirectSignal(
            new RegionBlockGetter((Region<?>) this),
            VecHelper.toBlockPos(position),
            DirectionUtil.getFor(out.opposite())
        );
    }

    // Gets the strongest strong signal that the neighbours send to the position.
    private int impl$strongSignalTo(final Vector3i position) {
        int highest = 0;
        for (final Direction toward : Direction.values()) {
            if (!toward.isCardinal()) {
                continue;
            }
            highest = Math.max(
                highest,
                this.impl$strongSignal(position.add(toward.asBlockOffset()), toward.opposite())
            );
            if (highest >= 15) {
                return 15;
            }
        }
        return highest;
    }

    // Gets the signal that a neighbour receives from the block. A conductor also relays the strong signal around it.
    private int impl$signal(final Vector3i position, final Direction out) {
        final int own = this.impl$weakSignal(position, out);
        return this.impl$conducts(position)
            ? Math.max(own, this.impl$strongSignalTo(position))
            : own;
    }

    // Gets the analog signal at the position. Vanilla only computes it in a level, and this region is not one.
    private int impl$analogSignal(final Vector3i position) {
        if (!this.impl$state(position).hasAnalogOutputSignal()) {
            return 0;
        }
        throw new UnsupportedOperationException("Analog signal is only available in a world, not in " + this);
    }
}
