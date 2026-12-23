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

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.List;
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
    private final List<String> backendAttempts;
    private final String gameVersion;
    private EventLoopGroup group;
    private Channel serverChannel;

    public JavaLimboServer(NetherNetServerSignaling signaling, String target,
                           String transferAddress, int transferPort, String gameVersion,
                           List<String> backendAttempts) {
        this.signaling = signaling;
        this.target = target;
        this.transferAddress = transferAddress;
        this.transferPort = transferPort;
        this.backendAttempts = backendAttempts == null ? List.of() : List.copyOf(backendAttempts);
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
        // Go 版网关默认只收集 UDP4 候选，避免主机没有 IPv6 默认路由时 juice 向 IPv6 地址发包报
        // "Send failed, errno=101"，最终 ICE 找不到可用路径。libdatachannel 没有 networkTypes 选项，
        // 这里绑定本机 IPv4 地址，等价于只使用 IPv4 ICE 候选。
        InetAddress iceBind = pickLocalIpv4(target);
        if (iceBind != null) {
            bootstrap.option(NetherChannelOption.NETHER_SERVER_ICE_ADDRESS, new InetSocketAddress(iceBind, 0));
            NeteaseExtension.gatewayDebug("[JavaLimbo] ICE 仅使用 IPv4 绑定地址 " + iceBind.getHostAddress());
        }
        serverChannel = bootstrap.bind(new InetSocketAddress("0.0.0.0", 0))
            .sync().channel();
        NeteaseExtension.gatewayDebug("[JavaLimbo] 纯 Java NetherNet limbo 服务端已启动（信令 NetworkID="
            + signaling.getLocalNetworkId() + "，Transfer -> " + target + "）");
    }


    /**
     * 选择 Java limbo 的 IPv4 ICE 绑定地址：优先使用 target/服务器地址解析后、确实属于本机的 IPv4；
     * 否则取第一个非回环、非 link-local 的 IPv4。找不到时返回 null（退回 libdatachannel 默认行为）。
     */
    private static InetAddress pickLocalIpv4(String target) {
        List<InetAddress> candidates = new ArrayList<>();
        try {
            var interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface ni = interfaces.nextElement();
                if (!ni.isUp() || ni.isLoopback() || ni.isPointToPoint()) continue;
                var addresses = ni.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof java.net.Inet4Address && !address.isLoopbackAddress()
                        && !address.isLinkLocalAddress() && !address.isAnyLocalAddress()) {
                        candidates.add(address);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (candidates.isEmpty()) return null;
        String host = target == null ? "" : target.trim();
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            host = end > 0 ? host.substring(1, end) : host;
        } else {
            int colon = host.lastIndexOf(':');
            if (colon > 0) host = host.substring(0, colon);
        }
        try {
            for (InetAddress resolved : InetAddress.getAllByName(host)) {
                if (resolved instanceof java.net.Inet4Address) {
                    for (InetAddress local : candidates) {
                        if (local.equals(resolved)) return local;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // 优先公网/全局 IPv4，其次站点本地地址（例如云主机内网 IP），避免选到 docker 网桥。
        for (InetAddress candidate : candidates) {
            if (!candidate.isSiteLocalAddress()) return candidate;
        }
        return candidates.get(0);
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
                session, gameVersion, target, transferAddress, transferPort, backendAttempts));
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
