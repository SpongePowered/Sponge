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
package org.spongepowered.common.test.gametest.world;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.api.world.chunk.WorldChunk;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

/**
 * Covers {@link org.spongepowered.api.world.volume.block.BlockVolume#highestYAt(int, int)} on a
 * chunk volume, which must accept the same world coordinates as the other block volume methods.
 */
@GameTestGroup("volume")
public final class ChunkHighestYGameTests {

    @GameTest(maxTicks = 20)
    void highestYAtUsesWorldCoordinates(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final BlockPos origin = helper.absolutePos(BlockPos.ZERO);

        // Use a column whose world coordinates cannot also be valid chunk-local coordinates, so a
        // missing conversion cannot accidentally produce a valid heightmap index.
        int x = origin.getX() + 5;
        int z = origin.getZ() + 7;
        while (x >= 0 && x < 16) {
            x += 256;
        }
        while (z >= 0 && z < 16) {
            z += 256;
        }
        level.getChunk(x >> 4, z >> 4);

        final ServerWorld world = (ServerWorld) (Object) level;
        final WorldChunk chunk = world.chunk(x >> 4, 0, z >> 4);

        final int highest = chunk.highestYAt(x, z);
        GameTestAssertions.assertTrue(
            helper,
            highest >= level.getMinY(),
            "highestYAt(" + x + ", " + z + ") returned " + highest + ", below the world floor"
        );
        helper.succeed();
    }
}
