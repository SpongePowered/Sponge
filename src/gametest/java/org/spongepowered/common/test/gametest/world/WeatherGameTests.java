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
import org.spongepowered.api.data.Keys;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.api.world.server.storage.ServerWorldProperties;
import org.spongepowered.api.world.weather.Weather;
import org.spongepowered.api.world.weather.WeatherType;
import org.spongepowered.api.world.weather.WeatherTypes;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

/**
 * Tests that {@code ServerWorldProperties#setWeather(WeatherType)} gives the weather a random duration in the range
 * vanilla's {@code /weather} picks from. It used to last 120 ticks, so clear weather set by a plugin ended after about
 * six seconds. The ranges are written out, so that the test also catches the wrong vanilla range being used.
 */
@GameTestGroup("weather")
public final class WeatherGameTests {

    @GameTest(maxTicks = 1)
    void clearLastsLikeVanilla(final GameTestHelper helper) {
        WeatherGameTests.assertDuration(helper, WeatherTypes.CLEAR.get(), 12000, 180000);
        helper.succeed();
    }

    @GameTest(maxTicks = 1)
    void rainLastsLikeVanilla(final GameTestHelper helper) {
        WeatherGameTests.assertDuration(helper, WeatherTypes.RAIN.get(), 12000, 24000);
        helper.succeed();
    }

    @GameTest(maxTicks = 1)
    void thunderLastsLikeVanilla(final GameTestHelper helper) {
        WeatherGameTests.assertDuration(helper, WeatherTypes.THUNDER.get(), 3600, 15600);
        helper.succeed();
    }

    private static void assertDuration(final GameTestHelper helper, final WeatherType type, final int min, final int max) {
        final ServerWorldProperties properties = ((ServerWorld) helper.getLevel()).properties();
        final Weather before = properties.require(Keys.WEATHER);
        try {
            properties.setWeather(type);
            final Weather weather = properties.require(Keys.WEATHER);
            GameTestAssertions.assertValueEqual(helper, weather.type(), type, "weather");
            final long remaining = weather.remainingDuration().ticks();
            GameTestAssertions.assertTrue(
                helper,
                remaining >= min && remaining <= max,
                "The weather lasts " + remaining + " ticks rather than " + min + " to " + max
            );
        } finally {
            // The tests share the world, so leave its weather as it was
            properties.setWeather(before.type(), before.remainingDuration());
        }
    }
}
