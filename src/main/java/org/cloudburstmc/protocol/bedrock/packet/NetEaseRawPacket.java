/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.packet;

import org.cloudburstmc.protocol.bedrock.annotation.NetEaseOnly;
import org.cloudburstmc.protocol.common.PacketSignal;

/**
 * 未知/未解析的网易私有包占位。
 *
 * <p>网易客户端在 0xC8–0xEC 还定义了 20 多个标准 Bedrock 没有的私有包（CHANGE_MODEL、
 * HUNGER_ATTR、SET_DIMENSION_LOCAL_TIME、CUSTOM_PACKET 等）。不注册时 Cloudburst 的
 * {@code tryDecode} 会生成 serializer 为 null 的 UnknownPacket 并抛 PacketSerializeException，
 * 导致整条会话断开。这里按 ID 注册为只保存原始 payload 的占位包：解码时吞掉剩余字节，
 * 序列化时原样写回，避免未知包把玩家踢下线。</p>
 */
@NetEaseOnly
public class NetEaseRawPacket implements BedrockPacket {
    private int packetId;
    private byte[] payload = new byte[0];

    public int getPacketId() { return packetId; }
    public void setPacketId(int packetId) { this.packetId = packetId; }
    public byte[] getPayload() { return payload; }
    public void setPayload(byte[] payload) { this.payload = payload; }

    @Override
    public PacketSignal handle(BedrockPacketHandler handler) { return PacketSignal.UNHANDLED; }

    @Override
    public BedrockPacketType getPacketType() { return BedrockPacketType.UNKNOWN; }

    @Override
    public NetEaseRawPacket clone() {
        try { return (NetEaseRawPacket) super.clone(); }
        catch (CloneNotSupportedException e) { throw new AssertionError(e); }
    }

    // 以下按协议名命名的占位子类：BedrockCodec.Builder 以 packet class 为键，每个 ID 需要独立 class。
    public static class ChangeModelPacket extends NetEaseRawPacket {}
    public static class ChangeModelTexturePacket extends NetEaseRawPacket {}
    public static class ChangeModelOffsetPacket extends NetEaseRawPacket {}
    public static class ChangeModelBindPacket extends NetEaseRawPacket {}
    public static class HungerAttrPacket extends NetEaseRawPacket {}
    public static class SetDimensionLocalTimePacket extends NetEaseRawPacket {}
    public static class WithdrawFurnaceXpPacket extends NetEaseRawPacket {}
    public static class SetDimensionLocalWeatherPacket extends NetEaseRawPacket {}
    public static class CustomPacketA extends NetEaseRawPacket {}
    public static class CombinePacket extends NetEaseRawPacket {}
    public static class VConnectionPacket extends NetEaseRawPacket {}
    public static class TransportPacket extends NetEaseRawPacket {}
    public static class CustomPacketB extends NetEaseRawPacket {}
    public static class TransportNoCompressPacket extends NetEaseRawPacket {}
    public static class ModEffectPacket extends NetEaseRawPacket {}
    public static class ModBlockActorChangedPacket extends NetEaseRawPacket {}
    public static class ChangeActorMotionPacket extends NetEaseRawPacket {}
    public static class AnimateEmoteEntityPacket extends NetEaseRawPacket {}
    public static class ChangeBiomePacket extends NetEaseRawPacket {}
    public static class UpdateBiomePacket extends NetEaseRawPacket {}
}
