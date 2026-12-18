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
package org.spongepowered.neoforge.mixin.core.neoforge.network.configuration;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import it.unimi.dsi.fastutil.ints.Int2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectSortedMap;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.network.configuration.SyncRegistries;
import net.neoforged.neoforge.registries.RegistrySnapshot;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.neoforge.accessor.neoforge.registries.RegistrySnapshotAccessor_Neo;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

@Mixin(SyncRegistries.class)
public abstract class SyncRegistriesMixin_Neo {

    @Unique
    private static @Nullable Map<Identifier, RegistrySnapshot> neo$snapshotWithoutSpongeData;

    // The frozen snapshot is also what NeoForge reverts the registries of this side to, so clients are sent a copy
    @ModifyExpressionValue(
        method = "run",
        at = @At(
            value = "INVOKE",
            target = "Lnet/neoforged/neoforge/registries/RegistryManager;getFrozenSnapshot()Ljava/util/Map;"
        )
    )
    private Map<Identifier, RegistrySnapshot> neo$dontSendSpongeDataToClient(
        final Map<Identifier, RegistrySnapshot> frozenSnapshot
    ) {
        if (SyncRegistriesMixin_Neo.neo$snapshotWithoutSpongeData == null) {
            final Map<Identifier, RegistrySnapshot> snapshots = new HashMap<>();
            frozenSnapshot.forEach((registryName, snapshot) -> {
                final Int2ObjectSortedMap<Identifier> ids = new Int2ObjectRBTreeMap<>(snapshot.getIds());
                ids.values().removeIf(id -> id.getNamespace().equals("sponge"));
                snapshots.put(registryName, RegistrySnapshotAccessor_Neo.invoker$new(ids, snapshot.getAliases()));
            });
            SyncRegistriesMixin_Neo.neo$snapshotWithoutSpongeData = Collections.unmodifiableMap(snapshots);
        }
        return SyncRegistriesMixin_Neo.neo$snapshotWithoutSpongeData;
    }
}
