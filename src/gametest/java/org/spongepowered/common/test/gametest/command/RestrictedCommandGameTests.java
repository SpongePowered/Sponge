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
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.common.command.manager.SpongeCommandManager;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

/**
 * Vanilla can only send requirements that are permission checks to the client. The ones from mods can be anything.
 */
@GameTestGroup("restricted_command")
public final class RestrictedCommandGameTests {

    @GameTest
    void requirementMayUseTheServer(final GameTestHelper helper) {
        final MinecraftServer server = helper.getLevel().getServer();
        // AllTheLeaks has a requirement like this.
        final String name = "spongefix-gametest-uses-server";
        SpongeCommandManager.get(server).getBrigadierRegistrar().register(Commands.literal(name)
            .requires(source -> source.getServer().isRunning())
            .executes(context -> 1));

        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        final ClientboundCommandsPacket packet;
        try {
            packet = server.getCommands().suggestionBox().toPacket(player);
        } finally {
            server.getPlayerList().remove(player);
        }
        final ByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        ClientboundCommandsPacket.STREAM_CODEC.encode(buffer, packet);
        final JsonObject commands = SuggestionBox.fromPacket(ClientboundCommandsPacket.STREAM_CODEC.decode(buffer))
            .dumpReport()
            .getAsJsonObject()
            .getAsJsonObject("children");
        GameTestAssertions.assertTrue(
            helper,
            commands != null && commands.has(name),
            "The command was not sent to the player"
        );
        helper.succeed();
    }
}
