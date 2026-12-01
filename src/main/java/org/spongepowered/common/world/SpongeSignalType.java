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

import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.registry.RegistryTypes;
import org.spongepowered.api.world.SignalType;

public class SpongeSignalType implements SignalType {

    public static final SignalType DIRECT = new SpongeSignalType();

    public static final SignalType INDIRECT = new SpongeSignalType();

    public static final SignalType COMPOSITE = new SpongeSignalType();

    public static final SignalType ANALOG = new SpongeSignalType();

    /**
     * Creates the exception for a signal type that we don't support, such as one a plugin made. A type like that has
     * no registry key, so we name it by its string form instead.
     */
    public static IllegalArgumentException unsupported(final SignalType type) {
        return new IllegalArgumentException(
            "Unsupported signal type: "
                + type.findKey(RegistryTypes.SIGNAL_TYPE).map(ResourceKey::asString).orElseGet(type::toString)
        );
    }

    private SpongeSignalType() {
    }
}
