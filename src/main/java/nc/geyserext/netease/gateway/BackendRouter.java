/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway;

import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.config.GatewayAccountConfig;
import nc.geyserext.netease.config.GatewayBackendRoutingConfig;
import nc.geyserext.netease.config.NeteaseGatewayConfig;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 每个房间独立的 Java 后端选择器。
 *
 * <p>开启 {@code gateway.accounts[].backend-routing.enabled} 后，按 {@code attempts}
 * 顺序探测后端 TCP 连通性，选中第一个可达地址用于 {@code TransferPacket}；
 * 全部不可达时按 {@code fallback-target} 回退到全局 {@code gateway.target}
 * （沿用全局 {@code transfer-address} / {@code transfer-port} 覆盖规则）。</p>
 */
public final class BackendRouter {
    public record Endpoint(String host, int port) {
        @Override
        public String toString() {
            return (host != null && host.contains(":") ? "[" + host + "]" : host) + ":" + port;
        }
    }

    private final boolean enabled;
    private final List<Endpoint> attempts;
    private final Endpoint fallback;
    private final boolean fallbackToGlobal;
    private final int timeoutMillis;

    private BackendRouter(boolean enabled, List<Endpoint> attempts, Endpoint fallback,
                          boolean fallbackToGlobal, int timeoutMillis) {
        this.enabled = enabled;
        this.attempts = attempts;
        this.fallback = fallback;
        this.fallbackToGlobal = fallbackToGlobal;
        this.timeoutMillis = timeoutMillis;
    }

    public static BackendRouter create(GatewayAccountConfig account, NeteaseGatewayConfig global, String target) {
        Endpoint fallback = resolveGlobal(target,
            global == null ? null : global.transferAddress,
            global == null ? 0 : global.transferPort);
        GatewayBackendRoutingConfig cfg = account == null ? null : account.backendRouting;
        if (cfg == null || !cfg.enabled) {
            return new BackendRouter(false, List.of(), fallback, true, 1500);
        }
        List<Endpoint> parsed = new ArrayList<>();
        if (cfg.attempts != null) {
            for (String raw : cfg.attempts) {
                Endpoint endpoint = parse(raw);
                if (endpoint != null) parsed.add(endpoint);
                else NeteaseExtension.gatewayDebug("[BackendRouting] 忽略无效后端地址: " + raw);
            }
        }
        int timeout = cfg.timeoutMillis > 0 ? Math.min(cfg.timeoutMillis, 30_000) : 1500;
        return new BackendRouter(true, Collections.unmodifiableList(parsed), fallback, cfg.fallbackTarget, timeout);
    }

    public boolean enabled() {
        return enabled;
    }

    public List<Endpoint> attempts() {
        return attempts;
    }

    public Endpoint fallback() {
        return fallback;
    }

    /**
     * 选择本次玩家 Transfer 使用的后端。返回 null 表示没有可用后端。
     * 探测为 TCP connect（会短暂阻塞调用线程，最长 timeout-millis/后端）。
     */
    public Endpoint select() {
        if (!enabled || attempts.isEmpty()) {
            if (enabled && !fallbackToGlobal) return null;
            return fallback;
        }
        for (int i = 0; i < attempts.size(); i++) {
            Endpoint endpoint = attempts.get(i);
            if (isReachable(endpoint)) {
                NeteaseExtension.gatewayDebug("[BackendRouting] 选中后端 " + (i + 1) + "/" + attempts.size()
                    + " -> " + endpoint);
                return endpoint;
            }
            NeteaseExtension.gatewayDebug("[BackendRouting] 后端不可达 " + (i + 1) + "/" + attempts.size()
                + " -> " + endpoint);
        }
        if (fallbackToGlobal) {
            NeteaseExtension.gatewayDebug("[BackendRouting] 尝试列表全部不可达，回退全局目标 -> " + fallback);
            return fallback;
        }
        return null;
    }

    private boolean isReachable(Endpoint endpoint) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(endpoint.host(), endpoint.port()), timeoutMillis);
            return true;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    /** 解析 host:port；支持 [IPv6]:port。非法地址返回 null。 */
    public static Endpoint parse(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.isEmpty()) return null;
        String host;
        String portText;
        if (text.startsWith("[")) {
            int end = text.indexOf(']');
            if (end <= 1 || end + 2 > text.length() || text.charAt(end + 1) != ':') return null;
            host = text.substring(1, end).trim();
            portText = text.substring(end + 2).trim();
        } else {
            int split = text.lastIndexOf(':');
            if (split <= 0 || split >= text.length() - 1) return null;
            host = text.substring(0, split).trim();
            portText = text.substring(split + 1).trim();
        }
        if (host.isEmpty() || portText.isEmpty()) return null;
        try {
            int port = Integer.parseInt(portText);
            if (port <= 0 || port > 65535) return null;
            return new Endpoint(host, port);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** 复用旧逻辑解析全局 gateway.target + transfer-address/transfer-port 覆盖。 */
    public static Endpoint resolveGlobal(String target, String transferAddress, int transferPort) {
        if (target == null || target.isBlank()) return null;
        Endpoint base = parse(target);
        String host = base != null ? base.host() : target.trim();
        int port = base != null ? base.port() : 0;
        if (transferAddress != null && !transferAddress.isBlank()) host = transferAddress.trim();
        if (transferPort > 0) port = transferPort;
        if (host.isEmpty() || port <= 0) return null;
        return new Endpoint(host, port);
    }
}
