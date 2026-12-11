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
package org.spongepowered.common.test.gametest;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * The code of a test that runs inside the use of an item on a block, where the code of a mod's own item runs. A test
 * cannot register an item of its own, so the item use probe mixin runs the code from the head of an axe's use. It then
 * runs in the phase of the click and inside the platform's hook around the use. The listener of a platform event does
 * neither, because Sponge runs every such listener in a phase of its own.
 */
public final class ItemUseProbe {

    /**
     * The code that the next use of an axe on a block runs before the axe does anything. It runs once. A test sets it
     * right before its click and sets it back to null right after the click.
     */
    public static @Nullable Runnable insideAxeUse;

    private ItemUseProbe() {
    }
}
