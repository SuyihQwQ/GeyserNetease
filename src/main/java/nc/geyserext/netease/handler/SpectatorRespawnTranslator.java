/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.handler;

import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.session.SpoofedUpstream;
import nc.geyserext.netease.util.NeteaseTimers;
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.mcprotocollib.protocol.data.game.ClientCommand;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.GameMode;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundSetHealthPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.ServerboundClientCommandPacket;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 旁观者死亡后的自动重生补丁。
 *
 * <p><b>现象：</b>旁观者模式下死亡（例如 /kill），基岩客户端不弹出重生界面，视角和输入都像卡住；
 * 重连服务器后依旧卡住，服务端再 /kill 也没有任何反应。</p>
 *
 * <p><b>原因：</b>死亡状态是基岩客户端自己根据“血量变成 0”进入的，而旁观者没有重生界面，
 * 客户端既不会显示死亡界面、也不会回 {@code RespawnPacket(CLIENT_READY)}；而 Geyser 只有收到
 * 该回包才会向 Java 发 {@code PERFORM_RESPAWN}（{@code BedrockRespawnTranslator}）。于是 Java
 * 玩家一直停在 Health=0，客户端也一直停在死亡/重生中的状态（画面能画出来，但输入被锁死）。
 * 重连时服务端下发的仍是 Health=0，所以照样卡死。</p>
 *
 * <p><b>处理：</b>接管 Java SetHealth 包。血量归零且当前是旁观者时，<b>完全不向客户端下发血量 0</b>
 * （只同步 Geyser 内部状态），并隔一小段时间替客户端向 Java 发送 {@code PERFORM_RESPAWN}；
 * 客户端因此根本不会进入死亡状态，重生后即可正常操作。其余情况一律走 Geyser 原版逻辑，
 * 普通生存/冒险死亡的界面与流程保持不变。</p>
 *
 * <p>Java 端对“还活着”的玩家会直接忽略 {@code PERFORM_RESPAWN}，所以重复请求是安全的。</p>
 */
public final class SpectatorRespawnTranslator extends PacketTranslator<ClientboundSetHealthPacket> {

    /**
     * 延迟一点再请求重生：让血量包、死亡状态先落到客户端和 Java 端，
     * 也避开登录（重连）流程最前面的几个包。
     *
     * <p>250ms 足够让同一批包发完；万一服务端一时没处理（例如主线程卡顿），
     * {@link #RETRY_DELAY_MS} 后会再试一次，最多 {@link #MAX_ATTEMPTS} 次。</p>
     */
    private static final long RESPAWN_DELAY_MS = 250;
    private static final long RETRY_DELAY_MS = 700;
    private static final int MAX_ATTEMPTS = 3;

    /**
     * 请求重生的 ClientCommand。
     * 编译期依赖的 mcprotocollib 里叫 {@code RESPAWN}，运行时 Geyser 自带的叫
     * {@code PERFORM_RESPAWN}，但两者都是枚举第一个值（协议 id 0），按序号取可同时兼容。
     */
    private static final ClientCommand PERFORM_RESPAWN = ClientCommand.values()[0];

    /** 已排队但还没执行的会话，避免同一段死亡时间重复发送重生请求。弱引用，避免长期持有会话。 */
    private static final Set<GeyserSession> PENDING =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /** 本轮死亡已经向客户端转发过血量 0 的会话；重复的死亡血量包会导致死亡音效/粒子循环。 */
    private static final Set<GeyserSession> DEATH_HEALTH_SENT =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /** Geyser 原版血量翻译器；为 null 表示该版本没有注册（此时只做本补丁）。 */
    private final PacketTranslator<ClientboundSetHealthPacket> delegate;

    private SpectatorRespawnTranslator(PacketTranslator<ClientboundSetHealthPacket> delegate) {
        this.delegate = delegate;
    }

    /**
     * 用本翻译器覆盖 Geyser 的 Java SetHealth 翻译器。
     * /geyser reload 会再次调用；发现已经是本类就跳过，避免把自己的实现套成委托链。
     */
    @SuppressWarnings("unchecked")
    public static void install() {
        PacketTranslator<?> previous =
            Registries.JAVA_PACKET_TRANSLATORS.get(ClientboundSetHealthPacket.class);
        if (previous instanceof SpectatorRespawnTranslator) {
            return;
        }
        Registries.JAVA_PACKET_TRANSLATORS.register(
            ClientboundSetHealthPacket.class,
            new SpectatorRespawnTranslator((PacketTranslator<ClientboundSetHealthPacket>) previous));
    }

    @Override
    public void translate(GeyserSession session, ClientboundSetHealthPacket packet) {
        if (!(session.getUpstream() instanceof SpoofedUpstream)) {
            if (delegate != null) {
                delegate.translate(session, packet);
            }
            return;
        }
        boolean spectatorDeath = packet.getHealth() <= 0.0F
            && session.getGameMode() == GameMode.SPECTATOR;

        if (!spectatorDeath) {
            if (packet.getHealth() <= 0.0F) {
                // 网易客户端对重复的“血量 0”更新会反复播放死亡音效/粒子；
                // 同一轮死亡只转发第一次，重生（血量 > 0）后恢复。
                if (!DEATH_HEALTH_SENT.add(session)) {
                    NeteaseExtension.debug("[GeyserNetease] 忽略重复的玩家死亡血量包: " + session.bedrockUsername());
                    return;
                }
            } else {
                DEATH_HEALTH_SENT.remove(session);
                DeathEventDedupTranslator.onAlive(session);
            }
            // 其余情况全部交给 Geyser 原版：血量/饥饿/属性同步、死亡界面等都保持原样。
            if (delegate != null) {
                delegate.translate(session, packet);
            }
            return;
        }

        // 旁观者死亡：基岩客户端没有重生界面，收到“血量 0”就会卡进死亡状态
        // （画面还能渲染，但输入被锁死，也永远不会回 RespawnPacket(CLIENT_READY)）。
        // 所以这里只同步 Geyser 内部状态，一个死亡相关包都不发给客户端。
        SessionPlayerEntity entity = session.getPlayerEntity();
        if (entity != null) {
            entity.setHealth(0.0F);
        }

        if (!PENDING.add(session)) {
            return;
        }
        schedule(session, 1);
    }

    private static void schedule(GeyserSession session, final int attempt) {
        NeteaseTimers.scheduleQuietly(new Runnable() {
            @Override
            public void run() {
                requestRespawn(session, attempt);
            }
        }, attempt == 1 ? RESPAWN_DELAY_MS : RETRY_DELAY_MS);
    }

    /** 定时触发：条件都还成立时才真的替客户端请求重生。 */
    private static void requestRespawn(GeyserSession session, int attempt) {
        if (session.isClosed()
                || session.getGameMode() != GameMode.SPECTATOR
                || session.getPlayerEntity() == null
                || session.getPlayerEntity().getHealth() > 0.0F) {
            // 已经重生（或被传送到安全位置）就不再补发。
            PENDING.remove(session);
            return;
        }

        session.sendDownstreamGamePacket(
            new ServerboundClientCommandPacket(PERFORM_RESPAWN));

        if (attempt < MAX_ATTEMPTS) {
            // 服务端可能一时没处理，稍后再确认一次；Java 端对“还活着”的玩家会忽略该请求，重复发送是安全的。
            schedule(session, attempt + 1);
            return;
        }
        PENDING.remove(session);
        NeteaseExtension.debug("旁观者死亡后无重生界面，已自动请求重生：" + session.bedrockUsername());
    }
}
