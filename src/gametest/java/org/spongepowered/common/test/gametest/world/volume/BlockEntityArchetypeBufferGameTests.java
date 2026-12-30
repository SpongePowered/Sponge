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
package org.spongepowered.common.test.gametest.world.volume;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.api.block.BlockState;
import org.spongepowered.api.block.entity.BlockEntityArchetype;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.world.volume.buffer.archetype.SpongeArchetypeVolume;
import org.spongepowered.math.vector.Vector3i;

@GameTestGroup("volume")
public final class BlockEntityArchetypeBufferGameTests {

    /**
     * Setting a block into an archetype volume must drop any block entity archetype that was already stored at the
     * position, otherwise applying the volume to a world tries to place a block entity where the new block no longer
     * has one (#4222).
     */
    @GameTest(maxTicks = 20)
    public void setBlockClearsStaleBlockEntityArchetype(final GameTestHelper helper) {
        helper.setBlock(BlockPos.ZERO, Blocks.OAK_SIGN);
        final net.minecraft.world.level.block.entity.BlockEntity blockEntity =
            helper.getLevel().getBlockEntity(helper.absolutePos(BlockPos.ZERO));
        if (blockEntity == null) {
            helper.fail(Component.literal("Expected a block entity at the sign position"));
            return;
        }
        final BlockEntityArchetype archetype =
            ((org.spongepowered.api.block.entity.BlockEntity) blockEntity).createArchetype();

        final SpongeArchetypeVolume volume =
            new SpongeArchetypeVolume(Vector3i.ZERO, Vector3i.ONE, (ServerWorld) (Object) helper.getLevel());
        volume.setBlock(0, 0, 0, (BlockState) (Object) Blocks.OAK_SIGN.defaultBlockState());
        volume.addBlockEntity(0, 0, 0, archetype);
        GameTestAssertions.assertTrue(
            helper,
            volume.blockEntityArchetype(0, 0, 0).isPresent(),
            "Expected the archetype to be stored before the block is replaced"
        );

        final boolean changed = volume.setBlock(0, 0, 0, (BlockState) (Object) Blocks.AIR.defaultBlockState());
        GameTestAssertions.assertTrue(helper, changed, "setBlock should report that the block changed");
        GameTestAssertions.assertTrue(
            helper,
            volume.blockEntityArchetype(0, 0, 0).isEmpty(),
            "The stale block entity archetype must be removed when the block is replaced"
        );
        helper.succeed();
    }
}
