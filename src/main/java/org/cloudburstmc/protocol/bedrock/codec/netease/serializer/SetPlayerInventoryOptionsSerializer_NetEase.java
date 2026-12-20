/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.netease.serializer;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.v630.serializer.SetPlayerInventoryOptionsSerializer_v630;
import org.cloudburstmc.protocol.bedrock.packet.SetPlayerInventoryOptionsPacket;
import org.cloudburstmc.protocol.common.util.VarInts;

/**
 * 网易 v860+ 的 SetPlayerInventoryOptions 末尾多一个 VarInt 字段（未命名，无 Java 背包对应）。
 */
public class SetPlayerInventoryOptionsSerializer_NetEase extends SetPlayerInventoryOptionsSerializer_v630 {
    public static final SetPlayerInventoryOptionsSerializer_NetEase INSTANCE = new SetPlayerInventoryOptionsSerializer_NetEase();

    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, SetPlayerInventoryOptionsPacket packet) {
        super.serialize(buffer, helper, packet);
        VarInts.writeUnsignedInt(buffer, 0);
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, SetPlayerInventoryOptionsPacket packet) {
        super.deserialize(buffer, helper, packet);
        if (buffer.isReadable()) {
            VarInts.readUnsignedInt(buffer);
        }
    }
}
