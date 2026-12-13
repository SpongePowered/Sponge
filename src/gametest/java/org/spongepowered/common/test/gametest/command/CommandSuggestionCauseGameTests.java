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

import net.kyori.adventure.text.Component;
import net.minecraft.commands.Commands;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.command.Command;
import org.spongepowered.api.command.CommandCause;
import org.spongepowered.api.command.CommandCompletion;
import org.spongepowered.api.command.CommandResult;
import org.spongepowered.api.command.parameter.ArgumentReader;
import org.spongepowered.common.command.manager.SpongeCommandManager;
import org.spongepowered.common.mixin.gametest.ServerGamePacketListenerImplAccessor_GameTest;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tab completion must ask whether the sending player can use a command on the server thread, with that player as
 * the root of the cause, whichever way the command is completed.
 *
 * <p>WorldEdit registers its commands as raw commands (for example {@code /set}, typed {@code //set}) and throws
 * from {@code canExecute} when the root is not a player. Since 26.3 vanilla no longer moves the suggestion packet to
 * the server thread, so a cause built on the network thread had the game as its root and the exception
 * disconnected the player with "Internal Exception: java.lang.UnsupportedOperationException: Cannot wrap class
 * org.spongepowered.common.SpongeGame".</p>
 */
@GameTestGroup("command")
public final class CommandSuggestionCauseGameTests {

    private static final String RAW_ALIAS = "/gtsuggest";
    private static final String BRIGADIER_ALIAS = "gtsuggestbrig";
    private static final AtomicReference<@Nullable Object> ROOT = new AtomicReference<>();
    private static final AtomicReference<@Nullable Thread> THREAD = new AtomicReference<>();

    @GameTest(maxTicks = 40)
    public void rawCommandSuggestionSeesSendingPlayer(final GameTestHelper helper) throws Exception {
        CommandSuggestionCauseGameTests.registerRawCommand(helper.getLevel().getServer());
        CommandSuggestionCauseGameTests.assertSuggestionSeesPlayer(helper, "/" + CommandSuggestionCauseGameTests.RAW_ALIAS + " 0");
    }

    @GameTest(maxTicks = 40)
    public void aliasSuggestionSeesSendingPlayer(final GameTestHelper helper) throws Exception {
        CommandSuggestionCauseGameTests.registerRawCommand(helper.getLevel().getServer());
        // No space yet, so Sponge lists the aliases that start with the text and asks each command about the player
        CommandSuggestionCauseGameTests.assertSuggestionSeesPlayer(helper, "/" + CommandSuggestionCauseGameTests.RAW_ALIAS);
    }

    @GameTest(maxTicks = 40)
    public void brigadierRequirementDuringSuggestionSeesSendingPlayer(final GameTestHelper helper) throws Exception {
        // 26.4 Commands no longer holds the dispatcher, so register as vanilla's did, through the brigadier registrar
        final SpongeCommandManager manager = SpongeCommandManager.get(helper.getLevel().getServer());
        if (manager.getDispatcher().getRoot().getChild(CommandSuggestionCauseGameTests.BRIGADIER_ALIAS) == null) {
            manager.getBrigadierRegistrar().register(Commands.literal(CommandSuggestionCauseGameTests.BRIGADIER_ALIAS)
                .requires(source -> CommandSuggestionCauseGameTests.record((CommandCause) source))
                .then(Commands.literal("value")));
        }
        CommandSuggestionCauseGameTests.assertSuggestionSeesPlayer(helper, "/" + CommandSuggestionCauseGameTests.BRIGADIER_ALIAS + " ");
    }

    private static void registerRawCommand(final MinecraftServer server) throws Exception {
        final SpongeCommandManager manager = SpongeCommandManager.get(server);
        // Commands cannot be unregistered, so a rerun reuses the command that the first run registered
        if (manager.commandMapping(CommandSuggestionCauseGameTests.RAW_ALIAS).isEmpty()) {
            manager.registrar(Command.Raw.class).orElseThrow().register(
                Sponge.pluginManager().plugin("sponge_gametest").orElseThrow(),
                new RecordingCommand(),
                CommandSuggestionCauseGameTests.RAW_ALIAS
            );
        }
    }

    private static void assertSuggestionSeesPlayer(final GameTestHelper helper, final String text) throws Exception {
        final MinecraftServer server = helper.getLevel().getServer();
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        // Joining sends the command tree, which asks every command already, so only the packet's own check counts
        CommandSuggestionCauseGameTests.ROOT.set(null);
        CommandSuggestionCauseGameTests.THREAD.set(null);
        final AtomicReference<@Nullable Throwable> failure = new AtomicReference<>();
        try {
            // The network thread hands this packet to the listener without going through the server thread
            final Thread network = new Thread(() -> {
                try {
                    player.connection.handleCustomCommandSuggestions(new ServerboundCommandSuggestionPacket(1, text));
                } catch (final Throwable t) {
                    failure.set(t);
                }
            }, "Netty Server IO #gametest");
            network.start();
            network.join(5000);
            // The server ticks each player's connection, which answers the request; a mock player's is never ticked
            ((ServerGamePacketListenerImplAccessor_GameTest) player.connection).gametest$commandSuggestionsProvider().tick();
        } finally {
            server.getPlayerList().remove(player);
        }

        GameTestAssertions.assertTrue(helper, failure.get() == null,
            "Handling the suggestion packet for '" + text + "' threw " + failure.get());
        GameTestAssertions.assertTrue(helper, CommandSuggestionCauseGameTests.THREAD.get() != null,
            "Suggesting '" + text + "' never asked the command whether the player can use it");
        GameTestAssertions.assertTrue(helper, CommandSuggestionCauseGameTests.ROOT.get() == player,
            "Suggesting '" + text + "' asked with root " + CommandSuggestionCauseGameTests.ROOT.get() + " instead of the player");
        GameTestAssertions.assertTrue(helper, CommandSuggestionCauseGameTests.THREAD.get() == server.getRunningThread(),
            "Suggesting '" + text + "' asked on " + CommandSuggestionCauseGameTests.THREAD.get() + " instead of the server thread");
        helper.succeed();
    }

    private static boolean record(final CommandCause cause) {
        CommandSuggestionCauseGameTests.ROOT.compareAndSet(null, cause.root());
        CommandSuggestionCauseGameTests.THREAD.compareAndSet(null, Thread.currentThread());
        return true;
    }

    private static final class RecordingCommand implements Command.Raw {

        @Override
        public CommandResult process(final CommandCause cause, final ArgumentReader.Mutable arguments) {
            return CommandResult.success();
        }

        @Override
        public List<CommandCompletion> complete(final CommandCause cause, final ArgumentReader.Mutable arguments) {
            return List.of();
        }

        @Override
        public boolean canExecute(final CommandCause cause) {
            return CommandSuggestionCauseGameTests.record(cause);
        }

        @Override
        public Optional<Component> shortDescription(final CommandCause cause) {
            return Optional.empty();
        }

        @Override
        public Optional<Component> extendedDescription(final CommandCause cause) {
            return Optional.empty();
        }

        @Override
        public Component usage(final CommandCause cause) {
            return Component.empty();
        }
    }
}
