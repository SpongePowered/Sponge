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
package org.spongepowered.common.test.gametest.command;

import net.minecraft.commands.ParseContext;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.PermissionLevel;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.service.permission.PermissionService;
import org.spongepowered.common.SpongeCommon;
import org.spongepowered.common.service.server.permission.SpongePermissionService;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.util.List;

/**
 * Tests that vanilla commands keep working with Sponge's permission check when they are compiled before the server
 * exists, and that their permissions are registered at the op level each command requires.
 *
 * <p>Datapack functions are compiled in {@code WorldLoader.load}, before the game test server is created, just as on
 * a dedicated server. The functions under {@code data/sponge/function/gametest/permission} hold one command for each
 * op level, so a permission check that needs the server makes them fail to load.</p>
 */
@GameTestGroup("command_permission")
public final class CommandPermissionGameTests {

    private static final List<Gated> GATED = List.of(
        new Gated("gamemaster", "gamemode creative @s", "minecraft.command.gamemode.root", PermissionLevel.GAMEMASTERS),
        new Gated("admin", "kick @s", "minecraft.command.kick.root", PermissionLevel.ADMINS),
        new Gated("owner", "stop", "minecraft.command.stop.root", PermissionLevel.OWNERS)
    );

    @GameTest(maxTicks = 40)
    public void functionsWithPermissionGatedCommandsLoad(final GameTestHelper helper) {
        final MinecraftServer server = helper.getLevel().getServer();
        // The control: a function without a permission-gated command shows that the test functions load at all.
        GameTestAssertions.assertTrue(
            helper,
            server.getFunctions().get(CommandPermissionGameTests.function("all")).isPresent(),
            "The function " + CommandPermissionGameTests.function("all") + " was not loaded"
        );
        for (final Gated gated : CommandPermissionGameTests.GATED) {
            final Identifier id = CommandPermissionGameTests.function(gated.function());
            GameTestAssertions.assertTrue(
                helper,
                server.getFunctions().get(id).isPresent(),
                "The function " + id + " with '" + gated.command() + "' failed to load at startup"
            );
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void commandPermissionsRegisterAtTheirOwnLevel(final GameTestHelper helper) {
        final PermissionService service = Sponge.server().serviceProvider().permissionService();
        if (!(service instanceof final SpongePermissionService spongeService)) {
            // The op level groups only exist in Sponge's own permission service.
            SpongeCommon.logger().info(
                "Skipping the permission registration checks because {} is not Sponge's permission service",
                service.getClass().getName()
            );
            helper.succeed();
            return;
        }
        final MinecraftServer server = helper.getLevel().getServer();
        for (final Gated gated : CommandPermissionGameTests.GATED) {
            // We parse each command once so its permission is registered even when the startup compile failed.
            server.getCommands().parseBox().parse(
                gated.command(),
                ParseContext.of(server.createCommandSourceStack())
            );
            final PermissionLevel below = PermissionLevel.byId(gated.level().id() - 1);
            GameTestAssertions.assertTrue(
                helper,
                spongeService.getGroupForOpLevel(gated.level()).hasPermission(gated.permission()),
                "The group for op level " + gated.level().id() + " is not granted " + gated.permission()
            );
            GameTestAssertions.assertFalse(
                helper,
                spongeService.getGroupForOpLevel(below).hasPermission(gated.permission()),
                "The group for op level " + below.id() + " is granted " + gated.permission()
            );
            GameTestAssertions.assertFalse(
                helper,
                spongeService.defaults().hasPermission(gated.permission()),
                "The default subject is granted " + gated.permission()
            );
        }
        helper.succeed();
    }

    private static Identifier function(final String name) {
        return Identifier.fromNamespaceAndPath("sponge", "gametest/permission/" + name);
    }

    private record Gated(String function, String command, String permission, PermissionLevel level) {
    }
}
