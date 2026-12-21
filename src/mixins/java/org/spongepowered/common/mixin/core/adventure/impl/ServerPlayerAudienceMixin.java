package org.spongepowered.common.mixin.core.adventure.impl;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.platform.modcommon.impl.server.MinecraftServerAudiencesImpl;
import net.kyori.adventure.platform.modcommon.impl.server.ServerPlayerAudience;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.common.adventure.SpongeAdventure;
import org.spongepowered.common.bridge.world.ServerBossEventBridge;

import java.util.Objects;

@Mixin(ServerPlayerAudience.class)
public class ServerPlayerAudienceMixin {

    @Shadow @Final protected ServerPlayer player;
    @Shadow @Final private MinecraftServerAudiencesImpl controller;

    /**
     * @author Yeregorix
     * @reason Replace boss bar implementation
     */
    @Overwrite
    public void showBossBar(final @NotNull BossBar bar) {
        ((ServerBossEventBridge) SpongeAdventure.asVanillaServer(Objects.requireNonNull(bar, "bar"))).bridge$addPlayer(this.player, this.controller);
    }

    /**
     * @author Yeregorix
     * @reason Replace boss bar implementation
     */
    @Overwrite
    public void hideBossBar(final @NotNull BossBar bar) {
        SpongeAdventure.asVanillaServer(Objects.requireNonNull(bar, "bar")).removePlayer(this.player);
    }
}
