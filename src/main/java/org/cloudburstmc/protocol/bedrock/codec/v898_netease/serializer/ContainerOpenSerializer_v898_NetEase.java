/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.v291.serializer.ContainerOpenSerializer_v291;
import org.cloudburstmc.protocol.bedrock.packet.ContainerOpenPacket;

/**
 * 网易 898 的 ContainerOpen：官方字段之后固定追加 bool + string + string + bool 四个字段。
 */
public class ContainerOpenSerializer_v898_NetEase extends ContainerOpenSerializer_v291 {
    public static final ContainerOpenSerializer_v898_NetEase INSTANCE = new ContainerOpenSerializer_v898_NetEase();

    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, ContainerOpenPacket packet) {
        super.serialize(buffer, helper, packet);
        buffer.writeBoolean(false);
        helper.writeString(buffer, "");
        helper.writeString(buffer, "");
        buffer.writeBoolean(false);
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, ContainerOpenPacket packet) {
        super.deserialize(buffer, helper, packet);
        buffer.readBoolean();
        helper.readString(buffer);
        helper.readString(buffer);
        buffer.readBoolean();
    }
}
