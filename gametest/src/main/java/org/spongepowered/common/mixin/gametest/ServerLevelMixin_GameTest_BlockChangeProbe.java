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
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.test.gametest.BlockChangeTrace;

/**
 * Records the calls that a block change makes on its server level for {@link BlockChangeTrace}: the client update,
 * the neighbor update, the point of interest update and, for a destroyed block, its level and game events.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin_GameTest_BlockChangeProbe {

    @Inject(method = "sendBlockUpdated", at = @At("HEAD"))
    private void gameTest$recordClientUpdate(
        final BlockPos pos,
        final BlockState oldState,
        final BlockState newState,
        final int flags,
        final CallbackInfo ci
    ) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("sendBlockUpdated flags=" + flags);
        }
    }

    @Inject(
        method = "updateNeighborsAt(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V",
        at = @At("HEAD")
    )
    private void gameTest$recordNeighborUpdate(final BlockPos pos, final Block block, final CallbackInfo ci) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("updateNeighborsAt " + BuiltInRegistries.BLOCK.getKey(block).getPath());
        }
    }

    @Inject(method = "updatePOIOnBlockStateChange", at = @At("HEAD"))
    private void gameTest$recordStateChange(
        final BlockPos pos,
        final BlockState oldState,
        final BlockState newState,
        final CallbackInfo ci
    ) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("updatePOIOnBlockStateChange "
                + BlockChangeTrace.describe(oldState)
                + " -> "
                + BlockChangeTrace.describe(newState));
        }
    }

    @Inject(
        method = "levelEvent(Lnet/minecraft/world/entity/Entity;ILnet/minecraft/core/BlockPos;I)V",
        at = @At("HEAD")
    )
    private void gameTest$recordLevelEvent(
        final @Nullable Entity source,
        final int type,
        final BlockPos pos,
        final int data,
        final CallbackInfo ci
    ) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(pos);
        if (trace != null) {
            trace.add("levelEvent " + type);
        }
    }

    @Inject(
        method = "gameEvent(Lnet/minecraft/core/Holder;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/level/gameevent/GameEvent$Context;)V",
        at = @At("HEAD")
    )
    private void gameTest$recordGameEvent(
        final Holder<GameEvent> gameEvent,
        final Vec3 pos,
        final GameEvent.Context context,
        final CallbackInfo ci
    ) {
        final @Nullable BlockChangeTrace trace = BlockChangeTrace.at(BlockPos.containing(pos));
        if (trace != null) {
            trace.add("gameEvent " + gameEvent.unwrapKey().map(key -> key.identifier().getPath()).orElse("unregistered"));
        }
    }
}
