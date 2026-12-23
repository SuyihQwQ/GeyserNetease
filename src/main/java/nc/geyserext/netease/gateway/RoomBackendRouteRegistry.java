/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 房间后端路由的短期内存登记表。
 *
 * <p>GeyserNetease 网关的 Java limbo 收到某个房间玩家的 LoginPacket 时，把该房间配置的
 * Velocity 后端尝试列表（`velocity.toml [servers]` 的 server 名）按玩家显示名暂时记下；
 * 玩家被 Transfer 到 Geyser 后，GeyserNetease 在登录 CONFIGURATION 阶段取出并通过
 * `hzl:backend-route` 自定义负载交给 HyperZoneLogin（HZL）。</p>
 *
 * <p>仅存在于同一扩展进程内，带 120 秒 TTL，`take` 后删除。</p>
 */
public final class RoomBackendRouteRegistry {
    private static final long TTL_MILLIS = 120_000L;
    private static final ConcurrentHashMap<String, Entry> ROUTES = new ConcurrentHashMap<>();

    private record Entry(List<String> attempts, long expiresAt) {}

    private RoomBackendRouteRegistry() {}

    public static void remember(String playerName, List<String> attempts) {
        String key = key(playerName);
        if (key == null || attempts == null || attempts.isEmpty()) return;
        List<String> cleaned = new ArrayList<>();
        for (String raw : attempts) {
            if (raw == null) continue;
            String name = raw.trim();
            if (!name.isEmpty() && !cleaned.contains(name)) cleaned.add(name);
        }
        if (cleaned.isEmpty()) return;
        ROUTES.put(key, new Entry(List.copyOf(cleaned), System.currentTimeMillis() + TTL_MILLIS));
    }

    /** 取出并清除该玩家的房间后端尝试列表；未登记或已过期返回空列表。 */
    public static List<String> take(String playerName) {
        String key = key(playerName);
        if (key == null) return List.of();
        Entry entry = ROUTES.remove(key);
        if (entry == null || entry.expiresAt() < System.currentTimeMillis()) return List.of();
        return entry.attempts();
    }

    public static void clear() {
        ROUTES.clear();
    }

    private static String key(String playerName) {
        if (playerName == null) return null;
        String trimmed = playerName.trim();
        return trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
    }
}
