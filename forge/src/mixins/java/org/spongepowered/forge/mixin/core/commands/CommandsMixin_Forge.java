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

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.eventbus.api.bus.CancellableEventBus;
import net.minecraftforge.eventbus.internal.Event;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.accessor.commands.ParseBox_ResultAccessor;
import org.spongepowered.common.bridge.commands.CommandsBridge;
import org.spongepowered.common.command.brigadier.dispatcher.SpongeCommandDispatcher;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.launch.Launch;
import org.spongepowered.plugin.PluginContainer;

@Mixin(Commands.class)
public abstract class CommandsMixin_Forge implements CommandsBridge {

    // A command that a plugin ended in the pre event is over, so mods are not offered it to run or cancel
    @Redirect(method = "performCommand",
        at = @At(value = "INVOKE", target = "Lnet/minecraftforge/eventbus/api/bus/CancellableEventBus;post(Lnet/minecraftforge/eventbus/internal/Event;)Z"))
    private static boolean forge$skipCommandEndedByPlugin(
        final CancellableEventBus<CommandEvent> bus,
        final Event event
    ) {
        final ParseBox_ResultAccessor parse = (ParseBox_ResultAccessor) ((CommandEvent) event).getParseResults();
        final Command<?> command = parse.accessor$parseResults().getContext().getCommand();
        if (command instanceof SpongeCommandDispatcher.EndedByPlugin) {
            return false;
        }
        return bus.post((CommandEvent) event);
    }

    // Commands#<init> registers under a frame naming Minecraft as the owner: mods register their own commands
    @WrapOperation(method = "registerVanillaCommands", at = @At(value = "INVOKE",
        target = "Lnet/minecraftforge/event/ForgeEventFactory;onCommandRegister(Lcom/mojang/brigadier/CommandDispatcher;Lnet/minecraft/commands/Commands$CommandSelection;Lnet/minecraft/commands/CommandBuildContext;)V"))
    private static void forge$registerModCommandsAsMods(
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
    private void forge$tellDispatcherCommandsAreRegistered(final CallbackInfo ci) {
        this.bridge$endVanillaRegistration();
    }
}
