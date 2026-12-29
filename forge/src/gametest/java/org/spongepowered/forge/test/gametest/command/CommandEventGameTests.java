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
package org.spongepowered.forge.test.gametest.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.leangen.geantyref.TypeToken;
import net.kyori.adventure.text.Component;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.ParseContext;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.command.Command;
import org.spongepowered.api.command.CommandCause;
import org.spongepowered.api.command.CommandCompletion;
import org.spongepowered.api.command.CommandResult;
import org.spongepowered.api.command.exception.CommandException;
import org.spongepowered.api.command.parameter.ArgumentReader;
import org.spongepowered.api.command.parameter.Parameter;
import org.spongepowered.api.event.Order;
import org.spongepowered.api.event.command.ExecuteCommandEvent;
import org.spongepowered.api.event.lifecycle.RegisterCommandEvent;
import org.spongepowered.common.accessor.commands.ParseBox_ResultAccessor;
import org.spongepowered.common.command.manager.SpongeCommandManager;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.launch.Launch;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.MockPlayers;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Forge's {@link CommandEvent} as a mod sees it with Sponge installed. Forge posts it once for every command that
 * goes through {@code Commands.performCommand}, before the command runs, and a mod may cancel it, fail it with an
 * exception, swap the parse results or do the command's work in the listener, as WorldEdit does. That has to hold for a
 * mod's own Brigadier command and for both kinds of Sponge plugin command, after Sponge's
 * {@link ExecuteCommandEvent.Pre} and with whatever a plugin did to the command there.
 *
 * <p>Every test runs its commands within the one tick, so the log holds nothing from another test.</p>
 */
@GameTestGroup("command_event")
public final class CommandEventGameTests {

    private static final String MOD = "cmdevent-mod";
    private static final String PARAMETERIZED = "cmdevent-param";
    private static final String OTHER = "cmdevent-other";
    private static final String BRIGADIER = "cmdevent-brig";
    private static final String BRIGADIER_ALIAS = "cmdevent-brigalias";
    private static final String RAW = "cmdevent-raw";
    private static final String UNKNOWN = "cmdevent-unknown";
    // A mod's command, a plugin's Brigadier, parameterized and raw commands: every kind Sponge dispatches differently
    private static final List<String> KINDS = List.of(
        CommandEventGameTests.MOD,
        CommandEventGameTests.BRIGADIER,
        CommandEventGameTests.PARAMETERIZED,
        CommandEventGameTests.RAW
    );

    // What a mod registers when its listener does the work, as WorldEdit's CommandWrapper.FAKE_COMMAND
    private static final com.mojang.brigadier.Command<CommandSourceStack> PLACEHOLDER = context -> {
        CommandEventGameTests.LOG.add("run " + CommandEventGameTests.MOD);
        return 1;
    };

    // In the order things happened: "pre <command>", "event <command>", "run <command>", "post <command>"
    private static final List<String> LOG = new ArrayList<>();
    private static Consumer<ExecuteCommandEvent.Pre> plugin = event -> {
    };

    public CommandEventGameTests() {
        // Gametest classes are created before the server starts, which fires these
        SpongeGameTests.listen(
            new TypeToken<RegisterCommandEvent<Command.Parameterized>>() {},
            Order.DEFAULT,
            event -> {
                for (final String alias : List.of(CommandEventGameTests.PARAMETERIZED, CommandEventGameTests.OTHER)) {
                    event.register(Launch.instance().commonPlugin(), CommandEventGameTests.parameterized(alias), alias);
                }
            }
        );
        SpongeGameTests.listen(
            new TypeToken<RegisterCommandEvent<LiteralArgumentBuilder<CommandSourceStack>>>() {},
            Order.DEFAULT,
            event -> event.register(
                Launch.instance().commonPlugin(),
                Commands.literal(CommandEventGameTests.BRIGADIER)
                    .executes(context -> {
                        CommandEventGameTests.LOG.add("run " + CommandEventGameTests.BRIGADIER);
                        return 1;
                    })
                    .then(Commands.argument("args", StringArgumentType.greedyString()).executes(context -> {
                        final String args = StringArgumentType.getString(context, "args");
                        CommandEventGameTests.LOG.add("run " + CommandEventGameTests.BRIGADIER + " " + args);
                        return 1;
                    })),
                CommandEventGameTests.BRIGADIER,
                CommandEventGameTests.BRIGADIER_ALIAS
            )
        );
        SpongeGameTests.listen(new TypeToken<RegisterCommandEvent<Command.Raw>>() {}, Order.DEFAULT, event ->
            event.register(Launch.instance().commonPlugin(), new RawCommand(), CommandEventGameTests.RAW));
        RegisterCommandsEvent.BUS.addListener(event ->
            event.getDispatcher().register(Commands.literal(CommandEventGameTests.MOD)
                .executes(CommandEventGameTests.PLACEHOLDER)
                .then(Commands.argument("args", StringArgumentType.greedyString())
                    .executes(CommandEventGameTests.PLACEHOLDER))));
        SpongeGameTests.listen(ExecuteCommandEvent.Pre.class, event -> {
            if (CommandEventGameTests.ours(event.originalCommand())) {
                CommandEventGameTests.LOG.add("pre " + CommandEventGameTests.join(event.command(), event.arguments()));
                CommandEventGameTests.plugin.accept(event);
            }
        });
        SpongeGameTests.listen(ExecuteCommandEvent.Post.class, event -> {
            if (CommandEventGameTests.ours(event.originalCommand())) {
                CommandEventGameTests.LOG.add("post " + CommandEventGameTests.join(event.command(), event.arguments()));
            }
        });
    }

    // A mod's Brigadier command gets the event once, between Sponge's two events and before it runs
    @GameTest
    void modCommandPostsTheEventOnceBeforeItRuns(final GameTestHelper helper) {
        final Run run = Run.of(helper, event -> false);
        run.command(CommandEventGameTests.MOD + " some args");
        GameTestAssertions.assertValueEqual(
            helper,
            run.log(),
            List.of(
                "pre cmdevent-mod some args",
                "event cmdevent-mod some args",
                "run cmdevent-mod",
                "post cmdevent-mod some args"
            ),
            "what happened"
        );
        GameTestAssertions.assertValueEqual(helper, run.messages, List.of(), "messages to the source");
        helper.succeed();
    }

    // A plugin's parameterized command gets the event once, with the parsed command for a mod to inspect
    @GameTest
    void parameterizedCommandPostsTheEventOnceBeforeItRuns(final GameTestHelper helper) {
        final List<Integer> parsedNodes = new ArrayList<>();
        final Run run = Run.of(helper, event -> {
            final ParseResults<ParseContext> parse =
                ((ParseBox_ResultAccessor) event.getParseResults()).accessor$parseResults();
            parsedNodes.add(parse.getContext().getNodes().size());
            return false;
        });
        run.command(CommandEventGameTests.PARAMETERIZED + " hello");
        GameTestAssertions.assertValueEqual(
            helper,
            run.log(),
            List.of(
                "pre cmdevent-param hello",
                "event cmdevent-param hello",
                "run cmdevent-param hello",
                "post cmdevent-param hello"
            ),
            "what happened"
        );
        GameTestAssertions.assertValueEqual(helper, parsedNodes, List.of(2), "parsed nodes the mod saw");
        helper.succeed();
    }

    // A plugin's raw command gets the event once, not a second time from Sponge's command manager
    @GameTest
    void rawCommandPostsTheEventOnceBeforeItRuns(final GameTestHelper helper) {
        final Run run = Run.of(helper, event -> false);
        run.command(CommandEventGameTests.RAW + " a b");
        GameTestAssertions.assertValueEqual(
            helper,
            run.log(),
            List.of("pre cmdevent-raw a b", "event cmdevent-raw a b", "run cmdevent-raw a b", "post cmdevent-raw a b"),
            "what happened"
        );
        helper.succeed();
    }

    // The same without arguments, where the raw command used to get different parse results
    @GameTest
    void commandsWithoutArgumentsPostTheEventOnce(final GameTestHelper helper) {
        for (final String command : CommandEventGameTests.KINDS) {
            final Run run = Run.of(helper, event -> false);
            run.command(command);
            GameTestAssertions.assertValueEqual(
                helper,
                run.log(),
                List.of("pre " + command, "event " + command, "run " + command, "post " + command),
                "what happened for " + command
            );
        }
        helper.succeed();
    }

    // A cancelled event stops every kind of command without a word to the source, and leaves no phase behind
    @GameTest
    void cancelledEventStopsTheCommand(final GameTestHelper helper) {
        for (final String command : CommandEventGameTests.KINDS) {
            final PhaseContext<?> before = PhaseTracker.getInstance().getPhaseContext();
            final Run run = Run.of(helper, event -> true);
            run.command(command + " stopped");
            GameTestAssertions.assertValueEqual(
                helper,
                run.log(),
                List.of("pre " + command + " stopped", "event " + command + " stopped"),
                "what happened for " + command
            );
            GameTestAssertions.assertValueEqual(
                helper,
                run.messages,
                List.of(),
                "messages to the source for " + command
            );
            GameTestAssertions.assertTrue(
                helper,
                PhaseTracker.getInstance().getPhaseContext() == before,
                "Phase changed by cancelled " + command
            );
        }
        helper.succeed();
    }

    // A cancelled event that carries an exception fails the command for the source
    @GameTest
    void cancelledEventWithAnExceptionFailsTheCommand(final GameTestHelper helper) {
        for (final String command : CommandEventGameTests.KINDS) {
            final Run run = Run.of(helper, event -> {
                event.setException(new IllegalStateException("the mod said no"));
                return true;
            });
            run.command(command);
            GameTestAssertions.assertValueEqual(
                helper,
                run.log(),
                List.of("pre " + command, "event " + command),
                "what happened for " + command
            );
            GameTestAssertions.assertValueEqual(
                helper,
                run.messages.size(),
                1,
                "failure messages to the source for " + command
            );
        }
        helper.succeed();
    }

    // An exception on an event that was not cancelled changes nothing, as on Forge alone
    @GameTest
    void exceptionWithoutCancellingLetsTheCommandRun(final GameTestHelper helper) {
        final Run run = Run.of(helper, event -> {
            event.setException(new IllegalStateException("ignored"));
            return false;
        });
        run.command(CommandEventGameTests.PARAMETERIZED);
        GameTestAssertions.assertValueEqual(
            helper,
            run.log(),
            List.of("pre cmdevent-param", "event cmdevent-param", "run cmdevent-param", "post cmdevent-param"),
            "what happened"
        );
        GameTestAssertions.assertValueEqual(helper, run.messages, List.of(), "messages to the source");
        helper.succeed();
    }

    // WorldEdit's way: a player's chat command, recognised by its placeholder, is done by the listener and cancelled
    @GameTest
    void listenerRunsAPlayersCommandItself(final GameTestHelper helper) {
        final ServerPlayer player = MockPlayers.survival(helper, new Vec3(1.5, 1, 1.5));
        final List<String> handled = new ArrayList<>();
        final Run run = Run.of(helper, event -> {
            final ParseResults<ParseContext> parse =
                ((ParseBox_ResultAccessor) event.getParseResults()).accessor$parseResults();
            if (event.getContext().getEntity() == player
                && (Object) parse.getContext().getCommand() == CommandEventGameTests.PLACEHOLDER) {
                handled.add(parse.getReader().getString());
                return true;
            }
            return false;
        });
        final ServerboundChatCommandPacket packet = new ServerboundChatCommandPacket(
            CommandEventGameTests.MOD + " stone"
        );
        run.listening(() -> player.connection.handleChatCommand(packet));
        GameTestAssertions.assertValueEqual(
            helper,
            handled,
            List.of("cmdevent-mod stone"),
            "commands the listener ran"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            run.log(),
            List.of("pre cmdevent-mod stone", "event cmdevent-mod stone"),
            "what happened"
        );
        helper.succeed();
    }

    // Parse results a mod swaps in are the ones that run
    @GameTest
    void replacedParseResultsAreRun(final GameTestHelper helper) {
        final Run run = Run.of(helper, event -> {
            final ParseResults<ParseContext> parse =
                ((ParseBox_ResultAccessor) event.getParseResults()).accessor$parseResults();
            if (parse.getReader().getString().startsWith(CommandEventGameTests.PARAMETERIZED)) {
                event.setParseResults(helper.getLevel().getServer().getCommands().parseBox().parse(
                    CommandEventGameTests.OTHER + " swapped",
                    ParseContext.of(event.getContext())
                ));
            }
            return false;
        });
        run.command(CommandEventGameTests.PARAMETERIZED + " first");
        GameTestAssertions.assertValueEqual(
            helper,
            run.log("event "),
            List.of("event cmdevent-param first"),
            "events posted"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            run.log("run "),
            List.of("run cmdevent-other swapped"),
            "commands run"
        );
        helper.succeed();
    }

    // The event is for what was typed: a command nested in /execute posts nothing of its own
    @GameTest
    void nestedCommandPostsOneEventForTheWholeLine(final GameTestHelper helper) {
        for (final String command : CommandEventGameTests.KINDS) {
            final Run run = Run.of(helper, event -> false);
            run.command("execute run " + command + " nested");
            GameTestAssertions.assertValueEqual(
                helper,
                run.log("event "),
                List.of("event execute run " + command + " nested"),
                "events posted for " + command
            );
            GameTestAssertions.assertValueEqual(
                helper,
                run.log("run "),
                List.of("run " + (command.equals(CommandEventGameTests.MOD) ? command : command + " nested")),
                "commands run for " + command
            );
        }
        helper.succeed();
    }

    // A cancelled event stops a nested command too
    @GameTest
    void cancelledEventStopsANestedCommand(final GameTestHelper helper) {
        for (final String command : CommandEventGameTests.KINDS) {
            final Run run = Run.of(helper, event -> true);
            run.command("execute run " + command + " nested");
            GameTestAssertions.assertValueEqual(
                helper,
                run.log("event "),
                List.of("event execute run " + command + " nested"),
                "events posted for " + command
            );
            GameTestAssertions.assertValueEqual(helper, run.log("run "), List.of(), "commands run for " + command);
        }
        helper.succeed();
    }

    // An unknown command still posts the event, as on Forge alone, and then fails as usual
    @GameTest
    void unknownCommandPostsTheEventAndFails(final GameTestHelper helper) {
        final Run run = Run.of(helper, event -> false);
        run.command(CommandEventGameTests.UNKNOWN + " x");
        GameTestAssertions.assertValueEqual(
            helper,
            run.log("event "),
            List.of("event cmdevent-unknown x"),
            "events posted"
        );
        GameTestAssertions.assertValueEqual(helper, run.log("run "), List.of(), "commands run");
        GameTestAssertions.assertTrue(
            helper,
            !run.messages.isEmpty(),
            "Expected the unknown command to be reported to the source"
        );
        helper.succeed();
    }

    // A command that a plugin rewrote in the pre event reaches the mod as rewritten
    @GameTest
    void pluginRewrittenCommandReachesTheEventRewritten(final GameTestHelper helper) {
        final Run run = Run.of(helper, event -> false);
        CommandEventGameTests.plugin = event -> {
            event.setCommand(CommandEventGameTests.OTHER);
            event.setArguments("rewritten");
        };
        run.command(CommandEventGameTests.PARAMETERIZED + " typed");
        GameTestAssertions.assertValueEqual(
            helper,
            run.log("event "),
            List.of("event cmdevent-other rewritten"),
            "events posted"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            run.log("run "),
            List.of("run cmdevent-other rewritten"),
            "commands run"
        );
        helper.succeed();
    }

    // A command that a plugin cancelled in the pre event is over: no mod should be offered it to run or log
    @GameTest
    void pluginCancelledCommandPostsNoEvent(final GameTestHelper helper) {
        for (final String command : CommandEventGameTests.KINDS) {
            final Run run = Run.of(helper, event -> false);
            CommandEventGameTests.plugin = event -> event.setCancelled(true);
            run.command(command + " denied");
            GameTestAssertions.assertValueEqual(helper, run.log("run "), List.of(), "commands run for " + command);
            GameTestAssertions.assertValueEqual(helper, run.log("event "), List.of(), "events posted for " + command);
        }
        helper.succeed();
    }

    // A command a plugin runs through the command manager never passes Commands.performCommand, so it posts no event
    @GameTest
    void commandRunThroughTheCommandManagerPostsNoEvent(final GameTestHelper helper) throws CommandException {
        for (final String command : CommandEventGameTests.KINDS) {
            final Run run = Run.of(helper, event -> false);
            final CommandResult[] result = new CommandResult[1];
            run.listening(() -> {
                try {
                    result[0] = Sponge.server().commandManager().process(command);
                } catch (final CommandException e) {
                    throw new IllegalStateException(e);
                }
            });
            GameTestAssertions.assertValueEqual(helper, run.log("event "), List.of(), "events posted for " + command);
            GameTestAssertions.assertValueEqual(
                helper,
                run.log("run "),
                List.of("run " + command),
                "commands run for " + command
            );
            GameTestAssertions.assertTrue(helper, result[0].isSuccess(), "Expected " + command + " to succeed");
        }
        helper.succeed();
    }

    // Parsing alone, as tab completion does, posts nothing
    @GameTest
    void parsingAloneForSuggestionsPostsNoEvent(final GameTestHelper helper) {
        final Run run = Run.of(helper, event -> false);
        run.listening(() -> {
            final CommandDispatcher<CommandSourceStack> dispatcher =
                SpongeCommandManager.get(helper.getLevel().getServer()).getDispatcher();
            for (final String command : CommandEventGameTests.KINDS) {
                dispatcher.getCompletionSuggestions(dispatcher.parse(command + " ", run.source)).join();
            }
        });
        GameTestAssertions.assertValueEqual(helper, run.log("event "), List.of(), "events posted");
        GameTestAssertions.assertValueEqual(helper, run.log("run "), List.of(), "commands run");
        helper.succeed();
    }

    /*
     * Every way to name a command, typed alone or behind /execute run: as registered, in capitals, with Sponge's
     * namespace and by a secondary alias. A capitalised name behind /execute run misses the Brigadier tree but is found
     * by Sponge's case-blind alias lookup, so it is the one way a mod's, a Brigadier or a parameterized command
     * reaches the platform command manager rather than the dispatcher.
     */
    private static List<String> namesFor(final String kind) {
        final List<String> names = new ArrayList<>(List.of(kind, kind.toUpperCase(Locale.ROOT), "sponge:" + kind));
        if (kind.equals(CommandEventGameTests.BRIGADIER)) {
            names.add(CommandEventGameTests.BRIGADIER_ALIAS);
        }
        return names;
    }

    // However a command is named and whatever runs it, the line typed gets one event and the command runs once at most
    @GameTest(maxTicks = 100)
    void everyNameOfACommandPostsOneEvent(final GameTestHelper helper) {
        for (final String kind : CommandEventGameTests.KINDS) {
            for (final String name : CommandEventGameTests.namesFor(kind)) {
                for (final String line : List.of(name + " x", "execute run " + name + " x")) {
                    final Run run = Run.of(helper, event -> false);
                    run.command(line);
                    GameTestAssertions.assertValueEqual(
                        helper,
                        run.log("event "),
                        List.of("event " + line),
                        "events posted for " + line
                    );
                    final List<String> ran = run.log("run ");
                    GameTestAssertions.assertTrue(
                        helper,
                        ran.size() <= 1,
                        "Ran more than once for " + line + ": " + ran
                    );
                    GameTestAssertions.assertTrue(
                        helper,
                        !ran.isEmpty() || !run.messages.isEmpty(),
                        "Neither ran nor failed: " + line
                    );
                }
            }
        }
        helper.succeed();
    }

    // The names a command is registered under run it, alone and behind /execute run
    @GameTest(maxTicks = 100)
    void registeredNamesRunTheCommand(final GameTestHelper helper) {
        for (final String kind : CommandEventGameTests.KINDS) {
            final List<String> names = new ArrayList<>(List.of(kind));
            if (kind.equals(CommandEventGameTests.BRIGADIER)) {
                names.add(CommandEventGameTests.BRIGADIER_ALIAS);
            }
            for (final String name : names) {
                for (final String line : List.of(name + " x", "execute run " + name + " x")) {
                    final Run run = Run.of(helper, event -> false);
                    run.command(line);
                    GameTestAssertions.assertValueEqual(helper, run.log("run ").size(), 1, "times run for " + line);
                    GameTestAssertions.assertValueEqual(
                        helper,
                        run.messages,
                        List.of(),
                        "messages to the source for " + line
                    );
                }
            }
        }
        helper.succeed();
    }

    // A cancelled event stops a command whatever it is called and whichever way Sponge dispatches it
    @GameTest(maxTicks = 100)
    void cancelledEventStopsEveryNameOfACommand(final GameTestHelper helper) {
        for (final String kind : CommandEventGameTests.KINDS) {
            for (final String name : CommandEventGameTests.namesFor(kind)) {
                for (final String line : List.of(name + " x", "execute run " + name + " x")) {
                    final Run run = Run.of(helper, event -> true);
                    run.command(line);
                    GameTestAssertions.assertValueEqual(
                        helper,
                        run.log("event "),
                        List.of("event " + line),
                        "events posted for " + line
                    );
                    GameTestAssertions.assertValueEqual(helper, run.log("run "), List.of(), "commands run for " + line);
                    GameTestAssertions.assertValueEqual(
                        helper,
                        run.messages,
                        List.of(),
                        "messages to the source for " + line
                    );
                }
            }
        }
        helper.succeed();
    }

    private static boolean ours(final String command) {
        return command.toLowerCase(Locale.ROOT).contains("cmdevent-") || command.equals("execute");
    }

    private static String join(final String command, final String arguments) {
        return arguments.isEmpty() ? command : command + " " + arguments;
    }

    private static Command.Parameterized parameterized(final String alias) {
        // Built on registration: the parameter types are not there yet when the class loads
        final Parameter.Value<String> word = Parameter.string().key("word").optional().build();
        return Command.builder()
            .addParameter(word)
            .executor(context -> {
                CommandEventGameTests.LOG.add("run " + CommandEventGameTests.join(alias, context.one(word).orElse("")));
                return CommandResult.success();
            })
            .build();
    }

    /** One test's commands: its source, the mod listening while they run, and what the source was told. */
    private static final class Run implements CommandSource {

        private final List<String> messages = new ArrayList<>();
        private final Predicate<CommandEvent> mod;
        private CommandSourceStack source;

        static Run of(final GameTestHelper helper, final Predicate<CommandEvent> mod) {
            final Run run = new Run(mod);
            run.source = new CommandSourceStack(
                run,
                helper.absoluteVec(new Vec3(1.5, 1, 1.5)),
                Vec2.ZERO,
                helper.getLevel(),
                LevelBasedPermissionSet.OWNER,
                net.minecraft.network.chat.Component.literal("cmdevent"),
                helper.getLevel().getServer()
            );
            CommandEventGameTests.LOG.clear();
            CommandEventGameTests.plugin = event -> {
            };
            return run;
        }

        private Run(final Predicate<CommandEvent> mod) {
            this.mod = mod;
        }

        void command(final String command) {
            this.listening(() -> this.source.getServer().getCommands().performPrefixedCommand(this.source, command));
        }

        void listening(final Runnable commands) {
            final Predicate<CommandEvent> listener = event -> {
                final ParseResults<ParseContext> parse =
                    ((ParseBox_ResultAccessor) event.getParseResults()).accessor$parseResults();
                CommandEventGameTests.LOG.add("event " + parse.getReader().getString());
                return this.mod.test(event);
            };
            final var registration = CommandEvent.BUS.addListener(listener);
            try {
                commands.run();
            } finally {
                CommandEvent.BUS.removeListener(registration);
                CommandEventGameTests.plugin = event -> {
                };
            }
        }

        List<String> log() {
            return List.copyOf(CommandEventGameTests.LOG);
        }

        List<String> log(final String prefix) {
            return CommandEventGameTests.LOG.stream().filter(entry -> entry.startsWith(prefix)).toList();
        }

        @Override
        public void sendSystemMessage(final net.minecraft.network.chat.Component message) {
            this.messages.add(message.getString());
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }
    }

    private static final class RawCommand implements Command.Raw {

        @Override
        public CommandResult process(final CommandCause cause, final ArgumentReader.Mutable arguments) {
            final String line = CommandEventGameTests.join(CommandEventGameTests.RAW, arguments.remaining());
            CommandEventGameTests.LOG.add("run " + line);
            return CommandResult.success();
        }

        @Override
        public List<CommandCompletion> complete(final CommandCause cause, final ArgumentReader.Mutable arguments) {
            return List.of();
        }

        @Override
        public boolean canExecute(final CommandCause cause) {
            return true;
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
