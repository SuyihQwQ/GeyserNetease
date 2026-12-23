/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.handler;

import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.session.SpoofedUpstream;
import net.kyori.adventure.key.Key;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.geyser.translator.protocol.java.JavaLoginFinishedTranslator;
import org.geysermc.mcprotocollib.protocol.data.ProtocolState;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.login.clientbound.ClientboundLoginFinishedPacket;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 登录完成翻译器包装：在保留 Geyser 默认行为的前提下，向代理插件标记网易客户端。
 *
 * <p>网易会话（{@link SpoofedUpstream}）在登录完成并进入 CONFIGURATION 阶段后，
 * 额外发送一条 {@code hzl:client-type} 插件消息，载荷为 UTF-8 的 {@code netease}；
 * 国际基岩客户端不发送任何标记，由 HyperZoneLogin 等代理插件据此区分两者。</p>
 *
 * <p>先委托 Geyser 的 {@link JavaLoginFinishedTranslator}，确保玩家实体、会话注册、
 * 皮肤处理与 Floodgate 皮肤上传等原有逻辑不变；标记发送失败只记录 debug 日志，
 * 不会影响正常登录。</p>
 */
public final class ClientTypeMarkerTranslator extends PacketTranslator<ClientboundLoginFinishedPacket> {
    /** 代理插件约定：网易基岩客户端标记通道。 */
    private static final String CHANNEL = "hzl:client-type";
    /** 代理插件约定：网易基岩客户端标记载荷。 */
    private static final String PAYLOAD = "netease";
    /** 代理插件约定：房间 Velocity 后端尝试列表（每行一个 server 名）。 */
    private static final String BACKEND_ROUTE_CHANNEL = "hzl:backend-route";

    @Override
    public void translate(GeyserSession session, ClientboundLoginFinishedPacket packet) {
        // 先保留 Geyser 原有行为（实体/会话初始化、Floodgate 皮肤上传等）。
        new JavaLoginFinishedTranslator().translate(session, packet);

        if (!(session.getUpstream() instanceof SpoofedUpstream) || !NeteaseExtension.hzlIntegrationEnabled()) {
            return;
        }
        try {
            // 与 JavaLoginFinishedTranslator 发送 brand 插件消息的方式保持一致：
            // 登录完成后下游仍处于 CONFIGURATION 状态，必须显式指定状态才会真正发出。
            session.sendDownstreamPacket(
                new ServerboundCustomPayloadPacket(
                    Key.key(CHANNEL),
                    PAYLOAD.getBytes(StandardCharsets.UTF_8)),
                ProtocolState.CONFIGURATION);
            // 房间独立 Velocity 后端尝试列表（gateway account 的 backend-routing.attempts），
            // 每行一个 server 名；HZL 在放行玩家时按顺序尝试。
            List<String> backendAttempts = ((SpoofedUpstream) session.getUpstream()).backendAttempts();
            if (!backendAttempts.isEmpty()) {
                String routePayload = String.join("\n", backendAttempts);
                session.sendDownstreamPacket(
                    new ServerboundCustomPayloadPacket(
                        Key.key(BACKEND_ROUTE_CHANNEL),
                        routePayload.getBytes(StandardCharsets.UTF_8)),
                    ProtocolState.CONFIGURATION);
            }
            // Floodgate Global API 不接受网易登录链，FloodgateSkinUploader 不会给网易玩家发皮肤；
            // 把登录包里的 SkinData 转 64x64 PNG，经 hzl:skin 直接交给 HZL profile-skin。
            NetEaseSkinBridge.sendFromClientData(session);
        } catch (Throwable t) {
            NeteaseExtension.debug("[GeyserNetease] 发送 " + CHANNEL + " 标记 / hzl:skin 失败: " + t);
        }
    }
}
