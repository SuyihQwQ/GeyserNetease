/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.tan;

/**
 * ChaCha8 未认证流密码（网易 Tan 传输加密使用）。
 *
 * <p>与 Go 侧 github.com/database64128/chacha8-go 的 NewUnauthenticatedCipher 对齐：
 * 32 字节 key、12 字节 nonce、32 位块计数器、8 轮（4 次双轮），每次 process
 * 连续推进密钥流。</p>
 */
public final class ChaCha8Cipher {
    private static final int[] CONSTANTS = {0x61707865, 0x3320646e, 0x79622d32, 0x6b206574};

    private final int[] keyWords = new int[8];
    private final int[] nonceWords = new int[3];
    private int counter;
    private final byte[] block = new byte[64];
    private int blockOffset = 64;

    public ChaCha8Cipher(byte[] key, byte[] nonce) {
        if (key == null || key.length != 32) throw new IllegalArgumentException("ChaCha8 key length must be 32");
        if (nonce == null || nonce.length != 12) throw new IllegalArgumentException("ChaCha8 nonce length must be 12");
        for (int i = 0; i < 8; i++) keyWords[i] = littleInt(key, i * 4);
        for (int i = 0; i < 3; i++) nonceWords[i] = littleInt(nonce, i * 4);
    }

    public byte[] process(byte[] input) {
        if (input == null || input.length == 0) return new byte[0];
        byte[] out = new byte[input.length];
        for (int i = 0; i < input.length; i++) {
            if (blockOffset == 64) {
                generateBlock();
                blockOffset = 0;
            }
            out[i] = (byte) (input[i] ^ block[blockOffset++]);
        }
        return out;
    }

    private void generateBlock() {
        int[] state = new int[16];
        System.arraycopy(CONSTANTS, 0, state, 0, 4);
        System.arraycopy(keyWords, 0, state, 4, 8);
        state[12] = counter++;
        System.arraycopy(nonceWords, 0, state, 13, 3);

        int[] x = state.clone();
        for (int i = 0; i < 4; i++) {
            quarterRound(x, 0, 4, 8, 12);
            quarterRound(x, 1, 5, 9, 13);
            quarterRound(x, 2, 6, 10, 14);
            quarterRound(x, 3, 7, 11, 15);
            quarterRound(x, 0, 5, 10, 15);
            quarterRound(x, 1, 6, 11, 12);
            quarterRound(x, 2, 7, 8, 13);
            quarterRound(x, 3, 4, 9, 14);
        }
        for (int i = 0; i < 16; i++) {
            int value = x[i] + state[i];
            block[i * 4] = (byte) value;
            block[i * 4 + 1] = (byte) (value >>> 8);
            block[i * 4 + 2] = (byte) (value >>> 16);
            block[i * 4 + 3] = (byte) (value >>> 24);
        }
    }

    private static void quarterRound(int[] x, int a, int b, int c, int d) {
        x[a] += x[b]; x[d] = Integer.rotateLeft(x[d] ^ x[a], 16);
        x[c] += x[d]; x[b] = Integer.rotateLeft(x[b] ^ x[c], 12);
        x[a] += x[b]; x[d] = Integer.rotateLeft(x[d] ^ x[a], 8);
        x[c] += x[d]; x[b] = Integer.rotateLeft(x[b] ^ x[c], 7);
    }

    private static int littleInt(byte[] data, int offset) {
        return (data[offset] & 0xff)
            | ((data[offset + 1] & 0xff) << 8)
            | ((data[offset + 2] & 0xff) << 16)
            | ((data[offset + 3] & 0xff) << 24);
    }
}
