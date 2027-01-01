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
package org.spongepowered.common.test.gametest.tracking;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.spongepowered.common.SpongeCommon;
import org.spongepowered.common.event.tracking.TrackingUtil;
import org.spongepowered.common.launch.config.common.PhaseTrackerCategory;
import org.spongepowered.common.launch.config.core.SpongeConfigs;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Entering a phase is only logged when the phase tracker config asks for it.
 */
@GameTestGroup("phase_logging")
public final class PhaseLoggingGameTests {

    @GameTest
    void entityTickIsLoggedWhenEnabled(final GameTestHelper helper) {
        final List<String> logged = PhaseLoggingGameTests.tickPig(helper, true);
        GameTestAssertions.assertTrue(helper, logged.size() == 1, "Expected one line for the pig's tick but got " + logged);
        helper.succeed();
    }

    @GameTest
    void entityTickIsNotLoggedWhenDisabled(final GameTestHelper helper) {
        final List<String> logged = PhaseLoggingGameTests.tickPig(helper, false);
        GameTestAssertions.assertTrue(helper, logged.isEmpty(), "Expected no lines for the pig's tick but got " + logged);
        helper.succeed();
    }

    /**
     * Runs a pig through the entity tick phase and returns what was logged about it. SpongeVanilla logs
     * asynchronously, so we log an end mark after the tick and wait for it.
     */
    private static List<String> tickPig(final GameTestHelper helper, final boolean logPhases) {
        final Entity pig = EntityTypes.PIG.create(helper.getLevel(), EntitySpawnReason.COMMAND);
        final String pigName = pig.toString();
        final String end = "End of tick for " + pigName;
        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final AbstractAppender appender =
            new AbstractAppender("phase_logging", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                final String message = event.getMessage().getFormattedMessage();
                if (message.contains(pigName)) {
                    messages.add(message);
                }
            }
        };
        appender.start();

        // Adding the appender to Sponge's own logger would detach it from the root logger for every later test.
        final LoggerConfig root = ((Logger) SpongeCommon.logger()).getContext().getConfiguration().getRootLogger();
        final PhaseTrackerCategory config = SpongeConfigs.getCommon().get().phaseTracker;
        final boolean previous = config.logPhaseSwitches;
        root.addAppender(appender, null, null);
        config.logPhaseSwitches = logPhases;
        try {
            TrackingUtil.tickEntity(pig, () -> {});
            SpongeCommon.logger().info(end);
            final List<String> logged = new ArrayList<>();
            while (true) {
                final String next = messages.poll(10, TimeUnit.SECONDS);
                if (next == null) {
                    throw new IllegalStateException("The log capture never saw its end mark");
                }
                if (next.equals(end)) {
                    return logged;
                }
                logged.add(next);
            }
        } catch (final InterruptedException e) {
            throw new IllegalStateException(e);
        } finally {
            config.logPhaseSwitches = previous;
            root.removeAppender(appender.getName());
            appender.stop();
        }
    }
}
