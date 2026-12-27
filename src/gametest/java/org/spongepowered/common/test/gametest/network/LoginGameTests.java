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
package org.spongepowered.common.test.gametest.network;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.SessionService;
import com.mojang.authlib.services.ProfileResult;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ReferenceCountUtil;
import net.kyori.adventure.text.Component;
import net.minecraft.SharedConstants;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.HiddenByteBuf;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.login.ClientboundKeyPacket;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.network.protocol.login.ServerboundKeyPacket;
import net.minecraft.network.protocol.status.StatusProtocols;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.Services;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraft.util.crypto.CryptException;
import net.minecraft.util.crypto.PublicPeerInfo;
import net.minecraft.util.crypto.SessionKeyExchange;
import net.minecraft.util.crypto.SessionKeys;
import org.spongepowered.common.bridge.network.ConnectionBridge;
import org.spongepowered.common.mixin.gametest.MinecraftServerAccessor_GameTest;
import org.spongepowered.common.network.SpongeEngineConnection;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.lang.reflect.Proxy;
import java.nio.channels.ClosedChannelException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@GameTestGroup("login")
public final class LoginGameTests {

    // Vanilla authenticates on a new thread per login; Sponge redirects its start() onto the login thread pool.
    @GameTest(maxTicks = 100)
    public void authenticationRunsOnLoginPool(final GameTestHelper helper) throws CryptException {
        final MinecraftServer server = helper.getLevel().getServer();
        final MinecraftServerAccessor_GameTest accessor = (MinecraftServerAccessor_GameTest) server;
        final boolean usedAuthentication = server.usesAuthentication();
        final Services services = accessor.accessor$services();
        final AtomicReference<String> authThread = new AtomicReference<>();

        // Accepts everyone and records which thread asked
        final SessionService sessionService = (SessionService) Proxy.newProxyInstance(
            SessionService.class.getClassLoader(), new Class<?>[] {SessionService.class},
            (proxy, method, args) -> {
                if (!method.getName().equals("hasJoinedServer")) {
                    return null;
                }
                authThread.set(Thread.currentThread().getName());
                return new ProfileResult(new GameProfile(UUID.randomUUID(), (String) args[0]));
            });
        server.setUsesAuthentication(true);
        accessor.accessor$services(new Services(sessionService, services.servicesKeySet(), services.profileRepository(), services.nameToIdCache(), services.profileResolver()));

        final Connection connection = new Connection(PacketFlow.SERVERBOUND);
        // The handlers encryption is inserted next to
        final EmbeddedChannel channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter(), new ChannelOutboundHandlerAdapter(), connection);
        channel.pipeline().replace(channel.pipeline().first(), "splitter", new ChannelInboundHandlerAdapter());
        channel.pipeline().replace(ChannelOutboundHandlerAdapter.class, "prepender", new ChannelOutboundHandlerAdapter());
        final ServerLoginPacketListenerImpl listener = new ServerLoginPacketListenerImpl(server, connection, false);

        listener.handleHello(new ServerboundHelloPacket("LoginPool", UUID.randomUUID()));
        channel.runPendingTasks();
        final ClientboundKeyPacket key = channel.readOutbound();
        // What the client answers with: its half of the key exchange, signed over the keys both sides derive
        final SessionKeyExchange client = SessionKeyExchange.createClientSide("LoginPool", SharedConstants.getCurrentVersion().protocolVersion(), key.salt(), key.shouldAuthenticate());
        final SessionKeys keys = client.createSessionKeys(new PublicPeerInfo(key.serverKey(), key.serverId()));
        listener.handleKey(new ServerboundKeyPacket(client.publicKey(), keys.computeIntegrityDigest()));

        helper.startSequence()
            .thenWaitUntil(() -> GameTestAssertions.assertTrue(helper, authThread.get() != null, "The session service was never asked"))
            .thenExecute(() -> {
                server.setUsesAuthentication(usedAuthentication);
                accessor.accessor$services(services);
                channel.close();
                GameTestAssertions.assertTrue(helper, authThread.get().startsWith("Sponge-LoginThread-"),
                    "Authentication ran on " + authThread.get() + " instead of the login thread pool");
            })
            .thenSucceed();
    }

    @GameTest
    public void closeDuringLoginSendsReason(final GameTestHelper helper) {
        final Object packet = LoginGameTests.closeAndReadPacket(helper, LoginProtocols.CLIENTBOUND);
        GameTestAssertions.assertTrue(
            helper,
            packet instanceof final ClientboundLoginDisconnectPacket disconnect
                && disconnect.reason().getString().equals("Banned"),
            "The client was not told why during login, got " + packet
        );
        helper.succeed();
    }

    @GameTest
    public void closeDuringConfigurationSendsReason(final GameTestHelper helper) {
        final Object packet = LoginGameTests.closeAndReadPacket(helper, ConfigurationProtocols.CLIENTBOUND);
        GameTestAssertions.assertTrue(
            helper,
            packet instanceof final ClientboundDisconnectPacket disconnect
                && disconnect.reason().getString().equals("Banned"),
            "The client was not told why during configuration, got " + packet
        );
        helper.succeed();
    }

    // The status protocol has no packet that carries a reason, so the close must not try to send one
    @GameTest
    public void closeDuringStatusSendsNothing(final GameTestHelper helper) {
        final Connection connection = new Connection(PacketFlow.SERVERBOUND);
        final AtomicInteger writes = new AtomicInteger();
        final EmbeddedChannel channel = LoginGameTests.openChannel(
            connection,
            StatusProtocols.CLIENTBOUND,
            (ctx, msg, promise) -> writes.incrementAndGet()
        );

        final SpongeEngineConnection engineConnection = ((ConnectionBridge) connection).bridge$getEngineConnection();
        engineConnection.close(Component.text("Banned"));
        channel.checkException();
        GameTestAssertions.assertTrue(helper, writes.get() == 0, "A packet was sent in the status protocol");
        GameTestAssertions.assertFalse(helper, channel.isOpen(), "The channel is still open after it was closed");
        GameTestAssertions.assertFalse(
            helper,
            engineConnection.active(),
            "The connection is still active after it was closed"
        );
        connection.handleDisconnection();
        helper.succeed();
    }

    // Closing after the client left must not send anything or replace the real disconnect reason
    @GameTest
    public void closeAfterClientLeftDoesNothing(final GameTestHelper helper) {
        final Connection connection = new Connection(PacketFlow.SERVERBOUND);
        final AtomicInteger writes = new AtomicInteger();
        final EmbeddedChannel channel = LoginGameTests.openChannel(
            connection,
            LoginProtocols.CLIENTBOUND,
            (ctx, msg, promise) -> writes.incrementAndGet()
        );
        channel.close();

        final SpongeEngineConnection engineConnection = ((ConnectionBridge) connection).bridge$getEngineConnection();
        engineConnection.close(Component.text("Banned"));
        channel.checkException();
        GameTestAssertions.assertFalse(
            helper,
            engineConnection.active(),
            "The connection is active after the client left"
        );
        GameTestAssertions.assertTrue(helper, writes.get() == 0, "A packet was sent to a client that already left");
        GameTestAssertions.assertTrue(
            helper,
            connection.getDisconnectionDetails() == null,
            "The close reason replaced the real disconnect reason"
        );
        connection.handleDisconnection();
        helper.succeed();
    }

    @GameTest
    public void closeTwiceSendsFirstReasonOnce(final GameTestHelper helper) {
        final Connection connection = new Connection(PacketFlow.SERVERBOUND);
        final AtomicInteger writes = new AtomicInteger();
        final AtomicReference<Runnable> pendingWrite = new AtomicReference<>();
        final EmbeddedChannel channel = LoginGameTests.openChannel(
            connection,
            LoginProtocols.CLIENTBOUND,
            (ctx, msg, promise) -> {
                writes.incrementAndGet();
                pendingWrite.set(() -> ctx.writeAndFlush(msg, promise));
            }
        );

        final SpongeEngineConnection engineConnection = ((ConnectionBridge) connection).bridge$getEngineConnection();
        engineConnection.close(Component.text("Banned"));
        engineConnection.close(Component.text("Again"));
        engineConnection.close();
        GameTestAssertions.assertTrue(helper, writes.get() == 1, "Expected one disconnect packet, got " + writes.get());
        final String reason = connection.getDisconnectionDetails().reason().getString();
        GameTestAssertions.assertTrue(
            helper,
            reason.equals("Banned"),
            "The second close replaced the reason with " + reason
        );

        pendingWrite.get().run();
        channel.checkException();
        GameTestAssertions.assertFalse(
            helper,
            channel.isOpen(),
            "The channel is still open after the reason was written"
        );
        // An in-memory pipeline wraps the buffers it writes, so the packet is unwrapped before it is decoded
        final Object packet = LoginProtocols.CLIENTBOUND.codec().decode(
            (ByteBuf) HiddenByteBuf.unpack(channel.readOutbound())
        );
        GameTestAssertions.assertTrue(
            helper,
            packet instanceof final ClientboundLoginDisconnectPacket disconnect
                && disconnect.reason().getString().equals("Banned"),
            "The client was not told the first reason, got " + packet
        );
        helper.succeed();
    }

    // A failed write must still close quietly because the client can vanish right before it
    @GameTest
    public void closeWithFailedWriteStillCloses(final GameTestHelper helper) {
        final Connection connection = new Connection(PacketFlow.SERVERBOUND);
        final EmbeddedChannel channel = LoginGameTests.openChannel(
            connection,
            LoginProtocols.CLIENTBOUND,
            (ctx, msg, promise) -> {
                ReferenceCountUtil.release(msg);
                promise.setFailure(new ClosedChannelException());
            }
        );

        final SpongeEngineConnection engineConnection = ((ConnectionBridge) connection).bridge$getEngineConnection();
        // We skip checkException because an embedded channel records the failed write once its handlers are gone
        engineConnection.close(Component.text("Banned"));
        channel.runPendingTasks();
        GameTestAssertions.assertFalse(
            helper,
            engineConnection.active(),
            "The connection is still active after it was closed"
        );
        GameTestAssertions.assertFalse(helper, channel.isOpen(), "The channel is still open after the write failed");
        connection.handleDisconnection();
        helper.succeed();
    }

    @GameTest
    public void closeBeforeConnectedDoesNotThrow(final GameTestHelper helper) {
        final Connection connection = new Connection(PacketFlow.SERVERBOUND);
        final SpongeEngineConnection engineConnection = ((ConnectionBridge) connection).bridge$getEngineConnection();
        engineConnection.close(Component.text("Banned"));
        GameTestAssertions.assertFalse(helper, engineConnection.active(), "A connection without a channel is active");
        helper.succeed();
    }

    // Closes a connection whose network is busy, then lets it catch up and returns what the client got
    private static Object closeAndReadPacket(final GameTestHelper helper, final ProtocolInfo<?> protocol) {
        final Connection connection = new Connection(PacketFlow.SERVERBOUND);
        final AtomicReference<Runnable> pendingWrite = new AtomicReference<>();
        final EmbeddedChannel channel = LoginGameTests.openChannel(
            connection,
            protocol,
            (ctx, msg, promise) -> pendingWrite.set(() -> ctx.writeAndFlush(msg, promise))
        );

        final SpongeEngineConnection engineConnection = ((ConnectionBridge) connection).bridge$getEngineConnection();
        engineConnection.close(Component.text("Banned"));
        GameTestAssertions.assertFalse(
            helper,
            engineConnection.active(),
            "The connection is still active after it was closed"
        );
        GameTestAssertions.assertTrue(helper, pendingWrite.get() != null, "Nothing was sent to the client");
        GameTestAssertions.assertTrue(helper, channel.isOpen(), "The channel was closed before the reason was written");

        pendingWrite.get().run();
        GameTestAssertions.assertFalse(
            helper,
            channel.isOpen(),
            "The channel is still open after the reason was written"
        );
        return protocol.codec().decode((ByteBuf) HiddenByteBuf.unpack(channel.readOutbound()));
    }

    private interface Write {
        void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise);
    }

    // Opens a server side connection whose encoded packets go to the given write instead of the client
    private static EmbeddedChannel openChannel(
        final Connection connection,
        final ProtocolInfo<?> protocol,
        final Write write
    ) {
        final EmbeddedChannel channel = new EmbeddedChannel(new ChannelInitializer<>() {
            @Override
            protected void initChannel(final Channel channel) {
                channel.pipeline().addLast(new ChannelOutboundHandlerAdapter() {
                    @Override
                    public void write(final ChannelHandlerContext ctx, final Object msg, final ChannelPromise promise) {
                        write.write(ctx, msg, promise);
                    }
                });
                Connection.configureInMemoryPipeline(channel.pipeline(), PacketFlow.SERVERBOUND);
                connection.configurePacketHandler(channel.pipeline());
            }
        });
        connection.setupOutboundProtocol(protocol);
        return channel;
    }
}
