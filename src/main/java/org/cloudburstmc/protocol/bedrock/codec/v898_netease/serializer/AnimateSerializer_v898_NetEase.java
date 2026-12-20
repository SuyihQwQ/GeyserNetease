/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.v898.serializer.AnimateSerializer_v898;
import org.cloudburstmc.protocol.bedrock.packet.AnimatePacket;
import org.cloudburstmc.protocol.common.util.VarInts;

import static org.cloudburstmc.protocol.bedrock.packet.AnimatePacket.Action;
import static org.cloudburstmc.protocol.bedrock.packet.AnimatePacket.SwingSource;

/**
 * 网易 898 的 Animate：官方 v898 布局（action + runtimeId + data + 可选 swingSource）之后，
 * 所有动作还带一个 zigzag VarInt64 的 mAttackId。服务端下发补原生默认值 -1；
 * 客户端上行的 attackId 解析后丢弃（Java 通过交互包处理攻击）。</p>
 */
public class AnimateSerializer_v898_NetEase extends AnimateSerializer_v898 {
    public static final AnimateSerializer_v898_NetEase INSTANCE = new AnimateSerializer_v898_NetEase();

    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, AnimatePacket packet) {
        Action action = packet.getAction();
        buffer.writeByte(types.get(action));
        VarInts.writeUnsignedLong(buffer, packet.getRuntimeEntityId());
        buffer.writeFloatLE(packet.getData());

        SwingSource source = packet.getSwingSource();
        if (source == null || source == SwingSource.NONE) {
            source = SwingSource.MINE;
        }
        buffer.writeBoolean(true);
        helper.writeString(buffer, source.getName());
        // NetEase mAttackId (signed zigzag VarLong); -1 matches the native client default.
        VarInts.writeLong(buffer, -1);
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, AnimatePacket packet) {
        Action action = types.get(buffer.readByte());
        if (action != null) {
            packet.setAction(action);
        }
        packet.setRuntimeEntityId(VarInts.readUnsignedLong(buffer));
        packet.setData(buffer.readFloatLE());
        packet.setSwingSource(helper.readOptional(buffer, SwingSource.NONE,
            (buf, h) -> SwingSource.from(h.readString(buf))));
        if (buffer.isReadable()) {
            VarInts.readLong(buffer); // NetEase mAttackId
        }
    }
}
