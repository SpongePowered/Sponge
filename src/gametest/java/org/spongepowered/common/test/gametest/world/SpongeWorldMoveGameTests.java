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
package org.spongepowered.common.test.gametest.world;

import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelResource;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.data.Keys;
import org.spongepowered.api.datapack.DataPacks;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.api.world.server.WorldManager;
import org.spongepowered.api.world.server.WorldTemplate;
import org.spongepowered.common.SpongeCommon;
import org.spongepowered.common.bridge.server.level.ServerLevelBridge;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.world.server.SpongeWorldManager;
import org.spongepowered.common.world.server.SpongeWorldTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A world that was loaded at the last start keeps its stem in {@code LEVEL_STEM}, and every save
 * of the root {@code level.dat} writes every stem in that registry into
 * {@code WorldGenSettings/dimensions}. Moving such a world must remove the old stem, so the next
 * start only loads the new key.
 */
@GameTestGroup("level_data")
public final class SpongeWorldMoveGameTests {

    @GameTest(maxTicks = 20 * 60 * 5)
    void movedStartupWorldReplacesItsOldKey(final GameTestHelper helper) {
        final ResourceKey key = ResourceKey.sponge("gametest_moved_world");
        final ResourceKey movedKey = ResourceKey.sponge("gametest_moved_world_new");
        final WorldManager manager = Sponge.server().worldManager();
        final ServerWorld overworld = manager.world(ResourceKey.minecraft("overworld"))
            .orElseThrow(() -> new IllegalStateException("The overworld is not loaded"));
        final WorldTemplate template = WorldTemplate.builder()
            .from(overworld)
            .key(key)
            .add(Keys.PERFORM_SPAWN_LOGIC, false)
            .build();
        final MinecraftServer server = SpongeCommon.server();

        // Create the world once, unload it, then put its stem in LEVEL_STEM the way a server start
        // would if the world had been loaded when the root level.dat was last saved.
        final CompletableFuture<Set<ResourceKey>> next = manager.loadWorld(template)
            .thenCompose(world -> manager.unloadWorld(key))
            .thenCompose(unloaded -> {
                registerStem(key, ((SpongeWorldTemplate) template).levelStem());
                return manager.loadWorld(key);
            })
            .thenCompose(world -> manager.unloadWorld(key))
            .thenCompose(unloaded -> manager.moveWorld(key, movedKey))
            .thenApplyAsync(moved -> nextStart(server, key, movedKey), server);

        helper.succeedWhen(() -> {
            helper.assertTrue(next.isDone(), "The move has not finished");
            helper.assertTrue(
                next.join().equals(Set.of(movedKey)),
                "The next start would load " + next.join() + " rather than only " + movedKey);
        });
    }

    private static void registerStem(final ResourceKey key, final LevelStem stem) {
        final Registry<LevelStem> registry = SpongeCommon.vanillaRegistry(Registries.LEVEL_STEM);
        final net.minecraft.resources.ResourceKey<LevelStem> stemKey =
            Registries.levelToLevelStem(SpongeWorldManager.createRegistryKey(key));
        if (registry.containsKey(stemKey)) {
            return;
        }
        final MappedRegistry<LevelStem> mapped = (MappedRegistry<LevelStem>) registry;
        unfreeze(mapped);
        try {
            mapped.register(stemKey, stem, RegistrationInfo.BUILT_IN);
        } finally {
            mapped.freeze();
        }
    }

    private static void unfreeze(final MappedRegistry<?> registry) {
        try {
            final Method unfreeze = registry.getClass().getMethod("unfreeze");
            unfreeze.invoke(registry);
            return;
        } catch (final ReflectiveOperationException | SecurityException ignored) {
            // Vanilla has no unfreeze(); clear the frozen flag for the duration of the registration.
        }
        Class<?> type = registry.getClass();
        while (type != null) {
            try {
                final Field frozen = type.getDeclaredField("frozen");
                frozen.setAccessible(true);
                frozen.setBoolean(registry, false);
                return;
            } catch (final NoSuchFieldException e) {
                type = type.getSuperclass();
            } catch (final ReflectiveOperationException e) {
                throw new IllegalStateException("Failed to unfreeze the level stem registry", e);
            }
        }
        throw new IllegalStateException("Failed to unfreeze the level stem registry");
    }

    // What the next start loads: data pack entries, plus dimensions in the saved level.dat.
    private static Set<ResourceKey> nextStart(final MinecraftServer server, final ResourceKey... keys) {
        ((ServerLevelBridge) server.overworld()).bridge$getLevelSave()
            .saveDataTag(server.registryAccess(), server.getWorldData());
        try {
            final Set<String> dimensions = NbtIo.readCompressed(
                    server.getWorldPath(LevelResource.LEVEL_DATA_FILE),
                    NbtAccounter.unlimitedHeap()
                )
                .getCompound("Data")
                .getCompound("WorldGenSettings")
                .getCompound("dimensions")
                .getAllKeys();
            return Stream.of(keys)
                .filter(key -> Sponge.server().dataPackManager().exists(DataPacks.WORLD, key)
                    || dimensions.contains(key.asString()))
                .collect(Collectors.toSet());
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
