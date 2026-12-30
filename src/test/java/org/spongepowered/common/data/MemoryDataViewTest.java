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
package org.spongepowered.common.data;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

import java.util.List;

class MemoryDataViewTest {

    @Test
    void testArrayValuesCompareByContent() {
        final MemoryDataContainer first = new MemoryDataContainer();
        first.map.put("blocks", new int[] {1, 2, 3});
        first.set("version", 1);

        final MemoryDataContainer second = new MemoryDataContainer();
        second.set("version", 1);
        second.map.put("blocks", new int[] {1, 2, 3});

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());

        second.map.put("blocks", new int[] {1, 2, 4});
        assertNotEquals(first, second);
        second.map.put("blocks", new long[] {1, 2, 3});
        assertNotEquals(first, second);
    }

    @Test
    void testTrustedPlayerIdsCompareByContent() {
        final MemoryDataContainer first = new MemoryDataContainer();
        final MemoryDataContainer second = new MemoryDataContainer();
        first.map.put("Trusted", List.of(new int[] {1, 2, 3, 4}, new int[] {5, 6, 7, 8}));
        second.map.put("Trusted", List.of(new int[] {1, 2, 3, 4}, new int[] {5, 6, 7, 8}));

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());

        second.map.put("Trusted", List.of(new int[] {5, 6, 7, 8}, new int[] {1, 2, 3, 4}));
        assertNotEquals(first, second);
        second.map.put("Trusted", List.of(new int[] {1, 2, 3, 4}));
        assertNotEquals(first, second);
    }

    @Test
    void testNestedArraysInChildViews() {
        final MemoryDataContainer root = new MemoryDataContainer();
        final MemoryDataView first = (MemoryDataView) root.createView("one");
        final MemoryDataView second = (MemoryDataView) new MemoryDataContainer().createView("one");
        final MemoryDataView otherPath = (MemoryDataView) root.createView("two");
        first.map.put("data", new Object[] {new byte[] {1, 2}});
        second.map.put("data", new Object[] {new byte[] {1, 2}});
        otherPath.map.put("data", new Object[] {new byte[] {1, 2}});

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertNotEquals(first, otherPath);
    }
}
