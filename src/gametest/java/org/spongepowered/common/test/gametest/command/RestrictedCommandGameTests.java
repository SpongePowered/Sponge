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

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.common.mixin.gametest.ConnectionAccessor_GameTest;
import org.spongepowered.common.mixin.gametest.ServerCommonPacketListenerImplAccessor_GameTest;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Vanilla marks the commands that need permissions when it sends them to the client. The client asks the player to
 * confirm before a click in chat runs one. Vanilla tests the requirement with a source that has no server for this.
 */
@GameTestGroup("restricted_command")
public final class RestrictedCommandGameTests {

    @GameTest
    void requirementMayUseTheServer(final GameTestHelper helper) {
        // AllTheLeaks has a requirement like this. It kept every player from joining.
        final Boolean restricted = RestrictedCommandGameTests.sendRestricted(
            helper,
            "spongefix-gametest-uses-server",
            source -> source.getServer().isRunning()
        );
        GameTestAssertions.assertTrue(helper, restricted != null, "The command was not sent to the player");
        GameTestAssertions.assertFalse(helper, restricted, "The command is marked as restricted");
        helper.succeed();
    }

    @GameTest
    void restrictedCommandStaysMarked(final GameTestHelper helper) {
        final Boolean restricted = RestrictedCommandGameTests.sendRestricted(
            helper,
            "spongefix-gametest-restricted",
            CommandSourceStack::isPlayer
        );
        GameTestAssertions.assertTrue(helper, restricted != null, "The command was not sent to the player");
        GameTestAssertions.assertTrue(helper, restricted, "The command is not marked as restricted");
        helper.succeed();
    }

    // Registers the command, and returns if the player is told that it is restricted. Null if it is not sent at all.
    private static Boolean sendRestricted(
        final GameTestHelper helper,
        final String name,
        final Predicate<CommandSourceStack> requirement
    ) {
        final MinecraftServer server = helper.getLevel().getServer();
        server.getCommands().getDispatcher()
            .register(Commands.literal(name).requires(requirement).executes(context -> 1));

        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        final Connection connection = ((ServerCommonPacketListenerImplAccessor_GameTest) player.connection)
            .gametest$connection();
        final EmbeddedChannel channel = (EmbeddedChannel) ((ConnectionAccessor_GameTest) connection).gametest$channel();
        // Forgets the commands that were sent when the player joined
        channel.flushOutbound().outboundMessages().clear();
        server.getCommands().sendCommands(player);
        channel.flushOutbound();

        final Map<String, Boolean> restricted = new HashMap<>();
        for (final Object packet : channel.outboundMessages()) {
            if (packet instanceof final ClientboundCommandsPacket commands) {
                commands.getRoot(
                    CommandBuildContext.simple(server.registryAccess(), helper.getLevel().enabledFeatures()),
                    new RestrictedNodes(restricted)
                );
            }
        }
        return restricted.get(name);
    }

    private record RestrictedNodes(
        Map<String, Boolean> restricted
    ) implements ClientboundCommandsPacket.NodeBuilder<CommandSourceStack> {

        @Override
        public ArgumentBuilder<CommandSourceStack, ?> createLiteral(final String name) {
            return LiteralArgumentBuilder.literal(name);
        }

        @Override
        public ArgumentBuilder<CommandSourceStack, ?> createArgument(
            final String name,
            final ArgumentType<?> type,
            final Identifier suggestions
        ) {
            return RequiredArgumentBuilder.argument(name, type);
        }

        @Override
        public ArgumentBuilder<CommandSourceStack, ?> configure(
            final ArgumentBuilder<CommandSourceStack, ?> builder,
            final boolean executable,
            final boolean restricted
        ) {
            if (builder instanceof final LiteralArgumentBuilder<?> literal) {
                this.restricted.put(literal.getLiteral(), restricted);
            }
            return builder;
        }
    }
}
