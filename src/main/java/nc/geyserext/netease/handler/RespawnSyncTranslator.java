/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.handler;

import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.session.SpoofedUpstream;
import nc.geyserext.netease.util.NeteaseTimers;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.RespawnPacket;
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.geyser.util.ChunkUtils;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundRespawnPacket;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ScheduledFuture;

/**
 * 修复“在末地死亡、重生回主世界后客户端无法操作（按键全无反应，但世界和 HUD 都正常，
 * 后台 /tp 也救不回来）”。
 *
 * <p><b>原因：</b>这种死亡会把玩家从末地（基岩维度 2）切回主世界（维度 0），Geyser 的处理顺序是
 * {@code ChangeDimension(respawn=true)} → 位置包到达时再补
 * {@code RespawnPacket(SERVER_READY)} + {@code MovePlayer(RESPAWN)}。
 * 但客户端此时还在处理维度切换（加载世界），这一对包有概率被丢掉，客户端就一直停在
 * “切换维度中”的状态：画面照常渲染、HUD 正常，但输入被锁死。</p>
 *
 * <p><b>处理：</b>接管 Java Respawn 包。发现这次重生换了基岩维度时，等客户端真正把新世界
 * 加载出来（开始请求区块数据）后，按 Geyser {@code JavaPlayerPositionTranslator} 的
 * <b>原始次序和模式</b>重发一遍：{@code RespawnPacket(SERVER_READY)} →
 * {@code updateBedrockMetadata()} → {@code MovePlayer(RESPAWN)} → {@code setSpawned(true)}，
 * 再补一次区块位置刷新。重复补发一次以覆盖客户端加载末期的丢包窗口。</p>
 *
 * <p><b>为什么必须是 RESPAWN 而不是 TELEPORT：</b>维度切换后客户端处于“等待重生”状态机，
 * 只认 {@code MovePlayer(RESPAWN)}；{@code TELEPORT} 有概率被直接忽略，
 * 表现就是“有时能解锁、有时仍然卡住”。{@code RespawnPacket} 的实体 id 也必须与
 * Geyser 一致使用 0。</p>
 */
public final class RespawnSyncTranslator extends PacketTranslator<ClientboundRespawnPacket> {

    /** 兜底：客户端迟迟没有区块请求时也必须补发。 */
    private static final long FALLBACK_MS = 1500;
    /** 客户端开始请求区块后再等一下，避开维度切换最后几个包。 */
    private static final long READY_DELAY_MS = 250;
    /** 同一轮最多补发几次（第一次被丢的话还有第二次）。 */
    private static final int MAX_SENDS = 2;
    /** 两次补发之间的间隔。 */
    private static final long REPEAT_MS = 600;
    /** 位置包迟迟不到时的最长等待，超过就直接放弃，交给 Geyser 自己处理。 */
    private static final long MAX_WAIT_MS = 4000;
    /** 位置还没下发时的轮询间隔。 */
    private static final long POSITION_RETRY_MS = 150;

    /** 会话 → 本轮等待状态。弱引用，避免长期持有会话。 */
    private static final Map<GeyserSession, Pending> PENDING =
        Collections.synchronizedMap(new WeakHashMap<>());

    /** 一轮等待的状态：兜底任务、已排队的动作、已补发次数、是否已经处理完。 */
    private static final class Pending {
        final long deadline;
        ScheduledFuture<?> fallback;
        boolean readyScheduled;
        boolean repeatScheduled;
        boolean done;
        boolean clientAcked;
        int sends;

        Pending(long deadline) { this.deadline = deadline; }
    }

    /** Geyser 原版重生翻译器；为 null 表示该版本没有注册（此时只做本补丁）。 */
    private final PacketTranslator<ClientboundRespawnPacket> delegate;

    private RespawnSyncTranslator(PacketTranslator<ClientboundRespawnPacket> delegate) {
        this.delegate = delegate;
    }

    /**
     * 用本翻译器覆盖 Geyser 的 Java Respawn 翻译器。
     * /geyser reload 会再次调用；发现已经是本类就跳过，避免把自己的实现套成委托链。
     */
    @SuppressWarnings("unchecked")
    public static void install() {
        PacketTranslator<?> previous =
            Registries.JAVA_PACKET_TRANSLATORS.get(ClientboundRespawnPacket.class);
        if (previous instanceof RespawnSyncTranslator) {
            return;
        }
        Registries.JAVA_PACKET_TRANSLATORS.register(
            ClientboundRespawnPacket.class,
            new RespawnSyncTranslator((PacketTranslator<ClientboundRespawnPacket>) previous));
    }

    @Override
    public void translate(GeyserSession session, ClientboundRespawnPacket packet) {
        int before = bedrockId(session.getBedrockDimension());

        if (delegate != null) {
            delegate.translate(session, packet);
        }
        if (!(session.getUpstream() instanceof SpoofedUpstream)) {
            return;
        }

        // 只有“重生同时换了基岩维度”才会丢包，同维度重生保持 Geyser 原样。
        if (bedrockId(session.getBedrockDimension()) == before) {
            return;
        }
        if (session.isClosed()) {
            return;
        }

        Pending pending = new Pending(System.currentTimeMillis() + MAX_WAIT_MS);
        Pending previous;
        synchronized (PENDING) {
            // 新一轮跨维度重生直接覆盖上一轮：旧的一轮已经过期，继续等反而会吞掉新补发。
            previous = PENDING.put(session, pending);
        }
        if (previous != null) {
            previous.done = true;
            ScheduledFuture<?> oldFallback = previous.fallback;
            if (oldFallback != null) {
                oldFallback.cancel(false);
            }
        }
        pending.fallback = NeteaseTimers.scheduleQuietly(new Runnable() {
            @Override
            public void run() {
                syncIfPossible(session);
            }
        }, FALLBACK_MS);
    }

    /**
     * 客户端开始请求区块数据 = 新世界已经加载出来，可以补发了。
     * 由 {@code NetEaseUpstreamHandler} 在收到区块请求时调用。
     */
    public static void onClientWorldReady(GeyserSession session) {
        // 正常情况下没有会话在等补发，这里只做一次空判断（避免每个区块请求都进同步块）。
        if (PENDING.isEmpty()) return;

        Pending pending;
        synchronized (PENDING) {
            pending = PENDING.get(session);
            if (pending == null || pending.done || pending.readyScheduled) return;
            pending.readyScheduled = true;
        }
        NeteaseTimers.scheduleQuietly(new Runnable() {
            @Override
            public void run() {
                syncIfPossible(session);
            }
        }, READY_DELAY_MS);
    }

    /**
     * 客户端回 {@code PlayerAction(RESPAWN)} 表示它已经完成重生：取消本轮的跨维度补发，
     * 避免在客户端已经正常重生后再次发送 RespawnPacket/MovePlayer 导致重复死亡表现。
     */
    public static void onClientRespawnAck(GeyserSession session) {
        Pending pending;
        synchronized (PENDING) {
            pending = PENDING.get(session);
            if (pending == null || pending.done || pending.clientAcked) return;
            pending.clientAcked = true;
        }
        NeteaseExtension.debug("[GeyserNetease] 客户端已确认重生，取消跨维度补发: " + session.bedrockUsername());
        finish(session, pending);
    }

    /** 按 Geyser 原版次序补发“服务端已就绪 + 重生位移”。 */
    private static void syncIfPossible(GeyserSession session) {
        Pending pending;
        synchronized (PENDING) {
            pending = PENDING.get(session);
            if (pending == null || pending.done || pending.clientAcked) return;
        }

        if (session.isClosed()) {
            finish(session, pending);
            return;
        }
        SessionPlayerEntity entity = session.getPlayerEntity();
        if (entity == null) {
            finish(session, pending);
            return;
        }
        // 维度切换时 Geyser 会先把坐标临时设成 (0, 32767, 0)，等 Java 的位置包到达才更新。
        // 坐标还没更新说明正常流程还没走完，先别把玩家送到天上；超时后交给 Geyser 自己处理。
        if (entity.position().getY() > 2000.0F) {
            if (System.currentTimeMillis() < pending.deadline) {
                // 位置包通常几十毫秒后到，轮询比死等更快解锁。
                scheduleRetry(session, pending);
                return;
            }
            NeteaseExtension.warn("重生同步跳过：Java 位置尚未下发（y="
                + entity.position().getY() + "）：" + session.bedrockUsername());
            finish(session, pending);
            return;
        }

        sendSync(session, entity);
        pending.sends++;
        NeteaseExtension.debug("跨维度重生后补发生成包（第 " + pending.sends + " 次）："
            + session.bedrockUsername());

        if (pending.sends < MAX_SENDS && System.currentTimeMillis() < pending.deadline) {
            scheduleRepeat(session, pending);
            return;
        }
        finish(session, pending);
    }

    /**
     * 完全复刻 Geyser {@code JavaPlayerPositionTranslator} 的重生序列。
     *
     * <p>注意两个容易写错的点：{@code RespawnPacket} 的实体 id 用 0；
     * 位移必须用 {@link MovePlayerPacket.Mode#RESPAWN}，否则客户端可能忽略。</p>
     */
    private static void sendSync(GeyserSession session, SessionPlayerEntity entity) {
        RespawnPacket respawn = new RespawnPacket();
        respawn.setRuntimeEntityId(0);
        respawn.setPosition(entity.bedrockPosition());
        respawn.setState(RespawnPacket.State.SERVER_READY);
        session.sendUpstreamPacket(respawn);

        entity.updateBedrockMetadata();

        MovePlayerPacket move = new MovePlayerPacket();
        move.setRuntimeEntityId(entity.geyserId());
        move.setPosition(entity.bedrockPosition());
        move.setRotation(entity.bedrockRotation());
        move.setMode(MovePlayerPacket.Mode.RESPAWN);
        session.sendUpstreamPacket(move);

        entity.updateOwnRotation(entity.getYaw(), entity.getPitch(), entity.getHeadYaw());
        session.setSpawned(true);
        // 位置包如果被客户端丢掉了，区块位置要靠这里刷新，否则后续区块不会推送。
        ChunkUtils.updateChunkPosition(session, entity.position().toInt());
    }

    /** 位置还没下发时排一次短轮询；同一轮只会有一个在跑。 */
    private static void scheduleRetry(final GeyserSession session, final Pending pending) {
        synchronized (PENDING) {
            if (pending.repeatScheduled || pending.done) return;
            pending.repeatScheduled = true;
        }
        NeteaseTimers.scheduleQuietly(new Runnable() {
            @Override
            public void run() {
                synchronized (PENDING) {
                    pending.repeatScheduled = false;
                }
                syncIfPossible(session);
            }
        }, POSITION_RETRY_MS);
    }

    /** 第一次补发后隔一小段再补一次，覆盖客户端加载末期的丢包窗口。 */
    private static void scheduleRepeat(final GeyserSession session, final Pending pending) {
        synchronized (PENDING) {
            if (pending.repeatScheduled || pending.done) return;
            pending.repeatScheduled = true;
        }
        NeteaseTimers.scheduleQuietly(new Runnable() {
            @Override
            public void run() {
                synchronized (PENDING) {
                    pending.repeatScheduled = false;
                }
                syncIfPossible(session);
            }
        }, REPEAT_MS);
    }

    /** 结束本轮等待：标记完成、取消兜底任务、移除占位。 */
    private static void finish(GeyserSession session, Pending pending) {
        synchronized (PENDING) {
            pending.done = true;
            PENDING.remove(session);
        }
        ScheduledFuture<?> fallback = pending.fallback;
        if (fallback != null) {
            fallback.cancel(false);
        }
    }

    /** 基岩维度 id；拿不到时返回一个不会与正常维度相等的值。 */
    private static int bedrockId(BedrockDimension dimension) {
        return dimension == null ? Integer.MIN_VALUE : dimension.bedrockId();
    }
}
