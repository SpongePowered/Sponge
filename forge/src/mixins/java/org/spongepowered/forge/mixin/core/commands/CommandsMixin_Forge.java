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
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.eventbus.api.bus.CancellableEventBus;
import net.minecraftforge.eventbus.internal.Event;
import org.spongepowered.api.command.CommandCause;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.service.permission.Subject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.bridge.commands.CommandSourceStackBridge;
import org.spongepowered.common.bridge.commands.CommandsBridge;
import org.spongepowered.common.command.brigadier.dispatcher.SpongeCommandDispatcher;
import org.spongepowered.common.command.manager.SpongeCommandManager;
import org.spongepowered.common.command.resolver.SpongeSuggestionTreeResolver;
import org.spongepowered.common.event.tracking.PhaseTracker;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Function;

@Mixin(Commands.class)
public abstract class CommandsMixin_Forge implements CommandsBridge {

    private SpongeCommandManager impl$commandManager;

    // A command that a plugin ended in the pre event is over, so mods are not offered it to run or cancel
    @Redirect(method = "performCommand",
        at = @At(value = "INVOKE", target = "Lnet/minecraftforge/eventbus/api/bus/CancellableEventBus;post(Lnet/minecraftforge/eventbus/internal/Event;)Z"))
    private boolean forge$skipCommandEndedByPlugin(final CancellableEventBus<CommandEvent> bus, final Event event) {
        final CommandEvent commandEvent = (CommandEvent) event;
        final Command<?> command = commandEvent.getParseResults().getContext().getCommand();
        if (command instanceof SpongeCommandDispatcher.EndedByPlugin) {
            return false;
        }
        return bus.post(commandEvent);
    }

    @SuppressWarnings("unchecked")
    @Redirect(method = "sendCommands", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/server/command/CommandHelper;mergeCommandNode(Lcom/mojang/brigadier/tree/CommandNode;Lcom/mojang/brigadier/tree/CommandNode;Ljava/util/Map;Ljava/lang/Object;Lcom/mojang/brigadier/Command;Ljava/util/function/Function;)V"))
    private <S, T> void impl$addNonBrigSuggestions(
        final CommandNode<S> rootCommandNode,
        final CommandNode<T> rootSuggestion,
        final Map<CommandNode<S>, CommandNode<T>> commandToSuggestion,
        final S source,
        final Command<T> execute,
        final Function<SuggestionProvider<S>, SuggestionProvider<T>> commandToSuggestionFunction,
        final ServerPlayer player
    ) {
        try (final CauseStackManager.StackFrame frame = PhaseTracker.getInstance().pushCauseFrame()) {
            frame.pushCause(player);
            frame.addContext(EventContextKeys.SUBJECT, (Subject) player);
            final CommandCause sourceToUse = ((CommandSourceStackBridge) source).bridge$withCurrentCause();

            // We use this because the redirects should be a 1:1 mapping (which is what this map is for).
            final IdentityHashMap<CommandNode<CommandSourceStack>, CommandNode<CommandSourceStack>> idMap = new IdentityHashMap(commandToSuggestion);
            new SpongeSuggestionTreeResolver((CommandSourceStack) sourceToUse, idMap, new IdentityHashMap<>(), this.impl$commandManager)
                .fillSuggestions((CommandNode<CommandSourceStack>) rootCommandNode, (CommandNode<CommandSourceStack>) rootSuggestion);

            for (final CommandNode<CommandSourceStack> node : this.impl$commandManager.getNonBrigadierSuggestions(sourceToUse)) {
                rootSuggestion.addChild((CommandNode<T>) node);
            }
        }
    }

    @Inject(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/event/ForgeEventFactory;onCommandRegister(Lcom/mojang/brigadier/CommandDispatcher;Lnet/minecraft/commands/Commands$CommandSelection;Lnet/minecraft/commands/CommandBuildContext;)V", unsafe = true))
    private void forge$tellDispatcherCommandsAreRegistered(final CallbackInfo ci) {
        this.bridge$endVanillaRegistration();
    }
}
