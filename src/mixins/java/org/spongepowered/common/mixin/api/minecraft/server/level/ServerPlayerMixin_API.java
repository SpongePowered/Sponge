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
package org.spongepowered.common.mixin.api.minecraft.server.level;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.advancement.AdvancementProgress;
import org.spongepowered.api.advancement.AdvancementTree;
import org.spongepowered.api.data.Keys;
import org.spongepowered.api.data.value.Value;
import org.spongepowered.api.entity.living.player.CooldownTracker;
import org.spongepowered.api.entity.living.player.User;
import org.spongepowered.api.entity.living.player.server.ServerPlayer;
import org.spongepowered.api.entity.living.player.tab.TabList;
import org.spongepowered.api.event.Cause;
import org.spongepowered.api.event.SpongeEventFactory;
import org.spongepowered.api.event.message.PlayerChatEvent;
import org.spongepowered.api.event.world.ChangeWorldBorderEvent;
import org.spongepowered.api.network.ServerConnectionState;
import org.spongepowered.api.network.ServerSideConnection;
import org.spongepowered.api.profile.GameProfile;
import org.spongepowered.api.registry.RegistryTypes;
import org.spongepowered.api.scoreboard.Scoreboard;
import org.spongepowered.api.world.border.WorldBorder;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.common.SpongeCommon;
import org.spongepowered.common.accessor.server.network.ServerCommonPacketListenerImplAccessor;
import org.spongepowered.common.accessor.world.level.border.WorldBorderAccessor;
import org.spongepowered.common.adventure.SpongeAdventure;
import org.spongepowered.common.bridge.network.ConnectionBridge;
import org.spongepowered.common.bridge.server.PlayerAdvancementsBridge;
import org.spongepowered.common.bridge.server.ServerScoreboardBridge;
import org.spongepowered.common.bridge.server.level.ServerPlayerBridge;
import org.spongepowered.common.bridge.server.network.ServerGamePacketListenerImplBridge;
import org.spongepowered.common.bridge.world.level.border.WorldBorderBridge;
import org.spongepowered.common.entity.player.SpongeUserView;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.mixin.api.minecraft.world.entity.player.PlayerMixin_API;
import org.spongepowered.common.profile.SpongeGameProfile;
import org.spongepowered.common.util.NetworkUtil;

import java.util.Collection;
import java.util.Collections;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Mixin(net.minecraft.server.level.ServerPlayer.class)
public abstract class ServerPlayerMixin_API extends PlayerMixin_API implements ServerPlayer {

    // @formatter:off
    @Shadow @Final public MinecraftServer server;
    @Shadow @Final private PlayerAdvancements advancements;
    @Shadow public ServerGamePacketListenerImpl connection;

    @Shadow public abstract net.minecraft.server.level.@NonNull ServerLevel shadow$level();
    @Shadow public abstract void shadow$sendSystemMessage(final net.minecraft.network.chat.Component $$0);

    // @formatter:on

    @Override
    public ServerWorld world() {
        return (ServerWorld) this.shadow$level();
    }

    @Override
    public User user() {
        return SpongeUserView.create(this.uuid);
    }

    @Override
    public boolean isOnline() {
        if (this.impl$isFake) {
            return true;
        }
        return this.server.getPlayerList().getPlayer(this.uuid) == (net.minecraft.server.level.ServerPlayer) (Object) this;
    }

    @Override
    public GameProfile profile() {
        return SpongeGameProfile.of(this.shadow$getGameProfile());
    }

    @Override
    public ServerSideConnection connection() {
        final Connection connection = ((ServerCommonPacketListenerImplAccessor) this.connection).accessor$connection();
        return (ServerSideConnection) ((ConnectionBridge) connection).bridge$getEngineConnection();
    }

    @Override
    public ServerConnectionState.Game connectionState() {
        return (ServerConnectionState.Game) this.connection;
    }

    /**
     * @author Minecrell - August 22nd, 2016
     * @reason Use InetSocketAddress#getHostString() where possible (instead of
     * inspecting SocketAddress#toString()) to support IPv6 addresses
     */
    @Overwrite
    public String getIpAddress() {
        return NetworkUtil.getHostString(((ServerCommonPacketListenerImplAccessor) this.connection).accessor$connection().getRemoteAddress());
    }

    @Override
    public String identifier() {
        return this.uuid.toString();
    }

    @Override
    public void setScoreboard(final Scoreboard scoreboard) {
        Objects.requireNonNull(scoreboard, "scoreboard");

        ((ServerScoreboardBridge) ((ServerPlayerBridge) this).bridge$getScoreboard()).bridge$removePlayer((net.minecraft.server.level.ServerPlayer) (Object) this, true);
        ((ServerPlayerBridge) this).bridge$replaceScoreboard(scoreboard);
        ((ServerScoreboardBridge) ((ServerPlayerBridge) this).bridge$getScoreboard()).bridge$addPlayer((net.minecraft.server.level.ServerPlayer) (Object) this, true);
    }

    @Override
    public Component teamRepresentation() {
        return SpongeAdventure.asAdventure(this.shadow$getName());
    }

    @Override
    public Scoreboard scoreboard() {
        return ((ServerPlayerBridge) this).bridge$getScoreboard();
    }

    @Override
    public boolean kick() {
        return this.kick(Component.translatable("disconnect.disconnected"));
    }

    @Override
    public boolean kick(final Component message) {
        return ((ServerPlayerBridge) this).bridge$kick(Objects.requireNonNull(message, "message"));
    }

    @Override
    public TabList tabList() {
        return ((ServerGamePacketListenerImplBridge) this.connection).bridge$tabList();
    }

    @Override
    public boolean respawn() {
        if (this.impl$isFake) {
            return false;
        }
        if (this.shadow$getHealth() > 0.0F) {
            return false;
        }
        this.connection.player = this.server.getPlayerList().respawn((net.minecraft.server.level.ServerPlayer) (Object) this, false, Entity.RemovalReason.DISCARDED);
        return true;
    }

    @Override
    public void simulateChat(final Component message, final Cause cause) {
        // TODO maybe deprecate & remove this as we cannot fake player messages anymore
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(cause, "cause");
        final PlayerChatEvent.Decorate event = SpongeEventFactory.createPlayerChatEventDecorate(cause, message, message, Optional.of(this));
        if (!SpongeCommon.post(event)) {
            final net.minecraft.network.chat.Component decoratedMessage = SpongeAdventure.asVanilla(event.message());
            final ChatType.Bound boundType = ChatType.bind(ChatType.CHAT, this.server.registryAccess(), this.getName());
            final var thisPlayer = (net.minecraft.server.level.ServerPlayer) (Object) this;
            this.server.getPlayerList().broadcastChatMessage(PlayerChatMessage.system(decoratedMessage.getString()), thisPlayer, boundType);
        }
    }

    @Override
    @NonNull
    public Optional<WorldBorder> worldBorder() {
        final net.minecraft.world.level.border.@Nullable WorldBorder border = ((ServerPlayerBridge) this).bridge$getWorldBorder();
        if (border == null) {
            return Optional.empty();
        }
        return Optional.of(((WorldBorderBridge) border).bridge$asImmutable());
    }

    @Override
    public CooldownTracker cooldownTracker() {
        return (CooldownTracker) this.shadow$getCooldowns();
    }

    @Override
    public AdvancementProgress progress(final org.spongepowered.api.advancement.Advancement advancement) {
        Objects.requireNonNull(advancement, "advancement");
        final AdvancementHolder holder = new AdvancementHolder((Identifier) (Object) advancement.key(RegistryTypes.ADVANCEMENT), (Advancement) (Object) advancement);
        return (AdvancementProgress) this.advancements.getOrStartProgress(holder);
    }

    @Override
    public Collection<AdvancementTree> unlockedAdvancementTrees() {
        if (this.impl$isFake) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableCollection(((PlayerAdvancementsBridge) this.advancements).bridge$getAdvancementTrees());
    }

    @SuppressWarnings("ConstantConditions")
    @Override
    @NonNull
    public Optional<WorldBorder> setWorldBorder(final @Nullable WorldBorder border) {
        if (this.impl$isFake) {
            return Optional.empty();
        }
        final Optional<WorldBorder> currentBorder = this.worldBorder();
        if (Objects.equals(currentBorder.orElse(null), border)) {
            return currentBorder; // do not fire an event since nothing would have changed
        }
        final ChangeWorldBorderEvent.Player event =
            SpongeEventFactory.createChangeWorldBorderEventPlayer(PhaseTracker.getInstance().currentCause(),
                Optional.ofNullable(border), Optional.ofNullable(border), this, Optional.ofNullable(border));
        if (SpongeCommon.post(event)) {
            return currentBorder;
        }

        final net.minecraft.world.level.border.@Nullable WorldBorder oldWorldBorder = ((ServerPlayerBridge) this).bridge$getWorldBorder();
        if (oldWorldBorder != null) { // is the world border about to be unset?
            ((WorldBorderAccessor) oldWorldBorder).accessor$listeners().remove(
                ((ServerPlayerBridge) this).bridge$getWorldBorderListener()); // remove the listener, if so
        }
        final Optional<WorldBorder> toSet = event.newBorder();
        if (toSet.isPresent()) {
            final net.minecraft.world.level.border.WorldBorder mutableWorldBorder =
                new net.minecraft.world.level.border.WorldBorder();
            ((WorldBorderBridge) mutableWorldBorder).bridge$applyFrom(toSet.get());
            ((ServerPlayerBridge) this).bridge$replaceWorldBorder(mutableWorldBorder);
            mutableWorldBorder.addListener(((ServerPlayerBridge) this).bridge$getWorldBorderListener());
            this.connection.send(new ClientboundInitializeBorderPacket(mutableWorldBorder));
        } else { // unset the border if null
            ((ServerPlayerBridge) this).bridge$replaceWorldBorder(null);
            this.connection.send(new ClientboundInitializeBorderPacket(this.shadow$level().getWorldBorder()));
        }
        return toSet;

    }

    @Override
    protected Set<Value.Immutable<?>> api$getVanillaValues() {
        final Set<Value.Immutable<?>> values = super.api$getVanillaValues();

        values.add(this.requireValue(Keys.CHAT_COLORS_ENABLED).asImmutable());
        values.add(this.requireValue(Keys.CHAT_VISIBILITY).asImmutable());
        values.add(this.requireValue(Keys.GAME_MODE).asImmutable());
        values.add(this.requireValue(Keys.HAS_VIEWED_CREDITS).asImmutable());
        values.add(this.requireValue(Keys.LOCALE).asImmutable());
        values.add(this.requireValue(Keys.PREVIOUS_GAME_MODE).asImmutable());
        values.add(this.requireValue(Keys.SKIN_PARTS).asImmutable());
        values.add(this.requireValue(Keys.SPECTATOR_TARGET).asImmutable());
        // TODO ClassCastException: ServerStatsCounter -> StatsCounterBridge
        // values.add(this.requireValue(Keys.STATISTICS).asImmutable());
        values.add(this.requireValue(Keys.VIEW_DISTANCE).asImmutable());

        this.getValue(Keys.HEALTH_SCALE).map(Value::asImmutable).ifPresent(values::add);
        this.getValue(Keys.SKIN_PROFILE_PROPERTY).map(Value::asImmutable).ifPresent(values::add);

        return values;
    }

    // Audience

    @Override
    public void showBossBar(final BossBar bar) {
        if (this.impl$isFake) {
            return;
        }
        final ServerBossEvent vanilla = SpongeAdventure.asVanillaServer(Objects.requireNonNull(bar, "bar"));
        vanilla.addPlayer((net.minecraft.server.level.ServerPlayer) (Object) this);
    }

    @Override
    public void hideBossBar(final BossBar bar) {
        if (this.impl$isFake) {
            return;
        }
        final ServerBossEvent vanilla = SpongeAdventure.asVanillaServer(Objects.requireNonNull(bar, "bar"));
        vanilla.removePlayer((net.minecraft.server.level.ServerPlayer) (Object) this);
    }

    @Override
    public @NonNull Locale locale() {
        return ((ServerPlayerBridge) this).bridge$getLanguage();
    }
}
