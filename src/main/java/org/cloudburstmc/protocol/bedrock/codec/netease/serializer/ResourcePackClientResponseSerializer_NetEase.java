/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.netease.serializer;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.v291.serializer.ResourcePackClientResponseSerializer_v291;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackClientResponsePacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackClientResponsePacket.Status;

import static org.cloudburstmc.protocol.common.util.Preconditions.checkArgument;

/**
 * 网易客户端资源包响应可能返回 status=5（DownloadFailed），而 Cloudburst 枚举里没有该状态。
 * 映射为 REFUSED，让登录流程走资源包失败断开，而不是数组越界。
 */
public class ResourcePackClientResponseSerializer_NetEase extends ResourcePackClientResponseSerializer_v291 {
    public static final ResourcePackClientResponseSerializer_NetEase INSTANCE = new ResourcePackClientResponseSerializer_NetEase();

    private static final int DOWNLOAD_FAILED = 5;
    private static final Status[] STATUSES = Status.values();

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, ResourcePackClientResponsePacket packet) {
        int status = buffer.readUnsignedByte();
        if (status == DOWNLOAD_FAILED) {
            packet.setStatus(Status.REFUSED);
        } else {
            checkArgument(status < STATUSES.length, "Unknown resource pack response status: %s", status);
            packet.setStatus(STATUSES[status]);
        }
        helper.readArray(buffer, packet.getPackIds(), ByteBuf::readUnsignedShortLE, helper::readString);
    }
}
