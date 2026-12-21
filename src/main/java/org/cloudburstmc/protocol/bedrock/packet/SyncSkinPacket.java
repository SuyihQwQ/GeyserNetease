/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.packet;

import org.cloudburstmc.protocol.bedrock.annotation.NetEaseOnly;
import org.cloudburstmc.protocol.bedrock.data.skin.SerializedSkin;
import org.cloudburstmc.protocol.common.PacketSignal;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * NetEase 自定义皮肤同步包（协议 ID 236 / 0xEC）。
 *
 * <p>双向包：条目按四轮交错序列化（flag/uuid/skinBytes → udid → extraData → itemId），
 * 最后总是跟一个完整的 {@link SerializedSkin}。</p>
 */
@NetEaseOnly
public class SyncSkinPacket implements BedrockPacket {
    private List<SyncSkinEntry> entries = new ArrayList<>();
    private SerializedSkin skin;

    public List<SyncSkinEntry> getEntries() { return entries; }
    public void setEntries(List<SyncSkinEntry> entries) { this.entries = entries; }
    public SerializedSkin getSkin() { return skin; }
    public void setSkin(SerializedSkin skin) { this.skin = skin; }

    @Override
    public PacketSignal handle(BedrockPacketHandler handler) { return PacketSignal.UNHANDLED; }

    @Override
    public BedrockPacketType getPacketType() { return BedrockPacketType.UNKNOWN; }

    @Override
    public SyncSkinPacket clone() {
        try { return (SyncSkinPacket) super.clone(); }
        catch (CloneNotSupportedException e) { throw new AssertionError(e); }
    }

    public static class SyncSkinEntry {
        private boolean flag;
        private UUID uuid;
        private byte[] skinBytes = new byte[0];
        private String udid = "";
        private String extraData = "";
        private String itemId = "";

        public boolean isFlag() { return flag; }
        public void setFlag(boolean flag) { this.flag = flag; }
        public UUID getUuid() { return uuid; }
        public void setUuid(UUID uuid) { this.uuid = uuid; }
        public byte[] getSkinBytes() { return skinBytes; }
        public void setSkinBytes(byte[] skinBytes) { this.skinBytes = skinBytes; }
        public String getUdid() { return udid; }
        public void setUdid(String udid) { this.udid = udid; }
        public String getExtraData() { return extraData; }
        public void setExtraData(String extraData) { this.extraData = extraData; }
        public String getItemId() { return itemId; }
        public void setItemId(String itemId) { this.itemId = itemId; }
    }
}
