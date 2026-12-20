package nc.geyserext.netease.protocol;

import nc.geyserext.netease.gateway.tan.ChaCha8Cipher;
import nc.geyserext.netease.gateway.tan.TanBatchCodec;
import nc.geyserext.netease.gateway.tan.TanCodec;
import nc.geyserext.netease.gateway.tan.TanPackets;

import java.nio.charset.StandardCharsets;

/**
 * 无 JUnit 依赖的 Tan 协议自检：ChaCha8 向量、包线格式与批量加解密。
 */
public final class TanSelfTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        testChaCha8();
        testPackets();
        testBatchCodec();
        System.out.println("TanSelfTest OK (" + checks + " checks)");
    }

    private static void testChaCha8() {
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++) key[i] = (byte) i;
        byte[] nonce = "163 NetEase\n".getBytes(StandardCharsets.US_ASCII);
        ChaCha8Cipher cipher = new ChaCha8Cipher(key, nonce);
        byte[] out = cipher.process(new byte[64]);
        check(hex(out).equals("3ea028a6a0abac3174ca47d1c923a877e11e9eaf1c900a1555704e4707f68fab93ac6f9d9a0a74bf5a9bd2d2bf0ec5c109f02e3be9d408ea7cdddc0ef04dca49"),
            "ChaCha8 Go test vector");
    }

    private static void testPackets() {
        byte[] rand = new byte[16];
        byte[] aesRand = new byte[16];
        java.util.Arrays.fill(rand, (byte) 0x11);
        java.util.Arrays.fill(aesRand, (byte) 0x22);
        byte[] login = new TanPackets.LoginRequest(12345, rand, aesRand, "Player").encode();
        check(hex(login).equals("000000003039111111111111111111111111111111112222222222222222222222222222222206506c61796572"),
            "TanLoginRequest wire format");

        TanCodec.RoomTips tips = new TanCodec.RoomTips("r6YhQdny6LU=", 0, "test", (short) 0, 43, "1.21.130.0");
        byte[] create = new TanPackets.CreateRoomRequest(8, 0, "来和我一起玩吧！", tips,
            0, false, 0, 0, "", "来和我一起玩吧！", 0, true, 3, 3,
            "123456789", "1.2.3.4|49780").encode();
        check(hex(create).equals("000108000018e69da5e5928ce68891e4b880e8b5b7e78ea9e590a7efbc810024000c7236596851646e79364c553d0000047465737400002b000a312e32312e3133302e3000000000000000000000000000000000000000000018e69da5e5928ce68891e4b880e8b5b7e78ea9e590a7efbc8100000000000000000103030009313233343536373839000d312e322e332e347c3439373830"),
            "TanCreateRoomRequest wire format");

        byte[] ready = new TanPackets.NotifyServerReady("1.2.3.4|49780", "", "", "123456789", true).encode();
        check(hex(ready).equals("0007000d312e322e332e347c343937383000000000000931323334353637383901"),
            "TanNotifyServerReady wire format");

        byte[] guest = hexToBytes("000400020000000100000002");
        Object decoded = TanPackets.decodeServerPacket(guest);
        check(decoded instanceof TanPackets.NewGuestResponse g && g.playerIds().equals(java.util.List.of(1L, 2L)),
            "TanNewGuestResponse decode");

        Object leave = TanPackets.decodeServerPacket(hexToBytes("00050000002a"));
        check(leave instanceof TanPackets.LeaveRoomResponse l && l.playerId() == 42L,
            "TanLeaveRoomResponse (id=5) decode");
        Object unknown = TanPackets.decodeServerPacket(hexToBytes("00ff01"));
        check(unknown instanceof TanPackets.UnknownServerPacket u && u.id() == 0xff,
            "unknown Tan server packet does not throw");
    }

    private static void testBatchCodec() {
        byte[] encKey = new byte[32];
        byte[] decKey = new byte[32];
        java.util.Arrays.fill(encKey, (byte) 1);
        java.util.Arrays.fill(decKey, (byte) 2);
        TanBatchCodec sender = new TanBatchCodec();
        TanBatchCodec receiver = new TanBatchCodec();
        sender.enableEncryption(encKey, decKey);
        receiver.enableEncryption(decKey, encKey);
        byte[] plain = "hello-tan".getBytes(StandardCharsets.UTF_8);
        byte[] encoded = sender.encode(plain);
        byte[] decoded = receiver.decode(encoded);
        check(java.util.Arrays.equals(plain, decoded), "TanBatchCodec encrypt/decrypt roundtrip");
    }

    private static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (byte b : data) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    private static byte[] hexToBytes(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    private static void check(boolean condition, String name) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + name);
    }
}
