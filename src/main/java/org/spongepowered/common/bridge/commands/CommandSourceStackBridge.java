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
package org.spongepowered.common.bridge.commands;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.ParseContext;
import net.minecraft.server.permissions.PermissionSet;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.command.CommandCause;
import org.spongepowered.api.event.Cause;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.service.permission.PermissionService;

import java.util.function.Supplier;

public interface CommandSourceStackBridge {

    Cause bridge$getCause();

    CommandSource bridge$getCommandSource();

    void bridge$updateFrameFromCommandSource(CauseStackManager.StackFrame frame);

    CommandCause bridge$asCommandCause();

    CommandCause bridge$withCurrentCause();

    void bridge$setCause(Cause build);

    void bridge$setPotentialPermissionNode(@Nullable Supplier<String> permission);

    void bridge$permissionService(PermissionService permissionService);

    /**
     * Sets what this source parses with when it is not a real source, such as
     * for a function being compiled.
     */
    void bridge$parseContext(@Nullable ParseContext context);

    void bridge$setFallbackPermissions(PermissionSet permissions);
}
