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

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelData;
import org.spongepowered.api.data.Keys;
import org.spongepowered.api.registry.DefaultedRegistryReference;
import org.spongepowered.api.util.Ticks;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.api.world.weather.Weather;
import org.spongepowered.api.world.weather.WeatherType;
import org.spongepowered.api.world.weather.WeatherTypes;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.util.List;

/**
 * Tests for the weather of a world: setting it with a random, a given and an infinite duration, offering it as
 * {@link Keys#WEATHER}, and what the world, its properties and vanilla's level data say afterwards. Each test sets and
 * reads within one tick, so the weather cycle never runs in between.
 */
@GameTestGroup(value = "weather", environment = KeepWeather.class)
public final class WeatherGameTests {

    private static final List<DefaultedRegistryReference<WeatherType>> TYPES = List.of(
        WeatherTypes.CLEAR,
        WeatherTypes.RAIN,
        WeatherTypes.THUNDER
    );
    private static final long DURATION = 1234;

    @GameTest(maxTicks = 1)
    void typeAloneLastsAsLongAsVanillaWeatherCommand(final GameTestHelper helper) {
        // The ranges are written out, so that the test also catches the wrong vanilla range being used
        WeatherGameTests.assertRandomDuration(helper, WeatherTypes.CLEAR.get(), 12000, 180000);
        WeatherGameTests.assertRandomDuration(helper, WeatherTypes.RAIN.get(), 12000, 24000);
        WeatherGameTests.assertRandomDuration(helper, WeatherTypes.THUNDER.get(), 3600, 15600);
        helper.succeed();
    }

    @GameTest(maxTicks = 1)
    void givenDurationIsKept(final GameTestHelper helper) {
        final ServerWorld world = (ServerWorld) helper.getLevel();
        for (final DefaultedRegistryReference<WeatherType> type : WeatherGameTests.TYPES) {
            world.setWeather(type.get(), Ticks.of(WeatherGameTests.DURATION));
            WeatherGameTests.assertWeather(helper, type.get());
            GameTestAssertions.assertValueEqual(
                helper,
                world.weather().remainingDuration().ticks(),
                WeatherGameTests.DURATION,
                "remaining duration of " + type.location()
            );
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 1)
    void infiniteDurationIsKept(final GameTestHelper helper) {
        final ServerWorld world = (ServerWorld) helper.getLevel();
        for (final DefaultedRegistryReference<WeatherType> type : WeatherGameTests.TYPES) {
            world.setWeather(type.get(), Ticks.infinite());
            WeatherGameTests.assertWeather(helper, type.get());
            GameTestAssertions.assertTrue(
                helper,
                world.weather().remainingDuration().isInfinite(),
                "The " + type.location() + " weather is not infinite"
            );
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 1)
    void offeredWeatherIsSet(final GameTestHelper helper) {
        final ServerWorld world = (ServerWorld) helper.getLevel();
        for (final DefaultedRegistryReference<WeatherType> type : WeatherGameTests.TYPES) {
            world.properties().offer(Keys.WEATHER, Weather.of(type.get(), Ticks.of(WeatherGameTests.DURATION)));
            WeatherGameTests.assertWeather(helper, type.get());
            GameTestAssertions.assertValueEqual(
                helper,
                world.properties().require(Keys.WEATHER).remainingDuration().ticks(),
                WeatherGameTests.DURATION,
                "remaining duration of " + type.location()
            );
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 1)
    void missingTypeLeavesTheWeatherAlone(final GameTestHelper helper) {
        final ServerWorld world = (ServerWorld) helper.getLevel();
        world.setWeather(WeatherTypes.RAIN.get(), Ticks.of(WeatherGameTests.DURATION));
        try {
            world.setWeather(null);
            helper.fail(Component.literal("Setting no weather type did not throw"));
        } catch (final NullPointerException expected) {
            WeatherGameTests.assertWeather(helper, WeatherTypes.RAIN.get());
        }
        helper.succeed();
    }

    // Known issue: the running duration is 6000 less the remaining one, whatever weather it is and however it began
    @GameTest(maxTicks = 1, required = false)
    void weatherJustSetHasNotRunYet(final GameTestHelper helper) {
        final ServerWorld world = (ServerWorld) helper.getLevel();
        world.setWeather(WeatherTypes.RAIN.get(), Ticks.of(WeatherGameTests.DURATION));
        GameTestAssertions.assertValueEqual(helper, world.weather().runningDuration().ticks(), 0L, "running duration");
        helper.succeed();
    }

    /** Sets the weather by its type alone and asserts that it lasts between the two tick counts. */
    private static void assertRandomDuration(
        final GameTestHelper helper,
        final WeatherType type,
        final int min,
        final int max
    ) {
        final ServerWorld world = (ServerWorld) helper.getLevel();
        world.setWeather(type);
        WeatherGameTests.assertWeather(helper, type);
        final long remaining = world.weather().remainingDuration().ticks();
        GameTestAssertions.assertTrue(
            helper,
            remaining >= min && remaining <= max,
            "The weather lasts " + remaining + " ticks rather than " + min + " to " + max
        );
    }

    /** Asserts that the world, its properties and vanilla's level data all have the weather of the given type. */
    private static void assertWeather(final GameTestHelper helper, final WeatherType type) {
        final ServerWorld world = (ServerWorld) helper.getLevel();
        final LevelData data = helper.getLevel().getLevelData();
        GameTestAssertions.assertValueEqual(helper, world.weather().type(), type, "world's weather");
        GameTestAssertions.assertValueEqual(helper, world.properties().weather().type(), type, "properties' weather");
        final boolean thunder = type == WeatherTypes.THUNDER.get();
        final boolean rain = thunder || type == WeatherTypes.RAIN.get();
        GameTestAssertions.assertValueEqual(helper, data.isRaining(), rain, "raining");
        GameTestAssertions.assertValueEqual(helper, data.isThundering(), thunder, "thundering");
    }
}
