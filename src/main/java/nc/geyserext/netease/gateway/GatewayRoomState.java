/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 一个账号当前房间的快照，来源为网关写出的 {@code room.json}。
 */
record GatewayRoomState(
    String account,
    long roomId,
    String roomName,
    String target,
    String hostNetherId,
    String status,
    int recreations,
    String updatedAt
) {
    static GatewayRoomState from(String account, JsonNode node, String fallbackTarget) {
        long roomId = 0;
        JsonNode idNode = node.get("room_id");
        if (idNode != null && !idNode.isNull()) {
            try {
                roomId = idNode.asLong();
            } catch (Throwable ignored) {
                // 非法 room_id 按 0 处理，等待网关下一次写盘。
            }
        }
        String roomName = node.hasNonNull("room_name") ? node.get("room_name").asText() : "";
        String target = node.hasNonNull("target") ? node.get("target").asText() : fallbackTarget;
        String host = node.hasNonNull("host_nether_id") ? node.get("host_nether_id").asText() : "";
        String status = node.hasNonNull("status")
            ? node.get("status").asText()
            : (roomId > 0 ? "alive" : "dead");
        int recreations = node.hasNonNull("recreations") ? node.get("recreations").asInt() : 0;
        String updatedAt = node.hasNonNull("updated_at") ? node.get("updated_at").asText() : "";
        return new GatewayRoomState(account, roomId, roomName, target, host, status, recreations, updatedAt);
    }

    boolean sameVisibleState(GatewayRoomState other) {
        return other != null
            && roomId == other.roomId
            && Objects.equals(status, other.status)
            && Objects.equals(roomName, other.roomName)
            && Objects.equals(hostNetherId, other.hostNetherId)
            && recreations == other.recreations
            && Objects.equals(updatedAt, other.updatedAt);
    }

    Map<String, Object> toMap(boolean processAlive) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", account);
        out.put("room_id", roomId);
        out.put("room_name", roomName);
        out.put("target", target);
        out.put("host_nether_id", hostNetherId);
        out.put("status", status);
        out.put("recreations", recreations);
        out.put("updated_at", updatedAt);
        out.put("process_alive", processAlive);
        return out;
    }
}
