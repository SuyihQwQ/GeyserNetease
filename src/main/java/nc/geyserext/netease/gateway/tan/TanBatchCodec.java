/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.tan;

import java.util.Arrays;

/**
 * Tan RakNet 批量消息封装：固定头 0xFE 0xE3 0x01 + 可选 ChaCha8 加密。
 */
public final class TanBatchCodec {
    private static final byte[] HEADER = {(byte) 0xfe, (byte) 0xe3, 0x01};
    private static final byte[] NONCE = "163 NetEase\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

    private volatile ChaCha8Cipher encrypter;
    private volatile ChaCha8Cipher decrypter;

    public void enableEncryption(byte[] encryptKeyBytes, byte[] decryptKeyBytes) {
        this.encrypter = new ChaCha8Cipher(encryptKeyBytes, NONCE);
        this.decrypter = new ChaCha8Cipher(decryptKeyBytes, NONCE);
    }

    public byte[] encode(byte[] packetData) {
        byte[] payload = packetData;
        if (encrypter != null) payload = encrypter.process(packetData);
        byte[] out = new byte[HEADER.length + payload.length];
        System.arraycopy(HEADER, 0, out, 0, HEADER.length);
        System.arraycopy(payload, 0, out, HEADER.length, payload.length);
        return out;
    }

    public byte[] decode(byte[] batch) {
        if (batch == null || batch.length < HEADER.length) return null;
        if (batch[0] != HEADER[0] || batch[1] != HEADER[1] || batch[2] != HEADER[2]) {
            throw new IllegalArgumentException("Tan batch header 无效: " + hex(batch));
        }
        byte[] payload = Arrays.copyOfRange(batch, HEADER.length, batch.length);
        if (decrypter != null) payload = decrypter.process(payload);
        return payload;
    }

    private static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int max = Math.min(data.length, 24);
        for (int i = 0; i < max; i++) sb.append(String.format("%02x", data[i] & 0xff));
        return sb.toString();
    }
}
