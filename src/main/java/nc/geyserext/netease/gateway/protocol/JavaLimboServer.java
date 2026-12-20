/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.protocol;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.util.concurrent.DefaultThreadFactory;
import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.util.protocol.NeteaseCodecRegistry;
import org.cloudburstmc.netty.channel.nethernet.NetherNetChannelFactory;
import org.cloudburstmc.netty.channel.nethernet.config.NetherChannelOption;
import org.cloudburstmc.netty.channel.nethernet.signaling.NetherNetServerSignaling;
import org.cloudburstmc.netty.util.nethernet.IpRangeSet;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.PacketDirection;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.CompressionCodec;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.NoopCompression;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.SimpleCompressionStrategy;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec_v3;
import org.cloudburstmc.protocol.bedrock.netty.initializer.BedrockServerInitializer;
import org.geysermc.geyser.network.bedrock.nethernet.NetherNetPeer;
import org.geysermc.geyser.network.bedrock.nethernet.codec.NetherNetFrameCodec;

import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

/**
 * 纯 Java 的 NetherNet limbo 服务端（Phase 1）。
 *
 * <p>使用 Cloudburst 的 NetherNetServerChannel（底层 libdatachannel 处理 ICE/DTLS/SCTP）
 * 与 Geyser Bedrock codec 处理玩家登录/资源包/StartGame/Transfer。信令由
 * {@link NetEaseNetherNetSignaling} 对接网易 WebSocket 协议。</p>
 */
public final class JavaLimboServer {
    private static final SimpleCompressionStrategy NOOP_STRATEGY =
        new SimpleCompressionStrategy(new NoopCompression());

    private final NetherNetServerSignaling signaling;
    private final String target;
    private final String transferAddress;
    private final int transferPort;
    private final String gameVersion;
    private EventLoopGroup group;
    private Channel serverChannel;

    public JavaLimboServer(NetherNetServerSignaling signaling, String target,
                           String transferAddress, int transferPort, String gameVersion) {
        this.signaling = signaling;
        this.target = target;
        this.transferAddress = transferAddress;
        this.transferPort = transferPort;
        this.gameVersion = gameVersion == null || gameVersion.isBlank() ? "1.21.130" : gameVersion;
    }

    public void start() throws Exception {
        group = new NioEventLoopGroup(1, new DefaultThreadFactory("GeyserNetease-JavaLimbo"));
        ServerBootstrap bootstrap = new ServerBootstrap();
        bootstrap.group(group)
            .channelFactory(NetherNetChannelFactory.server(signaling))
            .option(NetherChannelOption.NETHER_SERVER_PROXY_PROTOCOL, IpRangeSet.empty())
            .option(NetherChannelOption.NETHER_SERVER_PREFER_PROXIED_ADDRESS, false)
            .childHandler(new LimboInitializer());
        serverChannel = bootstrap.bind(new InetSocketAddress("0.0.0.0", 0))
            .sync().channel();
        NeteaseExtension.gatewayDebug("[JavaLimbo] 纯 Java NetherNet limbo 服务端已启动（信令 NetworkID="
            + signaling.getLocalNetworkId() + "，Transfer -> " + target + "）");
    }

    public void stop() {
        if (serverChannel != null) {
            serverChannel.close().syncUninterruptibly();
            serverChannel = null;
        }
        if (group != null) {
            group.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
            group = null;
        }
        if (signaling != null) {
            signaling.close();
        }
        NeteaseExtension.gatewayDebug("[JavaLimbo] 纯 Java NetherNet limbo 服务端已停止");
    }

    private final class LimboInitializer extends BedrockServerInitializer {
        @Override
        protected void preInitChannel(Channel channel) {
            channel.attr(PacketDirection.ATTRIBUTE).set(PacketDirection.CLIENT_BOUND);
            channel.pipeline().addLast(NetherNetFrameCodec.NAME, NetherNetFrameCodec.INSTANCE);
            channel.pipeline().addLast(CompressionCodec.NAME,
                new CompressionCodec(NOOP_STRATEGY, false));
        }

        @Override
        protected void initPacketCodec(Channel channel) {
            channel.pipeline().addLast("bedrock-packet-codec", new BedrockPacketCodec_v3());
        }

        @Override
        protected org.cloudburstmc.protocol.bedrock.BedrockPeer createPeer(Channel channel) {
            return new NetherNetPeer(channel, (peer, subClientId) -> createSession(peer, subClientId));
        }

        @Override
        protected void initSession(BedrockServerSession session) {
            session.setLogging(false);
            session.setCodec(NeteaseCodecRegistry.getCodec(898));
            session.setPacketHandler(new JavaLimboHandler(
                session, gameVersion, target, transferAddress, transferPort));
            String connectionId = "";
            try {
                connectionId = session.getPeer().getChannel()
                    .attr(org.cloudburstmc.netty.channel.nethernet.NetherNetChildChannel.CONNECTION_ID).get();
            } catch (Throwable ignored) {
            }
            NeteaseExtension.gatewayDebug("[JavaLimbo] 新玩家 NetherNet 连接: " + session.getSocketAddress()
                + " conn=" + (connectionId == null ? "" : connectionId));
        }
    }
}
