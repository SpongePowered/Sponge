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
package org.spongepowered.common.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.MagmaBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

/**
 * Checks the method scans against the classes of the running platform, so that a renamed or retyped vanilla method,
 * or a class loader that does not serve class bytes, shows up as a failure instead of a scan that silently answers
 * the same for every class.
 */
public final class ReflectionUtilTest {

    @Test
    void entityInsideIsFoundOnAVanillaOverride() {
        assertTrue(ReflectionUtil.isEntityInsideDeclared(CactusBlock.class));
    }

    @Test
    void entityInsideIsFoundOnASuperclassOverride() {
        assertTrue(ReflectionUtil.isEntityInsideDeclared(InheritedCactusBlock.class));
    }

    @Test
    void entityInsideIsNotFoundWithoutAnOverride() {
        assertFalse(ReflectionUtil.isEntityInsideDeclared(Block.class));
        assertFalse(ReflectionUtil.isEntityInsideDeclared(SlabBlock.class));
    }

    @Test
    void stepOnIsFoundOnAVanillaOverride() {
        assertTrue(ReflectionUtil.isStepOnDeclared(MagmaBlock.class));
    }

    @Test
    void stepOnIsNotFoundWithoutAnOverride() {
        assertFalse(ReflectionUtil.isStepOnDeclared(Block.class));
        assertFalse(ReflectionUtil.isStepOnDeclared(SlabBlock.class));
    }

    @Test
    void stepOnIsNotFoundForAnOverloadWithOtherParameters() {
        assertFalse(ReflectionUtil.isStepOnDeclared(OverloadedStepOnBlock.class));
    }

    @Test
    void playerTouchIsFoundOnVanillaOverrides() {
        assertTrue(ReflectionUtil.isPlayerTouchDeclared(ExperienceOrb.class));
        assertTrue(ReflectionUtil.isPlayerTouchDeclared(ItemEntity.class));
    }

    @Test
    void playerTouchIsNotFoundWithoutAnOverride() {
        assertFalse(ReflectionUtil.isPlayerTouchDeclared(Pig.class));
    }

    // Inherits the entityInside override of CactusBlock without declaring one
    static final class InheritedCactusBlock extends CactusBlock {

        InheritedCactusBlock(final Properties properties) {
            super(properties);
        }
    }

    // Declares a stepOn that does not override the one in Block
    static final class OverloadedStepOnBlock extends Block {

        OverloadedStepOnBlock(final Properties properties) {
            super(properties);
        }

        public void stepOn(final Level level, final BlockPos pos, final BlockState state) {
        }
    }
}
