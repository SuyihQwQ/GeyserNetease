/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.protocol;

import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.AuthoritativeMovementMode;
import org.cloudburstmc.protocol.bedrock.data.ChatRestrictionLevel;
import org.cloudburstmc.protocol.bedrock.data.GamePublishSetting;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.NetworkPermissions;
import org.cloudburstmc.protocol.bedrock.data.PacketCompressionAlgorithm;
import org.cloudburstmc.protocol.bedrock.data.PlayerPermission;
import org.cloudburstmc.protocol.bedrock.data.SpawnBiomeType;
import org.cloudburstmc.protocol.bedrock.data.editor.EditorLevelMigrationVersion;
import org.cloudburstmc.protocol.bedrock.data.editor.WorldType;
import org.cloudburstmc.protocol.bedrock.packet.NetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackStackPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePacksInfoPacket;
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket;
import org.cloudburstmc.protocol.bedrock.packet.TransferPacket;
import org.cloudburstmc.protocol.common.util.OptionalBoolean;

import java.util.Collections;
import java.util.UUID;

/**
 * Java 版 limbo 使用的 Bedrock 数据包构造器。
 *
 * <p>集中维护字段默认值，便于自检序列化结果，也避免 handler 内堆积大量字段赋值。</p>
 */
public final class JavaLimboPackets {
    public static final int PROTOCOL_VERSION = 898;
    public static final String LIMBO_VERSION = "1.21.130";
    public static final String DEFAULT_LEVEL_ID = "defaultLevelID";

    private JavaLimboPackets() {}

    public static NetworkSettingsPacket networkSettings() {
        NetworkSettingsPacket settings = new NetworkSettingsPacket();
        settings.setCompressionAlgorithm(PacketCompressionAlgorithm.ZLIB);
        settings.setCompressionThreshold(512);
        settings.setClientThrottleEnabled(false);
        settings.setClientThrottleThreshold(0);
        settings.setClientThrottleScalar(0f);
        return settings;
    }

    public static ResourcePacksInfoPacket resourcePacksInfo() {
        ResourcePacksInfoPacket info = new ResourcePacksInfoPacket();
        info.setForcedToAccept(false);
        info.setHasAddonPacks(false);
        info.setScriptingEnabled(false);
        info.setForcingServerPacksEnabled(false);
        info.setVibrantVisualsForceDisabled(true);
        info.setWorldTemplateId(UUID.randomUUID());
        info.setWorldTemplateVersion("*");
        return info;
    }

    public static ResourcePackStackPacket resourcePackStack(String gameVersion) {
        ResourcePackStackPacket stack = new ResourcePackStackPacket();
        stack.setForcedToAccept(false);
        stack.setGameVersion(gameVersion == null || gameVersion.isBlank() ? LIMBO_VERSION : gameVersion);
        stack.setExperimentsPreviouslyToggled(false);
        stack.setHasEditorPacks(false);
        return stack;
    }

    public static TransferPacket transfer(String address, int port) {
        TransferPacket transfer = new TransferPacket();
        transfer.setAddress(address);
        transfer.setPort(port);
        transfer.setReloadWorld(false);
        return transfer;
    }

    public static StartGamePacket startGame(String gameVersion) {
        String version = gameVersion == null || gameVersion.isBlank() ? LIMBO_VERSION : gameVersion;
        StartGamePacket p = new StartGamePacket();
        p.setUniqueEntityId(1);
        p.setRuntimeEntityId(1);
        p.setPlayerGameType(GameType.SURVIVAL);
        p.setPlayerPosition(Vector3f.from(0, 100, 0));
        p.setRotation(Vector2f.from(0, 0));
        p.setSeed(0);
        p.setSpawnBiomeType(SpawnBiomeType.DEFAULT);
        p.setCustomBiomeName("plains");
        p.setDimensionId(0);
        p.setGeneratorId(1);
        p.setLevelGameType(GameType.SURVIVAL);
        p.setDifficulty(0);
        p.setDefaultSpawn(Vector3i.from(0, 100, 0));
        p.setAchievementsDisabled(false);
        p.setDayCycleStopTime(0);
        p.setEduEditionOffers(0);
        p.setEduFeaturesEnabled(false);
        p.setEducationProductionId("");
        p.setRainLevel(0f);
        p.setLightningLevel(0f);
        p.setPlatformLockedContentConfirmed(false);
        p.setMultiplayerGame(true);
        p.setBroadcastingToLan(false);
        p.setXblBroadcastMode(GamePublishSetting.NO_MULTI_PLAY);
        p.setPlatformBroadcastMode(GamePublishSetting.NO_MULTI_PLAY);
        p.setCommandsEnabled(false);
        p.setTexturePacksRequired(false);
        p.setExperimentsPreviouslyToggled(false);
        p.setBonusChestEnabled(false);
        p.setStartingWithMap(false);
        p.setTrustingPlayers(false);
        p.setDefaultPlayerPermission(PlayerPermission.MEMBER);
        p.setServerChunkTickRange(4);
        p.setBehaviorPackLocked(false);
        p.setResourcePackLocked(false);
        p.setFromLockedWorldTemplate(false);
        p.setUsingMsaGamertagsOnly(false);
        p.setFromWorldTemplate(false);
        p.setWorldTemplateOptionLocked(false);
        p.setOnlySpawningV1Villagers(false);
        p.setVanillaVersion(LIMBO_VERSION);
        p.setLimitedWorldWidth(0);
        p.setLimitedWorldHeight(0);
        p.setNetherType(false);
        p.setForceExperimentalGameplay(OptionalBoolean.empty());
        p.setChatRestrictionLevel(ChatRestrictionLevel.NONE);
        p.setDisablingPlayerInteractions(false);
        p.setDisablingPersonas(false);
        p.setDisablingCustomSkins(false);
        p.setServerEditorConnectionPolicy(0);
        p.setAllowAnonymousBlockDropsInEditorWorlds(false);
        p.setLevelId(DEFAULT_LEVEL_ID);
        p.setLevelName("Limbo");
        p.setPremiumWorldTemplateId("");
        p.setTrial(false);
        p.setAuthoritativeMovementMode(AuthoritativeMovementMode.CLIENT);
        p.setRewindHistorySize(0);
        p.setServerAuthoritativeBlockBreaking(false);
        p.setCurrentTick(0);
        p.setEnchantmentSeed(0);
        p.setBlockPalette(new NbtList<>(NbtType.COMPOUND, Collections.emptyList()));
        p.setMultiplayerCorrelationId(UUID.randomUUID().toString());
        p.setInventoriesServerAuthoritative(true);
        p.setServerEngine("");
        p.setPlayerPropertyData(NbtMap.EMPTY);
        p.setBlockRegistryChecksum(0);
        p.setWorldTemplateId(new UUID(0, 0));
        p.setEditorWorldType(WorldType.NON_EDITOR);
        p.setClientSideGenerationEnabled(false);
        p.setEmoteChatMuted(false);
        p.setBlockNetworkIdsHashed(true);
        p.setCreatedInEditor(false);
        p.setExportedFromEditor(false);
        p.setNetworkPermissions(new NetworkPermissions(false));
        p.setHardcore(false);
        p.setServerId("");
        p.setWorldId("");
        p.setScenarioId("");
        p.setOwnerId("");
        p.setTickDeathSystemsEnabled(false);
        p.setLoggingChat(false);
        p.setEditorLevelMigrationVersion(EditorLevelMigrationVersion.LEGACY);
        return p;
    }
}
