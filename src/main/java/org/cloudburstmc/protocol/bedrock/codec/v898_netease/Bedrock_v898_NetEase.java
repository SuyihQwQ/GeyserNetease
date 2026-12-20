/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package org.cloudburstmc.protocol.bedrock.codec.v898_netease;

import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.netease.serializer.ClientCacheBlobStatusSerializer_NetEase;
import org.cloudburstmc.protocol.bedrock.codec.netease.serializer.ConfirmSkinSerializer;
import org.cloudburstmc.protocol.bedrock.codec.netease.serializer.NetEaseJsonSerializer;
import org.cloudburstmc.protocol.bedrock.codec.netease.serializer.PlayerEnchantOptionsSerializer_v407_NetEase;
import org.cloudburstmc.protocol.bedrock.codec.netease.serializer.PyRpcSerializer;
import org.cloudburstmc.protocol.bedrock.codec.netease.serializer.ResourcePackClientResponseSerializer_NetEase;
import org.cloudburstmc.protocol.bedrock.codec.netease.serializer.SetPlayerInventoryOptionsSerializer_NetEase;
import org.cloudburstmc.protocol.bedrock.codec.netease.serializer.StoreBuySuccessSerializer;
import org.cloudburstmc.protocol.bedrock.codec.v712.Bedrock_v712;
import org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer.BiomeDefinitionListSerializer_v898_NetEase;
import org.cloudburstmc.protocol.bedrock.codec.v898.Bedrock_v898;
import org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer.AnimateSerializer_v898_NetEase;
import org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer.CommandRequestSerializer_v898_NetEase;
import org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer.ContainerOpenSerializer_v898_NetEase;
import org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer.PlayerAuthInputSerializer_v898_NetEase;
import org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer.ResourcePackStackSerializer_v898_NetEase;
import org.cloudburstmc.protocol.bedrock.codec.v898_netease.serializer.TextSerializer_v898_NetEase;
import org.cloudburstmc.protocol.bedrock.data.PacketRecipient;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.packet.AnimatePacket;
import org.cloudburstmc.protocol.bedrock.packet.BiomeDefinitionListPacket;
import org.cloudburstmc.protocol.bedrock.packet.ClientCacheBlobStatusPacket;
import org.cloudburstmc.protocol.bedrock.packet.CommandRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.ConfirmSkinPacket;
import org.cloudburstmc.protocol.bedrock.packet.ContainerOpenPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetEaseJsonPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerEnchantOptionsPacket;
import org.cloudburstmc.protocol.bedrock.packet.PyRpcPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackClientResponsePacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackStackPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetPlayerInventoryOptionsPacket;
import org.cloudburstmc.protocol.bedrock.packet.StoreBuySuccessPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.cloudburstmc.protocol.common.util.TypeMap;

/**
 * 网易 v898（我的世界中国版 3.10 / 基岩版 1.21.130）编解码器。
 *
 * <p>在官方 {@link Bedrock_v898} 的基础上叠加网易的协议差异：
 * RakNet v8、ContainerSlotType 位移、PlayerAuthInput / Text / Animate / CommandRequest /
 * ResourcePackStack / ContainerOpen / BiomeDefinitionList / SetPlayerInventoryOptions 等序列化差异，
 * 以及网易私有包（PyRpc 200、StoreBuySuccess 202、NetEaseJson 203、ConfirmSkin 228）。</p>
 */
public class Bedrock_v898_NetEase extends Bedrock_v898 {

    protected static final TypeMap<ContainerSlotType> CONTAINER_SLOT_TYPES = Bedrock_v712.CONTAINER_SLOT_TYPES
        .toBuilder()
        .shift(17, 1)
        .insert(17, ContainerSlotType.RECIPE_BOOK)
        .build();

    public static final BedrockCodec CODEC = Bedrock_v898.CODEC.toBuilder()
        .raknetProtocolVersion(8)
        .helper(() -> new BedrockCodecHelper_v898_NetEase(ENTITY_DATA, GAME_RULE_TYPES, ITEM_STACK_REQUEST_TYPES, CONTAINER_SLOT_TYPES, PLAYER_ABILITIES, TEXT_PROCESSING_ORIGINS))
        .updateSerializer(PlayerAuthInputPacket.class, PlayerAuthInputSerializer_v898_NetEase.INSTANCE)
        .updateSerializer(TextPacket.class, TextSerializer_v898_NetEase.INSTANCE)
        .updateSerializer(AnimatePacket.class, AnimateSerializer_v898_NetEase.INSTANCE)
        .updateSerializer(CommandRequestPacket.class, CommandRequestSerializer_v898_NetEase.INSTANCE)
        .updateSerializer(ResourcePackStackPacket.class, ResourcePackStackSerializer_v898_NetEase.INSTANCE)
        .updateSerializer(ContainerOpenPacket.class, ContainerOpenSerializer_v898_NetEase.INSTANCE)
        .updateSerializer(SetPlayerInventoryOptionsPacket.class, SetPlayerInventoryOptionsSerializer_NetEase.INSTANCE)
        .updateSerializer(ResourcePackClientResponsePacket.class, ResourcePackClientResponseSerializer_NetEase.INSTANCE)
        .updateSerializer(ClientCacheBlobStatusPacket.class, ClientCacheBlobStatusSerializer_NetEase.INSTANCE)
        .updateSerializer(PlayerEnchantOptionsPacket.class, PlayerEnchantOptionsSerializer_v407_NetEase.INSTANCE)
        .updateSerializer(BiomeDefinitionListPacket.class, BiomeDefinitionListSerializer_v898_NetEase.INSTANCE)
        .registerPacket(PyRpcPacket::new, PyRpcSerializer.INSTANCE, 200, PacketRecipient.BOTH)
        .registerPacket(StoreBuySuccessPacket::new, StoreBuySuccessSerializer.INSTANCE, 202, PacketRecipient.BOTH)
        .registerPacket(NetEaseJsonPacket::new, NetEaseJsonSerializer.INSTANCE, 203, PacketRecipient.BOTH)
        .registerPacket(ConfirmSkinPacket::new, ConfirmSkinSerializer.INSTANCE, 228, PacketRecipient.CLIENT)
        .build();
}
