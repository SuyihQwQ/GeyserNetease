/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.config.GatewayWebhookConfig;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * 房间号 HTTP 查询接口（webhook 的拉取模式）。
 *
 * <ul>
 *   <li>{@code GET /rooms} 或 {@code GET /webhook/rooms}：返回当前所有账号的房间号</li>
 *   <li>{@code GET /health}：返回服务与账号数量</li>
 * </ul>
 */
final class GatewayHttpServer {
    private final GatewayWebhookConfig config;
    private final ObjectMapper mapper;
    private final Supplier<List<Map<String, Object>>> roomsSupplier;
    private final IntSupplier accountCountSupplier;
    private final Supplier<Map<String, Object>> statusSupplier;
    private HttpServer server;

    GatewayHttpServer(GatewayWebhookConfig config, ObjectMapper mapper,
                      Supplier<List<Map<String, Object>>> roomsSupplier,
                      IntSupplier accountCountSupplier,
                      Supplier<Map<String, Object>> statusSupplier) {
        this.config = config;
        this.mapper = mapper;
        this.roomsSupplier = roomsSupplier;
        this.accountCountSupplier = accountCountSupplier;
        this.statusSupplier = statusSupplier;
    }

    void start() {
        if (config == null || config.httpPort <= 0) return;
        try {
            String bind = config.httpBind == null || config.httpBind.isBlank()
                ? "127.0.0.1" : config.httpBind.trim();
            HttpServer s = HttpServer.create(new InetSocketAddress(bind, config.httpPort), 0);
            s.createContext("/rooms", this::handleRooms);
            s.createContext("/webhook/rooms", this::handleRooms);
            s.createContext("/health", this::handleHealth);
            s.createContext("/status", this::handleStatus);
            s.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "GeyserNetease-Gateway-HTTP");
                t.setDaemon(true);
                return t;
            }));
            s.start();
            server = s;
            NeteaseExtension.gatewayDebug("[GeyserNetease] 房间号查询接口已启动: http://" + bind + ":"
                + config.httpPort + "/rooms（/status 可查看诊断信息）");
        } catch (Throwable t) {
            NeteaseExtension.warn("[GeyserNetease] 房间号查询接口启动失败: " + t.getMessage());
        }
    }

    void stop() {
        if (server != null) {
            NeteaseExtension.gatewayDebug("[GeyserNetease] 正在停止房间号查询接口");
            try {
                server.stop(0);
            } catch (Throwable ignored) {
            }
            server = null;
        }
    }

    private void handleRooms(HttpExchange exchange) throws IOException {
        try {
            if (handlePreflight(exchange)) return;
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                respondJson(exchange, 405, "{\"error\":\"method not allowed\"}");
                return;
            }
            if (!authorized(exchange)) {
                NeteaseExtension.gatewayDebug("[GeyserNetease] HTTP /rooms 401 from " + exchange.getRemoteAddress());
                respondJson(exchange, 401, "{\"error\":\"unauthorized\"}");
                return;
            }
            List<Map<String, Object>> rooms = roomsSupplier.get();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("rooms", rooms);
            out.put("timestamp", System.currentTimeMillis());
            respondJson(exchange, 200, mapper.writeValueAsString(out));
        } catch (Throwable t) {
            NeteaseExtension.warn("[GeyserNetease] HTTP /rooms 处理失败: " + t);
            respondJson(exchange, 500, "{\"error\":\"internal error\"}");
        }
    }

    private void handleHealth(HttpExchange exchange) throws IOException {
        try {
            if (handlePreflight(exchange)) return;
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                respondJson(exchange, 405, "{\"error\":\"method not allowed\"}");
                return;
            }
            respondJson(exchange, 200, "{\"ok\":true,\"accounts\":" + accountCountSupplier.getAsInt() + "}");
        } catch (Throwable t) {
            NeteaseExtension.warn("[GeyserNetease] HTTP /health 处理失败: " + t);
            respondJson(exchange, 500, "{\"error\":\"internal error\"}");
        }
    }

    /** 处理浏览器 CORS 预检请求（OPTIONS）；返回 true 表示已响应。 */
    private boolean handlePreflight(HttpExchange exchange) throws IOException {
        if (!"OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) return false;
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "X-Webhook-Secret, Content-Type");
        exchange.getResponseHeaders().set("Access-Control-Max-Age", "600");
        exchange.sendResponseHeaders(204, -1);
        exchange.close();
        return true;
    }

    private void handleStatus(HttpExchange exchange) throws IOException {
        try {
            if (handlePreflight(exchange)) return;
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                respondJson(exchange, 405, "{\"error\":\"method not allowed\"}");
                return;
            }
            if (!authorized(exchange)) {
                respondJson(exchange, 401, "{\"error\":\"unauthorized\"}");
                return;
            }
            respondJson(exchange, 200, mapper.writeValueAsString(statusSupplier.get()));
        } catch (Throwable t) {
            NeteaseExtension.warn("[GeyserNetease] HTTP /status 处理失败: " + t);
            respondJson(exchange, 500, "{\"error\":\"internal error\"}");
        }
    }

    private boolean authorized(HttpExchange exchange) {
        String expected = config.httpToken;
        if (expected == null || expected.isBlank()) return true;
        String token = exchange.getRequestHeaders().getFirst("X-Webhook-Secret");
        if (token == null || token.isBlank()) {
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null) {
                for (String pair : query.split("&")) {
                    int eq = pair.indexOf('=');
                    if (eq > 0 && pair.substring(0, eq).equals("token")) {
                        try {
                            token = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                        } catch (Throwable ignored) {
                            token = pair.substring(eq + 1);
                        }
                        break;
                    }
                }
            }
        }
        return expected.equals(token);
    }

    private static void respondJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "X-Webhook-Secret, Content-Type");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
