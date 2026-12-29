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
package org.spongepowered.neoforge.mixin.core.commands;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.CommandEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.bridge.commands.CommandsBridge;
import org.spongepowered.common.command.brigadier.dispatcher.SpongeCommandDispatcher;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.launch.Launch;
import org.spongepowered.plugin.PluginContainer;

@Mixin(Commands.class)
public abstract class CommandsMixin_Neo implements CommandsBridge {

    // A command that a plugin ended in the pre event is over, so mods are not offered it to run or cancel
    @Redirect(method = "performCommand",
        at = @At(value = "INVOKE", target = "Lnet/neoforged/bus/api/IEventBus;post(Lnet/neoforged/bus/api/Event;)Lnet/neoforged/bus/api/Event;"))
    private static Event neo$skipCommandEndedByPlugin(final IEventBus bus, final Event event) {
        final Command<?> command = ((CommandEvent) event).getParseResults().getParseResults().getContext().getCommand();
        if (command instanceof SpongeCommandDispatcher.EndedByPlugin) {
            return event;
        }
        return bus.post(event);
    }

    // Commands#<init> registers under a frame naming Minecraft as the owner: mods register their own commands
    @WrapOperation(method = "registerVanillaCommands", at = @At(value = "INVOKE",
        target = "Lnet/neoforged/neoforge/event/EventHooks;onCommandRegister(Lcom/mojang/brigadier/CommandDispatcher;Lnet/minecraft/commands/Commands$CommandSelection;Lnet/minecraft/commands/CommandBuildContext;)V"))
    private static void neo$registerModCommandsAsMods(
        final CommandDispatcher<CommandSourceStack> dispatcher,
        final Commands.CommandSelection selection,
        final CommandBuildContext context,
        final Operation<Void> original
    ) {
        // Commands#<init> only pushes that frame once the plugins are loaded, as Bootstrap#validate runs before
        if (!Launch.instance().pluginManager().isReady()) {
            original.call(dispatcher, selection, context);
            return;
        }
        final PhaseTracker tracker = PhaseTracker.getInstance();
        final PluginContainer minecraft = Launch.instance().minecraftPlugin();
        if (tracker.peekCause() != minecraft) {
            original.call(dispatcher, selection, context);
            return;
        }
        tracker.popCause();
        try {
            original.call(dispatcher, selection, context);
        } finally {
            tracker.pushCause(minecraft);
        }
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void neo$tellDispatcherCommandsAreRegistered(final CallbackInfo ci) {
        this.bridge$endVanillaRegistration();
    }
}
