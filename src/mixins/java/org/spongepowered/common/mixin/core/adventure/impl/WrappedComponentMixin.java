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
package org.spongepowered.common.mixin.core.adventure.impl;

import net.kyori.adventure.identity.Identity;
import net.kyori.adventure.platform.modcommon.impl.AdventureCommon;
import net.kyori.adventure.platform.modcommon.impl.NonWrappingComponentSerializer;
import net.kyori.adventure.platform.modcommon.impl.WrappedComponent;
import net.kyori.adventure.pointer.Pointered;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.renderer.ComponentRenderer;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.api.util.locale.Locales;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.common.adventure.SpongeAdventure;
import org.spongepowered.common.adventure.SpongeRendererContext;

import java.util.Locale;

@Mixin(WrappedComponent.class)
public class WrappedComponentMixin {
    private static final Object CONSTANT_CACHE_KEY = new Object();

    // @formatter:off
    @Shadow @Final private @Nullable ComponentRenderer<Pointered> renderer;
    @Shadow @Final private Component wrapped;
    @Shadow private @Nullable Object lastData;
    @Shadow private @Nullable WrappedComponent lastRendered;
    // @formatter:on

    /**
     * adventure-platform updates the cache key before rendering.
     * Sponge does it after, and only if necessary.
     */
    @Inject(method = "rendered", at = @At("HEAD"), cancellable = true)
    private void impl$spongeRendered(final Pointered ptr, final CallbackInfoReturnable<WrappedComponent> cir) {
        if (this.renderer != SpongeAdventure.SPONGE_COMPONENT_RENDERER_PTR) {
            return;
        }

        if (this.lastData == WrappedComponentMixin.CONSTANT_CACHE_KEY) {
            cir.setReturnValue(this.lastRendered);
            return;
        }

        final Locale locale = ptr.getOrDefault(Identity.LOCALE, Locales.DEFAULT);
        if (locale.equals(this.lastData)) {
            cir.setReturnValue(this.lastRendered);
            return;
        }

        final SpongeRendererContext context = new SpongeRendererContext(ptr);
        final Component component = SpongeAdventure.SPONGE_COMPONENT_RENDERER.render(this.wrapped, context);
        if (context.audienceUsed()) {
            // no cache
            cir.setReturnValue(AdventureCommon.HOOKS.createWrappedComponent(component, null, null, NonWrappingComponentSerializer.INSTANCE));
            return;
        }

        this.lastData = context.localeUsed() ? locale : CONSTANT_CACHE_KEY;
        this.lastRendered = AdventureCommon.HOOKS.createWrappedComponent(component, null, null, NonWrappingComponentSerializer.INSTANCE);
    }
}
