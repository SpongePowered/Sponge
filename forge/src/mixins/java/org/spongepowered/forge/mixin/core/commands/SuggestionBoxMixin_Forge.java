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
package org.spongepowered.forge.mixin.core.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.commands.arguments.SerializableArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.ConnectionType;
import net.minecraftforge.network.NetworkContext;
import net.minecraftforge.server.command.CommandHelper;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.command.CommandCause;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.service.permission.Subject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.common.SpongeCommon;
import org.spongepowered.common.bridge.commands.CommandSourceStackBridge;
import org.spongepowered.common.command.brigadier.tree.ClientCommandTreeConverter;
import org.spongepowered.common.command.manager.SpongeCommandManager;
import org.spongepowered.common.command.resolver.SpongeSuggestionTreeResolver;
import org.spongepowered.common.event.tracking.PhaseTracker;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Function;

@Mixin(SuggestionBox.class)
public abstract class SuggestionBoxMixin_Forge {

    // The tree a player is sent is the one Sponge resolves for them, non Brigadier commands included
    @SuppressWarnings({"unchecked", "rawtypes"})
    @Redirect(method = "toPacket", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/server/command/CommandHelper;mergeCommandNode(Lcom/mojang/brigadier/tree/CommandNode;Lcom/mojang/brigadier/tree/CommandNode;Ljava/util/Map;Ljava/lang/Object;Lcom/mojang/brigadier/Command;Ljava/util/function/Function;)V"))
    private <S, T> void forge$fillFromSpongeTree(
        final CommandNode<S> dispatcherRoot,
        final CommandNode<T> packetRoot,
        final Map<CommandNode<S>, CommandNode<T>> converted,
        final S commandFilter,
        final Command<T> execute,
        final Function<SuggestionProvider<S>, SuggestionProvider<T>> suggestions,
        final ServerPlayer player
    ) {
        final @Nullable SpongeCommandManager manager = SpongeCommandManager.get(player.level().getServer());
        if (manager == null) {
            CommandHelper.mergeCommandNode(dispatcherRoot, packetRoot, converted, commandFilter, execute, suggestions);
            return;
        }
        try (final CauseStackManager.StackFrame frame = PhaseTracker.getInstance().pushCauseFrame()) {
            frame.pushCause(player);
            frame.addContext(EventContextKeys.SUBJECT, (Subject) player);
            final CommandCause sourceToUse = ((CommandSourceStackBridge) player.createCommandSourceStack()).bridge$withCurrentCause();

            final RootCommandNode<CommandSourceStack> spongeRoot = manager.getDispatcher().getRoot();
            final RootCommandNode<CommandSourceStack> rootSuggestion = new RootCommandNode<>();
            // We use this because the redirects should be a 1:1 mapping (which is what this map is for).
            final IdentityHashMap<CommandNode<CommandSourceStack>, CommandNode<CommandSourceStack>> idMap = new IdentityHashMap<>();
            idMap.put(spongeRoot, rootSuggestion);
            new SpongeSuggestionTreeResolver((CommandSourceStack) sourceToUse, idMap, new IdentityHashMap<>(), manager)
                .fillSuggestions(spongeRoot, rootSuggestion);

            for (final CommandNode<CommandSourceStack> node : manager.getNonBrigadierSuggestions(sourceToUse)) {
                rootSuggestion.addChild(node);
            }

            for (final CommandNode<SuggestionContext> node : new ClientCommandTreeConverter().convert(rootSuggestion).getChildren()) {
                packetRoot.addChild((CommandNode) node);
            }
        } catch (final RuntimeException e) {
            // A tree that cannot be sent costs the player their completions, not their connection
            SpongeCommon.logger().error("Could not build the command tree for {}", player.getGameProfile().name(), e);
        }
    }

    // CommandTreeCleaner copies the tree with a HashMap, which merges argument nodes that only differ in what they
    // suggest: the copy here keeps every node apart
    @SuppressWarnings("unchecked")
    @Redirect(method = "toPacket", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/server/command/CommandHelper;filterCommandList(Lnet/minecraft/network/Connection;Lcom/mojang/brigadier/tree/RootCommandNode;)Lcom/mojang/brigadier/tree/RootCommandNode;"))
    private static RootCommandNode<SuggestionContext> forge$filterWithoutMerging(
        final Connection connection,
        final RootCommandNode<SuggestionContext> root
    ) {
        if (NetworkContext.get(connection).getType() != ConnectionType.VANILLA) {
            return root;
        }
        return (RootCommandNode<SuggestionContext>) SuggestionBoxMixin_Forge.forge$vanillaArgumentsOnly(
            root,
            new IdentityHashMap<>()
        );
    }

    private static <S> CommandNode<S> forge$vanillaArgumentsOnly(
        final CommandNode<S> node,
        final Map<CommandNode<S>, CommandNode<S>> copies
    ) {
        final @Nullable CommandNode<S> existing = copies.get(node);
        if (existing != null) {
            return existing;
        }
        final CommandNode<S> copy;
        if (node instanceof RootCommandNode<S>) {
            copy = new RootCommandNode<>();
        } else {
            final ArgumentBuilder<S, ?> builder = node.createBuilder();
            if (node.getRedirect() != null) {
                if (SuggestionBoxMixin_Forge.forge$isVanilla(node.getRedirect())) {
                    builder.forward(
                        SuggestionBoxMixin_Forge.forge$vanillaArgumentsOnly(node.getRedirect(), copies),
                        node.getRedirectModifier(),
                        node.isFork()
                    );
                } else {
                    builder.redirect(null);
                }
            }
            copy = builder.build();
        }
        copies.put(node, copy);
        for (final CommandNode<S> child : node.getChildren()) {
            if (SuggestionBoxMixin_Forge.forge$isVanilla(child)) {
                copy.addChild(SuggestionBoxMixin_Forge.forge$vanillaArgumentsOnly(child, copies));
            }
        }
        return copy;
    }

    // As CommandHelper#filterCommandList: a vanilla client can only read argument types of these namespaces
    private static boolean forge$isVanilla(final CommandNode<?> node) {
        if (!(node instanceof final ArgumentCommandNode<?, ?> argument)) {
            return true;
        }
        final SerializableArgument.Type<?> type = SerializableArgument.unwrapOrThrow(argument.getType()).type();
        final @Nullable Identifier id = BuiltInRegistries.COMMAND_ARGUMENT_TYPE.getKey(type);
        return id != null && (id.getNamespace().equals("minecraft") || id.getNamespace().equals("brigadier"));
    }
}
