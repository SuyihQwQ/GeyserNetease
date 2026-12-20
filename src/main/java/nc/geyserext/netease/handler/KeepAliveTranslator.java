/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.handler;

import nc.geyserext.netease.session.SpoofedUpstream;
import nc.geyserext.netease.util.NeteaseTimers;
import org.geysermc.geyser.session.DownstreamSession;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.mcprotocollib.network.ClientSession;
import org.geysermc.mcprotocollib.protocol.MinecraftConstants;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundKeepAlivePacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundKeepAlivePacket;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Java 保活包（KeepAlive）翻译器：让 Java 服务端看到**真实**的网易玩家延迟，而不是 0ms。
 *
 * <p>Geyser 默认 {@code forward-player-ping: false} 时，mcprotocollib 的
 * {@code ClientListener} 收到 Java KeepAlive 会立刻自动回包。Java 端测到的是
 * Geyser↔Java（本机）的往返，所以 TAB 等插件里所有基岩玩家都是 0ms。</p>
 *
 * <p>这里对网易会话接管该包：关掉协议库的即时自动回应，改为向基岩客户端发送
 * {@code NetworkStackLatencyPacket}，等客户端真正回包后再发送
 * {@code ServerboundKeepAlivePacket}。这样 Java 端测到的往返包含
 * 客户端 → 网易联机通道 → 房主网关 → Geyser 的完整链路。</p>
 *
 * <p>客户端偶发不回包时，{@value #FALLBACK_MS} ms 后兜底回包，避免 Java 服务端
 * 因保活超时把玩家踢下线（NetEase 客户端理论上都支持该包，兜底只是保险）。</p>
 */
public final class KeepAliveTranslator extends PacketTranslator<ClientboundKeepAlivePacket> {
    /** 客户端回包超时；足够覆盖跨地域/中转链路，又远小于 Java 的保活踢人时间。 */
    private static final long FALLBACK_MS = 3000;

    /**
     * 已经“切换到延迟回包”的网易会话。
     *
     * <p><b>为什么第一条保活必须跳过：</b>注册本翻译器时协议库的自动保活仍开着，
     * ClientListener 会在本翻译器之前就替当前这条 KeepAlive 回包。Paper/Leaves 对
     * “同一 id 的第二个响应”或“乱序响应”会直接按超时踢人
     * （{@code Disconnecting ... for sending keepalive response ... out-of-order!}），
     * 所以第一条只关自动开关、不发第二次回复；从第二条起才由本翻译器延迟回包。</p>
     *
     * <p>用弱引用集合，避免会话对象被这里长期持有。</p>
     */
    private static final Set<GeyserSession> ARMED =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    @Override
    public void translate(GeyserSession session, ClientboundKeepAlivePacket packet) {
        boolean netease = session.getUpstream() instanceof SpoofedUpstream;
        boolean autoReplyActive = !session.getGeyser().config().gameplay().forwardPlayerPing();
        // 非网易会话保持 Geyser 原行为：配置关闭时交给协议库自动回应即可。
        if (!netease && autoReplyActive) {
            return;
        }

        DownstreamSession downstream = session.getDownstream();
        if (downstream == null || downstream.isClosed()) {
            return;
        }
        ClientSession ds = downstream.getSession();
        if (ds == null) {
            return;
        }

        // 必须在 Java 会话自己的线程里改 flag：flag 底层是普通 HashMap，跨线程写有数据竞争。
        Runnable disableAuto = () -> ds.setFlag(MinecraftConstants.AUTOMATIC_KEEP_ALIVE_MANAGEMENT, Boolean.FALSE);
        try {
            ds.getPacketHandlerExecutor().execute(disableAuto);
        } catch (Throwable ignored) {
            // 拿不到执行器就算了；本条仍会由本轮延迟回包覆盖。
        }

        if (netease && autoReplyActive && ARMED.add(session)) {
            // 第一条已经由协议库自动回应；这里只负责从下一条开始改走延迟回包。
            return;
        }

        long pingId = packet.getPingId();
        AtomicBoolean replied = new AtomicBoolean();
        Runnable reply = () -> {
            if (replied.compareAndSet(false, true)) {
                session.sendDownstreamPacket(new ServerboundKeepAlivePacket(pingId));
            }
        };

        // 让客户端回一个 NetworkStackLatency；它回来时 Geyser 会执行这个 runnable。
        session.sendNetworkLatencyStackPacket(pingId, false, reply);
        // 兜底：客户端不回包也保证 Java 端能收到 KeepAlive 响应。
        NeteaseTimers.scheduleQuietly(reply, FALLBACK_MS);
    }
}
