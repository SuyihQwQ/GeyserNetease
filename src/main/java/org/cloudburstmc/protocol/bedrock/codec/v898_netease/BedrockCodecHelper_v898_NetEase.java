/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.v898_netease;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.EntityDataTypeMap;
import org.cloudburstmc.protocol.bedrock.codec.v898.BedrockCodecHelper_v898;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.TextProcessingEventOrigin;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestActionType;
import org.cloudburstmc.protocol.common.util.TypeMap;
import org.cloudburstmc.protocol.common.util.VarInts;

import java.math.BigInteger;
import java.util.Set;

/**
 * 网易 v898 的 CodecHelper。
 *
 * <p>网易客户端在 {@code PlayerAuthInputData} 的 {@code STOP_FLYING}（官方序号 43）之后保留了
 * 两个自己的标志位（线上 bit 44、45），因此官方序号 >= 44 的标志在网易线上都要后移两位；
 * 网易 898 共 67 位标志。Beta15 的枚举比 1.21.130 多了 {@code SWAP_OFFHAND}（序号 65），
 * 它不在网易 898 的线上格式里，写入时忽略、读取时不会出现。</p>
 */
public class BedrockCodecHelper_v898_NetEase extends BedrockCodecHelper_v898 {
    private static final int NETEASE_INPUT_BITS = 67;
    /** 1.21.130 的 PlayerAuthInputData 数量（不含 Beta15 新增的 SWAP_OFFHAND）。 */
    private static final int NETEASE_INPUT_FLAG_COUNT = 65;
    private static final int STOP_FLYING_ORDINAL = PlayerAuthInputData.STOP_FLYING.ordinal();
    private static final PlayerAuthInputData[] WIRE_TO_INPUT = createWireToInputMapping();

    public BedrockCodecHelper_v898_NetEase(EntityDataTypeMap entityData, TypeMap<Class<?>> gameRulesTypes,
                                           TypeMap<ItemStackRequestActionType> stackRequestActionTypes,
                                           TypeMap<ContainerSlotType> containerSlotTypes, TypeMap<Ability> abilities,
                                           TypeMap<TextProcessingEventOrigin> textProcessingEventOrigins) {
        super(entityData, gameRulesTypes, stackRequestActionTypes, containerSlotTypes, abilities, textProcessingEventOrigins);
    }

    private static PlayerAuthInputData[] createWireToInputMapping() {
        PlayerAuthInputData[] mapping = new PlayerAuthInputData[NETEASE_INPUT_BITS];
        for (PlayerAuthInputData input : PlayerAuthInputData.values()) {
            int ordinal = input.ordinal();
            if (ordinal >= NETEASE_INPUT_FLAG_COUNT) {
                continue;
            }
            int wireBit = ordinal <= STOP_FLYING_ORDINAL ? ordinal : ordinal + 2;
            if (wireBit < mapping.length) {
                mapping[wireBit] = input;
            }
        }
        return mapping;
    }

    private static int toWireBit(int ordinal) {
        if (ordinal >= NETEASE_INPUT_FLAG_COUNT) {
            return -1;
        }
        int wireBit = ordinal <= STOP_FLYING_ORDINAL ? ordinal : ordinal + 2;
        return wireBit < NETEASE_INPUT_BITS ? wireBit : -1;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public <T extends Enum<?>> void readLargeVarIntFlags(ByteBuf buffer, Set<T> flags, Class<T> clazz) {
        if (clazz == PlayerAuthInputData.class) {
            BigInteger value = VarInts.readUnsignedBigVarInt(buffer, NETEASE_INPUT_BITS);
            Set<PlayerAuthInputData> target = (Set) flags;
            int bits = Math.min(value.bitLength(), WIRE_TO_INPUT.length);
            for (int wireBit = 0; wireBit < bits; wireBit++) {
                PlayerAuthInputData input = WIRE_TO_INPUT[wireBit];
                if (input != null && value.testBit(wireBit)) {
                    target.add(input);
                }
            }
            return;
        }
        super.readLargeVarIntFlags(buffer, flags, clazz);
    }

    @Override
    @SuppressWarnings("rawtypes")
    public <T extends Enum<?>> void writeLargeVarIntFlags(ByteBuf buffer, Set<T> flags, Class<T> clazz) {
        if (clazz == PlayerAuthInputData.class) {
            BigInteger value = BigInteger.ZERO;
            for (T flag : flags) {
                int wireBit = toWireBit(((Enum<?>) flag).ordinal());
                if (wireBit >= 0) {
                    value = value.setBit(wireBit);
                }
            }
            VarInts.writeUnsignedBigVarInt(buffer, value);
            return;
        }
        super.writeLargeVarIntFlags(buffer, flags, clazz);
    }
}
