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

import com.mojang.brigadier.Message;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.codecs.PrimitiveCodec;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.platform.modcommon.impl.AdventureCommon;
import net.kyori.adventure.platform.modcommon.impl.NonWrappingComponentSerializer;
import net.kyori.adventure.platform.modcommon.impl.WrappedComponent;
import net.kyori.adventure.pointer.Pointered;
import net.kyori.adventure.serializer.configurate4.ConfigurateComponentSerializer;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentLike;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.VirtualComponent;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.DataComponentValue;
import net.kyori.adventure.text.flattener.ComponentFlattener;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.renderer.ComponentRenderer;
import net.kyori.adventure.text.renderer.TranslatableComponentRenderer;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.translation.GlobalTranslator;
import net.kyori.adventure.util.TriState;
import net.minecraft.ChatFormatting;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.api.adventure.ResolveOperation;
import org.spongepowered.api.adventure.SpongeComponents;
import org.spongepowered.api.command.CommandCause;
import org.spongepowered.api.registry.DefaultedRegistryReference;
import org.spongepowered.api.util.Tristate;
import org.spongepowered.common.bridge.adventure.BossBarBridge;
import org.spongepowered.common.bridge.world.BossEventBridge;

import java.text.MessageFormat;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

public final class SpongeAdventure {

    public static final PrimitiveCodec<Component> STRING_CODEC = new PrimitiveCodec<>() {
        @Override
        public <T> DataResult<Component> read(final DynamicOps<T> ops, final T input) {
            return ops.getStringValue(input).map(GsonComponentSerializer.gson()::deserialize);
        }

        @Override
        public <T> T write(final DynamicOps<T> ops, final Component value) {
            return ops.createString(GsonComponentSerializer.gson().serialize(value));
        }

        @Override
        public String toString() {
            return "String[Component]";
        }
    };

    public static final ComponentRenderer<SpongeRendererContext> SPONGE_VIRTUAL_COMPONENT_RENDERER = new ComponentRenderer<SpongeRendererContext>() {

        @Override
        public @NotNull Component render(final @NotNull Component component, final @NotNull SpongeRendererContext context) {
            if (component instanceof final VirtualComponent virtualComponent) {
                return this.renderVirtual(virtualComponent, context);
            }
            return component;
        }

        public @NonNull Component renderVirtual(final @NonNull VirtualComponent component, final @NonNull SpongeRendererContext context) {
            if (component.renderer() instanceof final AudienceVirtualComponentRenderer audienceVirtualComponentRenderer) {
                final @Nullable Audience audience = context.audience();
                if (audience != null) {
                    return audienceVirtualComponentRenderer.apply(audience).asComponent();
                }
            }
            return component;
        }
    };

    public static final ComponentRenderer<SpongeRendererContext> SPONGE_COMPONENT_RENDERER = new TranslatableComponentRenderer<>() {

        @Override
        protected @NonNull Component renderVirtual(final @NonNull VirtualComponent component, final @NonNull SpongeRendererContext context) {
            return SpongeAdventure.SPONGE_VIRTUAL_COMPONENT_RENDERER.render(component, context);
        }

        @Override
        protected @Nullable MessageFormat translate(final @NonNull String key, final @NonNull SpongeRendererContext context) {
            return GlobalTranslator.translator().translate(key, context.locale());
        }

        @Override
        protected @NonNull Component renderTranslatable(final @NonNull TranslatableComponent component, final @NonNull SpongeRendererContext context) {
            final TriState anyTranslations = GlobalTranslator.translator().hasAnyTranslations();
            if (anyTranslations != TriState.FALSE) {
                final @Nullable Component translated = GlobalTranslator.translator().translate(component, context.locale());
                return translated != null ? translated : super.renderTranslatable(component, context);
            }
            return component;
        }
    };

    public static final ComponentRenderer<Pointered> SPONGE_COMPONENT_RENDERER_PTR = SpongeAdventure.SPONGE_COMPONENT_RENDERER.mapContext(SpongeRendererContext::new);

    public static final ConfigurateComponentSerializer CONFIGURATE = ConfigurateComponentSerializer.builder()
        .scalarSerializer(GsonComponentSerializer.gson())
        .build();

    private static final Set<ServerBossEvent> ACTIVE_BOSS_BARS = ConcurrentHashMap.newKeySet();

    // --------------
    // ---- Core ----
    // --------------

    public static TriState asAdventure(final Tristate state) {
        if (state == Tristate.UNDEFINED) {
            return TriState.NOT_SET;
        } else if (state == Tristate.FALSE) {
            return TriState.FALSE;
        } else if (state == Tristate.TRUE) {
            return TriState.TRUE;
        }
        throw new IllegalArgumentException(state.name());
    }

    // -------------
    // ---- Key ----
    // -------------

    public static Key asAdventure(final Identifier key) {
        return (Key) (Object) key;
    }

    public static Key asAdventure(final FontDescription description) {
        return switch (description) {
            case null -> null;
            case FontDescription.Resource fr -> Key.key(fr.id().toString());
            case FontDescription.AtlasSprite as -> Key.key(as.spriteId().toString());
            default -> throw new IllegalStateException("Unexpected value: " + description);
        };
    }

    // ------------------------
    // ---- ChatType.Bound ----
    // ------------------------

    public static ChatType.Bound asVanilla(final RegistryAccess access, final net.kyori.adventure.chat.ChatType.Bound adv) {
        if ((Object) adv instanceof ChatType.Bound vanilla) {
            return vanilla;
        }

        ChatType.Bound vanilla = ChatType.bind(
            ResourceKey.create(Registries.CHAT_TYPE, SpongeAdventure.asVanilla(adv.type().key())),
            access,
            SpongeAdventure.asVanilla(adv.name())
        );

        if (adv.target() != null) {
            vanilla = vanilla.withTargetName(SpongeAdventure.asVanilla(adv.target()));
        }

        return vanilla;
    }

    // -------------------
    // ---- Component ----
    // -------------------

    public static net.minecraft.network.chat.Component asVanilla(final Component component) {
        if (component == Component.empty()) {
            return net.minecraft.network.chat.Component.empty();
        }
        return AdventureCommon.HOOKS.createWrappedComponent(component, null, SpongeAdventure.SPONGE_COMPONENT_RENDERER_PTR, NonWrappingComponentSerializer.INSTANCE);
    }

    public static Component asAdventure(final net.minecraft.network.chat.Component component) {
        return NonWrappingComponentSerializer.INSTANCE.deserialize(component);
    }

    public static Component render(final net.minecraft.network.chat.Component component, final Pointered context) {
        if (component instanceof WrappedComponent wrapped) {
            return wrapped.rendered(context).wrapped();
        }
        return SpongeAdventure.render(SpongeAdventure.asAdventure(component), context);
    }

    public static Component render(final Component component, final Pointered context) {
        return SpongeAdventure.SPONGE_COMPONENT_RENDERER_PTR.render(component, context);
    }

    public static Style asAdventure(final net.minecraft.network.chat.Style style) {
        return SpongeAdventure.asAdventure(net.minecraft.network.chat.Component.empty().setStyle(style)).style();
    }

    public static net.minecraft.network.chat.Style asVanilla(final Style style) {
        return SpongeAdventure.asVanilla(Component.empty().style(style)).getStyle();
    }

    public static Component asAdventure(final Message message) {
        if (message instanceof net.minecraft.network.chat.Component) {
            return SpongeAdventure.asAdventure((net.minecraft.network.chat.Component) message);
        } else if (message instanceof Component) {
            return (Component) message;
        }
        return Component.text(message.getString());
    }

    public static ChatFormatting asVanilla(final NamedTextColor color) {
        if (color == NamedTextColor.BLACK) {
            return ChatFormatting.BLACK;
        } else if (color == NamedTextColor.DARK_BLUE) {
            return ChatFormatting.DARK_BLUE;
        } else if (color == NamedTextColor.DARK_GREEN) {
            return ChatFormatting.DARK_GREEN;
        } else if (color == NamedTextColor.DARK_AQUA) {
            return ChatFormatting.DARK_AQUA;
        } else if (color == NamedTextColor.DARK_RED) {
            return ChatFormatting.DARK_RED;
        } else if (color == NamedTextColor.DARK_PURPLE) {
            return ChatFormatting.DARK_PURPLE;
        } else if (color == NamedTextColor.GOLD) {
            return ChatFormatting.GOLD;
        } else if (color == NamedTextColor.GRAY) {
            return ChatFormatting.GRAY;
        } else if (color == NamedTextColor.DARK_GRAY) {
            return ChatFormatting.DARK_GRAY;
        } else if (color == NamedTextColor.BLUE) {
            return ChatFormatting.BLUE;
        } else if (color == NamedTextColor.GREEN) {
            return ChatFormatting.GREEN;
        } else if (color == NamedTextColor.AQUA) {
            return ChatFormatting.AQUA;
        } else if (color == NamedTextColor.RED) {
            return ChatFormatting.RED;
        } else if (color == NamedTextColor.LIGHT_PURPLE) {
            return ChatFormatting.LIGHT_PURPLE;
        } else if (color == NamedTextColor.YELLOW) {
            return ChatFormatting.YELLOW;
        } else if (color == NamedTextColor.WHITE) {
            return ChatFormatting.WHITE;
        }
        throw new IllegalArgumentException();
    }

    public static @Nullable TextColor asAdventure(final ChatFormatting formatting) {
        if (formatting == null) {
            return null;
        }
        final Integer color = formatting.getColor();
        if (color == null) {
            return null;
        }
        return TextColor.color(color);
    }

    public static @Nullable NamedTextColor asAdventureNamed(final @Nullable ChatFormatting color) {
        if (color == null) {
            return null;
        }
        return switch (color) {
            case BLACK -> NamedTextColor.BLACK;
            case DARK_BLUE -> NamedTextColor.DARK_BLUE;
            case DARK_GREEN -> NamedTextColor.DARK_GREEN;
            case DARK_AQUA -> NamedTextColor.DARK_AQUA;
            case DARK_RED -> NamedTextColor.DARK_RED;
            case DARK_PURPLE -> NamedTextColor.DARK_PURPLE;
            case GOLD -> NamedTextColor.GOLD;
            case GRAY -> NamedTextColor.GRAY;
            case DARK_GRAY -> NamedTextColor.DARK_GRAY;
            case BLUE -> NamedTextColor.BLUE;
            case GREEN -> NamedTextColor.GREEN;
            case AQUA -> NamedTextColor.AQUA;
            case RED -> NamedTextColor.RED;
            case LIGHT_PURPLE -> NamedTextColor.LIGHT_PURPLE;
            case YELLOW -> NamedTextColor.YELLOW;
            default -> NamedTextColor.WHITE; // White color is also just defaulting to white
        };
    }

    // -----------------
    // ---- BossBar ----
    // -----------------

    public static BossBar asAdventure(final BossEvent bar) {
        return ((BossEventBridge) bar).bridge$asAdventure();
    }

    public static ServerBossEvent asVanillaServer(final BossBar bar) {
        return ((BossBarBridge) bar).bridge$asVanillaServerBar();
    }

    public static BossEvent.BossBarColor asVanilla(final BossBar.Color color) {
        if (color == BossBar.Color.PINK) {
            return BossEvent.BossBarColor.PINK;
        } else if (color == BossBar.Color.BLUE) {
            return BossEvent.BossBarColor.BLUE;
        } else if (color == BossBar.Color.RED) {
            return BossEvent.BossBarColor.RED;
        } else if (color == BossBar.Color.GREEN) {
            return BossEvent.BossBarColor.GREEN;
        } else if (color == BossBar.Color.YELLOW) {
            return BossEvent.BossBarColor.YELLOW;
        } else if (color == BossBar.Color.PURPLE) {
            return BossEvent.BossBarColor.PURPLE;
        } else if (color == BossBar.Color.WHITE) {
            return BossEvent.BossBarColor.WHITE;
        }
        throw new IllegalArgumentException(color.name());
    }

    public static BossBar.Color asAdventure(final BossEvent.BossBarColor color) {
        if (color == BossEvent.BossBarColor.PINK) {
            return BossBar.Color.PINK;
        } else if (color == BossEvent.BossBarColor.BLUE) {
            return BossBar.Color.BLUE;
        } else if (color == BossEvent.BossBarColor.RED) {
            return BossBar.Color.RED;
        } else if (color == BossEvent.BossBarColor.GREEN) {
            return BossBar.Color.GREEN;
        } else if (color == BossEvent.BossBarColor.YELLOW) {
            return BossBar.Color.YELLOW;
        } else if (color == BossEvent.BossBarColor.PURPLE) {
            return BossBar.Color.PURPLE;
        } else if (color == BossEvent.BossBarColor.WHITE) {
            return BossBar.Color.WHITE;
        }
        throw new IllegalArgumentException(color.name());
    }

    public static BossEvent.BossBarOverlay asVanilla(final BossBar.Overlay overlay) {
        if (overlay == BossBar.Overlay.PROGRESS) {
            return BossEvent.BossBarOverlay.PROGRESS;
        } else if (overlay == BossBar.Overlay.NOTCHED_6) {
            return BossEvent.BossBarOverlay.NOTCHED_6;
        } else if (overlay == BossBar.Overlay.NOTCHED_10) {
            return BossEvent.BossBarOverlay.NOTCHED_10;
        } else if (overlay == BossBar.Overlay.NOTCHED_12) {
            return BossEvent.BossBarOverlay.NOTCHED_12;
        } else if (overlay == BossBar.Overlay.NOTCHED_20) {
            return BossEvent.BossBarOverlay.NOTCHED_20;
        }
        throw new IllegalArgumentException(overlay.name());
    }

    public static BossBar.Overlay asAdventure(final BossEvent.BossBarOverlay overlay) {
        if (overlay == BossEvent.BossBarOverlay.PROGRESS) {
            return BossBar.Overlay.PROGRESS;
        } else if (overlay == BossEvent.BossBarOverlay.NOTCHED_6) {
            return BossBar.Overlay.NOTCHED_6;
        } else if (overlay == BossEvent.BossBarOverlay.NOTCHED_10) {
            return BossBar.Overlay.NOTCHED_10;
        } else if (overlay == BossEvent.BossBarOverlay.NOTCHED_12) {
            return BossBar.Overlay.NOTCHED_12;
        } else if (overlay == BossEvent.BossBarOverlay.NOTCHED_20) {
            return BossBar.Overlay.NOTCHED_20;
        }
        throw new IllegalArgumentException(overlay.name());
    }

    public static Set<BossBar.Flag> asAdventureFlags(final boolean darkenScreen, final boolean playBossMusic, final boolean createWorldFog) {
        final Set<BossBar.Flag> flags = EnumSet.noneOf(BossBar.Flag.class);
        if (darkenScreen) {
            flags.add(BossBar.Flag.DARKEN_SCREEN);
        }
        if (playBossMusic) {
            flags.add(BossBar.Flag.PLAY_BOSS_MUSIC);
        }
        if (createWorldFog) {
            flags.add(BossBar.Flag.CREATE_WORLD_FOG);
        }
        return flags;
    }

    @SuppressWarnings({"rawtypes", "unchecked" })
    public static DataComponentPatch asVanilla(final Map<Key, DataComponentValue> componentMap) {
        if (componentMap == null) {
            return DataComponentPatch.EMPTY;
        }
        final DataComponentPatch.Builder builder = DataComponentPatch.builder();
        componentMap.forEach((key, value) -> BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(SpongeAdventure.asVanilla(key)).ifPresent(type -> {
            if (value instanceof SpongeDataComponentValue(Optional value1)) {
                builder.set((DataComponentType) type, value1.orElse(null));
            }
        }));
        return builder.build();
    }

    public static Map<Key, DataComponentValue> asAdventure(final DataComponentPatch components) {
        if (components == null) {
            return Map.of();
        }

        Map<Key, DataComponentValue> map = new HashMap<>();
        components.entrySet().forEach(entry -> {
            final Identifier key = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(entry.getKey());
            map.put(SpongeAdventure.asAdventure(key), new SpongeDataComponentValue<>(entry.getValue()));
        });
        return map;
    }

    public static @Nullable Integer asVanillaNullable(@Nullable ShadowColor shadowColor) {
        if (shadowColor == null) {
            return null;
        }

        return shadowColor.value();
    }

    private record SpongeDataComponentValue<T>(Optional<T> value) implements DataComponentValue {

    }

    // Key

    public static Identifier asVanilla(final Key key) {
        if ((Object) key instanceof Identifier) {
            return (Identifier) (Object) key;
        }
        return Identifier.fromNamespaceAndPath(key.namespace(), key.value());
    }

    public static @Nullable Identifier asVanillaLocation(final @Nullable Key key) {
        if (key == null) {
            return null;
        }
        return Identifier.fromNamespaceAndPath(key.namespace(), key.value());
    }

    public static @Nullable FontDescription asVanillaFontDescription(final @Nullable Key key) {
        if (key == null) {
            return null;
        }
        return new FontDescription.Resource(SpongeAdventure.asVanilla(key));
    }

    // Sound

    public static Sound.Source asAdventure(final SoundSource source) {
        return switch (source) {
            case MASTER -> Sound.Source.MASTER;
            case MUSIC -> Sound.Source.MUSIC;
            case RECORDS -> Sound.Source.RECORD;
            case WEATHER -> Sound.Source.WEATHER;
            case BLOCKS -> Sound.Source.BLOCK;
            case HOSTILE -> Sound.Source.HOSTILE;
            case NEUTRAL -> Sound.Source.NEUTRAL;
            case PLAYERS -> Sound.Source.PLAYER;
            case AMBIENT -> Sound.Source.AMBIENT;
            case VOICE -> Sound.Source.VOICE;
            case UI -> Sound.Source.UI;
        };
    }

    public static SoundSource asVanilla(final Sound.Source source) {
        return switch (source) {
            case MASTER -> SoundSource.MASTER;
            case MUSIC -> SoundSource.MUSIC;
            case RECORD -> SoundSource.RECORDS;
            case WEATHER -> SoundSource.WEATHER;
            case BLOCK -> SoundSource.BLOCKS;
            case HOSTILE -> SoundSource.HOSTILE;
            case NEUTRAL -> SoundSource.NEUTRAL;
            case PLAYER -> SoundSource.PLAYERS;
            case AMBIENT -> SoundSource.AMBIENT;
            case VOICE -> SoundSource.VOICE;
            case UI -> SoundSource.UI;
        };
    }

    public static @Nullable SoundSource asVanillaNullable(final Sound.@Nullable Source source) {
        if (source == null) {
            return null;
        }
        return SpongeAdventure.asVanilla(source);
    }

    public static class Factory implements SpongeComponents.Factory {
        private static final ClickCallback.Options CALLBACK_OPTIONS = ClickCallback.Options.builder().uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(10)).build();

        @Override
        public @NonNull ClickEvent callbackClickEvent(final @NonNull Consumer<CommandCause> callback) {
            Objects.requireNonNull(callback);
            return ClickEvent.callback((audience -> callback.accept((CommandCause) audience)), Factory.CALLBACK_OPTIONS);
        }

        @Override
        @SafeVarargs
        public final @NonNull Component render(
            final @NonNull Component component,
            final @NonNull CommandCause senderContext,
            final @NonNull Audience viewer,
            final @NonNull DefaultedRegistryReference<ResolveOperation> firstOperation,
            final @NonNull DefaultedRegistryReference<ResolveOperation> @NonNull ... otherOperations
        ) {
            Component output = Objects.requireNonNull(component, "component");
            Objects.requireNonNull(senderContext, "senderContext");

            output = ((SpongeResolveOperation) Objects.requireNonNull(firstOperation, "firstOperation").get())
                .resolve(output, senderContext, viewer);

            for (final DefaultedRegistryReference<ResolveOperation> ref : otherOperations) {
                output = ((SpongeResolveOperation) ref.get()).resolve(output, senderContext, viewer);
            }
            return output;
        }

        @Override
        @SafeVarargs
        public final @NonNull Component render(
            final @NonNull Component component,
            final @NonNull CommandCause senderContext,
            final @NonNull DefaultedRegistryReference<ResolveOperation> firstOperation,
            final @NonNull DefaultedRegistryReference<ResolveOperation> @NonNull ... otherOperations
        ) {
            return this.render(component, senderContext, null, firstOperation, otherOperations);
        }

        @Override
        public ComponentFlattener flattener() {
            return AdventureCommon.FLATTENER;
        }

        @Override
        public VirtualComponent receiverVirtualComponent(final @NonNull Function<Audience, ComponentLike> apply, final @NonNull String fallbackValue) {
            return Component.virtual(Audience.class, new AudienceVirtualComponentRenderer(apply, fallbackValue));
        }
    }

    // Boss bar tracking
    // So we can update viewed bars for players when their locales change

    public static void registerBossBar(final ServerBossEvent mcBar) {
        SpongeAdventure.ACTIVE_BOSS_BARS.add(mcBar);
    }

    public static void unregisterBossBar(final ServerBossEvent mcBar) {
        SpongeAdventure.ACTIVE_BOSS_BARS.remove(mcBar);
    }

    public static void forEachBossBar(final Consumer<ServerBossEvent> info) {
        SpongeAdventure.ACTIVE_BOSS_BARS.forEach(info);
    }
}
