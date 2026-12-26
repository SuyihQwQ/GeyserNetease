/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.config.GatewayQqBotConfig;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * 官方 QQ 机器人（QQ 开放平台）集成：房间号群公告 + @机器人回复房间号。
 *
 * <p>使用 QQ 开放平台官方接口：</p>
 * <ul>
 *   <li>Access Token：POST {@code https://bots.qq.com/app/getAppAccessToken}</li>
 *   <li>发送群消息：POST {@code /v2/groups/{group_openid}/messages}</li>
 *   <li>接收群 @ 消息：WebSocket 网关，事件 {@code GROUP_AT_MESSAGE_CREATE}（intent 1 &lt;&lt; 25）</li>
 * </ul>
 *
 * <p>房间变动公告由 {@link NeteaseGatewayManager} 在检测到 room_alive / room_changed
 * 事件时调用 {@link #onRoomEvent(String, GatewayRoomState)} 触发。</p>
 */
final class GatewayQqBotService {
    private static final long DEFAULT_HEARTBEAT_MS = 30_000L;
    private static final int GROUP_AND_C2C_INTENT = 1 << 25; // 33554432

    private final GatewayQqBotConfig config;
    private final ObjectMapper mapper;
    private final Supplier<List<GatewayRoomState>> roomsSupplier;
    private final HttpClient http;
    private final ExecutorService sender;
    private final ScheduledExecutorService heartbeatScheduler;

    private final AtomicBoolean stopped = new AtomicBoolean();
    private final AtomicLong lastSeq = new AtomicLong(0);
    private final Map<String, Long> seenMessageIds = new ConcurrentHashMap<>();
    /** 已成功公告过 room_alive/room_changed 的账号；room_dead 只在这些账号真正失效时公告一次。 */
    private final java.util.Set<String> announcedAliveAccounts = ConcurrentHashMap.newKeySet();
    private final Object wsSendLock = new Object();

    private volatile Thread wsThread;
    private volatile WebSocket webSocket;
    private volatile CountDownLatch currentClosed;
    private CompletableFuture<Void> wsSendChain = CompletableFuture.completedFuture(null);
    private volatile String sessionId = "";
    private volatile ScheduledFuture<?> heartbeatFuture;
    private volatile boolean connected;
    private volatile long lastGatewayMessageAt = 0L;
    private volatile long heartbeatIntervalMs = DEFAULT_HEARTBEAT_MS;
    private volatile String lastError = "";

    private String cachedToken = "";
    private long tokenExpiresAt = 0L;

    GatewayQqBotService(GatewayQqBotConfig config, ObjectMapper mapper,
                        Supplier<List<GatewayRoomState>> roomsSupplier) {
        this.config = config;
        this.mapper = mapper;
        this.roomsSupplier = roomsSupplier;
        this.http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
        this.sender = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "GeyserNetease-QQBot-Sender");
            t.setDaemon(true);
            return t;
        });
        this.heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "GeyserNetease-QQBot-Heartbeat");
            t.setDaemon(true);
            return t;
        });
    }

    boolean isEnabled() {
        return config != null && config.enabled;
    }

    boolean isConnected() {
        return connected;
    }

    /** /status 的诊断快照（不包含 token/clientSecret）。 */
    Map<String, Object> diagnostics() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", isEnabled());
        out.put("connected", connected);
        out.put("session_ready", sessionId != null && !sessionId.isBlank());
        out.put("last_error", lastError == null ? "" : lastError);
        out.put("group_openids", groupOpenids().size());
        out.put("announce", config.announce);
        out.put("announce_events", config.announceEvents == null ? defaultAnnounceEvents() : config.announceEvents);
        out.put("reply_on_mention", config.replyOnMention);
        out.put("last_message_age_ms", lastGatewayMessageAt > 0 ? System.currentTimeMillis() - lastGatewayMessageAt : -1);
        return out;
    }

    void start() {
        if (!isEnabled()) return;
        if (config.appId == null || config.appId.isBlank()
            || config.clientSecret == null || config.clientSecret.isBlank()) {
            NeteaseExtension.warn("[QQBot] 未启动：app-id/client-secret 为空");
            return;
        }
        if (config.replyOnMention) {
            Thread t = new Thread(this::websocketLoop, "GeyserNetease-QQBot-WS");
            t.setDaemon(true);
            t.start();
            this.wsThread = t;
        }
        NeteaseExtension.info("[QQBot] 已启用 | appId=" + config.appId + " | 公告群=" + groupOpenids().size());
    }

    /** 等待已排队的群消息发送完成（用于代理关闭时的 room_dead 广播）。 */
    void flush(long timeoutMs) {
        CountDownLatch latch = new CountDownLatch(1);
        try {
            sender.execute(latch::countDown);
        } catch (Throwable t) {
            return;
        }
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void stop() {
        if (!stopped.compareAndSet(false, true)) return;
        try {
            WebSocket ws = webSocket;
            if (ws != null) ws.abort();
        } catch (Throwable ignored) {
        }
        Thread t = wsThread;
        if (t != null) t.interrupt();
        try {
            heartbeatScheduler.shutdownNow();
        } catch (Throwable ignored) {
        }
        try {
            sender.shutdownNow();
            sender.awaitTermination(1, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
            Thread.currentThread().interrupt();
        }
        connected = false;
    }

    /**
     * 房间事件回调：只对配置 {@code announce-events} 中且可公告的事件（{@link GatewayRoomEvent#broadcastable()}）
     * 向指定群发送公告。默认公告 room_closed；room_update / account_error 不公告。
     */
    void onRoomEvent(GatewayRoomEvent event, GatewayRoomState state, GatewayRoomState previous) {
        if (!isEnabled() || state == null || event == null || !config.announce) return;
        if (!isAnnounceEvent(event)) return;
        boolean aliveEvent = switch (event) {
            case ROOM_ALIVE, ROOM_CHANGED, ROOM_RECOVERED, ROOM_RECREATED -> true;
            default -> false;
        };
        if (aliveEvent && state.roomId() <= 0) return;
        List<String> groups = groupOpenids();
        if (groups.isEmpty()) return;

        if (event == GatewayRoomEvent.ROOM_DEAD || event == GatewayRoomEvent.ROOM_CLOSED) {
            // 只有此前公告过存活房间的账号才在真正失效时公告一次；
            // 反复登录/建房间失败的循环不再重复发 room_dead。
            if (!announcedAliveAccounts.remove(state.account())) {
                NeteaseExtension.gatewayDebug("[QQBot] 跳过无效 " + event.key() + "（无存活公告记录） account="
                    + state.account());
                return;
            }
        } else if (aliveEvent) {
            announcedAliveAccounts.add(state.account());
        }

        String template = config.announceTemplate == null ? "" : config.announceTemplate;
        if (event == GatewayRoomEvent.ROOM_DEAD && config.announceDeadTemplate != null
            && !config.announceDeadTemplate.isBlank()) {
            template = config.announceDeadTemplate;
        }
        final String text = formatTemplate(template, state, event, previous);
        NeteaseExtension.gatewayDebug("[QQBot] 公告 " + event.key() + " account=" + state.account()
            + " room_id=" + state.roomId() + " groups=" + groups.size() + " text=" + preview(text, 200));
        for (String groupOpenid : groups) {
            try {
                sender.execute(() -> sendGroupMessage(groupOpenid, text, null));
            } catch (Throwable t) {
                NeteaseExtension.gatewayDebug("[QQBot] 提交群公告任务失败: " + t);
            }
        }
    }

    /** 兼容旧的字符串事件入口。 */
    void onRoomEvent(String event, GatewayRoomState state) {
        onRoomEvent(GatewayRoomEvent.fromKey(event), state, null);
    }

    /** 事件是否在 qqbot.announce-events 白名单中；支持 all / * 表示全部可公告事件。 */
    boolean isAnnounceEvent(GatewayRoomEvent event) {
        if (event == null || !event.broadcastable()) return false;
        List<String> configured = config.announceEvents;
        if (configured == null || configured.isEmpty()) configured = defaultAnnounceEvents();
        // room_closed 由独立开关控制（默认 true），兼容旧配置未在 announce-events 中列出它的场景。
        if (event == GatewayRoomEvent.ROOM_CLOSED && config.announceRoomClosed) return true;
        for (String raw : configured) {
            if (raw == null) continue;
            String value = raw.trim();
            if ("all".equalsIgnoreCase(value) || "*".equals(value)) return true;
            if (event.key().equalsIgnoreCase(value)) return true;
        }
        return false;
    }

    static List<String> defaultAnnounceEvents() {
        return List.of("room_alive", "room_changed", "room_recovered", "room_recreated", "room_dead", "room_closed");
    }

    // ------------------------------------------------------------------
    // 群 @ 消息处理
    // ------------------------------------------------------------------

    private void websocketLoop() {
        while (!stopped.get()) {
            try {
                connectOnce();
            } catch (Throwable t) {
                lastError = message(t);
                if (!stopped.get()) {
                    NeteaseExtension.warn("[QQBot] WebSocket 连接失败: " + lastError + "（5 秒后重试）");
                }
            }
            if (!stopped.get()) sleepQuietly(5000L);
        }
    }

    private void connectOnce() throws Exception {
        String gatewayUrl = resolveGatewayUrl();
        CountDownLatch closed = new CountDownLatch(1);
        WebSocket.Listener listener = new QqBotWsListener(closed);
        currentClosed = closed;
        WebSocket ws = http.newWebSocketBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .buildAsync(URI.create(gatewayUrl), listener)
            .get(15, TimeUnit.SECONDS);
        if (this.webSocket == null) {
            this.webSocket = ws;
        }
        synchronized (wsSendLock) {
            this.wsSendChain = CompletableFuture.completedFuture(null);
        }
        NeteaseExtension.gatewayDebug("[QQBot] WebSocket 已连接: " + gatewayUrl);
        // 连接建立后迟迟收不到 Hello 也要强制换新连接，不能一直卡在 closed.await()。
        ScheduledFuture<?> handshakeTimeout = heartbeatScheduler.schedule(() -> {
            if (!connected && !stopped.get() && GatewayQqBotService.this.webSocket == ws) {
                lastError = "WebSocket 握手超时（未收到 Hello），主动重连";
                NeteaseExtension.warn("[QQBot] " + lastError);
                closeWebSocket(ws);
                closed.countDown();
            }
        }, 20, TimeUnit.SECONDS);
        try {
            closed.await();
        } finally {
            handshakeTimeout.cancel(false);
            if (this.webSocket == ws) {
                connected = false;
                cancelHeartbeat();
                this.webSocket = null;
            }
            if (this.currentClosed == closed) {
                this.currentClosed = null;
            }
        }
    }

    private final class QqBotWsListener implements WebSocket.Listener {
        private final CountDownLatch closed;
        private final StringBuilder text = new StringBuilder();

        QqBotWsListener(CountDownLatch closed) {
            this.closed = closed;
        }

        @Override
        public void onOpen(WebSocket ws) {
            // 旧连接迟到的 onOpen 不能覆盖新连接。
            if (GatewayQqBotService.this.currentClosed != closed) {
                try {
                    ws.abort();
                } catch (Throwable ignored) {
                }
                return;
            }
            // onOpen 可能早于 buildAsync().get() 返回，必须在这里先把 webSocket 挂出来，
            // 否则随后到达的 Hello(op10) 里调用 sendIdentify() 时 webSocket 还是 null，Identify 会被丢弃。
            GatewayQqBotService.this.webSocket = ws;
            lastGatewayMessageAt = System.currentTimeMillis();
            synchronized (wsSendLock) {
                wsSendChain = CompletableFuture.completedFuture(null);
            }
            ws.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            if (GatewayQqBotService.this.webSocket != ws) {
                ws.request(1);
                return null;
            }
            lastGatewayMessageAt = System.currentTimeMillis();
            synchronized (text) {
                text.append(data);
                if (last) {
                    String payload = text.toString();
                    text.setLength(0);
                    try {
                        handleGatewayMessage(payload);
                    } catch (Throwable t) {
                        NeteaseExtension.gatewayDebug("[QQBot] 处理网关消息失败: " + t);
                    }
                }
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
            if (GatewayQqBotService.this.webSocket == ws) {
                connected = false;
                cancelHeartbeat();
                lastError = "WebSocket 关闭 code=" + statusCode + " " + reason + closeHint(statusCode);
                if (!stopped.get()) {
                    NeteaseExtension.warn("[QQBot] WebSocket 关闭 code=" + statusCode + " " + reason
                        + closeHint(statusCode));
                } else {
                    NeteaseExtension.gatewayDebug("[QQBot] WebSocket 关闭 code=" + statusCode + " " + reason);
                }
            } else {
                NeteaseExtension.gatewayDebug("[QQBot] 旧连接关闭 code=" + statusCode + " " + reason);
            }
            closed.countDown();
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            if (GatewayQqBotService.this.webSocket == ws) {
                connected = false;
                cancelHeartbeat();
                lastError = message(error);
                if (!stopped.get()) {
                    NeteaseExtension.warn("[QQBot] WebSocket 错误: " + error);
                } else {
                    NeteaseExtension.gatewayDebug("[QQBot] WebSocket 错误: " + error);
                }
            } else {
                NeteaseExtension.gatewayDebug("[QQBot] 旧连接错误: " + error);
            }
            closed.countDown();
        }
    }

    private void handleGatewayMessage(String payload) throws Exception {
        JsonNode root = mapper.readTree(payload);
        int op = root.path("op").asInt(-1);
        switch (op) {
            case 10 -> { // Hello
                long interval = root.path("d").path("heartbeat_interval").asLong(DEFAULT_HEARTBEAT_MS);
                connected = true;
                heartbeatIntervalMs = interval > 0 ? interval : DEFAULT_HEARTBEAT_MS;
                lastGatewayMessageAt = System.currentTimeMillis();
                NeteaseExtension.gatewayDebug("[QQBot] Hello heartbeat_interval=" + interval + "ms");
                scheduleHeartbeat(interval > 0 ? interval : DEFAULT_HEARTBEAT_MS);
                if (sessionId == null || sessionId.isBlank()) {
                    sendIdentify();
                } else {
                    sendResume();
                }
            }
            case 0 -> { // Dispatch
                if (root.has("s")) lastSeq.set(root.path("s").asLong());
                String type = root.path("t").asText("");
                JsonNode data = root.path("d");
                if ("READY".equals(type)) {
                    sessionId = data.path("session_id").asText("");
                    NeteaseExtension.info("[QQBot] 已连接");
                } else if ("RESUME".equals(type) || "RESUMED".equals(type)) {
                    NeteaseExtension.info("[QQBot] 已恢复会话");
                } else if ("GROUP_AT_MESSAGE_CREATE".equals(type)) {
                    handleGroupAtMessage(data);
                } else if ("GROUP_ADD_ROBOT".equals(type)) {
                    NeteaseExtension.info("[QQBot] 已加入群聊 | group=" + data.path("group_openid").asText(""));
                } else if ("GROUP_DEL_ROBOT".equals(type)) {
                    NeteaseExtension.info("[QQBot] 已退出群聊 | group=" + data.path("group_openid").asText(""));
                } else {
                    NeteaseExtension.gatewayDebug("[QQBot] 收到事件 t=" + type);
                }
            }
            case 7 -> { // Reconnect
                NeteaseExtension.gatewayDebug("[QQBot] 收到 RECONNECT，准备重连");
                closeWebSocket();
            }
            case 9 -> { // Invalid session
                NeteaseExtension.gatewayDebug("[QQBot] 收到 INVALID SESSION，清空会话并重连");
                sessionId = "";
                closeWebSocket();
            }
            case 1 -> sendHeartbeat(); // Server requests heartbeat
            default -> {
                // op 11 heartbeat ack 等，忽略
            }
        }
    }

    private void sendIdentify() {
        ObjectNode d = mapper.createObjectNode();
        d.put("token", "QQBot " + safeToken());
        d.put("intents", GROUP_AND_C2C_INTENT);
        d.putArray("shard").add(0).add(1);
        ObjectNode props = d.putObject("properties");
        props.put("$os", "linux");
        props.put("$browser", "geyser-netease");
        props.put("$device", "geyser-netease");
        ObjectNode root = mapper.createObjectNode();
        root.put("op", 2);
        root.set("d", d);
        NeteaseExtension.gatewayDebug("[QQBot] 发送 Identify intents=" + GROUP_AND_C2C_INTENT + " shard=[0,1]");
        sendWsJson(root.toString());
    }

    private void sendResume() {
        ObjectNode d = mapper.createObjectNode();
        d.put("token", "QQBot " + safeToken());
        d.put("session_id", sessionId);
        d.put("seq", lastSeq.get());
        ObjectNode root = mapper.createObjectNode();
        root.put("op", 6);
        root.set("d", d);
        sendWsJson(root.toString());
    }

    private void sendHeartbeat() {
        ObjectNode root = mapper.createObjectNode();
        root.put("op", 1);
        root.put("d", lastSeq.get());
        sendWsJson(root.toString());
    }

    private void scheduleHeartbeat(long intervalMs) {
        cancelHeartbeat();
        heartbeatIntervalMs = intervalMs;
        try {
            heartbeatFuture = heartbeatScheduler.scheduleAtFixedRate(() -> {
                sendHeartbeat();
                watchdogCheck();
            }, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 心跳看门狗：如果超过 3 个心跳周期没有任何来自 QQ 网关的报文（包括 op 11 ACK），
     * 认为连接已半开/僵死，主动 abort 让 websocketLoop 触发重连（Resume -> Identify）。
     */
    private void watchdogCheck() {
        if (!connected || stopped.get()) return;
        long now = System.currentTimeMillis();
        long last = lastGatewayMessageAt;
        long limit = Math.max(90_000L, heartbeatIntervalMs * 3L);
        if (last > 0 && now - last > limit) {
            lastError = "WebSocket 心跳超时（" + (now - last) + "ms 无消息），主动重连";
            NeteaseExtension.warn("[QQBot] " + lastError);
            connected = false;
            cancelHeartbeat();
            WebSocket ws = webSocket;
            if (ws != null) {
                try {
                    ws.abort();
                } catch (Throwable ignored) {
                }
            }
            // Java HttpClient 的半开连接 abort 后不一定回调 onClose/onError；
            // 这里主动释放等待中的 connectOnce，保证 websocketLoop 一定进入下一轮重连。
            CountDownLatch latch = currentClosed;
            if (latch != null) {
                latch.countDown();
            }
        }
    }

    private void cancelHeartbeat() {
        ScheduledFuture<?> f = heartbeatFuture;
        if (f != null) {
            f.cancel(false);
            heartbeatFuture = null;
        }
    }

    private void closeWebSocket() {
        closeWebSocket(webSocket);
        // 与看门狗一致：不依赖 abort 的 onClose 回调，确保 connectOnce 能立刻退出并重连。
        CountDownLatch latch = currentClosed;
        if (latch != null) {
            latch.countDown();
        }
    }

    private static void closeWebSocket(WebSocket ws) {
        if (ws != null) {
            try {
                ws.abort();
            } catch (Throwable ignored) {
            }
        }
    }

    private void sendWsJson(String json) {
        WebSocket ws = webSocket;
        if (ws == null) {
            NeteaseExtension.gatewayDebug("[QQBot] WebSocket 尚未就绪，丢弃发送: " + json.length() + " bytes");
            return;
        }
        try {
            synchronized (wsSendLock) {
                wsSendChain = wsSendChain.handle((v, e) -> null)
                    .thenCompose(v -> ws.sendText(json, true))
                    .thenAccept(w -> { });
            }
        } catch (Throwable t) {
            NeteaseExtension.gatewayDebug("[QQBot] WebSocket 发送失败: " + t);
        }
    }

    private void handleGroupAtMessage(JsonNode d) {
        String groupOpenid = d.path("group_openid").asText("");
        String memberOpenid = d.path("author").path("member_openid").asText("");
        if (memberOpenid.isBlank()) memberOpenid = d.path("group_member_openid").asText("");
        if (memberOpenid.isBlank()) memberOpenid = d.path("author").path("id").asText("");
        String messageId = d.path("id").asText("");
        String content = d.path("content").asText("");
        if (isAtAllEvent(d)) {
            NeteaseExtension.gatewayDebug("[QQBot] 忽略 @所有人 消息 group=" + groupOpenid);
            return;
        }
        if (!config.replyOnMention || groupOpenid.isBlank()) return;
        if (!rememberMessage(messageId)) {
            NeteaseExtension.gatewayDebug("[QQBot] 忽略重复推送的群@消息 msg=" + messageId);
            return;
        }

        String reply = buildRoomReply(config, roomsSupplier == null ? List.of() : roomsSupplier.get());
        NeteaseExtension.gatewayDebug("[QQBot] 收到群@ | group=" + groupOpenid + " | member=" + memberOpenid + " | msg=" + messageId);
        NeteaseExtension.gatewayDebug("[QQBot] 回复 | msg=" + messageId + " | " + preview(reply, 200));
        try {
            sender.execute(() -> sendGroupMarkdownMessage(groupOpenid, reply, messageId));
        } catch (Throwable t) {
            NeteaseExtension.gatewayDebug("[QQBot] 提交群回复任务失败: " + t);
        }
    }

    /**
     * 生成 @ 回复的 Markdown 内容：第一行标题，之后每个存活账号一行。
     * 多账号时按 account 排序，每行都走 reply-template。
     */
    static String buildRoomReply(List<GatewayRoomState> states) {
        return buildRoomReply(new GatewayQqBotConfig(), states);
    }

    static String buildRoomReply(GatewayQqBotConfig cfg, List<GatewayRoomState> states) {
        String header = cfg.replyHeader == null || cfg.replyHeader.isBlank()
            ? "当前可用房间" : cfg.replyHeader;
        String lineTpl = cfg.replyTemplate == null || cfg.replyTemplate.isBlank()
            ? "{account}: {room_id}" : cfg.replyTemplate;
        List<GatewayRoomState> alive = new ArrayList<>();
        if (states != null) {
            for (GatewayRoomState state : states) {
                if (state != null && state.roomId() > 0 && "alive".equalsIgnoreCase(state.status())) {
                    alive.add(state);
                }
            }
        }
        alive.sort(Comparator.comparing(GatewayRoomState::account));
        StringBuilder sb = new StringBuilder(header);
        if (alive.isEmpty()) {
            sb.append("\n暂无");
            return sb.toString();
        }
        for (GatewayRoomState state : alive) {
            sb.append('\n').append(formatTemplate(lineTpl, state));
        }
        return sb.toString();
    }

    /** 判断文本是否包含 @所有人 / @全体成员 / @everyone 等全体提及。 */
    static boolean isAtAllMention(String content) {
        if (content == null || content.isEmpty()) return false;
        String lower = content.toLowerCase();
        return content.contains("@所有人")
            || content.contains("@全体成员")
            || content.contains("@全体")
            || lower.contains("@everyone")
            || lower.contains("@all")
            || content.contains("<@everyone>");
    }

    /**
     * 判断群 @ 事件是否属于 @所有人：优先看事件 mentions[].scope == "all"，
     * 同时兼容 content 里的 @所有人 / @全体成员 文本。
     */
    static boolean isAtAllEvent(JsonNode d) {
        if (d == null) return false;
        if (isAtAllMention(d.path("content").asText(""))) return true;
        JsonNode mentions = d.path("mentions");
        if (mentions.isArray()) {
            for (JsonNode mention : mentions) {
                if ("all".equalsIgnoreCase(mention.path("scope").asText(""))) return true;
            }
        }
        return false;
    }

    private boolean rememberMessage(String messageId) {
        if (messageId == null || messageId.isBlank()) return true;
        long now = System.currentTimeMillis();
        Long prev = seenMessageIds.putIfAbsent(messageId, now);
        if (prev != null) return false;
        if (seenMessageIds.size() > 1000) {
            seenMessageIds.entrySet().removeIf(e -> now - e.getValue() > 600_000L);
        }
        return true;
    }

    /** 模板占位符替换（无事件上下文的兼容入口）。 */
    static String formatTemplate(String template, GatewayRoomState state) {
        return formatTemplate(template, state, null, null);
    }

    /** 模板占位符替换；{event}/{event_label}/{old_room_id} 仅在事件公告时有值。 */
    static String formatTemplate(String template, GatewayRoomState state, GatewayRoomEvent event,
                                 GatewayRoomState previous) {
        if (template == null) return "";
        String out = template;
        out = out.replace("{account}", nullToEmpty(state.account()));
        out = out.replace("{room_id}", Long.toString(state.roomId()));
        out = out.replace("{room_name}", nullToEmpty(state.roomName()));
        out = out.replace("{target}", nullToEmpty(state.target()));
        out = out.replace("{host_nether_id}", nullToEmpty(state.hostNetherId()));
        out = out.replace("{status}", nullToEmpty(state.status()));
        out = out.replace("{recreations}", Integer.toString(state.recreations()));
        out = out.replace("{updated_at}", nullToEmpty(state.updatedAt()));
        out = out.replace("{event}", event == null ? "" : event.key());
        out = out.replace("{event_label}", event == null ? "" : event.label());
        out = out.replace("{old_room_id}", previous == null || previous.roomId() <= 0
            ? "" : Long.toString(previous.roomId()));
        return out;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    // ------------------------------------------------------------------
    // QQ 开放平台 HTTP API
    // ------------------------------------------------------------------

    private synchronized String accessToken() throws Exception {
        long now = System.currentTimeMillis();
        if (cachedToken != null && !cachedToken.isBlank() && now + 60_000L < tokenExpiresAt) {
            return cachedToken;
        }
        ObjectNode body = mapper.createObjectNode();
        body.put("appId", config.appId == null ? "" : config.appId.trim());
        body.put("clientSecret", config.clientSecret == null ? "" : config.clientSecret.trim());
        HttpRequest req = HttpRequest.newBuilder(URI.create(trimTrailingSlash(config.tokenUrl)))
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
            .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("获取 QQ access token 失败: HTTP " + resp.statusCode()
                + " " + snippet(resp.body()));
        }
        JsonNode root = mapper.readTree(resp.body());
        String token = root.path("access_token").asText("");
        if (token.isBlank()) {
            String code = root.has("code") ? root.get("code").asText("") : "";
            String message = root.path("message").asText("");
            throw new IllegalStateException("获取 QQ access token 失败: code=" + code
                + " message=" + message);
        }
        long expiresIn = parseLong(root.path("expires_in").asText("7200"), 7200L);
        cachedToken = token;
        tokenExpiresAt = now + expiresIn * 1000L;
        NeteaseExtension.gatewayDebug("[QQBot] access token 已刷新，有效期 " + expiresIn + "s");
        return token;
    }

    private void invalidateToken() {
        cachedToken = "";
        tokenExpiresAt = 0L;
    }

    /** 发送群文本消息；msgId 非空时为被动回复（回复该条消息）。 */
    boolean sendGroupMessage(String groupOpenid, String content, String msgId) {
        return sendGroupMessage(groupOpenid, content, msgId, false);
    }

    /** 发送群 Markdown 消息；msgId 非空时为被动回复。 */
    boolean sendGroupMarkdownMessage(String groupOpenid, String content, String msgId) {
        return sendGroupMessage(groupOpenid, content, msgId, true);
    }

    private boolean sendGroupMessage(String groupOpenid, String content, String msgId, boolean markdown) {
        long started = System.nanoTime();
        try {
            String json = buildSendBody(content, msgId, markdown);
            NeteaseExtension.gatewayDebug("[QQBot] 发送" + (markdown ? "Markdown" : "文本") + " | group=" + groupOpenid + " | " + preview(content, 200));
            String url = trimTrailingSlash(config.apiBase) + "/v2/groups/"
                + urlEncode(groupOpenid) + "/messages";
            for (int attempt = 0; attempt < 2; attempt++) {
                String token = accessToken();
                HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "QQBot " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
                HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                int errCode = errorCodeOf(resp.body());
                boolean tokenInvalid = resp.statusCode() == 401 || errCode == 40011027;
                if (tokenInvalid && attempt == 0) {
                    invalidateToken();
                    continue;
                }
                long costMs = (System.nanoTime() - started) / 1_000_000L;
                if (resp.statusCode() >= 200 && resp.statusCode() < 300 && errCode == 0) {
                    String responseId = "";
                    try { responseId = mapper.readTree(resp.body()).path("id").asText(""); } catch (Throwable ignored) { }
                    NeteaseExtension.gatewayDebug("[QQBot] 已发送 | group=" + groupOpenid + " | HTTP " + resp.statusCode() + " | " + costMs + "ms");
                    return true;
                }
                NeteaseExtension.warn("[QQBot] 发送失败 | HTTP " + resp.statusCode()
                    + " | err_code=" + errCode + " | group=" + groupOpenid + " | " + costMs + "ms");
                return false;
            }
        } catch (Throwable t) {
            NeteaseExtension.warn("[QQBot] 发送异常: " + message(t));
        }
        return false;
    }

    private int errorCodeOf(String body) {
        try {
            JsonNode root = mapper.readTree(body == null ? "" : body);
            if (root == null || !root.isObject()) return 0;
            if (root.has("err_code")) return root.path("err_code").asInt(0);
            if (root.has("code")) return root.path("code").asInt(0);
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private String buildSendBody(String content, String msgId, boolean markdown) throws Exception {
        ObjectNode node = mapper.createObjectNode();
        if (markdown) {
            node.put("msg_type", 2);
            ObjectNode md = node.putObject("markdown");
            md.put("content", content == null ? "" : content);
        } else {
            node.put("msg_type", 0);
            node.put("content", content == null ? "" : content);
        }
        if (msgId != null && !msgId.isBlank()) {
            node.put("msg_id", msgId);
            node.put("msg_seq", 1);
        }
        return mapper.writeValueAsString(node);
    }

    private String resolveGatewayUrl() throws Exception {
        String base = trimTrailingSlash(config.apiBase);
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/gateway"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "QQBot " + accessToken())
                .GET()
                .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                String url = mapper.readTree(resp.body()).path("url").asText("");
                if (!url.isBlank()) return url;
            }
        } catch (Throwable t) {
            NeteaseExtension.gatewayDebug("[QQBot] 获取 gateway 地址失败，使用默认: " + t);
        }
        return base.replaceFirst("^https://", "wss://").replaceFirst("^http://", "ws://") + "/websocket";
    }

    private List<String> groupOpenids() {
        List<String> out = new ArrayList<>();
        if (config.groupOpenids == null) return out;
        for (String g : config.groupOpenids) {
            if (g != null && !g.isBlank()) out.add(g.trim());
        }
        return out;
    }

    private String safeToken() {
        try {
            return accessToken();
        } catch (Throwable t) {
            lastError = message(t);
            return "";
        }
    }

    private static String trimTrailingSlash(String value) {
        if (value == null) return "";
        String v = value.trim();
        while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        return v;
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static long parseLong(String text, long fallback) {
        try {
            return Long.parseLong(text.trim());
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static String preview(String text, int max) {
        if (text == null) return "";
        String s = text.replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    private static String snippet(String body) {
        if (body == null) return "";
        String s = body.replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    private static String closeHint(int code) {
        return switch (code) {
            case 4001 -> "（无效的 opcode）";
            case 4006 -> "（无效的 session，需要重新 Identify）";
            case 4007 -> "（seq 错误）";
            case 4008 -> "（发送 payload 过快）";
            case 4009 -> "（连接过期，可 Resume）";
            case 4010 -> "（无效的 shard）";
            case 4013 -> "（无效的 intent）";
            case 4014 -> "（intent 无权限：确认机器人已开通群聊能力）";
            case 4914 -> "（机器人已下架，只允许连接沙箱环境）";
            case 4915 -> "（机器人已封禁）";
            default -> "";
        };
    }

    private static String message(Throwable t) {
        if (t == null) return "";
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) cur = cur.getCause();
        return cur.getMessage() == null ? cur.getClass().getSimpleName() : cur.getMessage();
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    String lastError() {
        return lastError;
    }
}
