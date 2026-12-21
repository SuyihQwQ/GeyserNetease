package nc.geyserext.netease.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import nc.geyserext.netease.gateway.protocol.JavaLimboPackets;
import nc.geyserext.netease.util.protocol.NeteaseCodecRegistry;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.data.PacketCompressionAlgorithm;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.packet.AnimatePacket;
import org.cloudburstmc.protocol.bedrock.packet.CommandRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerListPacket;
import org.cloudburstmc.protocol.bedrock.packet.SyncSkinPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackStackPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.cloudburstmc.protocol.common.PacketSignal;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Set;

/**
 * 无 JUnit 依赖的自检入口：验证 v898 编解码器注册、标志位映射和关键序列化器的线格式。
 */
public final class NeteaseCodecSelfTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        BedrockCodec codec = NeteaseCodecRegistry.getCodec(898);
        check(codec != null, "v898 codec registered");
        check(codec.getProtocolVersion() == 898, "protocol version 898");
        check(codec.getRaknetProtocolVersion() == 8, "raknet protocol version 8");
        check("1.21.130".equals(codec.getMinecraftVersion()), "minecraft version 1.21.130");
        check(NeteaseCodecRegistry.getCodec(898) != null, "codec registered: 898");
        check(NeteaseCodecRegistry.supportedVersions().size() == 1
            && NeteaseCodecRegistry.supportedVersions().contains(898), "only v898 registered");
        for (int id : new int[]{200, 202, 203, 228, 236}) {
            check(codec.getPacketDefinition(id) != null, "NetEase packet registered: " + id);
        }
        for (int id : new int[]{201, 204, 205, 206, 207, 208, 209, 210, 223, 224, 225, 226, 227,
                229, 230, 231, 232, 233, 234, 235}) {
            check(codec.getPacketDefinition(id) != null, "NetEase raw packet registered: " + id);
        }
        check(codec.getPacketDefinition(236).getSerializer().getClass().getSimpleName().equals("SyncSkinSerializer"),
            "SyncSkin serializer at 236");
        check(codec.getPacketDefinition(PlayerListPacket.class).getSerializer().getClass().getSimpleName()
            .equals("PlayerListSerializer_v898_NetEase"), "PlayerList NetEase serializer");

        testPlayerAuthInputFlags(codec);
        testAnimateWireFormat(codec);
        testTextRoundTrip(codec);
        testResourcePackStack(codec);
        testCommandRequest(codec);
        testPlayerAuthInputRoundTrip(codec);
        testJavaLimboPackets(codec);
        testNetEasePlayerListTail(codec);
        testSyncSkinRoundTrip(codec);
        System.out.println("NeteaseCodecSelfTest OK (" + checks + " checks)");
    }

    private static void testPlayerAuthInputFlags(BedrockCodec codec) {
        BedrockCodecHelper helper = codec.createHelper();
        Set<PlayerAuthInputData> flags = EnumSet.noneOf(PlayerAuthInputData.class);
        for (PlayerAuthInputData flag : PlayerAuthInputData.values()) {
            if (flag != PlayerAuthInputData.SWAP_OFFHAND) {
                flags.add(flag);
            }
        }
        ByteBuf buf = Unpooled.buffer();
        helper.writeLargeVarIntFlags(buf, flags, PlayerAuthInputData.class);
        BigInteger value = readUnsignedVarInt(buf);
        check(value.testBit(43), "STOP_FLYING at wire bit 43");
        check(!value.testBit(44) && !value.testBit(45), "NetEase reserved wire bits 44/45");
        check(value.testBit(46), "RECEIVED_SERVER_DATA shifted to wire bit 46");
        check(value.testBit(66), "SNEAK_CURRENT_RAW shifted to wire bit 66");

        buf.readerIndex(0);
        Set<PlayerAuthInputData> decoded = EnumSet.noneOf(PlayerAuthInputData.class);
        helper.readLargeVarIntFlags(buf, decoded, PlayerAuthInputData.class);
        check(decoded.equals(flags), "PlayerAuthInput flags roundtrip");
        check(!decoded.contains(PlayerAuthInputData.SWAP_OFFHAND), "SWAP_OFFHAND not on NetEase wire");
        buf.release();
    }

    private static void testAnimateWireFormat(BedrockCodec codec) throws Exception {
        AnimatePacket packet = new AnimatePacket();
        packet.setAction(AnimatePacket.Action.SWING_ARM);
        packet.setRuntimeEntityId(192);
        packet.setData(0f);
        packet.setSwingSource(AnimatePacket.SwingSource.MINE);
        byte[] payload = encode(codec, packet);
        String hex = toHex(payload);
        // 01 c0 01 00 00 00 00 01 04 6d 69 6e 65 01 (observed NetEase 3.10 layout)
        check(hex.equals("01c0010000000001046d696e6501"), "Animate v898 NetEase layout: " + hex);
        AnimatePacket decoded = (AnimatePacket) decode(codec, payload, packet);
        check(decoded.getAction() == AnimatePacket.Action.SWING_ARM, "Animate action roundtrip");
        check(decoded.getRuntimeEntityId() == 192, "Animate runtime id roundtrip");
        check(decoded.getSwingSource() == AnimatePacket.SwingSource.MINE, "Animate swing source roundtrip");
    }

    private static void testTextRoundTrip(BedrockCodec codec) throws Exception {
        TextPacket packet = new TextPacket();
        packet.setType(TextPacket.Type.CHAT);
        packet.setSourceName("Steve");
        packet.setMessage("hello");
        packet.setNeedsTranslation(false);
        packet.getParameters().add("p1");
        packet.setXuid("123");
        packet.setPlatformChatId("chat");
        packet.setFilteredMessage("hello");
        byte[] payload = encode(codec, packet);
        TextPacket decoded = (TextPacket) decode(codec, payload, packet);
        check(decoded.getType() == TextPacket.Type.CHAT, "Text type roundtrip");
        check("Steve".equals(decoded.getSourceName()), "Text source roundtrip");
        check("hello".equals(decoded.getMessage()), "Text message roundtrip");
        check(decoded.getParameters().size() == 1 && "p1".equals(decoded.getParameters().get(0)), "Text params roundtrip");
        check("123".equals(decoded.getXuid()), "Text xuid roundtrip");
        check("hello".equals(decoded.getFilteredMessage()), "Text filtered roundtrip");
    }

    private static void testResourcePackStack(BedrockCodec codec) throws Exception {
        ResourcePackStackPacket packet = new ResourcePackStackPacket();
        packet.setForcedToAccept(false);
        packet.setGameVersion("1.21.130");
        packet.setExperimentsPreviouslyToggled(false);
        packet.setHasEditorPacks(false);
        ResourcePackStackPacket.Entry entry = new ResourcePackStackPacket.Entry(
            "00000000-0000-0000-0000-000000000000", "1.0.0", "subpack");
        packet.getResourcePacks().add(entry);
        byte[] payload = encode(codec, packet);
        ResourcePackStackPacket decoded = (ResourcePackStackPacket) decode(codec, payload, packet);
        check("1.21.130".equals(decoded.getGameVersion()), "ResourcePackStack game version");
        check(decoded.getResourcePacks().size() == 1, "ResourcePackStack entries");
    }

    private static void testCommandRequest(BedrockCodec codec) throws Exception {
        CommandRequestPacket packet = new CommandRequestPacket();
        packet.setCommand("/geyser ping");
        packet.setCommandOriginData(new org.cloudburstmc.protocol.bedrock.data.command.CommandOriginData(
            org.cloudburstmc.protocol.bedrock.data.command.CommandOriginType.PLAYER,
            new java.util.UUID(1, 2), "req-1", 42));
        packet.setInternal(false);
        packet.setVersion(48);
        byte[] payload = encode(codec, packet);
        CommandRequestPacket decoded = (CommandRequestPacket) decode(codec, payload, packet);
        check("/geyser ping".equals(decoded.getCommand()), "CommandRequest command");
        check(decoded.getVersion() == 48, "CommandRequest version");
    }

    private static void testPlayerAuthInputRoundTrip(BedrockCodec codec) throws Exception {
        PlayerAuthInputPacket packet = new PlayerAuthInputPacket();
        packet.setRotation(Vector3f.from(1, 2, 3));
        packet.setPosition(Vector3f.from(4, 5, 6));
        packet.setMotion(Vector2f.from(0.1f, 0.2f));
        packet.getInputData().add(PlayerAuthInputData.SNEAKING);
        packet.getInputData().add(PlayerAuthInputData.START_SPRINTING);
        packet.setInputMode(org.cloudburstmc.protocol.bedrock.data.InputMode.MOUSE);
        packet.setPlayMode(org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.NORMAL);
        packet.setInputInteractionModel(org.cloudburstmc.protocol.bedrock.data.InputInteractionModel.values()[0]);
        packet.setInteractRotation(Vector2f.from(7, 8));
        packet.setTick(1234);
        packet.setDelta(Vector3f.from(0.01f, 0.02f, 0.03f));
        packet.setAnalogMoveVector(Vector2f.from(0.5f, 0.5f));
        packet.setCameraOrientation(Vector3f.from(9, 10, 11));
        packet.setRawMoveVector(Vector2f.from(0.25f, 0.75f));
        byte[] payload = encode(codec, packet);
        PlayerAuthInputPacket decoded = (PlayerAuthInputPacket) decode(codec, payload, packet);
        check(decoded.getInputData().contains(PlayerAuthInputData.SNEAKING), "PlayerAuthInput flags");
        check(decoded.getInputData().contains(PlayerAuthInputData.START_SPRINTING), "PlayerAuthInput sprint flag");
        check(decoded.getTick() == 1234, "PlayerAuthInput tick");
        check(decoded.getCameraOrientation().equals(Vector3f.from(9, 10, 11)), "PlayerAuthInput camera orientation");
    }


    private static void testNetEasePlayerListTail(BedrockCodec codec) throws Exception {
        PlayerListPacket packet = new PlayerListPacket();
        packet.setAction(PlayerListPacket.Action.ADD);
        PlayerListPacket.Entry entry = new PlayerListPacket.Entry(new java.util.UUID(1, 2));
        entry.setName("Steve");
        entry.setEntityId(1);
        entry.setXuid("0");
        entry.setPlatformChatId("");
        entry.setBuildPlatform(org.cloudburstmc.protocol.bedrock.data.BuildPlatform.UNKNOWN);
        entry.setSkin(minimalSkin());
        entry.setTrustedSkin(true);
        entry.setColor(java.awt.Color.WHITE);
        packet.getEntries().add(entry);
        byte[] payload = encode(codec, packet);
        PlayerListPacket decoded = (PlayerListPacket) decode(codec, payload, packet);
        check(decoded.getEntries().size() == 1 && "Steve".equals(decoded.getEntries().get(0).getName()),
            "PlayerList NetEase tail roundtrip");
    }

    private static void testSyncSkinRoundTrip(BedrockCodec codec) throws Exception {
        SyncSkinPacket packet = new SyncSkinPacket();
        SyncSkinPacket.SyncSkinEntry entry = new SyncSkinPacket.SyncSkinEntry();
        entry.setFlag(true);
        entry.setUuid(new java.util.UUID(3, 4));
        entry.setSkinBytes(new byte[]{1, 2, 3});
        entry.setUdid("u");
        entry.setExtraData("x");
        entry.setItemId("i");
        packet.getEntries().add(entry);
        packet.setSkin(minimalSkin());
        byte[] payload = encode(codec, packet);
        SyncSkinPacket decoded = (SyncSkinPacket) decode(codec, payload, packet);
        check(decoded.getEntries().size() == 1 && decoded.getEntries().get(0).isFlag(),
            "SyncSkin entry roundtrip");
        check(decoded.getEntries().get(0).getSkinBytes().length == 3, "SyncSkin bytes roundtrip");
        check("u".equals(decoded.getEntries().get(0).getUdid()), "SyncSkin udid roundtrip");
    }

    private static org.cloudburstmc.protocol.bedrock.data.skin.SerializedSkin minimalSkin() {
        return org.cloudburstmc.protocol.bedrock.data.skin.SerializedSkin.builder()
            .skinId("x").playFabId("").geometryName("").skinResourcePatch("")
            .skinData(org.cloudburstmc.protocol.bedrock.data.skin.ImageData.EMPTY)
            .capeData(org.cloudburstmc.protocol.bedrock.data.skin.ImageData.EMPTY)
            .geometryData("").geometryDataEngineVersion("").animationData("")
            .capeId("").fullSkinId("").armSize("wide").skinColor("#0").profileHash("")
            .trusted(true).build();
    }

    private static void testJavaLimboPackets(BedrockCodec codec) throws Exception {
        byte[] settings = encode(codec, JavaLimboPackets.networkSettings());
        check(settings.length > 0, "limbo NetworkSettings encode");
        byte[] info = encode(codec, JavaLimboPackets.resourcePacksInfo());
        check(info.length > 0, "limbo ResourcePacksInfo encode");
        byte[] stack = encode(codec, JavaLimboPackets.resourcePackStack("1.21.130"));
        check(stack.length > 0, "limbo ResourcePackStack encode");
        byte[] start = encode(codec, JavaLimboPackets.startGame("1.21.130"));
        check(start.length > 0, "limbo StartGame encode");
        byte[] transfer = encode(codec, JavaLimboPackets.transfer("127.0.0.1", 19132));
        check(transfer.length > 0, "limbo Transfer encode");
    }

    private static byte[] encode(BedrockCodec codec, org.cloudburstmc.protocol.bedrock.packet.BedrockPacket packet) throws Exception {
        BedrockCodecHelper helper = codec.createHelper();
        ByteBuf buf = Unpooled.buffer();
        codec.tryEncode(helper, buf, packet);
        byte[] out = new byte[buf.readableBytes()];
        buf.readBytes(out);
        buf.release();
        return out;
    }

    private static org.cloudburstmc.protocol.bedrock.packet.BedrockPacket decode(
            BedrockCodec codec, byte[] payload, org.cloudburstmc.protocol.bedrock.packet.BedrockPacket template) throws Exception {
        BedrockCodecHelper helper = codec.createHelper();
        ByteBuf buf = Unpooled.wrappedBuffer(payload);
        int id = codec.getPacketDefinition(template.getClass()).getId();
        return codec.tryDecode(helper, buf, id);
    }

    private static BigInteger readUnsignedVarInt(ByteBuf buf) {
        BigInteger value = BigInteger.ZERO;
        int shift = 0;
        while (buf.isReadable()) {
            int b = buf.readUnsignedByte();
            value = value.or(BigInteger.valueOf(b & 0x7F).shiftLeft(shift));
            if ((b & 0x80) == 0) {
                return value;
            }
            shift += 7;
        }
        throw new IllegalStateException("truncated varint");
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) {
            throw new AssertionError("FAILED: " + message);
        }
    }
}
