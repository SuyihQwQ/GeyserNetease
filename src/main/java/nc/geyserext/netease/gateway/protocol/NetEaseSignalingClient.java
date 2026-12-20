/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.cloudburstmc.netty.channel.nethernet.signaling.IceServerInfo;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 网易 NetherNet 信令 WebSocket 客户端（纯 Java，无 Go 依赖）。
 *
 * <p>协议：连接 {@code ws://<signaling>/<netherId>/<uid>/<seedB64>/<ticketB64>}，
 * 请求头带 {@code Authorization: NeteaseSignalingAuthToken}。服务端先下发
 * {@code From=signalingServer} 的 ICE/TURN 凭据，之后转发
 * {@code CONNECTREQUEST / CONNECTRESPONSE / CANDIDATEADD / CONNECTERROR} 信令。</p>
 */
final class NetEaseSignalingClient implements AutoCloseable {
    interface Listener {
        void onSignal(String fromNetworkId, String signal);

        void onClosed(Throwable error);
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final URI uri;
    private final Listener listener;
    private final HttpClient httpClient;
    private final ScheduledExecutorService pinger;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final StringBuilder textBuffer = new StringBuilder();
    private final Object sendLock = new Object();

    private volatile WebSocket webSocket;
    private volatile boolean open;
    private volatile List<IceServerInfo> iceServers = List.of();

    NetEaseSignalingClient(String serverAddress, long localNetworkId, long g79UserUid,
                           byte[] signalingSeed, byte[] signalingTicket, Listener listener) {
        String base = serverAddress == null ? "" : serverAddress.trim();
        if (base.startsWith("ws://") || base.startsWith("wss://")) {
            base = base.substring(base.indexOf("://") + 3);
        }
        String seed = Base64.getUrlEncoder().encodeToString(signalingSeed);
        String ticket = Base64.getUrlEncoder().encodeToString(signalingTicket);
        this.uri = URI.create("ws://" + base + "/" + Long.toUnsignedString(localNetworkId)
            + "/" + Long.toUnsignedString(g79UserUid) + "/" + seed + "/" + ticket);
        this.listener = listener;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
        this.pinger = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "GeyserNetease-Signaling-Ping");
            t.setDaemon(true);
            return t;
        });
    }

    CompletableFuture<Void> connect() {
        try {
            WebSocket.Builder builder = httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .header("Authorization", "NeteaseSignalingAuthToken");
            builder.buildAsync(uri, new WebSocket.Listener() {
                @Override
                public void onOpen(WebSocket ws) {
                    webSocket = ws;
                    open = true;
                    ws.request(1);
                }

                @Override
                public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                    synchronized (textBuffer) {
                        textBuffer.append(data);
                        if (last) {
                            String message = textBuffer.toString();
                            textBuffer.setLength(0);
                            handleText(message);
                        }
                    }
                    ws.request(1);
                    return null;
                }

                @Override
                public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
                    handleClosed(new IllegalStateException("signaling closed: " + statusCode + " " + reason));
                    return null;
                }

                @Override
                public void onError(WebSocket ws, Throwable error) {
                    handleClosed(error);
                }
            }).whenComplete((ws, error) -> {
                if (error != null) {
                    handleClosed(error);
                }
            });
        } catch (Throwable t) {
            handleClosed(t);
        }
        pinger.scheduleAtFixedRate(this::sendPing, 15, 15, TimeUnit.SECONDS);
        return ready;
    }

    List<IceServerInfo> iceServers() {
        return iceServers;
    }

    boolean isOpen() {
        return open && !closed.get();
    }

    void sendSignal(String toNetworkId, String signal) {
        if (!isOpen() || toNetworkId == null || toNetworkId.isBlank()) return;
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("Type", 1);
        try {
            message.put("To", Long.parseUnsignedLong(toNetworkId));
        } catch (Throwable ignored) {
            message.put("To", toNetworkId);
        }
        message.put("Message", signal);
        sendJson(message);
    }

    private void sendPing() {
        if (!isOpen()) return;
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("Type", 0);
        sendJson(message);
    }

    private void sendJson(Map<String, Object> message) {
        WebSocket ws = webSocket;
        if (ws == null || !open) return;
        try {
            String json = MAPPER.writeValueAsString(message);
            synchronized (sendLock) {
                ws.sendText(json, true).get(5, TimeUnit.SECONDS);
            }
        } catch (Throwable ignored) {
            // 连接关闭/发送失败由 onClose/onError 统一通知。
        }
    }

    private void handleText(String message) {
        try {
            JsonNode root = MAPPER.readTree(message);
            String from = root.path("From").asText("");
            String data = root.path("Message").asText("");
            if ("signalingServer".equals(from)) {
                parseCredentials(data);
                ready.complete(null);
                return;
            }
            if (!from.isBlank() && !data.isBlank()) {
                listener.onSignal(from, data);
            }
        } catch (Throwable ignored) {
            // 非 JSON/非信令消息忽略，避免影响后续信令。
        }
    }

    private void parseCredentials(String data) {
        try {
            JsonNode root = MAPPER.readTree(data);
            List<IceServerInfo> servers = new ArrayList<>();
            JsonNode array = root.path("TurnAuthServers");
            if (array.isArray()) {
                for (JsonNode server : array) {
                    String username = server.path("Username").asText("");
                    String password = server.path("Password").asText("");
                    List<String> urls = new ArrayList<>();
                    JsonNode urlArray = server.path("Urls");
                    if (urlArray.isArray()) {
                        for (JsonNode url : urlArray) urls.add(url.asText());
                    }
                    if (!urls.isEmpty()) {
                        servers.add(new IceServerInfo(username, password, List.copyOf(urls)));
                    }
                }
            }
            iceServers = List.copyOf(servers);
        } catch (Throwable ignored) {
            iceServers = List.of();
        }
    }

    private void handleClosed(Throwable error) {
        if (!closed.compareAndSet(false, true)) return;
        open = false;
        if (!ready.isDone()) {
            ready.completeExceptionally(error != null ? error : new IllegalStateException("signaling closed"));
        }
        listener.onClosed(error);
    }

    @Override
    public void close() {
        closed.set(true);
        open = false;
        pinger.shutdownNow();
        WebSocket ws = webSocket;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "close").get(2, TimeUnit.SECONDS);
            } catch (Throwable ignored) {
                try {
                    ws.abort();
                } catch (Throwable ignored2) {
                }
            }
        }
    }
}
