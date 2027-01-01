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

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.permissions.Permissions;
import org.spongepowered.common.command.manager.SpongeCommandManager;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.util.Optional;
import java.util.function.Predicate;

/**
 * Vanilla marks the commands that need permissions when it sends them to the client. The client asks the player to
 * confirm before a click in chat runs one.
 */
@GameTestGroup("restricted_command")
public final class RestrictedCommandGameTests {

    @GameTest
    void requirementMayUseTheServer(final GameTestHelper helper) {
        // AllTheLeaks has a requirement like this.
        RestrictedCommandGameTests.assertClientCheck(
            helper,
            "spongefix-gametest-uses-server",
            source -> source.getServer().isRunning(),
            SuggestionBox.CommandCheckResult.NO_ISSUES
        );
    }

    @GameTest
    void openCommandIsNotMarked(final GameTestHelper helper) {
        RestrictedCommandGameTests.assertClientCheck(
            helper,
            "spongefix-gametest-open",
            source -> true,
            SuggestionBox.CommandCheckResult.NO_ISSUES
        );
    }

    @GameTest
    void playerCommandIsMarked(final GameTestHelper helper) {
        RestrictedCommandGameTests.assertClientCheck(
            helper,
            "spongefix-gametest-player-only",
            CommandSourceStack::isPlayer,
            SuggestionBox.CommandCheckResult.PERMISSIONS_REQUIRED
        );
    }

    @GameTest
    void operatorCommandIsMarked(final GameTestHelper helper) {
        // The player is an operator, or the command would not be sent at all.
        RestrictedCommandGameTests.assertClientCheck(
            helper,
            "spongefix-gametest-operator",
            Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)),
            SuggestionBox.CommandCheckResult.PERMISSIONS_REQUIRED
        );
    }

    // Registers the command, sends it to an operator and checks it like the client does for a click in chat.
    private static void assertClientCheck(
        final GameTestHelper helper,
        final String name,
        final Predicate<CommandSourceStack> requirement,
        final SuggestionBox.CommandCheckResult expected
    ) {
        final MinecraftServer server = helper.getLevel().getServer();
        SpongeCommandManager.get(server).getBrigadierRegistrar()
            .register(Commands.literal(name).requires(requirement).executes(context -> 1));

        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        final SuggestionBox.CommandCheckResult result;
        try {
            server.getPlayerList().op(
                player.nameAndId(),
                Optional.of(LevelBasedPermissionSet.OWNER),
                Optional.of(false)
            );
            final ByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            ClientboundCommandsPacket.STREAM_CODEC.encode(
                buffer,
                server.getCommands().suggestionBox().toPacket(player)
            );
            final CommandSourceStack source = player.createCommandSourceStack();
            result = SuggestionBox.fromPacket(ClientboundCommandsPacket.STREAM_CODEC.decode(buffer)).verifyCommand(
                name,
                (SuggestionContext) source.withPermission(SuggestionBox.ALLOW_RESTRICTED_COMMANDS),
                (SuggestionContext) source.withPermission(PermissionSet.NO_PERMISSIONS)
            );
        } finally {
            server.getPlayerList().deop(player.nameAndId());
            server.getPlayerList().remove(player);
        }
        GameTestAssertions.assertValueEqual(helper, result, expected, "client check of " + name);
        helper.succeed();
    }
}
