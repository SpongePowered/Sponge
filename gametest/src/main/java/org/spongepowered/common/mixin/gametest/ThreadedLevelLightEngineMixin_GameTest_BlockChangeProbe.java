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
package org.spongepowered.common.mixin.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.test.gametest.BlockChangeTrace;

/**
 * Records the light checks and section status updates that a block change queues on a server's light engine for
 * {@link BlockChangeTrace}. The engine runs them later, but the calls themselves happen during the change.
 */
@Mixin(ThreadedLevelLightEngine.class)
public abstract class ThreadedLevelLightEngineMixin_GameTest_BlockChangeProbe {

    @Inject(method = "checkBlock", at = @At("HEAD"))
    private void gameTest$recordCheckBlock(final BlockPos pos, final CallbackInfo ci) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("lightEngine.checkBlock");
        }
    }

    @Inject(method = "updateSectionStatus(Lnet/minecraft/core/SectionPos;Z)V", at = @At("HEAD"))
    private void gameTest$recordSectionStatus(final SectionPos pos, final boolean isEmpty, final CallbackInfo ci) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("lightEngine.updateSectionStatus empty=" + isEmpty);
        }
    }
}
