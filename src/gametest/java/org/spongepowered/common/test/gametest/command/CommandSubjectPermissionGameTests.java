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

import io.leangen.geantyref.TypeToken;
import net.kyori.adventure.audience.Audience;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.command.Command;
import org.spongepowered.api.command.CommandCause;
import org.spongepowered.api.command.CommandResult;
import org.spongepowered.api.command.exception.CommandException;
import org.spongepowered.api.command.parameter.Parameter;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.Order;
import org.spongepowered.api.event.lifecycle.RegisterCommandEvent;
import org.spongepowered.api.service.permission.Subject;
import org.spongepowered.common.launch.Launch;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.Optional;

/**
 * Tests that a command processed for a subject is checked against the subject's own permissions, both by Sponge and
 * by the vanilla checks that are not tied to a command, such as the use of entity selectors.
 *
 * <p>A plugin may process a command for a subject through
 * {@link org.spongepowered.api.command.manager.CommandManager#process(Subject, Audience, String)}. The command then
 * runs from the server's command source, which may use every selector. The subject in the cause decides what the
 * command may do instead, so a player who is not an operator must not gain the server's permissions.</p>
 *
 * <p>The game test server gives a new operator no permissions at all, so the tests make each operator an owner.</p>
 */
@GameTestGroup("command_permission")
public final class CommandSubjectPermissionGameTests {

    private static final String TARGET = "spongetest-subject-target";
    private static final String SELECTOR = "@p";

    public CommandSubjectPermissionGameTests() {
        // Gametest classes are created before the server starts, which fires the event.
        SpongeGameTests.listen(
            new TypeToken<RegisterCommandEvent<Command.Parameterized>>() {},
            Order.DEFAULT,
            event -> {
                final Command.Parameterized target = Command.builder()
                    .addParameter(Parameter.entity().key("target").build())
                    .executor(context -> CommandResult.success())
                    .build();
                event.register(Launch.instance().commonPlugin(), target, CommandSubjectPermissionGameTests.TARGET);
            }
        );
    }

    @GameTest(maxTicks = 40)
    public void subjectPermissionsReplaceTheSourcePermissions(final GameTestHelper helper) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        final MinecraftServer server = helper.getLevel().getServer();
        final CommandSourceStack source;
        try (final CauseStackManager.StackFrame frame = Sponge.server().causeStackManager().pushCauseFrame()) {
            frame.addContext(EventContextKeys.SUBJECT, (Subject) player);
            source = (CommandSourceStack) CommandCause.create();
        }
        GameTestAssertions.assertFalse(
            helper,
            source.permissions().hasPermission(Permissions.COMMANDS_ENTITY_SELECTORS),
            "A command source made for a player who is not an operator may use entity selectors"
        );
        // We copy the source after the subject has left the cause, so the copy can only take the subject's
        // permissions from the source it copies.
        GameTestAssertions.assertFalse(
            helper,
            source.withSuppressedOutput().permissions().hasPermission(Permissions.COMMANDS_ENTITY_SELECTORS),
            "A copy of a command source made for a player who is not an operator may use entity selectors"
        );
        // A player's permissions are read when the source is made, so the player must be an operator by then.
        server.getPlayerList().op(player.nameAndId(), Optional.of(LevelBasedPermissionSet.OWNER), Optional.of(false));
        try (final CauseStackManager.StackFrame frame = Sponge.server().causeStackManager().pushCauseFrame()) {
            frame.addContext(EventContextKeys.SUBJECT, (Subject) player);
            final CommandSourceStack weakSource = new CommandSourceStack(
                CommandSource.NULL,
                Vec3.ZERO,
                Vec2.ZERO,
                helper.getLevel(),
                LevelBasedPermissionSet.ALL,
                "weak",
                Component.literal("weak"),
                server,
                null
            );
            GameTestAssertions.assertTrue(
                helper,
                weakSource.permissions().hasPermission(Permissions.COMMANDS_ENTITY_SELECTORS),
                "A command source with no permissions that was made for an operator may not use entity selectors"
            );
        } finally {
            server.getPlayerList().deop(player.nameAndId());
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void requestedPermissionsApplyOverTheSubject(final GameTestHelper helper) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        final MinecraftServer server = helper.getLevel().getServer();
        // Vanilla raises or lowers a source's permissions on purpose, and the subject must not undo either.
        try (final CauseStackManager.StackFrame frame = Sponge.server().causeStackManager().pushCauseFrame()) {
            frame.addContext(EventContextKeys.SUBJECT, (Subject) player);
            final CommandSourceStack source = (CommandSourceStack) CommandCause.create();
            GameTestAssertions.assertTrue(
                helper,
                source.withMaximumPermission(LevelBasedPermissionSet.GAMEMASTER)
                    .permissions()
                    .hasPermission(Permissions.COMMANDS_ENTITY_SELECTORS),
                "A source raised to game master for a player who is not an operator may not use entity selectors"
            );
        }
        server.getPlayerList().op(player.nameAndId(), Optional.of(LevelBasedPermissionSet.OWNER), Optional.of(false));
        try (final CauseStackManager.StackFrame frame = Sponge.server().causeStackManager().pushCauseFrame()) {
            frame.addContext(EventContextKeys.SUBJECT, (Subject) player);
            final CommandSourceStack source = (CommandSourceStack) CommandCause.create();
            GameTestAssertions.assertFalse(
                helper,
                source.withPermission(LevelBasedPermissionSet.ALL)
                    .permissions()
                    .hasPermission(Permissions.COMMANDS_ENTITY_SELECTORS),
                "A source lowered to no permissions for an operator may still use entity selectors"
            );
        } finally {
            server.getPlayerList().deop(player.nameAndId());
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void playerSubjectWithoutOpIsDeniedSelectors(final GameTestHelper helper) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        CommandSubjectPermissionGameTests.assertDenied(
            helper,
            player,
            CommandSubjectPermissionGameTests.TARGET + " " + CommandSubjectPermissionGameTests.SELECTOR
        );
        CommandSubjectPermissionGameTests.assertDenied(
            helper,
            player,
            "msg " + CommandSubjectPermissionGameTests.SELECTOR + " hello"
        );
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void playerSubjectWithoutOpCanTargetByName(final GameTestHelper helper) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        // The control: the same commands with a player name show that a denied selector is not a broken command.
        CommandSubjectPermissionGameTests.assertProcessed(
            helper,
            player,
            CommandSubjectPermissionGameTests.TARGET + " " + player.getScoreboardName()
        );
        CommandSubjectPermissionGameTests.assertProcessed(
            helper,
            player,
            "msg " + player.getScoreboardName() + " hello"
        );
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void playerSubjectWithOpIsAllowedSelectors(final GameTestHelper helper) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        final MinecraftServer server = helper.getLevel().getServer();
        server.getPlayerList().op(player.nameAndId(), Optional.of(LevelBasedPermissionSet.OWNER), Optional.of(false));
        try {
            CommandSubjectPermissionGameTests.assertProcessed(
                helper,
                player,
                CommandSubjectPermissionGameTests.TARGET + " " + CommandSubjectPermissionGameTests.SELECTOR
            );
            CommandSubjectPermissionGameTests.assertProcessed(
                helper,
                player,
                "msg " + CommandSubjectPermissionGameTests.SELECTOR + " hello"
            );
        } finally {
            server.getPlayerList().deop(player.nameAndId());
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void serverIsAllowedSelectors(final GameTestHelper helper) {
        // A player must exist for the selector to find one.
        helper.makeMockServerPlayerInLevel();
        final String input = CommandSubjectPermissionGameTests.TARGET + " "
            + CommandSubjectPermissionGameTests.SELECTOR;
        try {
            GameTestAssertions.assertTrue(
                helper,
                Sponge.server().commandManager().process(input).isSuccess(),
                "The server did not succeed in processing '" + input + "'"
            );
            GameTestAssertions.assertTrue(
                helper,
                Sponge.server().commandManager().process(
                    Sponge.systemSubject(),
                    Sponge.systemSubject(),
                    input
                ).isSuccess(),
                "The system subject did not succeed in processing '" + input + "'"
            );
        } catch (final CommandException e) {
            helper.fail("The server could not process '" + input + "': " + e.getMessage());
        }
        helper.succeed();
    }

    // Asserts that the player cannot process the input because it uses an entity selector.
    private static void assertDenied(final GameTestHelper helper, final ServerPlayer player, final String input) {
        final String notAllowed = EntityArgument.ERROR_SELECTORS_NOT_ALLOWED.create().getRawMessage().getString();
        try {
            final CommandResult result = Sponge.server().commandManager().process(
                (org.spongepowered.api.entity.living.player.server.ServerPlayer) player,
                input
            );
            helper.fail(
                "A player who is not an operator processed '" + input + "' and the command "
                + (result.isSuccess() ? "succeeded" : "failed without the selector error")
            );
        } catch (final CommandException e) {
            GameTestAssertions.assertTrue(
                helper,
                e.getMessage().contains(notAllowed),
                "'" + input + "' failed for a reason other than the selector: " + e.getMessage()
            );
        }
    }

    // Asserts that the player can process the input and that the command succeeds.
    private static void assertProcessed(final GameTestHelper helper, final ServerPlayer player, final String input) {
        try {
            final CommandResult result = Sponge.server().commandManager().process(
                (org.spongepowered.api.entity.living.player.server.ServerPlayer) player,
                input
            );
            GameTestAssertions.assertTrue(
                helper,
                result.isSuccess(),
                "The player did not succeed in processing '" + input + "'"
            );
        } catch (final CommandException e) {
            helper.fail("The player could not process '" + input + "': " + e.getMessage());
        }
    }
}
