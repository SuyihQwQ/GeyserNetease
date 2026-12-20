/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.util;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.EventLoopGroup;
import io.netty.util.NettyRuntime;
import io.netty.util.internal.SystemPropertyUtil;
import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.initializer.NeteaseServerInitializer;
import org.cloudburstmc.netty.channel.raknet.config.RakChannelOption;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.configuration.GeyserConfig;
import org.geysermc.geyser.network.RaknetServer;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;

/**
 * 替换 Geyser 的 RakNet 监听器，使其同时接受网易（RakNet 协议版本 8）与国际版（版本 11）客户端。
 *
 * <p>Geyser 2.12 起默认传输方式改为 NetherNet，且 {@code RaknetServer} 的 bootstrap 在构造时
 * 固定为只接受 RakNet 11。这里复用 Geyser 自己的 {@link RaknetServer}（保留 HAProxy、限流、
 * 连接请求、Ping 等全部逻辑），只替换它的 {@code childHandler}、协议版本列表和玩家线程组，
 * 然后重新绑定端口。</p>
 */
public final class ServerRestartUtil {
    private static final int NETEASE_RAKNET = 8;
    private static final int STANDARD_RAKNET = 11;

    private ServerRestartUtil() {
    }

    public static void restart(boolean onlyNeteaseClients) {
        try {
            doRestart(onlyNeteaseClients);
        } catch (NoClassDefFoundError e) {
            NeteaseExtension.debug(
                "[GeyserNetease] Mod platform detected; skipping RakNet listener replacement. NetEase support active through channel hook.");
        } catch (Throwable t) {
            // 版本不匹配抛的是 NoSuchMethodError / NoSuchFieldError（属于 Error，不是 Exception），
            // 必须 catch Throwable，否则会直接冒泡打断 onPostInit。
            String hint = versionMismatchHint();
            GeyserImpl.getInstance().getLogger().error("[GeyserNetease] Failed to install NetEase RakNet listener: " + t
                + (hint.isEmpty() ? "" : System.lineSeparator() + hint));
        }
    }

    /** 版本不匹配时给出可读的原因与解决办法；版本正常则返回空串。 */
    private static String versionMismatchHint() {
        try {
            java.lang.reflect.Method m = GeyserImpl.class.getMethod("getGeyserServer");
            String returnType = m.getReturnType().getName();
            if (returnType.endsWith(".RaknetServer")) {
                return "";
            }
            return "[GeyserNetease] 当前 Geyser 的 getGeyserServer() 返回 " + returnType
                + "，而本扩展是按 Geyser 2.12.2 编译的（返回 RaknetServer）。"
                + "请在 Geyser 2.12.2 上使用本 jar；旧版 Geyser 请使用对应的旧版扩展。";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void doRestart(boolean onlyNeteaseClients) throws Exception {
        GeyserImpl geyser = GeyserImpl.getInstance();
        GeyserConfig cfg = geyser.config();

        RaknetServer oldServer = geyser.getGeyserServer();
        if (oldServer != null) {
            oldServer.shutdown();
        } else {
            geyser.getLogger().warning("[GeyserNetease] Geyser 未启动 RakNet 监听器，正在单独启动网易 RakNet 监听器。");
        }

        int bedrockThreadCount = Integer.getInteger("Geyser.BedrockNetworkThreads", -1);
        if (bedrockThreadCount == -1) {
            // 与 GeyserImpl#startRaknet 的默认值保持一致
            bedrockThreadCount = Math.max(1, SystemPropertyUtil.getInt("io.netty.eventLoopThreads", NettyRuntime.availableProcessors() * 2));
        }

        boolean rakCookie = Boolean.parseBoolean(System.getProperty("Geyser.RakSendCookie", "true"));
        NeteaseServerInitializer initializer = new NeteaseServerInitializer(geyser, rakCookie, onlyNeteaseClients);

        // 复用 Geyser 的 RaknetServer：保留 HAProxy / 限流 / 连接请求 / Ping 等全部逻辑。
        RaknetServer newServer = new RaknetServer(geyser, bedrockThreadCount);

        Field bootstrapField = RaknetServer.class.getDeclaredField("bootstrap");
        bootstrapField.setAccessible(true);
        ServerBootstrap bootstrap = (ServerBootstrap) bootstrapField.get(newServer);
        // 替换连接初始化器：网易 v8 使用 NetEase 处理器，国际版 v11 使用 Geyser 标准登录流程。
        bootstrap.childHandler(initializer);
        // 同时接受网易 RakNet v8 与国际版 RakNet v11（必须升序，库内部使用 binarySearch）。
        bootstrap.option(RakChannelOption.RAK_SUPPORTED_PROTOCOLS, new int[]{NETEASE_RAKNET, STANDARD_RAKNET});

        // 替换玩家线程组，避免 RaknetServer 构造时创建的默认线程组泄漏。
        Field playerGroupField = RaknetServer.class.getDeclaredField("playerGroup");
        playerGroupField.setAccessible(true);
        Object oldPlayerGroup = playerGroupField.get(newServer);
        playerGroupField.set(newServer, initializer.getEventLoopGroup());
        if (oldPlayerGroup instanceof EventLoopGroup oldGroup) {
            oldGroup.shutdownGracefully();
        }

        InetSocketAddress bindAddress = new InetSocketAddress(cfg.bedrock().address(), cfg.bedrock().raknetPort());
        newServer.bind(bindAddress).join();

        // Geyser 关闭/重载时会通过 geyserServer 字段关闭监听器，必须换回新的实例。
        Field geyserServerField = GeyserImpl.class.getDeclaredField("geyserServer");
        geyserServerField.setAccessible(true);
        geyserServerField.set(geyser, newServer);

        NeteaseExtension.debug("[GeyserNetease] NetEase RakNet listener installed (port "
            + cfg.bedrock().raknetPort() + ", protocols 8/11).");
    }
}
