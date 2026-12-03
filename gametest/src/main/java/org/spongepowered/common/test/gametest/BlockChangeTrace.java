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
package org.spongepowered.common.test.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The side effect calls that block changes make at one position, in the order they happen. The block change probe
 * mixins add to it from the methods that vanilla's Level#setBlock and LevelChunk#setBlockState call, so a test sees the
 * same calls whether vanilla's code or Sponge's pipeline makes them.
 *
 * <p>Only the thread that started recording adds calls, since chunk sections and heightmaps are also written by
 * world generation threads.</p>
 */
public final class BlockChangeTrace {

    private static final Logger LOGGER = LogManager.getLogger("sponge");
    private static @Nullable BlockChangeTrace recording;

    private final BlockPos pos;
    private final Thread thread;
    private final List<String> calls = new ArrayList<>();

    private BlockChangeTrace(final BlockPos pos) {
        this.pos = pos.immutable();
        this.thread = Thread.currentThread();
    }

    /**
     * Runs the change and returns the calls made at the position while it ran. Nested changes at other positions are
     * left out, while nested changes at the same position are part of the trace.
     */
    public static List<String> record(final BlockPos pos, final Runnable change) {
        final @Nullable BlockChangeTrace current = BlockChangeTrace.recording;
        if (current != null) {
            throw new IllegalStateException("Already recording the block changes at " + current.pos);
        }
        final BlockChangeTrace trace = new BlockChangeTrace(pos);
        BlockChangeTrace.recording = trace;
        try {
            change.run();
        } finally {
            BlockChangeTrace.recording = null;
        }
        return List.copyOf(trace.calls);
    }

    /** Gets the trace that records the position, if one is recording on this thread */
    public static @Nullable BlockChangeTrace at(final BlockPos pos) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.recording;
        if (trace == null || trace.thread != Thread.currentThread() || !trace.pos.equals(pos)) {
            return null;
        }
        return trace;
    }

    /** Gets the trace that records the section position, if one is recording on this thread */
    public static @Nullable BlockChangeTrace at(final SectionPos pos) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.recording;
        if (trace == null || trace.thread != Thread.currentThread() || !SectionPos.of(trace.pos).equals(pos)) {
            return null;
        }
        return trace;
    }

    /**
     * Gets the trace that records the position within a chunk section, if one is recording on this thread. A chunk
     * section only knows its own coordinates, each from 0 to 15.
     */
    public static @Nullable BlockChangeTrace inSection(final int x, final int y, final int z) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.recording;
        if (trace == null
            || trace.thread != Thread.currentThread()
            || (trace.pos.getX() & 15) != x
            || (trace.pos.getY() & 15) != y
            || (trace.pos.getZ() & 15) != z
        ) {
            return null;
        }
        return trace;
    }

    /**
     * Gets the trace that records the position within a chunk column, if one is recording on this thread. Heightmaps
     * and sky light sources know x and z within the chunk and the world's y.
     */
    public static @Nullable BlockChangeTrace inColumn(final int x, final int y, final int z) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.recording;
        if (trace == null
            || trace.thread != Thread.currentThread()
            || (trace.pos.getX() & 15) != x
            || trace.pos.getY() != y
            || (trace.pos.getZ() & 15) != z
        ) {
            return null;
        }
        return trace;
    }

    /** Describes a state as its block's path followed by its properties, such as {@code chest[facing=north,...]} */
    public static String describe(final BlockState state) {
        final String block = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (state.getValues().isEmpty()) {
            return block;
        }
        return state.getValues()
            .entrySet()
            .stream()
            .map(entry -> entry.getKey().getName() + "=" + Util.getPropertyName(entry.getKey(), entry.getValue()))
            .collect(Collectors.joining(",", block + "[", "]"));
    }

    /**
     * Asserts that the recorded calls are the expected ones, in the same order. The failure names the first call where
     * they differ, and the log gets both sequences in full with that call marked. The message stays short because
     * vanilla writes it into the book of the lectern it places for a failed test, which holds 1024 characters.
     */
    public static void assertCalls(
        final GameTestHelper helper,
        final List<String> expected,
        final List<String> actual,
        final String what
    ) {
        if (expected.equals(actual)) {
            return;
        }
        int first = 0;
        while (first < expected.size() && first < actual.size() && expected.get(first).equals(actual.get(first))) {
            first++;
        }
        final StringBuilder listing = new StringBuilder(what)
            .append(": the calls differ from vanilla's at call ")
            .append(first + 1)
            .append("\n  expected (vanilla 1.21.10):");
        for (int i = 0; i < expected.size(); i++) {
            listing.append(i == first ? "\n  > " : "\n    ").append(i + 1).append(". ").append(expected.get(i));
        }
        listing.append("\n  actual:");
        for (int i = 0; i < actual.size(); i++) {
            listing.append(i == first ? "\n  > " : "\n    ").append(i + 1).append(". ").append(actual.get(i));
        }
        BlockChangeTrace.LOGGER.error(listing.toString());
        throw helper.assertionException(Component.literal(what
            + ": call "
            + (first + 1)
            + " differs from vanilla's. Expected "
            + (first < expected.size() ? expected.get(first) : "no more calls")
            + ", but was "
            + (first < actual.size() ? actual.get(first) : "no more calls")
            + " ("
            + expected.size()
            + " calls expected, "
            + actual.size()
            + " made; both are listed in the log)"));
    }

    /** Adds a call to the trace */
    public void add(final String call) {
        this.calls.add(call);
    }
}
