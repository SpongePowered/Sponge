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
package org.spongepowered.common.adventure;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.bossbar.BossBarImplementation;
import net.kyori.adventure.bossbar.BossBarViewer;
import net.minecraft.server.level.ServerBossEvent;
import org.checkerframework.checker.nullness.qual.MonotonicNonNull;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.spongepowered.api.entity.living.player.server.ServerPlayer;
import org.spongepowered.common.bridge.world.BossEventBridge;

import java.util.Collection;

@SuppressWarnings("UnstableApiUsage") // permitted provider
public final class SpongeBossBarImplementation implements BossBarImplementation {
    private final BossBar bar;
    private @MonotonicNonNull ServerBossEvent vanillaServerBar;

    SpongeBossBarImplementation(final BossBar bar) {
        this.bar = bar;
    }

    public ServerBossEvent vanillaServerBar() {
        if (this.vanillaServerBar == null) {
            this.vanillaServerBar = new ServerBossEvent(SpongeAdventure.asVanilla(this.bar.name()), SpongeAdventure.asVanilla(this.bar.color()), SpongeAdventure.asVanilla(this.bar.overlay()));
            final BossEventBridge bridge = (BossEventBridge) this.vanillaServerBar;
            bridge.bridge$copyFlagsFrom(this.bar);
            bridge.bridge$setAdventure(this.bar);
        }
        return this.vanillaServerBar;
    }

    public void setVanillaServerBar(final ServerBossEvent vanilla) {
        this.vanillaServerBar = vanilla;
    }

    @Override
    public @NonNull Iterable<? extends BossBarViewer> viewers() {
        // already unmodifiable
        return (Collection<ServerPlayer>) (Object) this.vanillaServerBar().getPlayers();
    }

    public static SpongeBossBarImplementation get(final BossBar bar) {
        return BossBarImplementation.get(bar, SpongeBossBarImplementation.class);
    }
}
