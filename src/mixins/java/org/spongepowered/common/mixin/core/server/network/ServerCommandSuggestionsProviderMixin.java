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
package org.spongepowered.common.mixin.core.server.network;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommandSuggestionsProvider;
import org.spongepowered.api.command.CommandCause;
import org.spongepowered.api.command.manager.CommandMapping;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.common.command.manager.SpongeCommandManager;
import org.spongepowered.common.command.registrar.BrigadierBasedRegistrar;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.util.CommandUtil;

import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

@Mixin(ServerCommandSuggestionsProvider.class)
public abstract class ServerCommandSuggestionsProviderMixin {

    // @formatter:off
    @Shadow @Final private ServerPlayer player;
    // @formatter:on

    /*
     * Requests are answered from a server task or the player's tick, outside the packet's cause frame, so the
     * command source this creates would have the game as its root instead of the player.
     */
    @WrapMethod(method = "tryProcessRequest")
    private void impl$pushPlayerForSuggestions(final Operation<Void> original) {
        try (final CauseStackManager.StackFrame frame = PhaseTracker.getInstance().pushCauseFrame()) {
            frame.pushCause(this.player);
            original.call();
        }
    }

    @Redirect(method = "tryProcessRequest",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/brigadier/CommandDispatcher;parse(Lcom/mojang/brigadier/StringReader;Ljava/lang/Object;)Lcom/mojang/brigadier/ParseResults;",
                    remap = false
            )
    )
    private ParseResults<CommandSourceStack> impl$informParserThisIsASuggestionCheck(final CommandDispatcher<CommandSourceStack> commandDispatcher,
            final StringReader command,
            final Object source) {
        return SpongeCommandManager.get(this.player.level().getServer()).getDispatcher().parse(command, (CommandSourceStack) source, true);
    }

    /*
     * Aliases and commands from registrars that are not brigadier based are not nodes in the dispatcher, so Sponge
     * answers them here, where vanilla's throttle and its error handling still apply.
     */
    @WrapOperation(method = "tryProcessRequest",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/brigadier/CommandDispatcher;getCompletionSuggestions(Lcom/mojang/brigadier/ParseResults;)Ljava/util/concurrent/CompletableFuture;",
                    remap = false
            )
    )
    private CompletableFuture<Suggestions> impl$suggestNonBrigadierCommands(
        final CommandDispatcher<CommandSourceStack> dispatcher,
        final ParseResults<CommandSourceStack> parse,
        final Operation<CompletableFuture<Suggestions>> original
    ) {
        final String rawCommand = parse.getReader().getString();
        final String[] command = CommandUtil.extractCommandString(rawCommand);
        final CommandCause cause = (CommandCause) parse.getContext().getSource();
        final SpongeCommandManager manager = SpongeCommandManager.get(this.player.level().getServer());
        if (!rawCommand.contains(" ")) {
            final SuggestionsBuilder builder = new SuggestionsBuilder(command[0], 0);
            if (command[0].isEmpty()) {
                manager.getAliasesForCause(cause).forEach(builder::suggest);
            } else {
                manager.getAliasesThatStartWithForCause(cause, command[0]).forEach(builder::suggest);
            }
            return builder.buildFuture();
        }
        final Optional<CommandMapping> mapping = manager.commandMapping(command[0].toLowerCase(Locale.ROOT))
            .filter(x -> !(x.registrar() instanceof BrigadierBasedRegistrar));
        if (mapping.isEmpty()) {
            return original.call(dispatcher, parse);
        }
        if (!mapping.get().registrar().canExecute(cause, mapping.get())) {
            return Suggestions.empty();
        }
        return CommandUtil.createSuggestionsForRawCommand(rawCommand, command, cause, mapping.get()).buildFuture();
    }
}
