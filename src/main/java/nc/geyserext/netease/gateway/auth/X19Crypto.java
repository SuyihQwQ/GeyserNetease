/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.auth;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 网易 x19 / g79 HTTP 加密、动态 token 与设备字段工具（纯 Java 移植）。
 */
public final class X19Crypto {
    public static final String HEX_CHARSET = "0123456789abcde";
    private static final String DISK_CHARSET = "0123456789ABCEF";
    private static final String SALT = "0eGsBkhl";
    private static final String[] KEYS = {
        "MK6mipwmOUedplb6", "OtEylfId6dyhrfdn", "VNbhn5mvUaQaeOo9", "bIEoQGQYjKd02U0J",
        "fuaJrPwaH2cfXXLP", "LEkdyiroouKQ4XN1", "jM1h27H4UROu427W", "DhReQada7gZybTDk",
        "ZGXfpSTYUvcdKqdY", "AZwKf7MWZrJpGR5W", "amuvbcHw38TcSyPU", "SI4QotspbjhyFdT0",
        "VP4dhjKnDGlSJtbB", "UXDZx4KhZywQ2tcn", "NIK73ZNvNqzva4kd", "WeiW7qU766Q1YQZI"
    };
    private static final SecureRandom RANDOM = new SecureRandom();

    private X19Crypto() {}

    public static byte[] randomBytes(int n) {
        byte[] out = new byte[n];
        RANDOM.nextBytes(out);
        return out;
    }

    public static String randomString(int n, String charset) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            sb.append(charset.charAt(RANDOM.nextInt(charset.length())));
        }
        return sb.toString();
    }

    public static String md5Hex(String value) {
        return md5Hex(value.getBytes(StandardCharsets.UTF_8));
    }

    public static String md5Hex(byte[] value) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(value);
            StringBuilder sb = new StringBuilder(32);
            for (byte b : digest) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static byte[] md5(String value) {
        try {
            return MessageDigest.getInstance("MD5").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** x19 请求头 user-token（WPFLauncher 算法）。 */
    public static String x19DynamicToken(String token, String path, String body) {
        String p = path.startsWith("/") ? path.substring(1) : path;
        String saltHex = md5Hex(md5Hex(token) + body + SALT + "/" + p);
        StringBuilder binary = new StringBuilder(saltHex.length() * 8);
        for (int i = 0; i < saltHex.length(); i++) {
            int b = saltHex.charAt(i);
            for (int j = 7; j >= 0; j--) {
                binary.append((b & (1 << j)) != 0 ? '1' : '0');
            }
        }
        String rotated = binary.substring(6) + binary.substring(0, 6);
        byte[] out = new byte[12];
        for (int i = 0; i < 12; i++) {
            int b = 0;
            for (int j = 0; j < 8; j++) {
                if (rotated.charAt(i * 8 + (7 - j)) == '1') b |= 1 << j;
            }
            out[i] = (byte) ((saltHex.charAt(i) & 0xff) ^ b);
        }
        return Base64.getEncoder().encodeToString(out).replace('+', 'm').replace('/', 'o') + "1";
    }

    /** g79 HTTP 请求头 user-token（pe-user-detail 等接口）。 */
    public static String g79DynamicToken(String path, String content, String token) {
        String tokenMd5 = md5Hex(token);
        String payload = tokenMd5 + content + SALT + (path.endsWith("?") ? path.substring(0, path.length() - 1) : path);
        String payloadMd5 = md5Hex(payload);
        StringBuilder binary = new StringBuilder(payloadMd5.length() * 8);
        for (int i = 0; i < payloadMd5.length(); i++) {
            int b = payloadMd5.charAt(i);
            for (int j = 7; j >= 0; j--) {
                binary.append((b & (1 << j)) != 0 ? '1' : '0');
            }
        }
        String rotated = binary.substring(6) + binary.substring(0, 6);
        byte[] transformed = new byte[payloadMd5.length()];
        for (int i = 0; i < transformed.length; i++) {
            int reversed = 0;
            for (int j = 0; j < 8; j++) {
                if (rotated.charAt(i * 8 + (7 - j)) == '1') reversed |= 1 << j;
            }
            transformed[i] = (byte) (reversed ^ payloadMd5.charAt(i));
        }
        String b64 = Base64.getEncoder().encodeToString(transformed);
        return b64.substring(0, 16).replace('+', 'm').replace('/', 'o') + "1";
    }

    /** x19 httpEncrypt：iv(16) + AES-128-CBC/NoPadding 密文 + keyIndex<<4|2。 */
    public static byte[] httpEncrypt(String body) {
        try {
            int keyIndex = RANDOM.nextInt(KEYS.length);
            byte[] input = (body + randomString(16, HEX_CHARSET)).getBytes(StandardCharsets.UTF_8);
            int pad = (16 - input.length % 16) % 16;
            byte[] padded = new byte[input.length + pad];
            System.arraycopy(input, 0, padded, 0, input.length);
            byte[] iv = randomBytes(16);
            Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(KEYS[keyIndex].getBytes(StandardCharsets.UTF_8), "AES"),
                new IvParameterSpec(iv));
            byte[] ciphertext = cipher.doFinal(padded);
            byte[] out = new byte[iv.length + ciphertext.length + 1];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ciphertext, 0, out, iv.length, ciphertext.length);
            out[out.length - 1] = (byte) ((keyIndex << 4) | 2);
            return out;
        } catch (Throwable t) {
            throw new IllegalStateException("x19 httpEncrypt failed", t);
        }
    }

    /** x19 httpDecrypt：解析 iv + AES-128-CBC/NoPadding，并去掉尾部 16 位随机串和零填充。 */
    public static String httpDecrypt(byte[] encoded) {
        try {
            if (encoded == null || encoded.length < 17) throw new IllegalArgumentException("invalid encrypted data: too short");
            int last = encoded[encoded.length - 1] & 0xff;
            int keyIndex = (last >> 4) & 0xf;
            if (keyIndex >= KEYS.length) throw new IllegalArgumentException("invalid key index: " + keyIndex);
            byte[] iv = new byte[16];
            byte[] data = new byte[encoded.length - 17];
            System.arraycopy(encoded, 0, iv, 0, 16);
            System.arraycopy(encoded, 16, data, 0, data.length);
            Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(KEYS[keyIndex].getBytes(StandardCharsets.UTF_8), "AES"),
                new IvParameterSpec(iv));
            byte[] decrypted = cipher.doFinal(data);
            int lastNonZero = -1;
            for (int i = decrypted.length - 1; i >= 0; i--) {
                if (decrypted[i] != 0) {
                    lastNonZero = i;
                    break;
                }
            }
            if (lastNonZero < 15) throw new IllegalArgumentException("invalid decrypted data");
            return new String(decrypted, 0, lastNonZero - 15, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            if (t instanceof IllegalArgumentException iae) throw iae;
            throw new IllegalStateException("x19 httpDecrypt failed", t);
        }
    }

    /** 复刻 Kotlin Random(aid.toLong()).nextString(6, "0123456789ABCEF")。 */
    public static String diskFromAid(long aid) {
        XorWowRandom r = new XorWowRandom(aid);
        StringBuilder sb = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            sb.append(DISK_CHARSET.charAt(r.nextInt(DISK_CHARSET.length())));
        }
        return sb.toString();
    }

    /** 与 Kotlin/JVM XorWowRandom 对齐的随机数实现。 */
    private static final class XorWowRandom {
        private int x, y, z, w;

        XorWowRandom(long seed) {
            this.x = (int) seed | 1;
            this.y = (int) (seed >> 32) | 1;
            this.z = 1;
            this.w = 0;
        }

        private int nextBits(int bitCount) {
            int x = this.x, y = this.y, z = this.z, w = this.w;
            int t = x ^ (x << 11);
            this.x = y;
            this.y = z;
            this.z = w;
            this.w = (w ^ (w >>> 19)) ^ (t ^ (t >>> 8));
            return this.w >>> (32 - bitCount);
        }

        int nextInt(int until) {
            return nextBits(31) % until;
        }
    }
}
