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
package org.spongepowered.common.mixin.core.commands;

import net.minecraft.commands.CommandResultCallback;
import net.minecraft.commands.CommandSigningContext;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.util.TaskChainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.command.CommandCause;
import org.spongepowered.api.event.Cause;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.event.EventContext;
import org.spongepowered.api.event.EventContextKey;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.service.permission.PermissionService;
import org.spongepowered.api.world.server.ServerLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.common.accessor.commands.CommandSourceStackAccessor;
import org.spongepowered.common.accessor.world.entity.player.PlayerAccessor;
import org.spongepowered.common.bridge.commands.CommandSourceBridge;
import org.spongepowered.common.bridge.commands.CommandSourceStackBridge;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.service.server.permission.SpongePermissions;
import org.spongepowered.common.util.VecHelper;

import java.util.function.Supplier;

@Mixin(CommandSourceStack.class)
public abstract class CommandSourceStackMixin implements CommandSourceStackBridge {


    //@formatter:off
    @Shadow @Final private CommandSource source;
    @Shadow @Final @Mutable private Vec3 worldPosition;
    @Shadow @Final @Mutable private Vec2 rotation;
    @Shadow @Final @Mutable private ServerLevel level;
    @Shadow @Final @Mutable private PermissionSet permissions;

    @Shadow @Final private CommandSourceStack.NamesProvider namesProvider;
    @Shadow @Final @Nullable private Entity entity;

    @Shadow @Final private MinecraftServer server;
    @Shadow @Final private boolean silent;
    @Shadow @Final private CommandResultCallback resultCallback;
    @Shadow @Final private EntityAnchorArgument.Anchor anchor;
    @Shadow @Final private CommandSigningContext signingContext;

    @Shadow @Final private TaskChainer chatMessageChainer;
    //@formatter:on

    private Cause impl$cause;
    @Nullable private Supplier<String> impl$potentialPermissionNode = null;
    private @Nullable PermissionService impl$permissionService;
    private PermissionSet impl$fallbackPermissions;

    @Inject(method = "<init>(Lnet/minecraft/commands/CommandSource;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec2;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/server/permissions/PermissionSet;Lnet/minecraft/commands/CommandSourceStack$NamesProvider;Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/world/entity/Entity;ZLnet/minecraft/commands/CommandResultCallback;Lnet/minecraft/commands/arguments/EntityAnchorArgument$Anchor;Lnet/minecraft/commands/CommandSigningContext;Lnet/minecraft/util/TaskChainer;)V",
        at = @At("RETURN"))
    private void impl$setCauseOnConstruction(
        final CommandSource source,
        final Vec3 position,
        final Vec2 rotation,
        final ServerLevel level,
        final PermissionSet permissions,
        final CommandSourceStack.NamesProvider namesProvider,
        final MinecraftServer server,
        final @Nullable Entity entity,
        final boolean silent,
        final CommandResultCallback resultCallback,
        final EntityAnchorArgument.Anchor anchor,
        final CommandSigningContext signingContext,
        final TaskChainer chatMessageChainer,
        final CallbackInfo ci
    ) {
        this.impl$cause = PhaseTracker.getInstance().currentCause();
        final EventContext context = this.impl$cause.context();

        context.get(EventContextKeys.LOCATION).ifPresent(x -> {
            this.worldPosition = VecHelper.toVanillaVector3d(x.position());
            this.level = (ServerLevel) x.world();
        });

        context.get(EventContextKeys.ROTATION).ifPresent(x -> this.rotation = new Vec2((float) x.x(), (float) x.y()));
        // Checks that Sponge does not answer itself fall back to the subject's permissions.
        this.impl$fallbackPermissions = permissions;
        context.get(EventContextKeys.SUBJECT).ifPresent(x -> {
            if (x instanceof PlayerAccessor pa) {
                this.impl$fallbackPermissions = pa.invoker$permissions();
            } else if (x instanceof MinecraftServer ms && !ms.isSingleplayer()) {
                this.impl$fallbackPermissions = PermissionSet.ALL_PERMISSIONS;
            }
        });
        this.permissions = (incoming) -> {
            // Datapack functions are compiled before the server exists, so the op level must come from the
            // permission being checked and never from the server.
            if (
                this.impl$potentialPermissionNode != null
                && incoming instanceof Permission.HasCommandLevel(final PermissionLevel opLevel)
            ) {
                final String perm = this.impl$potentialPermissionNode.get();
                // This will register the permission with the first op level we retrieve.
                if (this.impl$permissionService != null) {
                    SpongePermissions.registerPermission(this.impl$permissionService, perm, opLevel);
                } else if (Sponge.isServerAvailable()) {
                    SpongePermissions.registerPermission(Sponge.server().serviceProvider().permissionService(), perm, opLevel);
                }
                return ((CommandCause) this).hasPermission(perm);
            }
            return this.impl$fallbackPermissions.hasPermission(incoming);
        };
    }

    /*
     * All the with* methods copy this CommandSource, so we need to do our own copy.
     * This method MUST be above all other with* return injections so that the cause copy happens
     * FIRST. That way, we don't overwrite any changes we then need to make.
     */
    @Inject(method = {
        "withEntity",
        "withPosition",
        "withRotation(Lnet/minecraft/world/phys/Vec2;)Lnet/minecraft/commands/CommandSourceStack;",
        "withCallback(Lnet/minecraft/commands/CommandResultCallback;)Lnet/minecraft/commands/CommandSourceStack;",
        "withSuppressedOutput",
        "withPermission",
        "withMaximumPermission",
        "withAnchor",
        "withLevel"
    }, at = @At("RETURN"))
    private void impl$copyPermissionOnCopy(final CallbackInfoReturnable<CommandSourceStack> cir) {
        if (cir.getReturnValue() != (Object) this) {
            final CommandSourceStackBridge commandSourceStackBridge = ((CommandSourceStackBridge) cir.getReturnValue());
            commandSourceStackBridge.bridge$setPotentialPermissionNode(this.impl$potentialPermissionNode);
            commandSourceStackBridge.bridge$setCause(this.impl$cause);
            commandSourceStackBridge.bridge$permissionService(this.impl$permissionService);
        }
    }

    /*
     * The constructor gives a copy the subject's permissions when a subject is in the cause, but vanilla asks for
     * these permissions on purpose, such as when a function runs as a game master. withMaximumPermission also
     * comes through here.
     */
    @Inject(method = "withPermission", at = @At("RETURN"))
    private void impl$keepRequestedPermissionsOnCopy(
        final PermissionSet permissions,
        final CallbackInfoReturnable<CommandSourceStack> cir
    ) {
        if (cir.getReturnValue() != (Object) this) {
            ((CommandSourceStackBridge) cir.getReturnValue()).bridge$setFallbackPermissions(permissions);
        }
    }

    @Override
    public CommandCause bridge$withCurrentCause() {
        // Cause is set in ctor.
        final CommandCause instance = (CommandCause) CommandSourceStackAccessor.invoker$new(this.source, this.worldPosition, this.rotation, this.level, this.permissions,
            this.namesProvider, this.server, this.entity, this.silent, this.resultCallback, this.anchor, this.signingContext, this.chatMessageChainer);
        ((CommandSourceStackBridge) instance).bridge$permissionService(this.impl$permissionService);
        return instance;
    }

    /*
     * A note on why we're doing this with the cause manually.
     *
     * When the object is first constructed, we get the cause from the stack manager. However, as the command processor
     * works through the nodes, this entire source may get replaced. We want to keep some of the changes in sync,
     * but the original cause may have gone by the time the source changes. Really, this command source is the analogue
     * of our Cause, NOT our CauseStackManager, so we just need to do `Cause.with(...)` along with their select `with*(...)`
     * methods.
     */

    @Inject(method = "withLevel", at = @At("RETURN"))
    private void impl$updateCauseOnWithWorld(final ServerLevel serverWorld, final CallbackInfoReturnable<CommandSourceStack> cir) {
        if (cir.getReturnValue() != (Object) this) {
            final ServerLocation location = this.impl$cause.context().get(EventContextKeys.LOCATION)
                .map(x -> ServerLocation.of((org.spongepowered.api.world.server.ServerWorld) serverWorld, x.position()))
                .orElseGet(() -> ServerLocation.of((org.spongepowered.api.world.server.ServerWorld) serverWorld,
                    VecHelper.toVector3d(cir.getReturnValue().getPosition())));
            ((CommandSourceStackBridge) cir.getReturnValue()).bridge$setCause(this.impl$applyToCause(EventContextKeys.LOCATION, location));
        }
    }

    @Inject(method = "withPosition", at = @At("RETURN"))
    private void impl$updateCauseOnWithPosition(final Vec3 pos, final CallbackInfoReturnable<CommandSourceStack> cir) {
        if (cir.getReturnValue() != (Object) this) {
            final org.spongepowered.math.vector.Vector3d position = VecHelper.toVector3d(pos);
            final ServerLocation location = this.impl$cause.context().get(EventContextKeys.LOCATION)
                .map(x -> ServerLocation.of(x.world(), position))
                .orElseGet(() -> ServerLocation.of((org.spongepowered.api.world.server.ServerWorld) cir.getReturnValue().getLevel(), position));
            ((CommandSourceStackBridge) cir.getReturnValue()).bridge$setCause(this.impl$applyToCause(EventContextKeys.LOCATION, location));
        }
    }

    @Inject(method = "withRotation(Lnet/minecraft/world/phys/Vec2;)Lnet/minecraft/commands/CommandSourceStack;", at = @At("RETURN"))
    private void impl$updateCauseOnWithRotation(final Vec2 rotation, final CallbackInfoReturnable<CommandSourceStack> cir) {
        if (cir.getReturnValue() != (Object) this) {
            final org.spongepowered.math.vector.Vector3d rot = new org.spongepowered.math.vector.Vector3d(rotation.x, rotation.y, 0); // no roll
            ((CommandSourceStackBridge) cir.getReturnValue()).bridge$setCause(this.impl$applyToCause(EventContextKeys.ROTATION, rot));
        }
    }

    @Override
    public void bridge$setPotentialPermissionNode(final @Nullable Supplier<String> permission) {
        this.impl$potentialPermissionNode = permission;
    }

    @Override
    public void bridge$setCause(final Cause cause) {
        this.impl$cause = cause;
    }

    @Override
    public Cause bridge$getCause() {
        return this.impl$cause;
    }

    @Override
    public CommandSource bridge$getCommandSource() {
        return this.source;
    }

    @Override
    public void bridge$updateFrameFromCommandSource(final CauseStackManager.StackFrame frame) {
        ((CommandSourceBridge) this.source).bridge$addToCauseStack(frame);
    }

    @Override
    public CommandCause bridge$asCommandCause() {
        return (CommandCause) this;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private <T> Cause impl$applyToCause(final EventContextKey<T> key, final T value) {
        final EventContext.Builder builder = EventContext.builder();
        // We don't use from() here as we might need to replace a context
        // See https://github.com/SpongePowered/Sponge/issues/3495
        this.impl$cause.context().asMap().forEach((k, v) -> {
            if (!k.equals(key)) {
                builder.add((EventContextKey) k, v);
            }
        });
        builder.add(key, value);
        return Cause.builder().from(this.impl$cause).build(builder.build());
    }

    @Override
    public void bridge$permissionService(final PermissionService permissionService) {
        this.impl$permissionService = permissionService;
    }

    @Override
    public void bridge$setFallbackPermissions(final PermissionSet permissions) {
        this.impl$fallbackPermissions = permissions;
    }
}
