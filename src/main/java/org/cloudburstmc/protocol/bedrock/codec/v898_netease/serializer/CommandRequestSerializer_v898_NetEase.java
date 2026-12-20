/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.v291.serializer.CommandRequestSerializer_v291;
import org.cloudburstmc.protocol.bedrock.packet.CommandRequestPacket;

/**
 * 网易 898 的 CommandRequest：字段顺序为 Command → Origin → Internal → UnLimit(bool) → Version(string)。
 * 版本字符串沿用 v898 的 "latest"，映射到内部版本号 48。
 */
public class CommandRequestSerializer_v898_NetEase extends CommandRequestSerializer_v291 {
    public static final CommandRequestSerializer_v898_NetEase INSTANCE = new CommandRequestSerializer_v898_NetEase();

    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, CommandRequestPacket packet) {
        helper.writeString(buffer, packet.getCommand());
        helper.writeCommandOrigin(buffer, packet.getCommandOriginData());
        buffer.writeBoolean(packet.isInternal());
        buffer.writeBoolean(false); // NetEase unlimit, before the v898 version string
        helper.writeString(buffer, "latest");
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, CommandRequestPacket packet) {
        packet.setCommand(helper.readStringMaxLen(buffer, 1000));
        packet.setCommandOriginData(helper.readCommandOrigin(buffer));
        packet.setInternal(buffer.readBoolean());
        buffer.readBoolean(); // unlimit does not change Java command permissions
        helper.readString(buffer);
        packet.setVersion(48); // Same version mapping as CommandRequestSerializer_v898
    }
}
