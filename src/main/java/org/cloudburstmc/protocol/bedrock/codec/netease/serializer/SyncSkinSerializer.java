/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.netease.serializer;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketSerializer;
import org.cloudburstmc.protocol.bedrock.packet.SyncSkinPacket;
import org.cloudburstmc.protocol.common.util.VarInts;

import java.util.List;

/** 网易 {@link SyncSkinPacket}（ID 236）序列化器，见 {@link SyncSkinPacket}。 */
public class SyncSkinSerializer implements BedrockPacketSerializer<SyncSkinPacket> {
    public static final SyncSkinSerializer INSTANCE = new SyncSkinSerializer();
    private static final byte[] EMPTY_BYTES = new byte[0];

    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, SyncSkinPacket packet) {
        List<SyncSkinPacket.SyncSkinEntry> entries = packet.getEntries();
        VarInts.writeUnsignedInt(buffer, entries.size());
        for (SyncSkinPacket.SyncSkinEntry entry : entries) {
            buffer.writeBoolean(entry.isFlag());
            helper.writeUuid(buffer, entry.getUuid());
            helper.writeByteArray(buffer, entry.getSkinBytes() != null ? entry.getSkinBytes() : EMPTY_BYTES);
        }
        for (SyncSkinPacket.SyncSkinEntry entry : entries)
            helper.writeString(buffer, entry.getUdid() != null ? entry.getUdid() : "");
        for (SyncSkinPacket.SyncSkinEntry entry : entries)
            helper.writeString(buffer, entry.getExtraData() != null ? entry.getExtraData() : "");
        for (SyncSkinPacket.SyncSkinEntry entry : entries)
            helper.writeString(buffer, entry.getItemId() != null ? entry.getItemId() : "");
        helper.writeSkin(buffer, packet.getSkin());
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, SyncSkinPacket packet) {
        List<SyncSkinPacket.SyncSkinEntry> entries = packet.getEntries();
        helper.readArray(buffer, entries, (buf, h) -> {
            SyncSkinPacket.SyncSkinEntry entry = new SyncSkinPacket.SyncSkinEntry();
            entry.setFlag(buf.readBoolean());
            entry.setUuid(h.readUuid(buf));
            entry.setSkinBytes(h.readByteArray(buf));
            return entry;
        });
        for (SyncSkinPacket.SyncSkinEntry entry : entries) entry.setUdid(helper.readString(buffer));
        for (SyncSkinPacket.SyncSkinEntry entry : entries) entry.setExtraData(helper.readString(buffer));
        for (SyncSkinPacket.SyncSkinEntry entry : entries) entry.setItemId(helper.readString(buffer));
        packet.setSkin(helper.readSkin(buffer));
    }
}
