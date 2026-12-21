/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.config.GatewayWebhookConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 房间号 webhook 推送器。
 *
 * <p>只负责出站 POST，不阻塞房间轮询线程；推送失败只记日志，不影响网关进程。</p>
 */
final class GatewayWebhookClient {
    private final GatewayWebhookConfig config;
    private final ObjectMapper mapper;
    private final HttpClient httpClient;
    private final ExecutorService executor;

    GatewayWebhookClient(GatewayWebhookConfig config, ObjectMapper mapper) {
        this.config = config != null ? config : new GatewayWebhookConfig();
        this.mapper = mapper;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "GeyserNetease-Gateway-Webhook");
            t.setDaemon(true);
            return t;
        });
    }

    void push(String accountId, String accountWebhookUrl, GatewayRoomState state, String event) {
        String url = resolveUrl(accountWebhookUrl);
        if (url.isEmpty()) return;
        if (!isHttpUrl(url)) {
            NeteaseExtension.warn("[Gateway] Webhook URL 无效（仅支持 http/https）: " + safeUrl(url));
            return;
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", event);
        payload.put("account", accountId);
        payload.put("room_id", state.roomId());
        payload.put("room_name", state.roomName());
        payload.put("target", state.target());
        payload.put("host_nether_id", state.hostNetherId());
        payload.put("status", state.status());
        payload.put("recreations", state.recreations());
        payload.put("updated_at", state.updatedAt());
        payload.put("timestamp", System.currentTimeMillis());
        payload.put("time", Instant.now().toString());

        final String body;
        try {
            body = mapper.writeValueAsString(payload);
        } catch (Throwable t) {
            NeteaseExtension.warn("[Webhook] JSON 构建失败: " + t.getMessage());
            return;
        }

        final String targetUrl = url;
        executor.execute(() -> {
            long started = System.nanoTime();
            try {
                NeteaseExtension.gatewayDebug("[Webhook] 发送 " + event + " | account=" + accountId + " | room_id=" + state.roomId() + " | " + safeUrl(targetUrl));
                HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(targetUrl))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("User-Agent", "GeyserNetease/" + NeteaseExtension.BUILD_TAG)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
                if (config.secret != null && !config.secret.isBlank()) {
                    builder.header("X-Gateway-Secret", config.secret);
                }
                HttpResponse<String> response = httpClient.send(
                    builder.build(), HttpResponse.BodyHandlers.ofString());
                long costMs = (System.nanoTime() - started) / 1_000_000L;
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    NeteaseExtension.warn("[Webhook] 发送失败 | HTTP "
                        + response.statusCode() + "（账号 " + accountId + "，耗时 " + costMs + "ms，"
                        + safeUrl(targetUrl) + "）响应: " + snippet(response.body()));
                } else {
                    NeteaseExtension.gatewayDebug("[Webhook] 已发送 " + event
                        + " | account=" + accountId + " | room_id=" + state.roomId()
                        + " | HTTP " + response.statusCode() + " | " + costMs + "ms");
                }
            } catch (Throwable t) {
                long costMs = (System.nanoTime() - started) / 1_000_000L;
                NeteaseExtension.warn("[Webhook] 发送异常 | account=" + accountId + " | " + costMs + "ms | " + safeUrl(targetUrl) + " | " + t);
            }
        });
    }

    /** 等待已排队的 Webhook 推送完成（用于代理关闭时的 room_dead 广播）。 */
    void flush(long timeoutMs) {
        CountDownLatch latch = new CountDownLatch(1);
        try {
            executor.execute(latch::countDown);
        } catch (Throwable t) {
            return;
        }
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void close() {
        executor.shutdownNow();
        try {
            executor.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String safeUrl(String url) {
        try {
            URI uri = URI.create(url);
            String path = uri.getPath() == null ? "" : uri.getPath();
            return uri.getScheme() + "://" + uri.getHost()
                + (uri.getPort() > 0 ? ":" + uri.getPort() : "") + path;
        } catch (Throwable ignored) {
            return "(invalid-url)";
        }
    }

    private static String snippet(String body) {
        if (body == null) return "";
        String s = body.replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() > 200 ? s.substring(0, 200) + "..." : s;
    }

    private static boolean isHttpUrl(String url) {
        try {
            URI uri = URI.create(url);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (Throwable t) {
            return false;
        }
    }

    private String resolveUrl(String accountWebhookUrl) {
        if (accountWebhookUrl != null && !accountWebhookUrl.isBlank()) {
            return accountWebhookUrl.trim();
        }
        return config.url == null ? "" : config.url.trim();
    }
}
