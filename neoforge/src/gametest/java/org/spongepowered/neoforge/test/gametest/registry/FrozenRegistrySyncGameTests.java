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
package org.spongepowered.neoforge.test.gametest.registry;

import io.netty.buffer.Unpooled;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.network.configuration.SyncRegistries;
import net.neoforged.neoforge.network.payload.FrozenRegistryPayload;
import net.neoforged.neoforge.registries.RegistryManager;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.util.HashMap;
import java.util.Map;

/**
 * Tests for NeoForge's registry sync, which tells a joining client the numeric id of every entry in the server's
 * synced registries. Sponge adds entries of its own to those registries, such as the human entity type. A client
 * without Sponge does not have them, so they are left out of what is sent. NeoForge sends the snapshot that it also
 * puts its own registries back to, and that one has to keep them.
 *
 * <p>Both tests compare against the registries of the running server, so neither depends on how the entries are
 * left out.</p>
 */
@GameTestGroup("frozen_registry_sync")
public final class FrozenRegistrySyncGameTests {

    // The payloads go through their codec, as on a connection, so the ids are the ones that a client reads. The
    // count shows that there are entries of Sponge to leave out.
    @GameTest(maxTicks = 1)
    void spongeEntriesAreNotSentToClients(final GameTestHelper helper) {
        final Map<Identifier, Map<Integer, Identifier>> sent = new HashMap<>();
        new SyncRegistries().run(payload -> {
            if (payload instanceof final FrozenRegistryPayload registry) {
                final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                FrozenRegistryPayload.STREAM_CODEC.encode(buf, registry);
                sent.put(registry.registryName(), FrozenRegistryPayload.STREAM_CODEC.decode(buf).snapshot().getIds());
            }
        });

        int spongeEntries = 0;
        int syncedRegistries = 0;
        for (final Registry<?> registry : BuiltInRegistries.REGISTRY) {
            if (!registry.doesSync()) {
                continue;
            }
            syncedRegistries++;
            final Map<Integer, Identifier> expected = new HashMap<>();
            for (final Identifier key : registry.keySet()) {
                if (key.getNamespace().equals("sponge")) {
                    spongeEntries++;
                } else {
                    expected.put(registry.getId(key), key);
                }
            }
            GameTestAssertions.assertValueEqual(
                helper,
                sent.get(registry.key().identifier()),
                expected,
                "entries of " + registry.key().identifier() + " that a client reads"
            );
        }
        GameTestAssertions.assertValueEqual(helper, sent.size(), syncedRegistries, "number of registries sent");
        GameTestAssertions.assertTrue(helper, spongeEntries > 0, "No synced registry has an entry of Sponge");
        helper.succeed();
    }

    // A sync is run first, so that leaving the entries out of what it sends cannot go unnoticed here
    @GameTest(maxTicks = 1)
    void serverKeepsSpongeEntriesInItsFrozenSnapshot(final GameTestHelper helper) {
        new SyncRegistries().run(payload -> {
        });

        RegistryManager.getFrozenSnapshot().forEach((name, snapshot) -> {
            final Registry<?> registry = BuiltInRegistries.REGISTRY.getValue(name);
            final Map<Integer, Identifier> expected = new HashMap<>();
            for (final Identifier key : registry.keySet()) {
                expected.put(registry.getId(key), key);
            }
            GameTestAssertions.assertValueEqual(
                helper,
                snapshot.getIds(),
                expected,
                "entries of " + name + " in the frozen snapshot"
            );
        });
        final Identifier human = Identifier.fromNamespaceAndPath("sponge", "human");
        GameTestAssertions.assertTrue(
            helper,
            RegistryManager.getFrozenSnapshot()
                .get(BuiltInRegistries.ENTITY_TYPE.key().identifier())
                .getIds()
                .containsValue(human),
            "The frozen snapshot of the entity types has no " + human
        );
        helper.succeed();
    }
}
