/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.config.GatewayAccountConfig;
import nc.geyserext.netease.config.NeteaseGatewayConfig;
import org.geysermc.geyser.api.extension.Extension;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 插件内嵌纯 Java 网关编排器。
 *
 * <p>职责：</p>
 * <ul>
 *   <li>校验配置并按账号创建 {@link JavaGatewayAccount}</li>
 *   <li>定时读取每个账号的 {@code room.json}，检测房间号/状态变化</li>
 *   <li>通过 {@link GatewayWebhookClient} 推送房间号事件</li>
 *   <li>通过 {@link GatewayHttpServer} 提供 {@code /rooms} 与 {@code /status} 查询</li>
 * </ul>
 *
 * <p>网关只运行 Transfer/limbo 直连模式；网易登录、Tan 开房、NetherNet 信令/limbo
 * 全部由扩展内的纯 Java 协议栈执行，不再启动或依赖 Go 网关二进制。</p>
 */
public final class NeteaseGatewayManager {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long POLL_INTERVAL_SECONDS = 2L;

    private final NeteaseGatewayConfig config;
    private final Path baseDir;
    private final Map<String, JavaGatewayAccount> javaAccounts = new ConcurrentHashMap<>();
    private final Map<String, GatewayRoomState> rooms = new ConcurrentHashMap<>();
    private final Map<String, String> lastEvents = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler;
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private GatewayWebhookClient webhookClient;
    private GatewayHttpServer httpServer;
    private GatewayQqBotService qqBot;
    private Thread shutdownHook;
    private volatile long startedAt;

    public NeteaseGatewayManager(Extension extension, NeteaseGatewayConfig config) {
        this.config = config != null ? config : new NeteaseGatewayConfig();
        this.baseDir = extension.dataFolder().resolve("gateway");
        ThreadFactory daemon = r -> {
            Thread t = new Thread(r, "GeyserNetease-Gateway");
            t.setDaemon(true);
            return t;
        };
        this.scheduler = Executors.newScheduledThreadPool(1, daemon);
    }

    public boolean isEnabled() {
        return config.enabled;
    }

    public void start() {
        if (!config.enabled) {
            NeteaseExtension.gatewayDebug("[Gateway] 未启用");
            return;
        }
        if (!started.compareAndSet(false, true)) return;

        String error = validateGlobalConfig();
        if (error != null) {
            NeteaseExtension.warn("[Gateway] " + error);
            started.set(false);
            return;
        }
        if (config.accounts == null || config.accounts.isEmpty()) {
            NeteaseExtension.warn("[Gateway] 未启动：gateway.accounts 为空");
            started.set(false);
            return;
        }

        int launched = launchJavaAccounts();
        if (launched == 0) {
            NeteaseExtension.warn("[Gateway] 未启动：没有可用账号");
            started.set(false);
            return;
        }

        startedAt = System.currentTimeMillis();
        webhookClient = new GatewayWebhookClient(config.webhook, MAPPER);
        httpServer = new GatewayHttpServer(config.webhook, MAPPER,
            this::roomsSnapshot, javaAccounts::size, this::statusSnapshot);
        httpServer.start();
        if (config.qqbot != null && config.qqbot.enabled) {
            qqBot = new GatewayQqBotService(config.qqbot, MAPPER, this::roomStates);
            qqBot.start();
        }
        scheduler.scheduleWithFixedDelay(this::pollRoomsSafe,
            POLL_INTERVAL_SECONDS, POLL_INTERVAL_SECONDS, TimeUnit.SECONDS);
        shutdownHook = new Thread(this::stop, "GeyserNetease-Gateway-Shutdown");
        Runtime.getRuntime().addShutdownHook(shutdownHook);

        NeteaseExtension.info("[Gateway] 已启动 | 账号=" + javaAccounts.size()
            + " | 目标=" + config.target.trim());
        logStartupSummary();
    }

    /**
     * 代理关闭或 `/geyser reload` 重启网关时调用：先对仍存活的房间广播 room_dead，
     * 并把待发送的 Webhook / QQ 队列 flush 完，再停止账号与各服务。
     */
    public void stop() {
        if (!stopped.compareAndSet(false, true)) return;
        if (shutdownHook != null) {
            try { Runtime.getRuntime().removeShutdownHook(shutdownHook); } catch (Throwable ignored) { }
            shutdownHook = null;
        }
        try {
            scheduler.shutdownNow();
            scheduler.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        broadcastShutdownRooms();
        for (JavaGatewayAccount account : javaAccounts.values()) {
            account.stop();
        }
        // 先把关闭公告发完，再停 Webhook / QQ 机器人，否则排队的 room_dead 会被 shutdownNow 丢掉。
        if (webhookClient != null) {
            webhookClient.flush(5_000L);
            webhookClient.close();
            webhookClient = null;
        }
        if (qqBot != null) {
            qqBot.flush(8_000L);
            qqBot.stop();
            qqBot = null;
        }
        if (httpServer != null) {
            httpServer.stop();
            httpServer = null;
        }
        if (started.get()) {
            NeteaseExtension.gatewayDebug("[GeyserNetease] 内嵌网关已停止");
        }
    }

    /**
     * 代理关闭 / `/geyser reload` 时：对当前仍存活的所有账号广播一次 room_dead（Webhook + QQ 群），
     * 并把内存快照和 room.json 标记为已关闭。登录/凭据失败重试中的账号没有有效房间，不广播。
     */
    private void broadcastShutdownRooms() {
        for (JavaGatewayAccount account : javaAccounts.values()) {
            GatewayRoomState snap = account.snapshotState();
            if (snap.roomId() <= 0) continue;
            GatewayRoomState dead = new GatewayRoomState(snap.account(), 0, snap.roomName(), snap.target(),
                snap.hostNetherId(), "dead", snap.recreations(), Instant.now().toString());
            // 关闭通知保留原房间号（Webhook/QQ 消息中可显示玩家应离开的房间号）；HTTP 状态里仍标记为 dead/0。
            GatewayRoomState closed = new GatewayRoomState(snap.account(), snap.roomId(), snap.roomName(), snap.target(),
                snap.hostNetherId(), "dead", snap.recreations(), dead.updatedAt());
            rooms.put(account.id, dead);
            lastEvents.put(account.id, GatewayRoomEvent.ROOM_CLOSED.key());
            NeteaseExtension.info("[Gateway] " + account.id + " 房间已关闭 | room_id=" + snap.roomId());
            if (webhookClient != null) {
                webhookClient.push(account.id, account.account.webhookUrl, closed, GatewayRoomEvent.ROOM_CLOSED.key());
            }
            if (qqBot != null) {
                qqBot.onRoomEvent(GatewayRoomEvent.ROOM_CLOSED, closed, snap);
            }
        }
    }

    private void logStartupSummary() {
        StringBuilder accountSummary = new StringBuilder();
        for (JavaGatewayAccount account : javaAccounts.values()) {
            if (accountSummary.length() > 0) accountSummary.append(", ");
            accountSummary.append(account.id).append("(mode=")
                .append(account.account.loginMode == null || account.account.loginMode.isBlank()
                    ? "4399" : account.account.loginMode)
                .append(", capacity=").append(account.account.capacity)
                .append(", keepalive=").append(account.account.keepaliveSeconds)
                .append(", loginFailLimit=").append(account.account.loginFailureLimit <= 0 ? 8 : account.account.loginFailureLimit)
                .append(", retry=").append(account.account.loginRetryBaseSeconds)
                .append("/").append(account.account.loginRetryMaxSeconds).append(")");
        }
        String effectiveServer = config.serverAddress == null || config.serverAddress.isBlank()
            ? config.target.trim() : config.serverAddress.trim();
        String effectiveTransfer = config.transferAddress == null || config.transferAddress.isBlank()
            ? config.target.trim() : config.transferAddress.trim();
        NeteaseExtension.gatewayDebug("[GeyserNetease] 网关配置摘要: build=" + NeteaseExtension.BUILD_TAG
            + " engine=java"
            + " target=" + config.target.trim()
            + " serverAddress=" + effectiveServer
            + " transfer=" + effectiveTransfer + ":" + config.transferPort
            + " webhook=" + (config.webhook != null && config.webhook.url != null
                && !config.webhook.url.isBlank() ? "enabled" : "disabled")
            + " httpPort=" + (config.webhook == null ? 0 : config.webhook.httpPort)
            + " qqbot=" + (config.qqbot != null && config.qqbot.enabled
                ? "enabled(appId=" + config.qqbot.appId + ", groups="
                    + (config.qqbot.groupOpenids == null ? 0 : config.qqbot.groupOpenids.size())
                    + ", announce=" + config.qqbot.announce
                    + ", replyOnMention=" + config.qqbot.replyOnMention + ")"
                : "disabled")
            + " debug=" + config.debug + " accounts=[" + accountSummary + "]");
    }

    private String validateGlobalConfig() {
        if (!config.acceptEula) {
            return "gateway.accept-eula 不是 true，拒绝启动内嵌网关。请阅读 "
                + "https://eula.redstone.xin/neteasegateway 后在扩展 config.yml 中设置 gateway.accept-eula: true。";
        }
        if (config.target == null || config.target.isBlank()) {
            return "gateway.target 为空，无法启动内嵌网关（请填写玩家 Transfer 目标 host:port）";
        }
        return null;
    }

    private int launchJavaAccounts() {
        int launched = 0;
        for (GatewayAccountConfig account : config.accounts) {
            if (account == null || !account.enabled) continue;
            String id = sanitizeId(account.id);
            if (id.isEmpty()) {
                NeteaseExtension.warn("[Gateway] 跳过空账号 id");
                continue;
            }
            if (javaAccounts.containsKey(id)) {
                NeteaseExtension.warn("[Gateway] 跳过重复账号 id: " + id);
                continue;
            }
            String invalid = validateAccount(account);
            if (invalid != null) {
                NeteaseExtension.warn("[Gateway] 账号 " + id + " 配置无效: " + invalid);
                continue;
            }
            JavaGatewayAccount runtime = new JavaGatewayAccount(
                id, account, config, baseDir.resolve("accounts").resolve(id));
            javaAccounts.put(id, runtime);
            try {
                runtime.start();
                launched++;
            } catch (Throwable t) {
                javaAccounts.remove(id);
                NeteaseExtension.error("[Gateway] 账号 " + id + " 启动失败", t);
            }
        }
        return launched;
    }

    private String validateAccount(GatewayAccountConfig account) {
        String mode = account.loginMode == null ? "" : account.loginMode.trim().toLowerCase();
        if (mode.isEmpty()) mode = "4399";
        boolean sauth = mode.equals("sauth") || mode.equals("sauth_json") || mode.equals("net-sauth");
        boolean sms = mode.equals("netease-sms") || mode.equals("netease_sms") || mode.equals("sms")
            || mode.equals("net-sms");
        if (sauth) {
            return account.sauth == null || account.sauth.isBlank() ? "sauth 为空" : null;
        }
        if (account.username == null || account.username.isBlank()) {
            return "缺少 username";
        }
        if (!sms && (account.password == null || account.password.isBlank())) {
            return "缺少 password";
        }
        return null;
    }

    private void pollRoomsSafe() {
        try {
            for (JavaGatewayAccount account : javaAccounts.values()) {
                pollRoom(account.id, account.account.webhookUrl, account.roomFile());
            }
        } catch (Throwable t) {
            NeteaseExtension.gatewayDebug("[Gateway] 轮询失败: " + t);
        }
    }

    private void pollRoom(String id, String webhookUrl, Path roomFile) {
        if (!Files.isRegularFile(roomFile)) return;
        JsonNode node;
        try {
            node = MAPPER.readTree(Files.readString(roomFile, StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            return;
        }
        GatewayRoomState state = GatewayRoomState.from(id, node, config.target);
        GatewayRoomState previous = rooms.get(id);
        if (previous != null && previous.sameVisibleState(state)) return;
        rooms.put(id, state);

        GatewayRoomEvent event = classifyEvent(previous, state);
        String previousEvent = lastEvents.put(id, event.key());
        boolean repeatedFailure = (event == GatewayRoomEvent.ROOM_DEAD || event == GatewayRoomEvent.ACCOUNT_ERROR)
            && event.key().equals(previousEvent);
        if (repeatedFailure) {
            // 登录/建房重试会反复写 room.json；同类失败事件只记录首次，不重复推送/刷日志。
            NeteaseExtension.gatewayDebug("[Gateway] " + id + " 忽略重复事件 " + event.key()
                + " | status=" + state.status());
            return;
        }
        switch (event) {
            case ROOM_ALIVE, ROOM_CHANGED, ROOM_RECOVERED, ROOM_RECREATED ->
                NeteaseExtension.info("[Gateway] " + id + " " + event.label() + " | room_id=" + state.roomId());
            case ROOM_DEAD -> NeteaseExtension.warn("[Gateway] " + id + " 房间失效 | room_id=" + state.roomId());
            case ACCOUNT_ERROR -> NeteaseExtension.warn("[Gateway] " + id + " 账号异常（不广播）");
            default -> NeteaseExtension.gatewayDebug("[Gateway] " + id + " " + event.key()
                + " | room_id=" + state.roomId() + " | status=" + state.status());
        }
        if (webhookClient != null) {
            webhookClient.push(id, webhookUrl, state, event.key());
        }
        if (qqBot != null) {
            // 启动时第一次读到的历史 room_dead 不广播（不是本次运行发生的失效）。
            if (!(previous == null && event == GatewayRoomEvent.ROOM_DEAD)) {
                qqBot.onRoomEvent(event, state, previous);
            }
        }
    }

    static GatewayRoomEvent classifyEvent(GatewayRoomState previous, GatewayRoomState current) {
        if ("login_failed".equalsIgnoreCase(current.status())
            || "account_error".equalsIgnoreCase(current.status())) {
            return GatewayRoomEvent.ACCOUNT_ERROR;
        }
        if ("dead".equalsIgnoreCase(current.status()) || current.roomId() == 0) {
            return GatewayRoomEvent.ROOM_DEAD;
        }
        if (previous == null) {
            return GatewayRoomEvent.ROOM_ALIVE;
        }
        if (current.recreations() > previous.recreations()) {
            return GatewayRoomEvent.ROOM_RECREATED;
        }
        if (previous.roomId() == 0) {
            return GatewayRoomEvent.ROOM_RECOVERED;
        }
        if (previous.roomId() != current.roomId()) {
            return GatewayRoomEvent.ROOM_CHANGED;
        }
        if (!"alive".equalsIgnoreCase(previous.status()) && "alive".equalsIgnoreCase(current.status())) {
            return GatewayRoomEvent.ROOM_RECOVERED;
        }
        return GatewayRoomEvent.ROOM_UPDATE;
    }

    private Map<String, Object> statusSnapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("build", NeteaseExtension.BUILD_TAG);
        out.put("engine", "java");
        out.put("mode", "transfer-limbo");
        out.put("started_at", startedAt > 0 ? Instant.ofEpochMilli(startedAt).toString() : "");
        out.put("uptime_seconds", startedAt > 0 ? Math.max(0, (System.currentTimeMillis() - startedAt) / 1000) : 0);
        out.put("target", config.target == null ? "" : config.target.trim());
        out.put("debug", config.debug);
        out.put("webhook_enabled", config.webhook != null && config.webhook.url != null
            && !config.webhook.url.isBlank());
        out.put("http_port", config.webhook == null ? 0 : config.webhook.httpPort);
        out.put("qqbot_enabled", config.qqbot != null && config.qqbot.enabled);
        out.put("qqbot_connected", qqBot != null && qqBot.isConnected());
        out.put("qqbot", qqBot == null ? Map.of() : qqBot.diagnostics());
        List<Map<String, Object>> diagnostics = new ArrayList<>();
        for (JavaGatewayAccount account : javaAccounts.values()) {
            Map<String, Object> entry = account.diagnostics();
            GatewayRoomState room = rooms.get(account.id);
            entry.put("room_id", room == null ? 0 : room.roomId());
            entry.put("room_status", room == null ? "starting" : room.status());
            entry.put("room_updated_at", room == null ? "" : room.updatedAt());
            diagnostics.add(entry);
        }
        diagnostics.sort(Comparator.comparing(m -> String.valueOf(m.get("account"))));
        out.put("accounts", diagnostics);
        return out;
    }

    private List<Map<String, Object>> roomsSnapshot() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (JavaGatewayAccount account : javaAccounts.values()) {
            addRoomSnapshot(list, account.id, account.isAlive());
        }
        list.sort(Comparator.comparing(m -> String.valueOf(m.get("account"))));
        return list;
    }

    /** 当前房间状态快照（供 QQ 机器人 @ 回复读取）。 */
    private List<GatewayRoomState> roomStates() {
        List<GatewayRoomState> list = new ArrayList<>(rooms.values());
        list.sort(Comparator.comparing(GatewayRoomState::account));
        return list;
    }

    private void addRoomSnapshot(List<Map<String, Object>> list, String id, boolean alive) {
        GatewayRoomState state = rooms.get(id);
        if (state != null) {
            list.add(state.toMap(alive));
            return;
        }
        Map<String, Object> empty = new LinkedHashMap<>();
        empty.put("account", id);
        empty.put("room_id", 0);
        empty.put("room_name", "");
        empty.put("target", config.target);
        empty.put("host_nether_id", "");
        empty.put("status", "starting");
        empty.put("recreations", 0);
        empty.put("updated_at", "");
        empty.put("process_alive", alive);
        list.add(empty);
    }

    private static String sanitizeId(String id) {
        if (id == null) return "";
        String value = id.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        return value.isEmpty() || value.equals(".") || value.equals("..") ? "" : value;
    }
}
