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

import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.PressurePlateBlock;
import net.minecraft.world.level.block.SlabBlock;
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

    // PressurePlateBlock inherits the override of BasePressurePlateBlock. A subclass of a block in the test sources
    // would not do, since JUnit scans its inherited methods and Forge refuses the client classes they name on a server.
    @Test
    void entityInsideIsFoundOnASuperclassOverride() {
        assertTrue(ReflectionUtil.isEntityInsideDeclared(PressurePlateBlock.class));
    }

    @Test
    void entityInsideIsNotFoundWithoutAnOverride() {
        assertFalse(ReflectionUtil.isEntityInsideDeclared(Block.class));
        assertFalse(ReflectionUtil.isEntityInsideDeclared(SlabBlock.class));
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
}
