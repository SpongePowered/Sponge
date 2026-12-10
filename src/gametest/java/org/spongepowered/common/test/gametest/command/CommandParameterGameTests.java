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

import com.google.gson.JsonObject;
import io.leangen.geantyref.TypeToken;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minecraft.commands.Commands;
import net.minecraft.commands.ParseBox;
import net.minecraft.commands.ParseContext;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.command.Command;
import org.spongepowered.api.command.CommandResult;
import org.spongepowered.api.command.exception.CommandException;
import org.spongepowered.api.command.parameter.Parameter;
import org.spongepowered.api.command.parameter.managed.operator.Operator;
import org.spongepowered.api.command.parameter.managed.operator.Operators;
import org.spongepowered.api.command.parameter.managed.standard.ResourceKeyedValueParameters;
import org.spongepowered.api.command.parameter.managed.standard.VariableValueParameters;
import org.spongepowered.api.data.persistence.DataContainer;
import org.spongepowered.api.data.persistence.DataQuery;
import org.spongepowered.api.event.CauseStackManager;
import org.spongepowered.api.event.Order;
import org.spongepowered.api.event.lifecycle.RegisterCommandEvent;
import org.spongepowered.api.item.ItemType;
import org.spongepowered.api.item.ItemTypes;
import org.spongepowered.api.item.inventory.ItemStack;
import org.spongepowered.api.profile.GameProfile;
import org.spongepowered.api.registry.DefaultedRegistryReference;
import org.spongepowered.api.registry.RegistryTypes;
import org.spongepowered.api.util.Color;
import org.spongepowered.api.world.server.ServerLocation;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.launch.Launch;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector2d;
import org.spongepowered.math.vector.Vector3d;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.MalformedURLException;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Tests that each standard parameter gives a command the value its input stands for and rejects the input it does not
 * take, whether the command comes from the server or from a player.
 *
 * <p>Vanilla parses a player's command in its parse box and asks whether the command needs a signature before it runs
 * the command, so the tests take the same steps for a player. The tree that a client is sent is built from the same
 * parameters, so the tests also check that every command is in that tree.</p>
 *
 * <p>Most tests put a player in the level, so the group runs with mob spawning turned off.</p>
 */
@GameTestGroup(value = "command", environment = NoMobSpawning.class)
public final class CommandParameterGameTests {

    private static final String COMMAND = "gametestparam";
    // Stands for an input that did not run a command, because assertValueEqual cannot compare a null value.
    private static final String REJECTED = "rejected";
    private static final String NO_VALUE = "no value";
    private static final AtomicReference<Object> PARSED = new AtomicReference<>();

    public CommandParameterGameTests() {
        // Gametest classes are created before the server starts, which fires the event.
        SpongeGameTests.listen(
            new TypeToken<RegisterCommandEvent<Command.Parameterized>>() {},
            Order.DEFAULT,
            event -> {
                final Command.Builder root = Command.builder();
                CommandParameterGameTests.parameters()
                    .forEach((name, builder) -> root.addChild(CommandParameterGameTests.reading(builder), name));
                event.register(Launch.instance().commonPlugin(), root.build(), CommandParameterGameTests.COMMAND);
            }
        );
    }

    @GameTest(maxTicks = 1)
    void serverRunsParameters(final GameTestHelper helper) throws MalformedURLException {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        for (final Map.Entry<String, Object> row : CommandParameterGameTests.values(player).entrySet()) {
            GameTestAssertions.assertValueEqual(
                helper,
                CommandParameterGameTests.runAsServer(row.getKey()),
                row.getValue(),
                "the value the server's '" + row.getKey() + "' ran with"
            );
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 1)
    void playerRunsParameters(final GameTestHelper helper) throws MalformedURLException {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        final Map<String, Object> expected = new HashMap<>(CommandParameterGameTests.values(player));
        // A player has a position of their own, so we can tell what a relative coordinate stands for.
        expected.put("vector3d ~ ~1 ~", VecHelper.toVector3d(player.position().add(0, 1, 0)));
        expected.put(
            "location ~ ~ ~",
            ServerLocation.of(ResourceKey.minecraft("overworld"), VecHelper.toVector3d(player.position()))
        );
        // We make the player the cause of each command, as the handling of their command packet does.
        try (final CauseStackManager.StackFrame frame = PhaseTracker.getInstance().pushCauseFrame()) {
            frame.pushCause(player);
            for (final Map.Entry<String, Object> row : expected.entrySet()) {
                final String command = CommandParameterGameTests.COMMAND + " " + row.getKey();
                final ParseBox.Result parsed = helper.getLevel()
                    .getServer()
                    .getCommands()
                    .parseBox()
                    .parse(command, ParseContext.of(player));
                // A server that enforces secure profiles asks this of every command packet before it runs the command.
                // Vanilla throws here for a node whose argument type is not one of its own, and none of ours is signed.
                GameTestAssertions.assertFalse(
                    helper,
                    parsed.signables().requiresSignature(),
                    "'" + row.getKey() + "' asks the player to sign an argument"
                );
                CommandParameterGameTests.PARSED.set(CommandParameterGameTests.REJECTED);
                Commands.performCommand(player.createCommandSourceStack(), parsed, command);
                GameTestAssertions.assertValueEqual(
                    helper,
                    CommandParameterGameTests.PARSED.get(),
                    row.getValue(),
                    "the value the player's '" + row.getKey() + "' ran with"
                );
            }
        }
        helper.succeed();
    }

    /** Encodes and decodes the tree as it is on the way to a client, because a node that cannot be sent fails there. */
    @GameTest(maxTicks = 1)
    void parametersReachClient(final GameTestHelper helper) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        final ClientboundCommandsPacket packet = helper.getLevel()
            .getServer()
            .getCommands()
            .suggestionBox()
            .toPacket(player);
        final ByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        ClientboundCommandsPacket.STREAM_CODEC.encode(buffer, packet);
        final JsonObject commands = SuggestionBox.fromPacket(ClientboundCommandsPacket.STREAM_CODEC.decode(buffer))
            .dumpReport()
            .getAsJsonObject()
            .getAsJsonObject("children");
        GameTestAssertions.assertTrue(
            helper,
            commands.has(CommandParameterGameTests.COMMAND),
            "The command of the parameters was not sent to the client"
        );
        final JsonObject subcommands = commands.getAsJsonObject(CommandParameterGameTests.COMMAND)
            .getAsJsonObject("children");
        for (final String name : CommandParameterGameTests.parameters().keySet()) {
            GameTestAssertions.assertTrue(helper, subcommands.has(name), "'" + name + "' was not sent to the client");
        }
        helper.succeed();
    }

    /**
     * Tests that each operator is parsed from its symbol and applies as the javadoc of {@link Operators} says.
     *
     * <p>The test is not required yet, because MAX and MIN are registered the wrong way round.</p>
     */
    @GameTest(maxTicks = 1, required = false)
    void operatorsApplyAsDocumented(final GameTestHelper helper) {
        final Map<String, DefaultedRegistryReference<? extends Operator>> operators = Map.ofEntries(
            Map.entry("=", Operators.ASSIGN),
            Map.entry("><", Operators.SWAP),
            Map.entry("+=", Operators.ADDITION),
            Map.entry("-=", Operators.SUBTRACTION),
            Map.entry("*=", Operators.MULTIPLICATION),
            Map.entry("/=", Operators.DIVISION),
            Map.entry("%=", Operators.MODULUS),
            Map.entry(">", Operators.MAX),
            Map.entry("<", Operators.MIN)
        );
        // We expect these results when an operator that works on numbers is applied to 7 and 2.
        final Map<String, Integer> results = Map.of("+=", 9, "-=", 5, "*=", 14, "/=", 3, "%=", 1, ">", 7, "<", 2);
        for (final Map.Entry<String, DefaultedRegistryReference<? extends Operator>> row : operators.entrySet()) {
            final String symbol = row.getKey();
            final Operator operator = row.getValue().get();
            GameTestAssertions.assertValueEqual(
                helper,
                operator.asString(),
                symbol,
                "the symbol of " + row.getValue().location()
            );
            GameTestAssertions.assertValueEqual(
                helper,
                CommandParameterGameTests.runAsServer("operator " + symbol),
                operator,
                "the operator parsed from '" + symbol + "'"
            );
            if (operator instanceof final Operator.Simple simple) {
                GameTestAssertions.assertValueEqual(
                    helper,
                    simple.apply(7, 2),
                    results.get(symbol),
                    "7 " + symbol + " 2"
                );
            }
        }
        helper.succeed();
    }

    /**
     * Tests the inputs that the javadoc of a parameter promises and the parameter does not take yet.
     *
     * <p>The test is not required, since each row is a known issue. We collect every row that fails, so one run reports
     * all of them.</p>
     */
    @GameTest(maxTicks = 1, required = false)
    void documentedInputsRun(final GameTestHelper helper) {
        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        final Map<String, Object> expected = Map.ofEntries(
            Map.entry("color 0xff8000", Color.ofRgb(0xFF8000)),
            Map.entry("color navy", Color.NAVY),
            Map.entry("duration 90", Duration.ofSeconds(90)),
            Map.entry("duration 1w", Duration.ofDays(7)),
            Map.entry("duration 500ms", Duration.ofMillis(500)),
            Map.entry("duration 1:30:00", Duration.ofMinutes(90)),
            Map.entry("vector2d 1,2", new Vector2d(1, 2)),
            Map.entry("vector2d 1 2", new Vector2d(1, 2)),
            Map.entry("maximum -1.5", -1.5),
            Map.entry("sequence first second", 2),
            Map.entry("user " + player.getUUID(), player.getUUID()),
            Map.entry("none", CommandParameterGameTests.NO_VALUE)
        );
        final List<String> failed = new ArrayList<>();
        for (final Map.Entry<String, Object> row : expected.entrySet()) {
            final Object value = CommandParameterGameTests.runAsServer(row.getKey());
            if (!value.equals(row.getValue())) {
                failed.add("'" + row.getKey() + "' ran with " + value + ", not " + row.getValue());
            }
        }
        GameTestAssertions.assertTrue(
            helper,
            failed.isEmpty(),
            "Documented inputs did not run as documented: " + failed
        );
        helper.succeed();
    }

    /** Gets every parameter under test by the name of the subcommand that reads it. */
    private static Map<String, Parameter.Value.Builder<?>> parameters() {
        return Map.ofEntries(
            Map.entry("string", Parameter.string()),
            Map.entry("joined", Parameter.remainingJoinedStrings()),
            Map.entry("bool", Parameter.bool()),
            Map.entry("integer", Parameter.integerNumber()),
            Map.entry("long", Parameter.longNumber()),
            Map.entry("double", Parameter.doubleNumber()),
            Map.entry("rangedinteger", Parameter.rangedInteger(1, 10)),
            Map.entry("rangeddouble", Parameter.rangedDouble(0.5, 1.5)),
            Map.entry("biginteger", Parameter.bigInteger()),
            Map.entry("bigdecimal", Parameter.bigDecimal()),
            Map.entry("uuid", Parameter.uuid()),
            Map.entry("resourcekey", Parameter.resourceKey()),
            Map.entry("duration", Parameter.duration()),
            Map.entry("datetime", Parameter.dateTime()),
            Map.entry("ip", Parameter.ip()),
            Map.entry("url", Parameter.url()),
            Map.entry("color", Parameter.color()),
            Map.entry("legacytext", Parameter.formattingCodeText()),
            Map.entry("legacytextall", Parameter.formattingCodeTextOfRemainingElements()),
            Map.entry("jsontext", Parameter.jsonText()),
            Map.entry("jsontextall", Parameter.jsonTextOfRemainingElements()),
            Map.entry("vector3d", Parameter.vector3d()),
            Map.entry("rotation", Parameter.rotation()),
            Map.entry("world", Parameter.world()),
            Map.entry("plugin", Parameter.plugin()),
            Map.entry("operator", Parameter.operator()),
            Map.entry("blockstate", Parameter.blockState()),
            Map.entry("item", Parameter.itemStackSnapshot()),
            Map.entry("data", Parameter.dataContainer()),
            Map.entry("location", Parameter.location()),
            Map.entry("player", Parameter.player()),
            Map.entry("entity", Parameter.entity()),
            Map.entry("user", Parameter.user()),
            Map.entry("literal", Parameter.literal(Integer.class, 1, "one")),
            Map.entry("sequence", Parameter.literal(Integer.class, 2, "first", "second")),
            Map.entry("mapped", Parameter.choices(Integer.class, Map.of("low", 1, "high", 9))),
            Map.entry(
                "registry",
                Parameter.registryElement(TypeToken.get(ItemType.class), RegistryTypes.ITEM_TYPE, "minecraft")
            ),
            Map.entry("vector2d", Parameter.builder(Vector2d.class, ResourceKeyedValueParameters.VECTOR2D)),
            Map.entry("profile", Parameter.builder(GameProfile.class, ResourceKeyedValueParameters.GAME_PROFILE)),
            Map.entry("players", Parameter.builder(new TypeToken<>() {}, ResourceKeyedValueParameters.MANY_PLAYERS)),
            Map.entry("entities", Parameter.builder(new TypeToken<>() {}, ResourceKeyedValueParameters.MANY_ENTITIES)),
            Map.entry("none", Parameter.builder(Void.class, ResourceKeyedValueParameters.NONE)),
            Map.entry(
                "longrange",
                Parameter.builder(Long.class, VariableValueParameters.longRange().min(-5L).max(5_000_000_000L).build())
            ),
            Map.entry(
                "floatrange",
                Parameter.builder(Float.class, VariableValueParameters.floatRange().min(0.25F).max(0.75F).build())
            ),
            Map.entry(
                "minimum",
                Parameter.builder(Integer.class, VariableValueParameters.integerRange().min(0).build())
            ),
            Map.entry(
                "maximum",
                Parameter.builder(Double.class, VariableValueParameters.doubleRange().max(10.0).build())
            ),
            Map.entry(
                "validated",
                Parameter.builder(String.class, VariableValueParameters.validatedString(Pattern.compile("[a-z]+\\d")))
            ),
            Map.entry(
                "plaintext",
                Parameter.builder(
                    Component.class,
                    VariableValueParameters.textBuilder().serializer(PlainTextComponentSerializer.plainText()).build()
                )
            ),
            Map.entry(
                "plaintextall",
                Parameter.builder(
                    Component.class,
                    VariableValueParameters.textBuilder()
                        .serializer(PlainTextComponentSerializer.plainText())
                        .consumeAllArguments(true)
                        .build()
                )
            )
        );
    }

    /**
     * Gets each input with the value its command reads, or with {@link #REJECTED} where no command may run.
     *
     * <p>Each rejected input stands beside an input that the same parameter takes, so no input is rejected because its
     * command is broken.</p>
     */
    private static Map<String, Object> values(final ServerPlayer player) throws MalformedURLException {
        final UUID id = player.getUUID();
        // Every mock player has the same name, so we expect whom the server finds by that name.
        final String name = player.getScoreboardName();
        final ServerPlayer named = player.level().getServer().getPlayerList().getPlayerByName(name);
        final NameAndId cached = player.level().getServer().services().nameToIdCache().get(name).orElseThrow();
        return Map.ofEntries(
            Map.entry("string hello", "hello"),
            Map.entry("string \"hello world\"", "hello world"),
            Map.entry("string hello world", CommandParameterGameTests.REJECTED),
            Map.entry("string \"hello", CommandParameterGameTests.REJECTED),
            Map.entry("joined some words here", "some words here"),
            Map.entry("joined", CommandParameterGameTests.REJECTED),
            Map.entry("bool true", true),
            Map.entry("bool false", false),
            Map.entry("bool yes", CommandParameterGameTests.REJECTED),
            Map.entry("integer 42", 42),
            Map.entry("integer -7", -7),
            Map.entry("integer 4.5", CommandParameterGameTests.REJECTED),
            Map.entry("integer 2147483648", CommandParameterGameTests.REJECTED),
            Map.entry("long 2147483648", 2147483648L),
            Map.entry("long 1.5", CommandParameterGameTests.REJECTED),
            Map.entry("double 1.5", 1.5),
            Map.entry("double -2", -2.0),
            Map.entry("double half", CommandParameterGameTests.REJECTED),
            Map.entry("rangedinteger 1", 1),
            Map.entry("rangedinteger 10", 10),
            Map.entry("rangedinteger 0", CommandParameterGameTests.REJECTED),
            Map.entry("rangedinteger 11", CommandParameterGameTests.REJECTED),
            Map.entry("rangeddouble 0.5", 0.5),
            Map.entry("rangeddouble 1.5", 1.5),
            Map.entry("rangeddouble 0.25", CommandParameterGameTests.REJECTED),
            Map.entry("rangeddouble 1.75", CommandParameterGameTests.REJECTED),
            Map.entry("biginteger 12345678901234567890", new BigInteger("12345678901234567890")),
            Map.entry("biginteger 1.5", CommandParameterGameTests.REJECTED),
            Map.entry("bigdecimal 12345678901234567890.25", new BigDecimal("12345678901234567890.25")),
            Map.entry("bigdecimal half", CommandParameterGameTests.REJECTED),
            Map.entry("uuid " + id, id),
            Map.entry("uuid not-a-uuid", CommandParameterGameTests.REJECTED),
            Map.entry("resourcekey minecraft:stone", ResourceKey.minecraft("stone")),
            Map.entry("resourcekey sponge:some/path", ResourceKey.sponge("some/path")),
            Map.entry("resourcekey a:b:c", CommandParameterGameTests.REJECTED),
            Map.entry("duration 45s", Duration.ofSeconds(45)),
            Map.entry("duration 1h30m", Duration.ofMinutes(90)),
            Map.entry("duration 2d", Duration.ofDays(2)),
            Map.entry("duration 1d2h", Duration.ofHours(26)),
            Map.entry("duration soon", CommandParameterGameTests.REJECTED),
            Map.entry("datetime \"2020-01-02T03:04:05\"", LocalDateTime.of(2020, 1, 2, 3, 4, 5)),
            Map.entry("datetime 2020-01-02", LocalDate.of(2020, 1, 2).atStartOfDay()),
            Map.entry("datetime yesterday", CommandParameterGameTests.REJECTED),
            Map.entry("ip 127.0.0.1", InetAddress.ofLiteral("127.0.0.1")),
            Map.entry("ip \"::1\"", InetAddress.ofLiteral("::1")),
            Map.entry("ip \"[not-an-address]\"", CommandParameterGameTests.REJECTED),
            // URL#equals resolves the name of a host, so the host is an address.
            Map.entry("url \"https://127.0.0.1/path\"", URI.create("https://127.0.0.1/path").toURL()),
            Map.entry("url \"not a url\"", CommandParameterGameTests.REJECTED),
            Map.entry("url \"relative/path\"", CommandParameterGameTests.REJECTED),
            Map.entry("color black", Color.BLACK),
            Map.entry("color white", Color.WHITE),
            Map.entry("color \"#ff8000\"", Color.ofRgb(0xFF8000)),
            Map.entry("color \"255,128,0\"", Color.ofRgb(255, 128, 0)),
            Map.entry("color \"256,0,0\"", CommandParameterGameTests.REJECTED),
            Map.entry("color nocolor", CommandParameterGameTests.REJECTED),
            Map.entry("legacytext plain", Component.text("plain")),
            Map.entry("legacytext \"&cred text\"", Component.text("red text", NamedTextColor.RED)),
            Map.entry("legacytext two words", CommandParameterGameTests.REJECTED),
            Map.entry("legacytextall &cred text", Component.text("red text", NamedTextColor.RED)),
            Map.entry("legacytextall", CommandParameterGameTests.REJECTED),
            Map.entry("jsontext {\"text\":\"hi\",\"color\":\"red\"}", Component.text("hi", NamedTextColor.RED)),
            Map.entry("jsontext {", CommandParameterGameTests.REJECTED),
            Map.entry(
                "jsontextall {\"text\":\"hi there\",\"color\":\"red\"}",
                Component.text("hi there", NamedTextColor.RED)
            ),
            Map.entry("jsontextall {", CommandParameterGameTests.REJECTED),
            Map.entry("vector3d 1 2 3", new Vector3d(1, 2, 3)),
            Map.entry("vector3d 1.5 -2 0.25", new Vector3d(1.5, -2, 0.25)),
            Map.entry("vector3d 1 2", CommandParameterGameTests.REJECTED),
            Map.entry("vector3d a b c", CommandParameterGameTests.REJECTED),
            Map.entry("vector2d 1.5 -2.5", new Vector2d(1.5, -2.5)),
            Map.entry("vector2d 1.5", CommandParameterGameTests.REJECTED),
            // The yaw is typed first, but the vector has the pitch first because an entity's rotation does.
            Map.entry("rotation 90 45", new Vector3d(45, 90, 0)),
            Map.entry("rotation 90", CommandParameterGameTests.REJECTED),
            Map.entry("plugin sponge", Launch.instance().commonPlugin()),
            Map.entry("plugin no_such_plugin", CommandParameterGameTests.REJECTED),
            Map.entry("operator +=", Operators.ADDITION.get()),
            Map.entry("operator ><", Operators.SWAP.get()),
            Map.entry("operator !=", CommandParameterGameTests.REJECTED),
            Map.entry("blockstate minecraft:stone", Blocks.STONE.defaultBlockState()),
            Map.entry(
                "blockstate minecraft:oak_log[axis=x]",
                Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X)
            ),
            Map.entry("blockstate minecraft:not_a_block", CommandParameterGameTests.REJECTED),
            Map.entry("item minecraft:diamond", ItemStack.of(ItemTypes.DIAMOND).asImmutable()),
            Map.entry("item minecraft:not_an_item", CommandParameterGameTests.REJECTED),
            Map.entry("data {a:1}", DataContainer.createNew().set(DataQuery.of("a"), 1)),
            Map.entry("data {a:", CommandParameterGameTests.REJECTED),
            Map.entry(
                "location minecraft:overworld 1.5 2 3.25",
                ServerLocation.of(ResourceKey.minecraft("overworld"), 1.5, 2.0, 3.25)
            ),
            Map.entry("location minecraft:nowhere 1.5 2 3.25", CommandParameterGameTests.REJECTED),
            Map.entry("world minecraft:overworld", player.level()),
            Map.entry("world minecraft:nowhere", CommandParameterGameTests.REJECTED),
            Map.entry("player " + name, named),
            Map.entry("player no_such_player", CommandParameterGameTests.REJECTED),
            Map.entry("entity " + id, player),
            Map.entry("entity " + new UUID(0, 0), CommandParameterGameTests.REJECTED),
            Map.entry("players " + name, List.of(named)),
            Map.entry("entities " + id, List.of(player)),
            Map.entry("profile " + name, GameProfile.of(cached.id(), cached.name())),
            Map.entry("literal one", 1),
            Map.entry("literal two", CommandParameterGameTests.REJECTED),
            Map.entry("mapped low", 1),
            Map.entry("mapped high", 9),
            Map.entry("mapped medium", CommandParameterGameTests.REJECTED),
            Map.entry("registry minecraft:diamond", ItemTypes.DIAMOND.get()),
            Map.entry("registry diamond", ItemTypes.DIAMOND.get()),
            Map.entry("registry minecraft:not_an_item", CommandParameterGameTests.REJECTED),
            Map.entry("longrange 5000000000", 5_000_000_000L),
            Map.entry("longrange -5", -5L),
            Map.entry("longrange -6", CommandParameterGameTests.REJECTED),
            Map.entry("floatrange 0.5", 0.5F),
            Map.entry("floatrange 1", CommandParameterGameTests.REJECTED),
            Map.entry("minimum 2147483647", Integer.MAX_VALUE),
            Map.entry("minimum -1", CommandParameterGameTests.REJECTED),
            Map.entry("maximum 10", 10.0),
            Map.entry("maximum 10.5", CommandParameterGameTests.REJECTED),
            Map.entry("validated abc1", "abc1"),
            Map.entry("validated ABC", CommandParameterGameTests.REJECTED),
            Map.entry("plaintext word", Component.text("word")),
            Map.entry("plaintext two words", CommandParameterGameTests.REJECTED),
            // An input of more than one word never returns from the parameter, so we cannot run one here.
            Map.entry("plaintextall word", Component.text("word"))
        );
    }

    /** Builds a command that records the value of its only parameter, or that the parameter gave it none. */
    private static Command.Parameterized reading(final Parameter.Value.Builder<?> builder) {
        final Parameter.Value<?> parameter = builder.key("value").build();
        return Command.builder()
            .addParameter(parameter)
            .executor(context -> {
                CommandParameterGameTests.PARSED.set(
                    context.one(parameter).map(Object.class::cast).orElse(CommandParameterGameTests.NO_VALUE)
                );
                return CommandResult.success();
            })
            .build();
    }

    /** Runs the input as the server and gets the value the command read, or {@link #REJECTED} if none ran. */
    private static Object runAsServer(final String input) {
        CommandParameterGameTests.PARSED.set(CommandParameterGameTests.REJECTED);
        try {
            Sponge.server().commandManager().process(CommandParameterGameTests.COMMAND + " " + input);
        } catch (final CommandException e) {
            // We keep the value set above, so the caller reads that the input was rejected.
        }
        return CommandParameterGameTests.PARSED.get();
    }
}
