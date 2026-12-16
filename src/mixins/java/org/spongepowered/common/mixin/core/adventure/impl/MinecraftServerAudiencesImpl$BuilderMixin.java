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

import net.kyori.adventure.platform.AudienceProvider;
import net.kyori.adventure.platform.modcommon.MinecraftServerAudiences;
import net.kyori.adventure.platform.modcommon.impl.server.MinecraftServerAudiencesImpl;
import net.kyori.adventure.text.renderer.ComponentRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.common.adventure.SpongeAdventure;

import java.util.function.Function;

@Mixin(MinecraftServerAudiencesImpl.Builder.class)
public abstract class MinecraftServerAudiencesImpl$BuilderMixin implements MinecraftServerAudiences.Builder {

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/kyori/adventure/platform/modcommon/impl/server/MinecraftServerAudiencesImpl$Builder;componentRenderer(Ljava/util/function/Function;Lnet/kyori/adventure/text/renderer/ComponentRenderer;)Lnet/kyori/adventure/platform/AudienceProvider$Builder;"))
    private AudienceProvider.Builder<?, ?> impl$useSpongeRendererByDefault(
        final MinecraftServerAudiencesImpl.Builder instance, final Function<?, ?> function, final ComponentRenderer<?> componentRenderer) {
        this.componentRenderer(SpongeAdventure.SPONGE_COMPONENT_RENDERER_PTR);
        return this;
    }
}
