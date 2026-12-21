/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.netease.serializer;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketSerializer;
import org.cloudburstmc.protocol.bedrock.packet.NetEaseRawPacket;

/** 未解析网易私有包占位序列化器：原样读写剩余 payload。 */
public class NetEaseRawSerializer implements BedrockPacketSerializer<NetEaseRawPacket> {
    public static final NetEaseRawSerializer INSTANCE = new NetEaseRawSerializer();

    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, NetEaseRawPacket packet) {
        byte[] payload = packet.getPayload();
        if (payload != null && payload.length > 0) buffer.writeBytes(payload);
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, NetEaseRawPacket packet) {
        byte[] payload = new byte[buffer.readableBytes()];
        buffer.readBytes(payload);
        packet.setPayload(payload);
    }
}
