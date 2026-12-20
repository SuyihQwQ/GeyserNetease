/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.v898.serializer.ResourcePackStackSerializer_v898;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackStackPacket;
import org.cloudburstmc.protocol.common.util.VarInts;

import java.util.ArrayList;

/**
 * 网易 898 的 ResourcePackStack：官方 v898 单个资源包列表之后还跟着两个网易 VIP 包列表。
 * 服务端没有网易 VIP 包，下发两个空列表；上行解析时按需跳过。
 */
public class ResourcePackStackSerializer_v898_NetEase extends ResourcePackStackSerializer_v898 {
    public static final ResourcePackStackSerializer_v898_NetEase INSTANCE = new ResourcePackStackSerializer_v898_NetEase();

    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, ResourcePackStackPacket packet) {
        // v898 has one ordinary stack: behavior packs first, then resource packs.
        var packs = new ArrayList<ResourcePackStackPacket.Entry>(
            packet.getBehaviorPacks().size() + packet.getResourcePacks().size());
        packs.addAll(packet.getBehaviorPacks());
        packs.addAll(packet.getResourcePacks());
        buffer.writeBoolean(packet.isForcedToAccept());
        helper.writeArray(buffer, packs, this::writeEntry);
        helper.writeString(buffer, packet.getGameVersion());
        helper.writeExperiments(buffer, packet.getExperiments());
        buffer.writeBoolean(packet.isExperimentsPreviouslyToggled());
        buffer.writeBoolean(packet.isHasEditorPacks());
        // NetEase VIP packs: both lists are empty for Geyser.
        VarInts.writeUnsignedInt(buffer, 0); // mNeteaseVipResIdsAndVersions
        VarInts.writeUnsignedInt(buffer, 0); // mNeteaseVipBehIdsAndVersions
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, ResourcePackStackPacket packet) {
        super.deserialize(buffer, helper, packet);
        readVipPacks(buffer, helper);
        readVipPacks(buffer, helper);
    }

    private void readVipPacks(ByteBuf buffer, BedrockCodecHelper helper) {
        if (buffer.isReadable()) {
            helper.readArray(buffer, new ArrayList<ResourcePackStackPacket.Entry>(), this::readEntry);
        }
    }
}
