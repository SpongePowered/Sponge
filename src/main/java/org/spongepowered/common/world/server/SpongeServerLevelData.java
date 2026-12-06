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
package org.spongepowered.common.world.server;

import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.saveddata.WeatherData;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.common.config.inheritable.InheritableConfigHandle;
import org.spongepowered.common.config.inheritable.WorldConfig;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class SpongeServerLevelData {

    private @Nullable ResourceKey key;
    private UUID uniqueId = UUID.randomUUID();
    private final BiMap<Integer, UUID> playerUniqueIds = HashBiMap.create();
    private @Nullable InheritableConfigHandle<WorldConfig> configAdapter;
    private WorldOptions worldGenOptions;
    private @Nullable GameRules unloadedGameRules;
    private @Nullable WeatherData unloadedWeatherData;

    public SpongeServerLevelData() {
    }

    public @Nullable ResourceKey key() {
        return this.key;
    }

    public Optional<net.minecraft.resources.ResourceKey<Level>> resourceKey() {
        return Optional.ofNullable((net.minecraft.resources.ResourceKey<Level>) (Object) this.key);
    }

    public void setKey(final ResourceKey key) {
        this.key = key;
    }

    public UUID uniqueId() {
        return this.uniqueId;
    }

    public void setUniqueId(final UUID uniqueId) {
        this.uniqueId = uniqueId;
    }

    /** Gets the players the world's chunks track, by the index the chunks keep. Each world has its own, as on api-18 */
    public BiMap<Integer, UUID> playerUniqueIds() {
        return this.playerUniqueIds;
    }

    public void setPlayerUniqueIds(final Map<Integer, UUID> playerUniqueIds) {
        this.playerUniqueIds.clear();
        this.playerUniqueIds.putAll(playerUniqueIds);
    }

    public void setWorldGenOptions(final WorldGenSettings worldGenSettings) {
        this.worldGenOptions = worldGenSettings.options();
    }

    public void setWorldOptions(final WorldOptions options) {
        this.worldGenOptions = options;
    }

    public WorldOptions worldGenOptions() {
        return this.worldGenOptions;
    }

    public @Nullable InheritableConfigHandle<WorldConfig> configAdapter() {
        return this.configAdapter;
    }

    public void setConfigAdapter(final InheritableConfigHandle<WorldConfig> adapter) {
        this.configAdapter = adapter;
    }

    /**
     * Gets the game rules the properties hold while the world has no level. The level takes them over once it is
     * constructed. Saving the properties of a world that is not loaded saves them only once they have changed.
     */
    public @Nullable GameRules unloadedGameRules() {
        return this.unloadedGameRules;
    }

    public void setUnloadedGameRules(final @Nullable GameRules gameRules) {
        this.unloadedGameRules = gameRules;
    }

    /**
     * Gets the weather the properties hold while the world has no level. The level takes it over once it is
     * constructed. Saving the properties of a world that is not loaded saves it only once it has changed.
     */
    public @Nullable WeatherData unloadedWeatherData() {
        return this.unloadedWeatherData;
    }

    public void setUnloadedWeatherData(final @Nullable WeatherData weatherData) {
        this.unloadedWeatherData = weatherData;
    }

}
