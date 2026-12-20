/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.handler;

import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.session.SpoofedUpstream;
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.mcprotocollib.protocol.data.game.entity.EntityEvent;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.ClientboundEntityEventPacket;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 防止网易客户端重复播放玩家死亡音效/粒子。
 *
 * <p>Java 服务端在玩家死亡期间可能重复下发死亡相关实体事件（或与血量包重叠），
 * Geyser 会原样翻译成 {@code EntityEventPacket(DEATH / DEATH_SMOKE_CLOUD)}；网易客户端
 * 每收到一次就会重播一次死亡音效和粒子。这里按“一次死亡只放行一次”去重：
 * 玩家血量恢复（重生）后清除状态，下一次死亡仍会正常播放。</p>
 *
 * <p>只处理本地玩家实体；其它玩家的死亡事件保持不变。</p>
 */
public final class DeathEventDedupTranslator extends PacketTranslator<ClientboundEntityEventPacket> {
    /** 本轮死亡已经转发过 LIVING_DEATH 的会话。弱引用，避免长期持有会话。 */
    private static final Set<GeyserSession> DEATH_EVENT_SENT =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /** 本轮死亡已经转发过 MAKE_POOF_PARTICLES 的会话。 */
    private static final Set<GeyserSession> POOF_EVENT_SENT =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private final PacketTranslator<ClientboundEntityEventPacket> delegate;

    private DeathEventDedupTranslator(PacketTranslator<ClientboundEntityEventPacket> delegate) {
        this.delegate = delegate;
    }

    /** 用本翻译器覆盖 Geyser 的 Java EntityEvent 翻译器；/geyser reload 时避免套娃。 */
    @SuppressWarnings("unchecked")
    public static void install() {
        PacketTranslator<?> previous =
            Registries.JAVA_PACKET_TRANSLATORS.get(ClientboundEntityEventPacket.class);
        if (previous instanceof DeathEventDedupTranslator) {
            return;
        }
        Registries.JAVA_PACKET_TRANSLATORS.register(
            ClientboundEntityEventPacket.class,
            new DeathEventDedupTranslator((PacketTranslator<ClientboundEntityEventPacket>) previous));
    }

    /** 玩家已恢复存活（血量 > 0 / 重生）：清除本轮死亡去重状态。 */
    public static void onAlive(GeyserSession session) {
        DEATH_EVENT_SENT.remove(session);
        POOF_EVENT_SENT.remove(session);
    }

    @Override
    public void translate(GeyserSession session, ClientboundEntityEventPacket packet) {
        if (delegate == null) return;

        if (shouldDrop(session, packet)) {
            return;
        }
        delegate.translate(session, packet);
    }

    private static boolean shouldDrop(GeyserSession session, ClientboundEntityEventPacket packet) {
        if (!(session.getUpstream() instanceof SpoofedUpstream)) return false;
        SessionPlayerEntity player = session.getPlayerEntity();
        if (player == null || packet.getEntityId() != player.getEntityId()) return false;

        EntityEvent event = packet.getEvent();
        if (event == EntityEvent.LIVING_DEATH) {
            if (!DEATH_EVENT_SENT.add(session)) {
                NeteaseExtension.debug("[GeyserNetease] 忽略重复的玩家死亡事件: " + session.bedrockUsername());
                return true;
            }
        } else if (event == EntityEvent.MAKE_POOF_PARTICLES) {
            if (!POOF_EVENT_SENT.add(session)) {
                NeteaseExtension.debug("[GeyserNetease] 忽略重复的玩家死亡粒子事件: " + session.bedrockUsername());
                return true;
            }
        }
        return false;
    }
}
