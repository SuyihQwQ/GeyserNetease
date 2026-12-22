/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.handler;

import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket;
import org.geysermc.geyser.entity.type.Entity;
import org.geysermc.geyser.entity.type.player.PlayerEntity;
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;
import org.geysermc.geyser.level.physics.BoundingBox;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.geyser.translator.protocol.bedrock.entity.player.input.BedrockPlayerAuthInputTranslator;
import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.session.SpoofedUpstream;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 模拟 Java 版的玩家实体碰撞推挤（Geyser #3702 的已知缺失功能）。
 *
 * <p>Java 服务端的玩家推挤只在 {@code ServerEntity.sendToTrackingPlayers} 中发给旁观者，
 * 被推的玩家自己收不到 {@code ClientboundSetEntityMotionPacket}；Java 客户端靠本地
 * {@code LivingEntity.pushEntities()} 自行模拟。Bedrock 客户端没有玩家推挤逻辑，
 * 所以 Java 玩家碰撞基岩玩家时基岩玩家不动。</p>
 *
 * <p>这里在每次 {@code PlayerAuthInput} 翻译完成后，按 1.21.11 原版
 * {@code Entity.push(Entity)} 的公式扫描周围的 {@link PlayerEntity} 并给本地玩家累积 motion，
 * 然后向 Bedrock 客户端发送带当前 tick 的 {@code SetEntityMotionPacket}。</p>
 */
public final class PlayerPushTranslator extends PacketTranslator<PlayerAuthInputPacket> {
    private final PacketTranslator<PlayerAuthInputPacket> delegate;
    private final ConcurrentHashMap<GeyserSession, Long> lastPushTick = new ConcurrentHashMap<>();

    public PlayerPushTranslator(PacketTranslator<PlayerAuthInputPacket> delegate) {
        this.delegate = delegate;
    }

    @SuppressWarnings("unchecked")
    public static void install() {
        PacketTranslator<?> existing = Registries.BEDROCK_PACKET_TRANSLATORS.get(PlayerAuthInputPacket.class);
        if (existing == null || existing instanceof PlayerPushTranslator) return;
        Registries.BEDROCK_PACKET_TRANSLATORS.register(PlayerAuthInputPacket.class,
            new PlayerPushTranslator((PacketTranslator<PlayerAuthInputPacket>) existing));
    }

    @Override
    public void translate(GeyserSession session, PlayerAuthInputPacket packet) {
        delegate.translate(session, packet);
        try {
            afterAuthInput(session, packet);
        } catch (Throwable t) {
            NeteaseExtension.debug("[GeyserNetease] 玩家推挤模拟失败: " + t);
        }
    }

    private void afterAuthInput(GeyserSession session, PlayerAuthInputPacket packet) {
        if (!(session.getUpstream() instanceof SpoofedUpstream)) return;
        if (!session.isSpawned()) return;
        SessionPlayerEntity self = session.getPlayerEntity();
        if (self == null || self.getVehicle() != null) return;
        if (session.getGameMode() == org.geysermc.mcprotocollib.protocol.data.game.entity.player.GameMode.SPECTATOR) return;
        if (session.getUnconfirmedTeleport() != null) return;

        long tick = packet.getTick();
        Long previous = lastPushTick.put(session, tick);
        if (previous != null && previous == tick) return;

        Vector3f selfPos = self.getPosition();
        Vector3f push = Vector3f.from(0, 0, 0);
        boolean pushed = false;
        for (Entity other : session.getEntityCache().getEntitiesUnsafe().values()) {
            if (other == null || other == self || !(other instanceof PlayerEntity) || !other.isValid()) continue;
            if (other.getVehicle() != null) continue;

            BoundingBox box = new BoundingBox(0, 0, 0,
                other.getBoundingBoxWidth(), other.getBoundingBoxHeight(), other.getBoundingBoxWidth());
            box.translate(other.position().toDouble());
            if (!box.checkIntersection(session.getCollisionManager().getPlayerBoundingBox())) continue;

            float dx = selfPos.getX() - other.getPosition().getX();
            float dz = selfPos.getZ() - other.getPosition().getZ();
            float largest = Math.max(Math.abs(dx), Math.abs(dz));
            if (largest < 0.01F) continue;

            float root = (float) Math.sqrt(largest);
            Vector3f velocity = Vector3f.from(dx, 0, dz).div(root).mul(Math.min(1 / root, 1)).mul(0.05F);
            push = push.add(velocity);
            pushed = true;
        }
        if (!pushed) return;

        Vector3f motion = self.getMotion().add(push);
        self.setMotion(motion);
        SetEntityMotionPacket out = new SetEntityMotionPacket();
        out.setRuntimeEntityId(self.geyserId());
        out.setMotion(motion);
        out.setTick(packet.getTick());
        session.sendUpstreamPacket(out);
        NeteaseExtension.debug("[GeyserNetease] 玩家推挤: " + self.getUsername() + " motion=" + motion
            + " tick=" + packet.getTick());
    }

    /** 纯计算测试入口：返回按原版公式计算出的推挤速度；不推挤返回 null。 */
    public static Vector3f computePush(Vector3f selfPos, Vector3f otherPos) {
        float dx = selfPos.getX() - otherPos.getX();
        float dz = selfPos.getZ() - otherPos.getZ();
        float largest = Math.max(Math.abs(dx), Math.abs(dz));
        if (largest < 0.01F) return null;
        float root = (float) Math.sqrt(largest);
        return Vector3f.from(dx, 0, dz).div(root).mul(Math.min(1 / root, 1)).mul(0.05F);
    }
}
