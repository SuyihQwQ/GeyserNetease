/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.config.GatewayAccountConfig;
import nc.geyserext.netease.config.NeteaseGatewayConfig;
import nc.geyserext.netease.gateway.auth.G79Client;
import nc.geyserext.netease.gateway.auth.I4399Client;
import nc.geyserext.netease.gateway.auth.MpayClient;
import nc.geyserext.netease.gateway.auth.RoomCredentials;
import nc.geyserext.netease.gateway.auth.SauthCookie;
import nc.geyserext.netease.gateway.auth.X19Client;
import nc.geyserext.netease.gateway.protocol.JavaLimboServer;
import nc.geyserext.netease.gateway.protocol.NetEaseNetherNetSignaling;
import nc.geyserext.netease.gateway.tan.TanClient;
import nc.geyserext.netease.gateway.tan.TanCodec;
import nc.geyserext.netease.gateway.tan.TanPackets;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 纯 Java 网关账号运行时（Phase 2，实验性）。
 *
 * <p>流程：sauth → x19 认证 → g79 凭据 → Tan RakNet 登录/开房 →
 * 纯 Java NetherNet 信令 + limbo 监听 → TanNewGuestResponse 上报 TanNotifyServerReady。
 * 房间信息写入与 Go 网关一致的 {@code room.json}，复用插件侧的 Webhook 与 HTTP 查询。</p>
 */
final class JavaGatewayAccount {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String DEFAULT_ROOM_NAME = "来和我一起玩吧！";
    private static final String DEFAULT_LEVEL_ID = "r6YhQdny6LU=";
    private static final String DEFAULT_VERSION = "1.21.130.0";
    private static final SecureRandom RANDOM = new SecureRandom();

    final String id;
    final GatewayAccountConfig account;
    private final NeteaseGatewayConfig global;
    private final Path dir;
    private final Path roomFile;
    private final AtomicBoolean stopped = new AtomicBoolean();

    private volatile Thread thread;
    private volatile boolean alive;
    private volatile long startedAt;
    private volatile long nextRestartAt;
    private volatile int restarts;
    private volatile String lastError = "";
    private volatile long roomId;
    private volatile String netherId = "";
    private volatile int recreations;
    private volatile int credFails;
    private volatile int consecutiveLoginFailures;
    private volatile boolean disabled;
    private volatile String disabledReason = "";
    private volatile long roomCreatedAt;

    private volatile JavaLimboServer limbo;
    private volatile TanClient tan;
    private volatile G79Client g79;
    private volatile RoomCredentials credentials;

    JavaGatewayAccount(String id, GatewayAccountConfig account, NeteaseGatewayConfig global, Path dir) {
        this.id = id;
        this.account = account;
        this.global = global;
        this.dir = dir;
        this.roomFile = dir.resolve("room.json");
    }

    Path roomFile() {
        return roomFile;
    }

    boolean isAlive() {
        return alive && !stopped.get();
    }

    long nextRestartAt() {
        return nextRestartAt;
    }

    void markRestart() {
        restarts++;
    }

    Map<String, Object> diagnostics() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", id);
        out.put("engine", "java");
        out.put("pid", -1);
        out.put("alive", isAlive());
        out.put("restarts", restarts);
        out.put("started_at", startedAt > 0 ? Instant.ofEpochMilli(startedAt).toString() : "");
        out.put("next_restart_at", nextRestartAt > 0 ? Instant.ofEpochMilli(nextRestartAt).toString() : "");
        out.put("last_exit_code", null);
        out.put("last_exit_at", "");
        out.put("last_error", lastError == null ? "" : lastError);
        out.put("room_id", roomId);
        out.put("host_nether_id", netherId);
        out.put("recreations", recreations);
        out.put("disabled", disabled);
        out.put("disabled_reason", disabledReason == null ? "" : disabledReason);
        out.put("login_failures", consecutiveLoginFailures);
        out.put("login_failure_limit", account.loginFailureLimit <= 0 ? 8 : account.loginFailureLimit);
        out.put("login_retry_base_seconds", account.loginRetryBaseSeconds);
        out.put("login_retry_max_seconds", account.loginRetryMaxSeconds);
        return out;
    }

    boolean isDisabled() {
        return disabled;
    }

    /** 当前账号房间快照；代理关闭时用于生成 room_dead 广播。 */
    GatewayRoomState snapshotState() {
        long rid = roomId;
        return new GatewayRoomState(id, rid, DEFAULT_ROOM_NAME,
            global.target == null ? "" : global.target.trim(), netherId,
            rid > 0 ? "alive" : "dead", recreations, Instant.now().toString());
    }

    void start() {
        if (thread != null && thread.isAlive()) return;
        stopped.set(false);
        disabled = false;
        disabledReason = "";
        consecutiveLoginFailures = 0;
        startedAt = System.currentTimeMillis();
        alive = true;
        thread = new Thread(this::runLoop, "GeyserNetease-JavaAccount-" + id);
        thread.setDaemon(true);
        thread.start();
        NeteaseExtension.gatewayDebug("[GeyserNetease] 纯 Java 网关账号 " + id + " 已启动");
    }

    void stop() {
        if (!stopped.compareAndSet(false, true)) return;
        closeRoomResources();
        Thread t = thread;
        if (t != null) {
            t.interrupt();
            try {
                t.join(3000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        alive = false;
        NeteaseExtension.gatewayDebug("[GeyserNetease] 纯 Java 网关账号 " + id + " 已停止");
    }

    private void runLoop() {
        try {
            Files.createDirectories(dir);
            while (!stopped.get() && !disabled) {
                String stage = "登录失败";
                try {
                    if (g79 == null) {
                        stage = "登录失败";
                        login();
                    }
                    if (credentials == null) {
                        stage = "获取开房凭据失败";
                        if (!refreshCredentials()) continue;
                    }
                    stage = "房间运行失败";
                    runRoom(credentials);
                } catch (Throwable t) {
                    lastError = message(t);
                    g79 = null;
                    credentials = null;
                    closeRoomResources();
                    // 登录/凭据失败不算 room_dead（不广播 QQ），单独记为 login_failed → account_error；
                    // 只有房间运行阶段且确实存在房间时才记 room_dead。
                    if ("房间运行失败".equals(stage) && roomId > 0) {
                        persistRoom("dead");
                    } else {
                        persistRoom("login_failed");
                    }
                    if (!noteAccountFailure(stage, t)) break;
                }
            }
        } catch (Throwable t) {
            lastError = message(t);
            NeteaseExtension.error("[JavaGateway/" + id + "] 运行时异常退出", t);
        } finally {
            closeRoomResources();
            alive = false;
        }
    }

    private void login() throws Exception {
        String mode = normalizeLoginMode(account.loginMode);
        NeteaseExtension.gatewayDebug("[JavaGateway/" + id + "] 开始登录：方式=" + mode);
        SauthCookie cookie;
        switch (mode) {
            case "sauth" -> {
                if (account.sauth == null || account.sauth.isBlank()) {
                    throw new IllegalArgumentException("sauth 为空");
                }
                cookie = SauthCookie.parse(account.sauth);
                cookie.ensureDefaults("3.9.0");
            }
            case "4399" -> {
                requireField(account.username, "username");
                requireField(account.password, "password");
                cookie = new I4399Client().login(account.username.trim(), account.password);
            }
            case "netease-email" -> {
                requireField(account.username, "username");
                requireField(account.password, "password");
                String email = account.username.trim();
                if (!email.contains("@")) throw new IllegalArgumentException("网易邮箱登录需要完整邮箱地址: " + email);
                cookie = mpayClient().loginByEmail(email, account.password);
            }
            case "netease-phone" -> {
                requireField(account.username, "username");
                requireField(account.password, "password");
                String phone = account.username.trim();
                if (!isPhone(phone)) throw new IllegalArgumentException("网易手机号登录需要 11 位手机号: " + phone);
                cookie = mpayClient().loginByPhonePassword(phone, account.password);
            }
            case "netease-sms" -> {
                requireField(account.username, "username");
                String phone = account.username.trim();
                if (!isPhone(phone)) throw new IllegalArgumentException("网易短信登录需要 11 位手机号: " + phone);
                try {
                    Files.deleteIfExists(dir.resolve("smscode.txt"));
                } catch (Throwable ignored) {
                }
                cookie = mpayClient().loginByPhoneSms(phone, this::handleSmsChallenge);
            }
            default -> throw new IllegalArgumentException("未知的登录方式: " + account.loginMode);
        }
        NeteaseExtension.gatewayDebug("[JavaGateway/" + id + "] 登录态获取成功（方式=" + mode + "），开始 x19 认证 ...");
        X19Client x19 = new X19Client();
        X19Client.AuthEntity auth = x19.authenticate(cookie);
        NeteaseExtension.gatewayDebug("[JavaGateway/" + id + "] x19 认证成功：entityId=" + auth.entityId()
            + " tokenLength=" + (auth.token() == null ? 0 : auth.token().length()));
        String userId = Long.toUnsignedString(auth.entityId());
        G79Client client = new G79Client(userId, auth.token());
        String name = client.getUserDetailName();
        NeteaseExtension.gatewayDebug("[JavaGateway/" + id + "] g79 用户信息：uid=" + userId + " name=" + name);
        this.g79 = client;
        this.credentials = null;
        this.credFails = 0;
        NeteaseExtension.info("[JavaGateway/" + id + "] 登录成功 | mode=" + mode + " | uid=" + userId + " | name=" + name);
    }

    private MpayClient mpayClient() {
        String cache = account.deviceCache == null || account.deviceCache.isBlank()
            ? null : account.deviceCache.trim();
        if (cache != null) {
            Path configured = Path.of(cache).normalize();
            if (configured.isAbsolute()) {
                cache = configured.toString();
            } else {
                Path base = dir.toAbsolutePath().normalize();
                Path resolved = base.resolve(configured).normalize();
                if (!resolved.startsWith(base)) {
                    NeteaseExtension.warn("[JavaGateway/" + id + "] device-cache 越出账号目录，已忽略: " + cache);
                    cache = null;
                } else {
                    cache = resolved.toString();
                }
            }
        }
        return new MpayClient(cache, message -> {
            NeteaseExtension.info("[JavaGateway/" + id + "] [网易] " + message);
        });
    }

    private String handleSmsChallenge(MpayClient.SmsChallenge challenge) throws Exception {
        if (challenge.upstream()) {
            NeteaseExtension.info("[JavaGateway/" + id + "] [短信] 网易要求先上行短信：请用 "
                + challenge.phone() + " 向 " + challenge.number() + " 发送 \"" + challenge.content()
                + "\"，发送完成后网关会自动继续");
            return "";
        }
        NeteaseExtension.info("[JavaGateway/" + id + "] [短信] 验证码已发往 " + challenge.phone()
            + "，请在该账号目录写入 smscode.txt（内容为验证码）");
        Path file = dir.resolve("smscode.txt");
        long deadline = System.currentTimeMillis() + 10 * 60_000L;
        while (!stopped.get()) {
            try {
                if (Files.isRegularFile(file)) {
                    String code = Files.readString(file, StandardCharsets.UTF_8).trim();
                    Files.deleteIfExists(file);
                    if (!code.isEmpty()) {
                        NeteaseExtension.info("[JavaGateway/" + id + "] [短信] 已收到验证码，继续登录 ...");
                        return code;
                    }
                }
            } catch (Throwable ignored) {
            }
            if (System.currentTimeMillis() > deadline) {
                throw new IllegalStateException("等待输入验证码超时（10 分钟）");
            }
            Thread.sleep(1000L);
        }
        throw new IllegalStateException("网关已停止，取消等待短信验证码");
    }

    private static String normalizeLoginMode(String raw) {
        String mode = raw == null ? "" : raw.trim().toLowerCase().replace(" ", "");
        if (mode.isEmpty()) return "4399";
        return switch (mode) {
            case "4399", "net" -> "4399";
            case "netease-email", "netease_email", "email", "wy-email", "net-email" -> "netease-email";
            case "netease-phone", "netease_phone", "phone", "mobile", "net-phone" -> "netease-phone";
            case "netease-sms", "netease_sms", "sms", "net-sms" -> "netease-sms";
            case "sauth", "sauth_json", "net-sauth" -> "sauth";
            default -> throw new IllegalArgumentException("未知的登录方式: " + raw);
        };
    }

    private static boolean isPhone(String value) {
        return value != null && value.matches("^1\\d{10}$");
    }

    private static void requireField(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("缺少 " + name);
    }

    private boolean refreshCredentials() {
        try {
            RoomCredentials cred = g79.createRoomCredentials();
            credentials = cred;
            credFails = 0;
            lastError = "";
            NeteaseExtension.gatewayDebug("[JavaGateway/" + id + "] 凭据就绪 raknet="
                + cred.raknetServerAddress() + " signaling=" + cred.signalingServerAddress());
            return true;
        } catch (Throwable t) {
            lastError = message(t);
            credFails++;
            if (credFails >= 3) {
                g79 = null;
                credFails = 0;
                NeteaseExtension.warn("[JavaGateway/" + id + "] 连续获取凭据失败，重新登录");
            }
            credentials = null;
            return noteAccountFailure("获取开房凭据失败", t);
        }
    }

    /**
     * 记录一次登录/凭据失败。连续失败达到账号配置的 login-failure-limit 时关闭该账号并报错；
     * 否则按 login-retry-base-seconds 起的指数退避等待后重试。
     *
     * @return true 表示可继续重试；false 表示达到阈值，账号已关闭，调用方应退出循环
     */
    private boolean noteAccountFailure(String stage, Throwable cause) {
        int limit = account.loginFailureLimit <= 0 ? 8 : account.loginFailureLimit;
        int failures = ++consecutiveLoginFailures;
        lastError = message(cause);
        if (failures >= limit) {
            disabled = true;
            disabledReason = stage + " 连续 " + failures + " 次: " + lastError;
            NeteaseExtension.error("[JavaGateway/" + id + "] " + stage + " " + failures + "/" + limit
                + "，已停用账号: " + lastError);
            return false;
        }
        long delayMs = retryDelayMs(failures);
        NeteaseExtension.warn("[JavaGateway/" + id + "] " + stage + " " + failures + "/" + limit
            + "： " + lastError + "（" + (delayMs / 1000L) + " 秒后重试）");
        sleepQuietly(delayMs);
        return true;
    }

    private long retryDelayMs(int failures) {
        long base = Math.max(1, account.loginRetryBaseSeconds) * 1000L;
        long cap = Math.max(base, (account.loginRetryMaxSeconds <= 0 ? 300 : account.loginRetryMaxSeconds) * 1000L);
        long delay = base;
        for (int i = 1; i < failures && delay < cap; i++) {
            delay = Math.min(cap, delay * 2);
        }
        return Math.min(cap, delay);
    }

    private void runRoom(RoomCredentials cred) throws Exception {
        long hostNetherId = nextNetherId();
        netherId = Long.toUnsignedString(hostNetherId);
        String target = global.target == null ? "" : global.target.trim();
        String reportAddress = (global.serverAddress == null || global.serverAddress.isBlank()
            ? target : global.serverAddress.trim()).replace(':', '|');

        TanClient client = new TanClient(cred.raknetServerAddress());
        this.tan = client;
        client.connect();
        client.login(cred, cred.userUniqueId(), cred.userPlayerName());

        // 网易端无法正常修改房间名称，固定使用客户端内置标题。
        String roomName = DEFAULT_ROOM_NAME;
        int capacity = account.capacity <= 0 ? 8 : account.capacity;
        String levelId = blankTo(account.levelId, DEFAULT_LEVEL_ID);
        String version = blankTo(account.versionString, DEFAULT_VERSION);
        int protocolId = account.protocolId <= 0 ? 43 : account.protocolId;
        TanCodec.RoomTips tips = new TanCodec.RoomTips(levelId, account.gameType, "test",
            (short) 0, protocolId, version);
        TanPackets.CreateRoomRequest request = new TanPackets.CreateRoomRequest(
            capacity, 0, roomName, tips, 0, false, 0, 0,
            account.roomPassword == null ? "" : account.roomPassword,
            "来和我一起玩吧！", account.mapId, true, 3, 3,
            netherId, reportAddress);

        long createdRoomId = client.createRoom(request);
        this.roomId = createdRoomId;
        this.roomCreatedAt = System.currentTimeMillis();
        NeteaseExtension.info("[JavaGateway/" + id + "] 房间创建成功 | room_id=" + createdRoomId
            + " | target=" + target);
        consecutiveLoginFailures = 0;
        disabledReason = "";
        persistRoom("alive");

        NetEaseNetherNetSignaling signaling = new NetEaseNetherNetSignaling(
            hostNetherId, cred.userUniqueId(), cred.signalingServerAddress(),
            cred.signalingSeed(), cred.signalingTicket());
        List<String> roomBackendAttempts = List.of();
        if (account.backendRouting != null && account.backendRouting.enabled
                && account.backendRouting.attempts != null) {
            roomBackendAttempts = account.backendRouting.attempts.stream()
                .filter(a -> a != null && !a.isBlank()).map(String::trim).distinct().toList();
        }
        if (!roomBackendAttempts.isEmpty()) {
            NeteaseExtension.info("[JavaGateway/" + id + "] 房间 Velocity 后端尝试列表: " + roomBackendAttempts);
        }
        JavaLimboServer server = new JavaLimboServer(signaling, target,
            global.transferAddress, global.transferPort, "1.21.130", roomBackendAttempts);
        this.limbo = server;
        server.start();

        final java.util.concurrent.atomic.AtomicBoolean roomEnded = new java.util.concurrent.atomic.AtomicBoolean();
        client.startReadLoop(new TanClient.Listener() {
            @Override
            public void onNewGuest(TanPackets.NewGuestResponse response) {
                NeteaseExtension.gatewayDebug("[JavaGateway/" + id + "] 收到新玩家通知（TanNewGuestResponse）");
                try {
                    client.sendNotifyServerReady(reportAddress, netherId);
                } catch (Throwable t) {
                    NeteaseExtension.warn("[JavaGateway/" + id + "] TanNotifyServerReady 发送失败: " + message(t));
                }
            }

            @Override
            public void onClosed(Throwable error) {
                roomEnded.set(true);
                NeteaseExtension.warn("[JavaGateway/" + id + "] Tan 连接关闭: " + message(error));
            }
        });

        int keepalive = account.keepaliveSeconds <= 0 ? 25 : account.keepaliveSeconds;
        long lastCheck = System.currentTimeMillis();
        int misses = 0;
        while (!stopped.get() && !roomEnded.get() && client.isActive()) {
            sleepQuietly(1000L);
            if (keepalive > 0 && System.currentTimeMillis() - lastCheck >= keepalive * 1000L) {
                lastCheck = System.currentTimeMillis();
                if (g79 != null && g79.roomExists(createdRoomId)) {
                    misses = 0;
                } else {
                    misses++;
                    if (misses >= 3) {
                        NeteaseExtension.warn("[JavaGateway/" + id + "] 房间 3 次未查到，开始重建 | room_id=" + createdRoomId);
                        roomEnded.set(true);
                    }
                }
            }
        }

        closeRoomResources();
        long oldRoom = roomId;
        roomId = 0;
        if (stopped.get()) {
            // 代理关闭 / /geyser reload 停止运行时：保留房间已关闭状态，不再安排重建。
            persistRoom("dead");
            NeteaseExtension.gatewayDebug("[JavaGateway/" + id + "] 房间 " + oldRoom + " 已随代理关闭");
            return;
        }
        recreations++;
        persistRoom("dead");
        NeteaseExtension.warn("[JavaGateway/" + id + "] 房间失效，开始重建 | room_id=" + oldRoom);
        sleepQuietly(5_000L);
    }

    private void closeRoomResources() {
        JavaLimboServer s = limbo;
        limbo = null;
        if (s != null) {
            try {
                s.stop();
            } catch (Throwable ignored) {
            }
        }
        TanClient t = tan;
        tan = null;
        if (t != null) {
            try {
                t.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private void persistRoom(String status) {
        try {
            Files.createDirectories(dir);
            Map<String, Object> rec = new LinkedHashMap<>();
            rec.put("room_id", roomId);
            rec.put("room_name", DEFAULT_ROOM_NAME);
            rec.put("target", global.target == null ? "" : global.target.trim());
            rec.put("host_nether_id", netherId);
            rec.put("status", status);
            if (roomCreatedAt > 0 && "alive".equals(status)) {
                rec.put("created_at", Instant.ofEpochMilli(roomCreatedAt).toString());
            }
            rec.put("updated_at", Instant.now().toString());
            rec.put("recreations", recreations);
            if (!"alive".equals(status)) rec.put("last_error", lastError == null ? "" : lastError);
            Files.writeString(roomFile, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(rec) + "\n",
                StandardCharsets.UTF_8);
            Path txt = dir.resolve("room.txt");
            Files.writeString(txt, roomId + "\n", StandardCharsets.UTF_8);
        } catch (Throwable t) {
            NeteaseExtension.gatewayDebug("[JavaGateway/" + id + "] 写入 room.json 失败: " + message(t));
        }
    }

    private long nextNetherId() {
        long value;
        do {
            value = RANDOM.nextLong();
        } while (value == 0);
        return value;
    }

    private void sleepQuietly(long millis) {
        long end = System.currentTimeMillis() + millis;
        while (!stopped.get() && System.currentTimeMillis() < end) {
            try {
                Thread.sleep(Math.min(500L, Math.max(1L, end - System.currentTimeMillis())));
            } catch (InterruptedException ignored) {
                if (stopped.get()) return;
            }
        }
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String message(Throwable t) {
        if (t == null) return "";
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) cur = cur.getCause();
        return cur.getMessage() == null ? cur.getClass().getSimpleName() : cur.getMessage();
    }
}
