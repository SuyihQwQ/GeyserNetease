/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.tan;

import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.util.concurrent.DefaultThreadFactory;
import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.gateway.auth.RoomCredentials;
import org.cloudburstmc.netty.channel.raknet.RakChannelFactory;
import org.cloudburstmc.netty.channel.raknet.packet.RakMessage;
import org.cloudburstmc.netty.channel.raknet.config.RakChannelOption;

import java.net.InetSocketAddress;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 网易 Tan 中转服务器 RakNet 客户端。
 *
 * <p>负责 TanLoginRequest/Response、TanCreateRoomRequest/Response 以及后续
 * TanNewGuestResponse 读循环。底层 RakNet 使用 Cloudburst netty-transport-raknet。</p>
 */
public final class TanClient implements AutoCloseable {
    public interface Listener {
        void onNewGuest(TanPackets.NewGuestResponse response);

        void onClosed(Throwable error);
    }

    private final String host;
    private final int port;
    private final String endpoint;
    private final TanBatchCodec codec = new TanBatchCodec();
    private final BlockingQueue<byte[]> inbox = new LinkedBlockingQueue<>();
    private final Object sendLock = new Object();

    private EventLoopGroup group;
    private Channel channel;
    private volatile Listener listener;
    private volatile boolean closed;
    private Thread readThread;

    public TanClient(String hostPort) {
        int idx = hostPort == null ? -1 : hostPort.lastIndexOf(':');
        if (idx <= 0 || idx >= hostPort.length() - 1) {
            throw new IllegalArgumentException("无效的 RakNet 地址: " + hostPort);
        }
        this.host = hostPort.substring(0, idx);
        this.port = Integer.parseInt(hostPort.substring(idx + 1));
        this.endpoint = host + ":" + port;
    }

    public void connect() throws Exception {
        NeteaseExtension.gatewayDebug("[Tan] 正在连接 RakNet " + endpoint + " ...");
        group = new NioEventLoopGroup(1, new DefaultThreadFactory("GeyserNetease-Tan"));
        Bootstrap bootstrap = new Bootstrap();
        bootstrap.group(group)
            .channelFactory(RakChannelFactory.client(NioDatagramChannel.class))
            .option(RakChannelOption.RAK_PROTOCOL_VERSION, 8)
            .option(RakChannelOption.RAK_GUID, ThreadLocalRandom.current().nextLong())
            .option(RakChannelOption.RAK_CONNECT_TIMEOUT, 15_000L)
            .option(RakChannelOption.RAK_SESSION_TIMEOUT, 60_000L)
            .handler(new ChannelInitializer<Channel>() {
                @Override
                protected void initChannel(Channel ch) {
                    ch.pipeline().addLast("tan-reader", new SimpleChannelInboundHandler<RakMessage>() {
                        @Override
                        protected void channelRead0(ChannelHandlerContext ctx, RakMessage msg) {
                            ByteBuf content = msg.content();
                            byte[] raw = new byte[content.readableBytes()];
                            content.readBytes(raw);
                            handleInbound(raw);
                        }

                        @Override
                        public void channelInactive(ChannelHandlerContext ctx) {
                            if (!closed) {
                                NeteaseExtension.gatewayDebug("[Tan] RakNet 连接已关闭 endpoint=" + endpoint);
                                notifyClosed(new IllegalStateException("Tan RakNet 连接已关闭"));
                            }
                        }

                        @Override
                        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
                            if (!closed) {
                                NeteaseExtension.gatewayDebug("[Tan] RakNet 异常 endpoint=" + endpoint + ": " + cause);
                                notifyClosed(cause);
                            }
                        }
                    });
                }
            });
        channel = bootstrap.connect(new InetSocketAddress(host, port)).sync().channel();
        NeteaseExtension.gatewayDebug("[Tan] RakNet 已连接 " + endpoint);
    }

    public void login(RoomCredentials credentials, long uid, String playerName) throws Exception {
        NeteaseExtension.gatewayDebug("[Tan] 开始 Tan 登录 uid=" + uid + " name=" + playerName
            + " endpoint=" + endpoint);
        sendPacket(new TanPackets.LoginRequest(uid, credentials.raknetRand(),
            credentials.raknetAesRand(), playerName).encode(), true);
        byte[] response = pollPacket(10_000L);
        if (response == null) throw new IllegalStateException("等待 TanLoginResponse 超时");
        Object decoded = TanPackets.decodeServerPacket(response);
        if (!(decoded instanceof TanPackets.LoginResponse login)) {
            throw new IllegalStateException("意外的 Tan 登录响应: " + decoded);
        }
        if (login.errorCode() != 0) {
            throw new IllegalStateException("Tan 登录失败: code=" + login.errorCode());
        }
        codec.enableEncryption(credentials.encryptKeyBytes(), credentials.decryptKeyBytes());
        NeteaseExtension.gatewayDebug("[Tan] 登录成功 endpoint=" + endpoint + "，已启用 ChaCha8 加密");
    }

    public long createRoom(TanPackets.CreateRoomRequest request) throws Exception {
        NeteaseExtension.gatewayDebug("[Tan] 创建房间 name=" + request.name() + " capacity="
            + request.capacity() + " endpoint=" + endpoint);
        sendPacket(request.encode(), true);
        byte[] response = pollPacket(10_000L);
        if (response == null) throw new IllegalStateException("等待 TanCreateRoomResponse 超时");
        Object decoded = TanPackets.decodeServerPacket(response);
        if (!(decoded instanceof TanPackets.CreateRoomResponse create)) {
            throw new IllegalStateException("意外的 Tan 创建房间响应: " + decoded);
        }
        if (create.errorCode() != 0) {
            throw new IllegalStateException("创建房间被拒绝: error_code=" + create.errorCode());
        }
        NeteaseExtension.gatewayDebug("[Tan] TanCreateRoomResponse room_id=" + create.roomId()
            + " endpoint=" + endpoint);
        return create.roomId();
    }

    public void sendNotifyServerReady(String serverAddress, String netherNetId) throws Exception {
        TanPackets.NotifyServerReady ready = new TanPackets.NotifyServerReady(
            serverAddress, "", "", netherNetId, true);
        sendPacket(ready.encode(), true);
        NeteaseExtension.gatewayDebug("[Tan] 已上报 TanNotifyServerReady server=" + serverAddress
            + " netherNetId=" + netherNetId);
    }

    public void startReadLoop(Listener listener) {
        this.listener = listener;
        readThread = new Thread(() -> {
            while (!closed) {
                try {
                    byte[] packet = inbox.poll(1, TimeUnit.SECONDS);
                    if (packet == null) continue;
                    Object decoded;
                    try {
                        decoded = TanPackets.decodeServerPacket(packet);
                    } catch (Throwable t) {
                        NeteaseExtension.gatewayDebug("[Tan] 忽略无法解析的服务端包: " + t.getMessage());
                        continue;
                    }
                    if (decoded instanceof TanPackets.NewGuestResponse guest) {
                        Listener l = this.listener;
                        if (l != null) {
                            try {
                                l.onNewGuest(guest);
                            } catch (Throwable t) {
                                NeteaseExtension.gatewayDebug("[Tan] onNewGuest 处理失败: " + t);
                            }
                        }
                    } else if (decoded instanceof TanPackets.NotifyServerReady ready) {
                        NeteaseExtension.gatewayDebug("[Tan] 收到 NotifyServerReady: " + ready);
                    } else if (decoded instanceof TanPackets.LeaveRoomResponse leave) {
                        NeteaseExtension.gatewayDebug("[Tan] 收到 TanLeaveRoomResponse playerId=" + leave.playerId());
                    } else if (decoded instanceof TanPackets.EnterRoomResponse enter) {
                        NeteaseExtension.gatewayDebug("[Tan] 收到 TanEnterRoomResponse errorCode="
                            + enter.errorCode() + " players=" + enter.playerIds());
                    } else if (decoded instanceof TanPackets.KickOutResponse) {
                        NeteaseExtension.gatewayDebug("[Tan] 收到 TanKickOutResponse");
                    } else if (decoded instanceof TanPackets.UnknownServerPacket unknown) {
                        NeteaseExtension.gatewayDebug("[Tan] 忽略未知服务端包 id=" + unknown.id()
                            + " bytes=" + unknown.payloadBytes());
                    } else {
                        NeteaseExtension.gatewayDebug("[Tan] 中转收到: " + decoded.getClass().getSimpleName() + " " + decoded);
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Throwable t) {
                    if (!closed) NeteaseExtension.gatewayDebug("[Tan] 读循环异常: " + t);
                }
            }
        }, "GeyserNetease-Tan-Reader");
        readThread.setDaemon(true);
        readThread.start();
    }

    private void sendPacket(byte[] packet, boolean wait) throws Exception {
        Channel ch = channel;
        if (ch == null || !ch.isActive()) throw new IllegalStateException("Tan RakNet 尚未连接");
        byte[] batch;
        synchronized (sendLock) {
            batch = codec.encode(packet);
            if (ch.eventLoop().inEventLoop()) {
                ch.writeAndFlush(Unpooled.wrappedBuffer(batch));
            } else {
                ch.writeAndFlush(Unpooled.wrappedBuffer(batch)).sync();
            }
        }
        if (wait && ch.eventLoop().inEventLoop()) {
            // 在事件循环内调用方不能阻塞等待自身；实际握手均从外部线程调用。
        }
    }

    private void handleInbound(byte[] raw) {
        try {
            byte[] packet = codec.decode(raw);
            if (packet != null && packet.length > 0) {
                inbox.offer(packet);
            }
        } catch (Throwable t) {
            if (!closed) NeteaseExtension.gatewayDebug("[Tan] 解析批量包失败 endpoint=" + endpoint + ": " + t.getMessage());
        }
    }

    private byte[] pollPacket(long timeoutMs) throws InterruptedException {
        return inbox.poll(timeoutMs, TimeUnit.MILLISECONDS);
    }

    private void notifyClosed(Throwable error) {
        Listener l = listener;
        if (l != null) {
            try {
                l.onClosed(error);
            } catch (Throwable ignored) {
            }
        }
    }

    public boolean isActive() {
        Channel ch = channel;
        return !closed && ch != null && ch.isActive();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try {
            if (readThread != null) readThread.interrupt();
        } catch (Throwable ignored) {
        }
        try {
            if (channel != null) channel.close().syncUninterruptibly();
        } catch (Throwable ignored) {
        }
        try {
            if (group != null) group.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
        } catch (Throwable ignored) {
        }
    }
}
