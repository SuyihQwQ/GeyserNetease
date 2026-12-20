/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.protocol;

import nc.geyserext.netease.NeteaseExtension;
import org.cloudburstmc.netty.channel.nethernet.NetherNetConstants;
import org.cloudburstmc.netty.channel.nethernet.SourcedAddress;
import org.cloudburstmc.netty.channel.nethernet.signaling.IceServerInfo;
import org.cloudburstmc.netty.channel.nethernet.signaling.NetherNetServerSignaling;
import org.cloudburstmc.netty.channel.nethernet.signaling.PongData;
import org.cloudburstmc.netty.util.nethernet.PlayerInfo;

import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 将网易信令协议适配到 Cloudburst {@link NetherNetServerSignaling}。
 *
 * <p>Cloudburst 的 {@code NetherNetServerChannel} 负责 WebRTC/DTLS/SCTP 握手和
 * Bedrock 帧处理；本类只负责把 {@code CONNECTREQUEST / CONNECTRESPONSE /
 * CANDIDATEADD} 信令映射到网易 WebSocket 消息。</p>
 */
public final class NetEaseNetherNetSignaling implements NetherNetServerSignaling {
    private final long localNetworkId;
    private final long g79UserUid;
    private final String signalingServerAddress;
    private final byte[] signalingSeed;
    private final byte[] signalingTicket;

    private final Map<String, SignalHandler> signalHandlers = new ConcurrentHashMap<>();
    private final Map<String, String> remoteNetworkByConnection = new ConcurrentHashMap<>();
    private final Map<String, String> connectionByRemoteNetwork = new ConcurrentHashMap<>();
    private final Map<String, Integer> candidateCounts = new ConcurrentHashMap<>();

    private volatile NetEaseSignalingClient client;
    private volatile NewConnectionHandler newConnectionHandler;
    private volatile boolean closed;

    public NetEaseNetherNetSignaling(long localNetworkId, long g79UserUid,
                                     String signalingServerAddress,
                                     byte[] signalingSeed, byte[] signalingTicket) {
        this.localNetworkId = localNetworkId;
        this.g79UserUid = g79UserUid;
        this.signalingServerAddress = signalingServerAddress;
        this.signalingSeed = signalingSeed == null ? new byte[0] : signalingSeed;
        this.signalingTicket = signalingTicket == null ? new byte[0] : signalingTicket;
    }

    @Override
    public void bind(SocketAddress localAddress, InetSocketAddress iceAddress,
                     io.netty.channel.EventLoop eventLoop) throws ConnectException {
        if (closed) throw new ConnectException("NetEase signaling already closed");
        NetEaseSignalingClient newClient = new NetEaseSignalingClient(
            signalingServerAddress, localNetworkId, g79UserUid, signalingSeed, signalingTicket,
            new NetEaseSignalingClient.Listener() {
                @Override
                public void onSignal(String fromNetworkId, String signal) {
                    handleIncomingSignal(fromNetworkId, signal);
                }

                @Override
                public void onClosed(Throwable error) {
                    if (!closed) {
                        NeteaseExtension.gatewayDebug("[GeyserNetease] 网易信令连接关闭: " + error);
                    }
                }
            });
        this.client = newClient;
        try {
            newClient.connect().get(15, TimeUnit.SECONDS);
        } catch (Throwable t) {
            newClient.close();
            this.client = null;
            throw new ConnectException("连接网易信令服务器失败: " + rootMessage(t));
        }
        NeteaseExtension.gatewayDebug("[GeyserNetease] 网易信令已连接 server=" + signalingServerAddress
            + " ICE 服务器数=" + newClient.iceServers().size() + " localNetworkId="
            + Long.toUnsignedString(localNetworkId) + " g79Uid=" + g79UserUid);
        if (!newClient.iceServers().isEmpty()) {
            StringBuilder urls = new StringBuilder();
            for (IceServerInfo server : newClient.iceServers()) {
                if (server.urls() != null) {
                    for (String url : server.urls()) {
                        if (url == null || url.isBlank()) continue;
                        if (urls.length() > 0) urls.append(", ");
                        // 不打印 TURN 用户名/密码，只打印服务器 URL。
                        urls.append(url.replaceAll("(?i)([?&](?:username|password|credential)=)[^&]*", "$1***"));
                    }
                }
            }
            NeteaseExtension.gatewayDebug("[GeyserNetease] ICE URL: " + urls);
        }
    }

    @Override
    public void setNewConnectionHandler(NewConnectionHandler handler) {
        this.newConnectionHandler = handler;
    }

    @Override
    public void setAdvertisementData(PongData data) {
        // 网易局域网房间信息由 Tan 开房/房间列表提供，不通过标准 Xbox 信令广播。
    }

    @Override
    public void setSignalHandler(String connectionId, SignalHandler handler) {
        if (connectionId != null && handler != null) {
            signalHandlers.put(connectionId, handler);
            NeteaseExtension.gatewayDebug("[GeyserNetease] 注册信令处理器 connectionId=" + connectionId
                + " handlers=" + signalHandlers.size());
        }
    }

    @Override
    public void removeSignalHandler(String connectionId) {
        if (connectionId == null) return;
        boolean removed = signalHandlers.remove(connectionId) != null;
        String remote = remoteNetworkByConnection.remove(connectionId);
        if (remote != null) connectionByRemoteNetwork.remove(remote);
        Integer candidates = candidateCounts.remove(connectionId);
        NeteaseExtension.gatewayDebug("[GeyserNetease] 移除信令处理器 connectionId=" + connectionId
            + " removed=" + removed + " handlers=" + signalHandlers.size()
            + (candidates == null ? "" : " candidates=" + candidates));
    }

    @Override
    public String getLocalNetworkId() {
        return Long.toUnsignedString(localNetworkId);
    }

    @Override
    public boolean isActive() {
        return !closed && client != null && client.isOpen();
    }

    @Override
    public void close() {
        closed = true;
        NetEaseSignalingClient current = client;
        if (current != null) current.close();
        signalHandlers.clear();
        remoteNetworkByConnection.clear();
        connectionByRemoteNetwork.clear();
        candidateCounts.clear();
    }

    /**
     * Cloudburst 的 sendSignal 第一个参数是远端 NetworkID（不是 connectionId）；
     * 信令文本本身已经包含 connectionId。这里必须直接发给远端 NetworkID。
     */
    @Override
    public void sendSignal(String remoteNetworkId, String signal) {
        NetEaseSignalingClient current = client;
        if (remoteNetworkId == null || remoteNetworkId.isBlank() || current == null) {
            NeteaseExtension.gatewayDebug("[GeyserNetease] 无法发送信令，缺少 remoteNetworkId");
            return;
        }
        String type = signalPrefix(signal);
        if (!"CANDIDATEADD".equals(type)) {
            NeteaseExtension.gatewayDebug("[GeyserNetease] 发送网易信令 to=" + remoteNetworkId
                + " type=" + type + " bytes=" + (signal == null ? 0 : signal.length()));
        }
        current.sendSignal(remoteNetworkId, signal);
    }

    /**
     * 非 trickle ICE 时 Cloudburst 传入的同样是 remoteNetworkId。
     * 通过反向映射找回 connectionId 后组装 CONNECTRESPONSE。
     */
    @Override
    public void sendDescription(String remoteNetworkId, String description) {
        NetEaseSignalingClient current = client;
        if (remoteNetworkId == null || remoteNetworkId.isBlank() || current == null) return;
        String connectionId = connectionByRemoteNetwork.get(remoteNetworkId);
        if (connectionId == null) {
            NeteaseExtension.gatewayDebug("[GeyserNetease] 无法发送 SDP 响应，未知 remoteNetworkId="
                + remoteNetworkId);
            return;
        }
        String signal = NetherNetConstants.buildSignalConnectResponse(connectionId, description);
        NeteaseExtension.gatewayDebug("[GeyserNetease] 发送 SDP 响应 to=" + remoteNetworkId
            + " connectionId=" + connectionId + " bytes=" + (description == null ? 0 : description.length()));
        current.sendSignal(remoteNetworkId, signal);
    }

    @Override
    public List<IceServerInfo> getIceServers() {
        NetEaseSignalingClient current = client;
        return current == null ? List.of() : current.iceServers();
    }

    private void handleIncomingSignal(String fromNetworkId, String signalText) {
        NetherNetConstants.Signal signal;
        try {
            signal = NetherNetConstants.parseSignal(signalText);
        } catch (Throwable t) {
            signal = null;
        }
        if (signal == null || signal.connectionId() == null || signal.type() == null) {
            NeteaseExtension.gatewayDebug("[GeyserNetease] 忽略无法解析的网易信令: " + abbreviate(signalText));
            return;
        }
        String connectionId = signal.connectionId();
        if (NetherNetConstants.RTC_NEGOTIATION_CONNECT_REQUEST.equals(signal.type())) {
            remoteNetworkByConnection.put(connectionId, fromNetworkId);
            connectionByRemoteNetwork.put(fromNetworkId, connectionId);
            NewConnectionHandler handler = newConnectionHandler;
            if (handler == null) {
                NeteaseExtension.warn("[GeyserNetease] 收到玩家连接请求但服务器尚未初始化 connectionId="
                    + connectionId);
                return;
            }
            NeteaseExtension.gatewayDebug("[GeyserNetease] 收到 CONNECTREQUEST from=" + fromNetworkId
                + " connectionId=" + connectionId + " offerBytes=" + signal.payload().length());
            try {
                handler.onConnect(connectionId, fromNetworkId, signal.payload(),
                    (SourcedAddress) null, (PlayerInfo) null);
            } catch (Throwable t) {
                NeteaseExtension.warn("[GeyserNetease] 接受玩家 NetherNet 连接失败: " + t);
            }
            return;
        }
        SignalHandler handler = signalHandlers.get(connectionId);
        if (handler != null) {
            if ("CANDIDATEADD".equals(signal.type())) {
                candidateCounts.merge(connectionId, 1, Integer::sum);
            } else {
                NeteaseExtension.gatewayDebug("[GeyserNetease] 收到信令 type=" + signal.type()
                    + " connectionId=" + connectionId + " from=" + fromNetworkId
                    + " bytes=" + signal.payload().length());
            }
            try {
                handler.onSignal(signalText);
            } catch (Throwable t) {
                NeteaseExtension.gatewayDebug("[GeyserNetease] 信令处理失败: " + t);
            }
        } else if (!"CANDIDATEADD".equals(signal.type())) {
            NeteaseExtension.gatewayDebug("[GeyserNetease] 未绑定 handler 的信令 type=" + signal.type()
                + " connectionId=" + connectionId + " from=" + fromNetworkId);
        }
    }

    private static String signalPrefix(String signal) {
        if (signal == null) return "";
        int idx = signal.indexOf(' ');
        return idx > 0 ? signal.substring(0, idx) : signal;
    }

    private static String rootMessage(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) cur = cur.getCause();
        return cur.getMessage() == null ? cur.getClass().getSimpleName() : cur.getMessage();
    }

    private static String abbreviate(String value) {
        if (value == null) return "";
        return value.length() <= 120 ? value : value.substring(0, 120) + "...";
    }
}
