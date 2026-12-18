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
package org.spongepowered.neoforge.mixin.core.neoforge.registries;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.registries.RegistryManager;
import org.spongepowered.api.Sponge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.entity.SpongeEntityTypes;
import org.spongepowered.common.launch.Launch;
import org.spongepowered.common.launch.Lifecycle;
import org.spongepowered.common.network.channel.SpongeChannelManager;
import org.spongepowered.common.network.packet.SpongePacketHandler;

@SuppressWarnings("UnstableApiUsage")
@Mixin(RegistryManager.class)
public class RegistryManagerMixin_Neo {

    @Inject(method = "postRegisterEvent", at = @At("TAIL"))
    private static void neo$registerSpongeTypesLast(
        final Registry<? extends Registry<?>> rootRegistry,
        final Identifier registryName,
        final CallbackInfo ci
    ) {
        if (rootRegistry == BuiltInRegistries.REGISTRY && Registries.ENTITY_TYPE.identifier().equals(registryName)) {
            SpongeEntityTypes.register(BuiltInRegistries.ENTITY_TYPE);
        }
    }

    @Inject(method = "postRegisterEvents", at = @At("HEAD"))
    private void neo$onRegisterEvents(final CallbackInfo ci) {
        final Lifecycle lifecycle = Launch.instance().lifecycle();
        lifecycle.callConstructEvent();
        lifecycle.callRegisterFactoryEvent();
        lifecycle.callRegisterBuilderEvent();
        lifecycle.callRegisterChannelEvent();
        lifecycle.establishGameServices();
        lifecycle.establishDataKeyListeners();

        SpongePacketHandler.init((SpongeChannelManager) Sponge.channelManager());

        lifecycle.establishDataProviders();
        lifecycle.callRegisterDataEvent();
        lifecycle.establishEarlyGlobalRegistries();

        Launch.instance().lifecycle().establishGlobalRegistries();
    }

    // The registries are frozen by now, as GameData#freezeData had them before
    @Inject(method = "runPostRegistrationTasks", at = @At("TAIL"))
    private static void neo$onFreezeData(final CallbackInfo ci) {
        Launch.instance().lifecycle().endEstablishGlobalRegistries();
    }
}
