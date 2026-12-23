/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.gateway.RoomBackendRouteRegistry;
import org.cloudburstmc.protocol.bedrock.data.auth.CertificateChainPayload;
import org.cloudburstmc.protocol.bedrock.util.NetEaseEncryptionUtils;
import nc.geyserext.netease.util.protocol.NeteaseCodecRegistry;
import org.cloudburstmc.netty.channel.nethernet.NetherNetChildChannel;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.data.PacketCompressionAlgorithm;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacketHandler;
import org.cloudburstmc.protocol.bedrock.packet.ClientCacheStatusPacket;
import org.cloudburstmc.protocol.bedrock.packet.ClientToServerHandshakePacket;
import org.cloudburstmc.protocol.bedrock.packet.LoginPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayStatusPacket;
import org.cloudburstmc.protocol.bedrock.packet.RequestNetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackClientResponsePacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackStackPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePacksInfoPacket;
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket;
import org.cloudburstmc.protocol.bedrock.packet.TransferPacket;
import org.cloudburstmc.protocol.common.PacketSignal;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 纯 Java 版 limbo 玩家处理器。
 *
 * <p>流程与 Go 版一致：RequestNetworkSettings → NetworkSettings(512/ZLIB) →
 * Login → PlayStatus + ResourcePacksInfo → HAVE_ALL_PACKS → ResourcePackStack →
 * COMPLETED → 最小 StartGame + TransferPacket。全程不连接 Geyser/Java 后端。</p>
 */
final class JavaLimboHandler implements BedrockPacketHandler {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int PROTOCOL_VERSION = JavaLimboPackets.PROTOCOL_VERSION;
    private static final String LIMBO_VERSION = JavaLimboPackets.LIMBO_VERSION;

    private final BedrockServerSession session;
    private final String connectionId;
    private final String remoteAddress;
    private String gameVersion;
    private final String target;
    private final String transferAddress;
    private final int transferPort;
    private final List<String> backendAttempts;
    private boolean networkSettingsSent;
    private boolean loginReceived;
    private boolean resourceStackSent;
    private boolean transferSent;

    JavaLimboHandler(BedrockServerSession session, String gameVersion,
                     String target, String transferAddress, int transferPort,
                     List<String> backendAttempts) {
        this.session = session;
        String cid = "";
        try {
            cid = session.getPeer().getChannel().attr(NetherNetChildChannel.CONNECTION_ID).get();
        } catch (Throwable ignored) {
        }
        this.connectionId = cid == null ? "" : cid;
        String addr = "";
        try {
            addr = String.valueOf(session.getSocketAddress());
        } catch (Throwable ignored) {
        }
        this.remoteAddress = addr;
        this.gameVersion = gameVersion == null || gameVersion.isBlank() ? LIMBO_VERSION : gameVersion;
        this.target = target;
        this.transferAddress = transferAddress;
        this.transferPort = transferPort;
        this.backendAttempts = backendAttempts == null ? List.of() : List.copyOf(backendAttempts);
    }

    /** 把本房间的 Velocity 后端尝试列表按玩家显示名暂存，供 GeyserNetease 登录时发给 HZL。 */
    private void rememberBackendAttempts(LoginPacket packet) {
        if (backendAttempts.isEmpty()) return;
        try {
            if (packet.getAuthPayload() instanceof CertificateChainPayload chain) {
                var result = NetEaseEncryptionUtils.validateChain(chain);
                String name = result.identityClaims().extraData.displayName;
                if (name != null && !name.isBlank()) {
                    RoomBackendRouteRegistry.remember(name, backendAttempts);
                }
            }
        } catch (Throwable t) {
            NeteaseExtension.gatewayDebug("[JavaLimbo] 记录房间后端尝试列表失败: " + t.getMessage() + " " + connTag());
        }
    }

    private String connTag() {
        String id = connectionId.length() > 8 ? connectionId.substring(0, 8) : connectionId;
        return "conn=" + (id.isEmpty() ? "-" : id);
    }

    @Override
    public PacketSignal handle(RequestNetworkSettingsPacket packet) {
        int version = packet.getProtocolVersion();
        if (version != PROTOCOL_VERSION) {
            NeteaseExtension.gatewayDebug("[JavaLimbo] 拒绝不支持的协议版本: " + version + " " + connTag());
            session.disconnect("Unsupported protocol version");
            return PacketSignal.HANDLED;
        }
        session.setCodec(NeteaseCodecRegistry.getCodec(PROTOCOL_VERSION));
        NetworkSettingsPacket settings = JavaLimboPackets.networkSettings();
        session.sendPacketImmediately(settings);
        session.setCompression(PacketCompressionAlgorithm.ZLIB);
        networkSettingsSent = true;
        NeteaseExtension.gatewayDebug("[JavaLimbo] 已发送 NetworkSettings（protocol=" + version + "，阈值 512/ZLIB） " + connTag());
        return PacketSignal.HANDLED;
    }

    @Override
    public PacketSignal handle(LoginPacket packet) {
        if (!networkSettingsSent) return PacketSignal.HANDLED;
        loginReceived = true;
        rememberBackendAttempts(packet);
        String clientVersion = parseClientGameVersion(packet);
        if (clientVersion != null && !clientVersion.isBlank()) gameVersion = clientVersion;
        NeteaseExtension.gatewayDebug("[JavaLimbo] 收到 Login（protocol=" + packet.getProtocolVersion()
            + "，GameVersion=" + gameVersion + "） " + connTag());
        PlayStatusPacket status = new PlayStatusPacket();
        status.setStatus(PlayStatusPacket.Status.LOGIN_SUCCESS);
        session.sendPacket(status);

        session.sendPacket(JavaLimboPackets.resourcePacksInfo());
        return PacketSignal.HANDLED;
    }

    @Override
    public PacketSignal handle(ResourcePackClientResponsePacket packet) {
        if (!loginReceived) return PacketSignal.HANDLED;
        ResourcePackClientResponsePacket.Status status = packet.getStatus();
        NeteaseExtension.gatewayDebug("[JavaLimbo] ResourcePackClientResponse status=" + status + " " + connTag());
        if (status == ResourcePackClientResponsePacket.Status.HAVE_ALL_PACKS) {
            ResourcePackStackPacket stack = JavaLimboPackets.resourcePackStack(gameVersion);
            session.sendPacket(stack);
            resourceStackSent = true;
            return PacketSignal.HANDLED;
        }
        if (status == ResourcePackClientResponsePacket.Status.COMPLETED) {
            if (!resourceStackSent) return PacketSignal.HANDLED;
            sendStartGameAndTransfer();
            return PacketSignal.HANDLED;
        }
        if (status == ResourcePackClientResponsePacket.Status.REFUSED) {
            session.disconnect("disconnectionScreen.resourcePack");
        }
        return PacketSignal.HANDLED;
    }

    @Override
    public PacketSignal handle(ClientCacheStatusPacket packet) {
        return PacketSignal.HANDLED;
    }

    @Override
    public PacketSignal handle(ClientToServerHandshakePacket packet) {
        // 网易客户端通常跳过加密握手；若发送则忽略，等待后续登录/资源包包。
        return PacketSignal.HANDLED;
    }

    /**
     * 从客户端 JWT/JSON 中提取 GameVersion，ResourcePackStack 需要原样回显。
     * 网易客户端可能直接提供 JSON、JWT 或 Base64 JSON，这里都做兼容。
     */
    private String parseClientGameVersion(LoginPacket packet) {
        String jwt = packet.getClientJwt();
        if (jwt == null || jwt.isBlank()) return null;
        String found = extractGameVersion(jwt);
        if (found != null) return found;
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length >= 2) {
                byte[] decoded = Base64.getUrlDecoder().decode(parts[1]);
                found = extractGameVersion(new String(decoded, StandardCharsets.UTF_8));
                if (found != null) return found;
            }
        } catch (Throwable ignored) {
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(jwt.trim());
            return extractGameVersion(new String(decoded, StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private String extractGameVersion(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            JsonNode root = MAPPER.readTree(json);
            JsonNode version = root.get("GameVersion");
            if (version != null && version.isTextual() && !version.asText().isBlank()) {
                return version.asText();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Override
    public void onDisconnect(CharSequence reason) {
        NeteaseExtension.gatewayDebug("[JavaLimbo] 玩家断开: " + reason + " " + connTag());
    }

    private void sendStartGameAndTransfer() {
        if (transferSent) return;
        String host = target;
        int port = 0;
        int split = target.lastIndexOf(':');
        if (split > 0 && split < target.length() - 1) {
            host = target.substring(0, split);
            try {
                port = Integer.parseInt(target.substring(split + 1));
            } catch (Throwable ignored) {
                port = 0;
            }
        }
        if (transferAddress != null && !transferAddress.isBlank()) {
            host = transferAddress.trim();
        }
        if (transferPort > 0) port = transferPort;
        if (host == null || host.isBlank() || port <= 0) {
            NeteaseExtension.warn("[JavaLimbo] Transfer 目标无效: " + target + " " + connTag());
            session.disconnect("Invalid transfer target");
            return;
        }

        StartGamePacket start = JavaLimboPackets.startGame(gameVersion);
        session.sendPacket(start);
        TransferPacket transfer = JavaLimboPackets.transfer(host, port);
        session.sendPacket(transfer);
        transferSent = true;
        NeteaseExtension.info("[JavaLimbo] 已发送 limbo StartGame + TransferPacket -> " + host + ":" + port
            + " " + connTag());
        try {
            session.getPeer().getChannel().eventLoop().schedule(
                () -> session.close("transfer"), 5, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
            session.close("transfer");
        }
    }
}
