/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.v662.serializer.PlayerAuthInputSerializer_v662;
import org.cloudburstmc.protocol.bedrock.data.ClientPlayMode;
import org.cloudburstmc.protocol.bedrock.data.InputMode;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.cloudburstmc.protocol.common.util.VarInts;

/**
 * 网易 898（1.21.130）的 PlayerAuthInput 线格式。
 *
 * <p>与官方 v766 的差异：delta 之后先有一个网易布尔字段，随后是官方条件字段与移动向量，
 * 最后还有网易尾部：thirdPersonPerspective(bool)、playerRotationToCamera(Vector2f)、
 * readyPosDeltaDirty(bool)、onGround(bool)、resetPosition(byte)。
 * 参考布吉岛 Geyser 分支与 NEMCBridge 对 3.10 客户端的协议记录。</p>
 */
public class PlayerAuthInputSerializer_v898_NetEase extends PlayerAuthInputSerializer_v662 {
    public static final PlayerAuthInputSerializer_v898_NetEase INSTANCE = new PlayerAuthInputSerializer_v898_NetEase();

    private static InputMode inputMode(int ordinal) {
        InputMode[] values = InputMode.values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : InputMode.UNDEFINED;
    }

    private static ClientPlayMode playMode(int ordinal) {
        ClientPlayMode[] values = ClientPlayMode.values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : ClientPlayMode.NORMAL;
    }

    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, PlayerAuthInputPacket packet) {
        Vector3f rotation = packet.getRotation();
        buffer.writeFloatLE(rotation.getX());
        buffer.writeFloatLE(rotation.getY());
        helper.writeVector3f(buffer, packet.getPosition());
        buffer.writeFloatLE(packet.getMotion().getX());
        buffer.writeFloatLE(packet.getMotion().getY());
        buffer.writeFloatLE(rotation.getZ());

        helper.writeLargeVarIntFlags(buffer, packet.getInputData(), PlayerAuthInputData.class);
        VarInts.writeUnsignedInt(buffer, packet.getInputMode().ordinal());
        VarInts.writeUnsignedInt(buffer, packet.getPlayMode().ordinal());
        writeInteractionModel(buffer, helper, packet);
        helper.writeVector2f(buffer, packet.getInteractRotation());
        VarInts.writeUnsignedLong(buffer, packet.getTick());
        helper.writeVector3f(buffer, packet.getDelta());

        // NetEase-only field after delta
        buffer.writeBoolean(false);

        if (packet.getInputData().contains(PlayerAuthInputData.PERFORM_ITEM_INTERACTION)) {
            writeItemUseTransaction(buffer, helper, packet.getItemUseTransaction());
        }
        if (packet.getInputData().contains(PlayerAuthInputData.PERFORM_ITEM_STACK_REQUEST)) {
            helper.writeItemStackRequest(buffer, packet.getItemStackRequest());
        }
        if (packet.getInputData().contains(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS)) {
            VarInts.writeInt(buffer, packet.getPlayerActions().size());
            for (var actionData : packet.getPlayerActions()) {
                writePlayerBlockActionData(buffer, helper, actionData);
            }
        }
        if (packet.getInputData().contains(PlayerAuthInputData.IN_CLIENT_PREDICTED_IN_VEHICLE)) {
            helper.writeVector2f(buffer, packet.getVehicleRotation());
            VarInts.writeLong(buffer, packet.getPredictedVehicle());
        }
        helper.writeVector2f(buffer, packet.getAnalogMoveVector());
        helper.writeVector3f(buffer, packet.getCameraOrientation());
        helper.writeVector2f(buffer, packet.getRawMoveVector());

        // NetEase-only tail
        buffer.writeBoolean(false); // thirdPersonPerspective
        buffer.writeFloatLE(0f);    // playerRotationToCamera.x
        buffer.writeFloatLE(0f);    // playerRotationToCamera.y
        buffer.writeBoolean(false); // readyPosDeltaDirty
        buffer.writeBoolean(false); // onGround
        buffer.writeByte(0);        // resetPosition
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, PlayerAuthInputPacket packet) {
        float x = buffer.readFloatLE();
        float y = buffer.readFloatLE();
        packet.setPosition(helper.readVector3f(buffer));
        packet.setMotion(Vector2f.from(buffer.readFloatLE(), buffer.readFloatLE()));
        float z = buffer.readFloatLE();
        packet.setRotation(Vector3f.from(x, y, z));

        helper.readLargeVarIntFlags(buffer, packet.getInputData(), PlayerAuthInputData.class);
        packet.setInputMode(inputMode(VarInts.readUnsignedInt(buffer)));
        packet.setPlayMode(playMode(VarInts.readUnsignedInt(buffer)));
        readInteractionModel(buffer, helper, packet);
        packet.setInteractRotation(helper.readVector2f(buffer));
        packet.setTick(VarInts.readUnsignedLong(buffer));
        packet.setDelta(helper.readVector3f(buffer));

        // NetEase-only field after delta (cameraDeparted)
        buffer.readBoolean();

        if (packet.getInputData().contains(PlayerAuthInputData.PERFORM_ITEM_INTERACTION)) {
            packet.setItemUseTransaction(readItemUseTransaction(buffer, helper));
        }
        if (packet.getInputData().contains(PlayerAuthInputData.PERFORM_ITEM_STACK_REQUEST)) {
            packet.setItemStackRequest(helper.readItemStackRequest(buffer));
        }
        if (packet.getInputData().contains(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS)) {
            helper.readArray(buffer, packet.getPlayerActions(), VarInts::readInt, this::readPlayerBlockActionData, 32);
        }
        if (packet.getInputData().contains(PlayerAuthInputData.IN_CLIENT_PREDICTED_IN_VEHICLE)) {
            packet.setVehicleRotation(helper.readVector2f(buffer));
            packet.setPredictedVehicle(VarInts.readLong(buffer));
        }
        packet.setAnalogMoveVector(helper.readVector2f(buffer));
        packet.setCameraOrientation(helper.readVector3f(buffer));
        packet.setRawMoveVector(helper.readVector2f(buffer));

        // NetEase-only tail (not used by Geyser, but must be consumed to keep packet framing aligned)
        buffer.readBoolean(); // thirdPersonPerspective
        buffer.readFloatLE(); // playerRotationToCamera.x
        buffer.readFloatLE(); // playerRotationToCamera.y
        buffer.readBoolean(); // readyPosDeltaDirty
        buffer.readBoolean(); // onGround
        buffer.readByte();    // resetPosition
    }
}
