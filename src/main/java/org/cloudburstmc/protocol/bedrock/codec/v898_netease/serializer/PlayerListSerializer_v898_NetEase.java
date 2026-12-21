/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.v800.serializer.PlayerListSerializer_v800;
import org.cloudburstmc.protocol.bedrock.packet.PlayerListPacket;

import java.util.List;

/**
 * 网易 v819–v898 {@link PlayerListPacket} 序列化器。
 *
 * <p>在 {@link PlayerListSerializer_v800} 之后为 {@code Action.ADD} 追加五组按条目交错的网易字段：
 * vipFormatName(bool)、nameTagName(bool)、bloomData(byte[])、growthLevel(intLE)、hideUserDataScreen(bool)。
 * 当前 Geyser 侧没有这些字段的数据源，发送时写安全默认值（false/空/0），读取时跳过。</p>
 */
public class PlayerListSerializer_v898_NetEase extends PlayerListSerializer_v800 {
    public static final PlayerListSerializer_v898_NetEase INSTANCE = new PlayerListSerializer_v898_NetEase();
    private static final byte[] EMPTY_BYTES = new byte[0];

    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, PlayerListPacket packet) {
        super.serialize(buffer, helper, packet);
        if (packet.getAction() == PlayerListPacket.Action.ADD) {
            List<PlayerListPacket.Entry> entries = packet.getEntries();
            for (int i = 0; i < entries.size(); i++) buffer.writeBoolean(false);
            for (int i = 0; i < entries.size(); i++) buffer.writeBoolean(false);
            for (int i = 0; i < entries.size(); i++) helper.writeByteArray(buffer, EMPTY_BYTES);
            for (int i = 0; i < entries.size(); i++) buffer.writeIntLE(0);
            for (int i = 0; i < entries.size(); i++) buffer.writeBoolean(false);
        }
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, PlayerListPacket packet) {
        super.deserialize(buffer, helper, packet);
        if (packet.getAction() == PlayerListPacket.Action.ADD) {
            List<PlayerListPacket.Entry> entries = packet.getEntries();
            for (int i = 0; i < entries.size(); i++) buffer.readBoolean();
            for (int i = 0; i < entries.size(); i++) buffer.readBoolean();
            for (int i = 0; i < entries.size(); i++) helper.readByteArray(buffer);
            for (int i = 0; i < entries.size(); i++) buffer.readIntLE();
            for (int i = 0; i < entries.size(); i++) buffer.readBoolean();
        }
    }
}
