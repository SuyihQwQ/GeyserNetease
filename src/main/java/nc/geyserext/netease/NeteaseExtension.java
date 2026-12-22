/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease;

import nc.geyserext.netease.config.*;
import nc.geyserext.netease.util.*;
import org.geysermc.event.subscribe.Subscribe;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.event.lifecycle.GeyserPostInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserPostReloadEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserPreInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserPreReloadEvent;
import org.geysermc.geyser.api.extension.*;
import org.geysermc.geyser.configuration.GeyserConfig;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.registry.VersionedRegistry;
import org.geysermc.geyser.network.bedrock.GameProtocol;
import nc.geyserext.netease.util.protocol.NeteaseCodecRegistry;
import nc.geyserext.netease.handler.KeepAliveTranslator;
import nc.geyserext.netease.handler.PlayerPushTranslator;
import nc.geyserext.netease.handler.ClientTypeMarkerTranslator;
import nc.geyserext.netease.handler.DeathEventDedupTranslator;
import nc.geyserext.netease.handler.RespawnSyncTranslator;
import nc.geyserext.netease.handler.SpectatorRespawnTranslator;
import nc.geyserext.netease.gateway.NeteaseGatewayManager;
import org.geysermc.geyser.api.event.lifecycle.GeyserShutdownEvent;

import java.net.DatagramSocket;
import java.net.InetSocketAddress;

public class NeteaseExtension implements Extension {

    /** 构建标识：用于在服务器日志中确认运行的是哪个版本。 */
    public static final String BUILD_TAG = "geyser2.12.2-netease898-20261222-name-recipe-push";

    public static ExtensionLogger LOG;
    public static NeteaseConfig CONFIG;
    private NeteaseGatewayManager gatewayManager;

    public static void info(String message) {
        if (LOG != null) LOG.info(message);
        else GeyserImpl.getInstance().getLogger().info(message);
    }

    public static void warn(String message) {
        if (LOG != null) LOG.warning(message);
        else GeyserImpl.getInstance().getLogger().warning(message);
    }

    public static void error(String message) {
        if (LOG != null) LOG.error(message);
        else GeyserImpl.getInstance().getLogger().error(message);
    }

    public static void error(String message, Throwable throwable) {
        if (LOG != null) LOG.error(message, throwable);
        else GeyserImpl.getInstance().getLogger().error(message, throwable);
    }

    /** 诊断日志：仅当扩展 config.yml 中 debug-mode: true 时输出。 */
    public static void debug(String message) {
        if (debugEnabled() && LOG != null) LOG.info(message);
    }

    /** 扩展级 debug 是否生效：扩展 config.yml 的 debug-mode。 */
    public static boolean debugEnabled() {
        return CONFIG != null && CONFIG.debugMode();
    }

    /** 网关专用诊断日志：仅当 gateway.debug: true 时输出（不会打开扩展其它模块的 debug 日志）。 */
    public static void gatewayDebug(String message) {
        if (gatewayDebugEnabled() && LOG != null) LOG.info(message);
    }

    /** gateway.debug 是否生效（顶层 debug-mode 也打开网关调试）。 */
    public static boolean gatewayDebugEnabled() {
        if (CONFIG == null) return false;
        if (CONFIG.debugMode()) return true;
        return CONFIG.gateway() != null && CONFIG.gateway().debug;
    }

    /**
     * Geyser 2.12 起默认传输方式改为 NetherNet（不再启动 RakNet 监听），
     * 而网易客户端使用 RakNet v8，必须让 Geyser 启用 RakNet（transport=both）。
     * 同时在 NetherNet 与 RakNet 共用 UDP 端口时自动给 NetherNet 分配另一个端口。
     */
    @Subscribe
    public void onPreInit(GeyserPreInitializeEvent event) {
        ensureRakNetTransport();
    }

    @Subscribe
    public void onPreReload(GeyserPreReloadEvent event) {
        ensureRakNetTransport();
    }

    private void ensureRakNetTransport() {
        try {
            GeyserImpl geyser = GeyserImpl.getInstance();
            GeyserConfig cfg = geyser.config();
            GeyserConfig.BedrockConfig bedrock = cfg.bedrock();

            boolean changedTransport = false;
            if (!bedrock.transport().raknet()) {
                bedrock.transport(GeyserConfig.BedrockConfig.Transport.BOTH);
                changedTransport = true;
                // /geyser reload 会重新从磁盘读取 Geyser 配置（默认 transport=nethernet）；
                // 写入系统属性让 Geyser 每次 startInstance 都保持 both，否则重载后 RakNet 会消失。
                String transportProp = System.getProperty("geyserTransport");
                if (transportProp == null || transportProp.isBlank()) {
                    System.setProperty("geyserTransport", "both");
                }
            }

            // Geyser 在 initialize() 里还会应用 -DgeyserUdpPort / -DpluginUdpPort；预判时一并计入。
            int propUdp = parsePort(System.getProperty("geyserUdpPort"));
            if (propUdp == 0) {
                propUdp = parsePort(System.getProperty("pluginUdpPort"));
            }
            int bedrockPort = propUdp > 0 ? propUdp : bedrock.port();
            int propRaknet = parsePort(System.getProperty("geyserRaknetPort"));
            int configuredRaknet = bedrock.raknetPort();
            int effectiveRaknet = propRaknet > 0 ? propRaknet : (configuredRaknet > 0 ? configuredRaknet : bedrockPort);

            int propWebrtc = parsePort(System.getProperty("geyserWebrtcPort"));
            int configuredWebrtc = bedrock.webrtcPort();
            int effectiveWebrtc = propWebrtc > 0 ? propWebrtc : (configuredWebrtc > 0 ? configuredWebrtc : bedrockPort);

            if (effectiveWebrtc == effectiveRaknet) {
                if (propWebrtc > 0) {
                    geyser.getLogger().warning("[GeyserNetease] -DgeyserWebrtcPort=" + propWebrtc
                        + " 与 RakNet 端口 " + effectiveRaknet + " 冲突，NetherNet 可能无法启动；请为两者设置不同端口。");
                } else if (configuredWebrtc > 0 && configuredRaknet == 0 && propRaknet == 0) {
                    // 用户在 Geyser config.yml 里显式把 webrtc-port 设成与 port 相同
                    // （例如想让 NetherNet 用 19132、RakNet 用 19133）：保留 NetherNet 端口，
                    // 自动为 RakNet 找另一个空闲端口，并写入系统属性使 reload 后也保持。
                    int chosen = findFreeUdpPort(bedrock.address(), effectiveRaknet + 1, 64);
                    if (chosen > 0) {
                        bedrock.raknetPort(chosen);
                        System.setProperty("geyserRaknetPort", String.valueOf(chosen));
                        debug("[GeyserNetease] 检测到显式 webrtc-port=" + configuredWebrtc
                            + " 与 RakNet 默认端口冲突，已将 RakNet/网易端口设为 " + chosen
                            + "（NetherNet WebRTC 保持 " + effectiveWebrtc + "）。");
                    } else {
                        geyser.getLogger().warning("[GeyserNetease] 找不到可用的 RakNet 端口，请手动在 Geyser 配置/启动参数中为 RakNet 指定与 webrtc-port 不同的端口。");
                    }
                } else {
                    int chosen = findFreeUdpPort(bedrock.address(), effectiveRaknet + 1, 64);
                    if (chosen > 0) {
                        bedrock.webrtcPort(chosen);
                        // 同样写入系统属性，避免 /geyser reload 重新读盘后又变回与 RakNet 相同的端口。
                        System.setProperty("geyserWebrtcPort", String.valueOf(chosen));
                        debug("[GeyserNetease] 检测到 NetherNet WebRTC 与 RakNet 端口冲突，已将 NetherNet WebRTC 端口设为 "
                            + chosen + "（RakNet/网易端口保持 " + effectiveRaknet + "）。");
                    } else {
                        geyser.getLogger().warning("[GeyserNetease] 找不到可用的 NetherNet WebRTC 端口，请手动在 Geyser 配置中设置 bedrock.webrtc-port 与 RakNet 端口不同。");
                    }
                }
            }

            if (changedTransport) {
                debug("[GeyserNetease] 检测到 Geyser 2.12 默认 transport=nethernet，已自动切换为 both 以启用网易 RakNet 支持。");
            }
        } catch (Throwable t) {
            GeyserImpl.getInstance().getLogger().warning("[GeyserNetease] 自动调整 transport 失败: " + t);
        }
    }

    private static int parsePort(String value) {
        if (value == null || value.isEmpty()) {
            return 0;
        }
        try {
            int port = Integer.parseInt(value);
            return port > 0 && port <= 65535 ? port : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int findFreeUdpPort(String address, int start, int tries) {
        for (int i = 0; i < tries; i++) {
            int port = start + i;
            if (port > 65535) {
                break;
            }
            try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress(address, port))) {
                return port;
            } catch (Throwable ignored) {
            }
        }
        return -1;
    }

    @Subscribe
    public void onPostInit(GeyserPostInitializeEvent event) {
        LOG = logger();
        CONFIG = NeteaseConfigLoader.load(this, NeteaseExtension.class);
        LOG.info("[GeyserNetease] " + BUILD_TAG);
        if (CONFIG != null && NeteaseConfig.DEFAULT_SERVER_ADDRESS.equals(CONFIG.serverAddress())) {
            LOG.warning("[GeyserNetease] server-address 仍是示例值，请改成真实 host:port");
        }

        installVersionedRegistryFallbacks();
        installTranslators();
        startGateway();

        try {
            ServerRestartUtil.restart(CONFIG.onlyNeteaseClients());
        } catch (Exception e) { LOG.error("Init failed", e); }
    }

    /**
     * Geyser 2.12 的版本化注册表（ITEMS / BLOCKS / TAGS）只登记了 26.x 协议版本，
     * 网易协议版本（898 等）调用 {@code forVersion(898)} 会抛
     * {@code IllegalArgumentException: No appropriate value for version: 898}。
     * 这里把网易协议版本映射到 Geyser 默认（最新）表，保证配方书、物品/方块标签等
     * 依赖版本化注册表的逻辑不会崩溃。
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private void installVersionedRegistryFallbacks() {
        try {
            int fallbackVersion = GameProtocol.DEFAULT_BEDROCK_PROTOCOL;
            var blockMappings = BlockRegistries.BLOCKS.forVersion(fallbackVersion);
            var itemMappings = Registries.ITEMS.forVersion(fallbackVersion);
            // TAGS 的泛型值是 fastutil Object2ObjectMap；Velocity 下 Geyser 对 fastutil 做了
            // shade，而扩展类加载器会解析到 Velocity 自带的未 shade fastutil，直接按泛型
            // 接收返回值会触发 ClassCastException。用 raw type 只按 Object 传递，避免任何
            // fastutil 类型转换。
            VersionedRegistry rawTags = Registries.TAGS;
            Object tags = rawTags.forVersion(fallbackVersion);
            for (int version : NeteaseCodecRegistry.supportedVersions()) {
                if (BlockRegistries.BLOCKS.get(version) == null) {
                    BlockRegistries.BLOCKS.register(version, blockMappings);
                }
                if (Registries.ITEMS.get(version) == null) {
                    Registries.ITEMS.register(version, itemMappings);
                }
                if (rawTags.get(version) == null) {
                    rawTags.register(version, tags);
                }
                // 网易 1.21.130 客户端的方块/物品 runtime id 与 Geyser 默认 26.70 表不一致，
                // 必须保留内置的 1.21.130 方块/物品表回退，不能直接用原版 26.70 表。
                NeteaseItemMappings.install(version, fallbackVersion);
            }
            debug("[GeyserNetease] 已为网易协议 " + NeteaseCodecRegistry.supportedVersions()
                + " 注册版本化注册表回退（BLOCKS/TAGS 映射到 " + fallbackVersion + "，ITEMS 使用 1.21.130 重映射表）");
        } catch (Throwable t) {
            NeteaseExtension.error("注册表初始化失败", t);
        }
    }

    private void startGateway() {
        try {
            if (CONFIG != null && CONFIG.gateway() != null && CONFIG.gateway().enabled) {
                gatewayManager = new NeteaseGatewayManager(this, CONFIG.gateway());
                gatewayManager.start();
            }
        } catch (Throwable t) {
            error("Failed to start embedded gateway", t);
        }
    }

    @Subscribe
    public void onShutdown(GeyserShutdownEvent event) {
        if (gatewayManager != null) {
            try { gatewayManager.stop(); } catch (Throwable ignored) {}
            gatewayManager = null;
        }
    }

    @Subscribe
    public void onPostReload(GeyserPostReloadEvent event) {
        try {
            // /geyser reload 时重新读取扩展 config.yml，并重启内嵌网关使新设置生效；
            // 重启前会对仍存活的房间广播 room_dead（与代理关闭一致）。
            NeteaseConfig reloaded = NeteaseConfigLoader.load(this, NeteaseExtension.class);
            if (reloaded != null) CONFIG = reloaded;
            if (gatewayManager != null) {
                gatewayManager.stop();
                gatewayManager = null;
            }
            startGateway();
            installVersionedRegistryFallbacks();
            installTranslators();
            boolean onlyNetease = CONFIG != null && CONFIG.onlyNeteaseClients();
            ServerRestartUtil.restart(onlyNetease);
        } catch (Throwable e) {
            GeyserImpl.getInstance().getLogger().error("[GeyserNetease] Reinstall listener after reload failed", e);
        }
    }

    /** 网易 3.10 (v898) 兼容性修复：时间同步、保活延迟回包、旁观者重生、跨维度重生补发。 */
    private void installTranslators() {
        try {
            Registries.JAVA_PACKET_TRANSLATORS.register(
                org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundSetTimePacket.class,
                new SetTimeTranslator());
            Registries.JAVA_PACKET_TRANSLATORS.register(
                org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundKeepAlivePacket.class,
                new KeepAliveTranslator());
            SpectatorRespawnTranslator.install();
            DeathEventDedupTranslator.install();
            RespawnSyncTranslator.install();
            // 过滤引用 26.3 新增物品的配方，避免替代物品产生重复/冲突配方。
            Registries.JAVA_PACKET_TRANSLATORS.register(
                org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundRecipeBookAddPacket.class,
                new NeteaseRecipeFilter.RecipeBookAdd());
            Registries.JAVA_PACKET_TRANSLATORS.register(
                org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundUpdateRecipesPacket.class,
                new NeteaseRecipeFilter.UpdateRecipes());
            // 登录完成时在配置阶段向代理插件（HZL）标记网易基岩客户端；
            // 包装器内部委托 Geyser 默认翻译器，/geyser reload 重复注册只会覆盖为同类包装器。
            Registries.JAVA_PACKET_TRANSLATORS.register(
                org.geysermc.mcprotocollib.protocol.packet.login.clientbound.ClientboundLoginFinishedPacket.class,
                new ClientTypeMarkerTranslator());
            // Geyser 2.12.2 没有 Java 玩家推挤 Bedrock 玩家的模拟（Geyser #3702）；
            // 包装 PlayerAuthInput 翻译器，按原版 Entity.push 公式给本地 Bedrock 玩家补 motion。
            PlayerPushTranslator.install();
        } catch (Throwable e) {
            error("Failed to install NetEase packet translators", e);
        }
    }

}
