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
package org.spongepowered.common.adventure;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.identity.Identity;
import net.kyori.adventure.pointer.Pointered;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.util.locale.Locales;

import java.util.Locale;

public final class SpongeRendererContext {
    private final Pointered pointered;

    private boolean localeUsed, audienceUsed;

    public SpongeRendererContext(final Pointered pointered) {
        this.pointered = pointered;
    }

    public Locale locale() {
        this.localeUsed = true;
        return this.pointered.getOrDefault(Identity.LOCALE, Locales.DEFAULT);
    }

    public @Nullable Audience audience() {
        if (this.pointered instanceof Audience audience) {
            this.audienceUsed = true;
            return audience;
        }
        return null;
    }

    public boolean localeUsed() {
        return this.localeUsed;
    }

    public boolean audienceUsed() {
        return this.audienceUsed;
    }
}
