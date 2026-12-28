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
package org.spongepowered.common.mixin.api.minecraft.world.level.storage;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.storage.ServerLevelData;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.data.Keys;
import org.spongepowered.api.entity.living.trader.WanderingTrader;
import org.spongepowered.api.util.MinecraftDayTime;
import org.spongepowered.api.util.Ticks;
import org.spongepowered.api.world.gamerule.GameRule;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.api.world.server.storage.ServerWorldProperties;
import org.spongepowered.api.world.weather.Weather;
import org.spongepowered.api.world.weather.WeatherType;
import org.spongepowered.api.world.weather.WeatherTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.common.accessor.server.MinecraftServerAccessor;
import org.spongepowered.common.accessor.world.level.GameRulesAccessor;
import org.spongepowered.common.accessor.world.level.GameRules_ValueAccessor;
import org.spongepowered.common.bridge.world.level.storage.ServerLevelDataBridge;
import org.spongepowered.common.util.SpongeTicks;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@SuppressWarnings("ConstantConditions")
@Mixin(ServerLevelData.class)
public interface ServerLevelDataMixin_API extends ServerWorldProperties {

    // @formatter:off
    @Shadow int shadow$getWanderingTraderSpawnDelay();
    @Shadow void shadow$setWanderingTraderSpawnDelay(int p_230396_1_);
    @Shadow int shadow$getWanderingTraderSpawnChance();
    @Shadow void shadow$setWanderingTraderSpawnChance(int p_230397_1_);
    @Shadow void shadow$setWanderingTraderId(UUID p_230394_1_);
    @Shadow @Nullable UUID shadow$getWanderingTraderId();
    @Shadow void shadow$setDayTime(long p_76068_1_);
    @Shadow GameRules shadow$getGameRules();
    // @formatter:on

    @Override
    default ResourceKey key() {
        return Objects.requireNonNull(((ServerLevelDataBridge) this).bridge$spongeData().key());
    }

    @Override
    default Optional<ServerWorld> world() {
        return Optional.ofNullable((ServerWorld) ((ServerLevelDataBridge) this).bridge$level());
    }

    @Override
    default String name() {
        return this.key().asString();
    }

    @Override
    default UUID uniqueId() {
        return ((ServerLevelDataBridge) this).bridge$spongeData().uniqueId();
    }

    @Override
    default <V> V gameRule(GameRule<V> gameRule) {
        final GameRules.Value<?> value = this.shadow$getGameRules().getRule((GameRules.Key<?>) (Object) Objects.requireNonNull(gameRule,
            "gameRule"));
        if (value instanceof GameRules.BooleanValue) {
            return (V) Boolean.valueOf(((GameRules.BooleanValue) value).get());
        } else if (value instanceof GameRules.IntegerValue) {
            return (V) Integer.valueOf(((GameRules.IntegerValue) value).get());
        }
        return null;
    }

    @Override
    default <V> void setGameRule(final GameRule<V> gameRule, final V value) {
        Objects.requireNonNull(gameRule, "gameRule");
        Objects.requireNonNull(value, "value");

        final GameRules.Value<?> mValue = this.shadow$getGameRules().getRule((GameRules.Key<?>) (Object) gameRule);
        ((GameRules_ValueAccessor) mValue).invoker$deserialize(value.toString());
    }

    @Override
    default Map<GameRule<?>, ?> gameRules() {
        final Map<GameRules.Key<?>, GameRules.Value<?>> rules =
            ((GameRulesAccessor) this.shadow$getGameRules()).accessor$rules();

        final Map<GameRule<?>, Object> apiRules = new HashMap<>();
        for (final Map.Entry<GameRules.Key<?>, GameRules.Value<?>> rule : rules.entrySet()) {
            final GameRule<?> key = (GameRule<?>) (Object) rule.getKey();
            final GameRules.Value<?> mValue = rule.getValue();
            Object value = null;
            if (mValue instanceof GameRules.BooleanValue) {
                value = ((GameRules.BooleanValue) mValue).get();
            } else if (mValue instanceof GameRules.IntegerValue) {
                value = ((GameRules.IntegerValue) mValue).get();
            }

            if (value != null) {
                apiRules.put(key, value);
            }
        }

        return apiRules;
    }

    @Override
    default void setDayTime(final MinecraftDayTime dayTime) {
        this.shadow$setDayTime(dayTime.asTicks().ticks());
        this.world().ifPresent(w -> ((MinecraftServerAccessor) ((ServerLevel) w).getServer()).invoker$synchronizeTime((ServerLevel) w));
    }

    @Override
    default Ticks wanderingTraderSpawnDelay() {
        return SpongeTicks.ticksOrInfinite(this.shadow$getWanderingTraderSpawnDelay());
    }

    @Override
    default void setWanderingTraderSpawnDelay(final Ticks delay) {
        this.shadow$setWanderingTraderSpawnDelay(SpongeTicks.toSaturatedIntOrInfinite(delay));
    }

    @Override
    default int wanderingTraderSpawnChance() {
        return this.shadow$getWanderingTraderSpawnChance();
    }

    @Override
    default void setWanderingTraderSpawnChance(final int chance) {
        this.shadow$setWanderingTraderSpawnChance(chance);
    }

    @Override
    default void setWanderingTrader(@Nullable final WanderingTrader trader) {
        this.shadow$setWanderingTraderId(trader == null ? null : trader.uniqueId());
    }

    @Override
    default Optional<UUID> wanderTraderUniqueId() {
        return Optional.ofNullable(this.shadow$getWanderingTraderId());
    }

    @Override
    default void setWeather(final WeatherType type) {
        Objects.requireNonNull(type, "type");
        // The ranges vanilla's /weather picks from when no duration is given
        final IntProvider duration;
        if (type == WeatherTypes.CLEAR.get()) {
            duration = ServerLevel.RAIN_DELAY;
        } else if (type == WeatherTypes.THUNDER.get()) {
            duration = ServerLevel.THUNDER_DURATION;
        } else {
            duration = ServerLevel.RAIN_DURATION;
        }
        // We do not use the level's random, because the properties of an unloaded world have no level
        this.offer(Keys.WEATHER, Weather.of(type, duration.sample(RandomSource.create())));
    }

    @Override
    default void setWeather(final WeatherType type, final Ticks ticks) {
        this.offer(Keys.WEATHER, Weather.of(Objects.requireNonNull(type, "type"), Objects.requireNonNull(ticks, "ticks")));
    }

}
