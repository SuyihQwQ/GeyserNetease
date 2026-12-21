/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway;

/**
 * 房间状态事件类型（同时用于 webhook 的 {@code event} 字段与 QQ 机器人公告过滤）。
 */
public enum GatewayRoomEvent {
    ROOM_ALIVE("room_alive", "房间可用"),
    ROOM_CHANGED("room_changed", "房间号已变更"),
    ROOM_RECOVERED("room_recovered", "房间已恢复"),
    ROOM_RECREATED("room_recreated", "房间已重建"),
    ROOM_DEAD("room_dead", "房间失效"),
    ROOM_CLOSED("room_closed", "房间已关闭"),
    ACCOUNT_ERROR("account_error", "账号异常"),
    ROOM_UPDATE("room_update", "状态更新");

    private final String key;
    private final String label;

    GatewayRoomEvent(String key, String label) {
        this.key = key;
        this.label = label;
    }

    public String key() { return key; }
    public String label() { return label; }

    /** 是否属于值得向玩家公告的状态变化。 */
    public boolean broadcastable() {
        return this != ACCOUNT_ERROR && this != ROOM_UPDATE;
    }

    public static GatewayRoomEvent fromKey(String value) {
        if (value == null) return null;
        for (GatewayRoomEvent event : values()) {
            if (event.key.equalsIgnoreCase(value.trim())) return event;
        }
        return null;
    }
}
