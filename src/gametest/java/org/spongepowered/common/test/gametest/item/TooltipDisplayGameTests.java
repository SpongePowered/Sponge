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
package org.spongepowered.common.test.gametest.item;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.TooltipDisplay;
import org.spongepowered.api.data.Keys;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

/**
 * {@link Keys#HIDE_TOOLTIP} only changes one field of the tooltip display component. We check that setting it
 * doesn't reset the other fields.
 */
@GameTestGroup("tooltip_display")
public final class TooltipDisplayGameTests {

    @GameTest(skyAccess = true)
    void hidingTooltipKeepsSplitLines(final GameTestHelper helper) {
        final boolean splitLines = !TooltipDisplay.DEFAULT.splitLines();
        final ItemStack stack = new ItemStack(Items.DIAMOND);
        stack.set(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(splitLines, false, TooltipDisplay.DEFAULT.hiddenComponents()));

        ((org.spongepowered.api.item.inventory.ItemStack) (Object) stack).offer(Keys.HIDE_TOOLTIP, true);

        final TooltipDisplay display = stack.get(DataComponents.TOOLTIP_DISPLAY);
        GameTestAssertions.assertTrue(helper, display.hideTooltip(), "The tooltip is not hidden");
        GameTestAssertions.assertValueEqual(helper, display.splitLines(), splitLines, "split lines after hiding the tooltip");
        helper.succeed();
    }
}
