/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import nc.geyserext.netease.NeteaseExtension;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;

/**
 * 网易 x19 登录认证客户端（uni_sauth → login-otp → authentication-otp）。
 */
public final class X19Client {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CORE_BASE = "https://x19obtcore.nie.netease.com:8443";
    private static final String UNI_SAUTH = "https://mgbsdk.matrix.netease.com/x19/sdk/uni_sauth";
    private static final String PATCH_LIST = "https://x19.update.netease.com/pl/x19_java_patchlist";
    private static final String USER_AGENT = "WPFLauncher/0.0.0.0";

    private final HttpClient http;

    public X19Client() {
        this.http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    public record LoginOtp(long otp, String otpToken, long aid) {}
    public record AuthEntity(long entityId, String token) {}
    public record LatestInfo(String version, String url, String md5) {}

    public AuthEntity authenticate(SauthCookie cookie) throws Exception {
        if (cookie == null) throw new IllegalArgumentException("缺少 sauth 登录态");
        try {
            uniCookie(cookie);
        } catch (Throwable t) {
            NeteaseExtension.gatewayDebug("[JavaAuth] uni_sauth 上报失败（继续）: " + t.getMessage());
        }
        LoginOtp otp = loginOtp(cookie);
        NeteaseExtension.gatewayDebug("[JavaAuth] login-otp 成功 aid=" + otp.aid()
            + " otpTokenLen=" + (otp.otpToken() == null ? 0 : otp.otpToken().length()));
        LatestInfo latest = fetchLatestVersion();
        NeteaseExtension.gatewayDebug("[JavaAuth] 启动器最新版本=" + latest.version());
        AuthEntity entity = authentication(cookie, otp, latest.version());
        if (entity.entityId() == 0) throw new IllegalStateException("authentication 返回的 entity_id 为空");
        return entity;
    }

    public void uniCookie(SauthCookie cookie) throws Exception {
        HttpResponse<byte[]> resp = post(UNI_SAUTH, cookie.rawJson().getBytes(StandardCharsets.UTF_8), "application/json");
        JsonNode root = MAPPER.readTree(resp.body());
        int code = intField(root, "code", -1);
        if (code != 200) {
            throw new IllegalStateException("uni_sauth 失败: code=" + code + " msg=" + root.path("msg").asText(""));
        }
    }

    public LoginOtp loginOtp(SauthCookie cookie) throws Exception {
        HttpResponse<byte[]> resp = post(CORE_BASE + "/login-otp",
            cookie.authJson().getBytes(StandardCharsets.UTF_8), "application/json");
        JsonNode root = parseX19Response(resp.body());
        JsonNode entity = root.path("entity");
        return new LoginOtp(
            asLong(entity.path("otp")),
            entity.path("otp_token").asText(""),
            asLong(entity.path("aid")));
    }

    public LatestInfo fetchLatestVersion() throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(PATCH_LIST))
            .timeout(Duration.ofSeconds(20))
            .header("User-Agent", USER_AGENT)
            .GET()
            .build();
        HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("获取版本列表失败: HTTP " + resp.statusCode());
        }
        String text = new String(resp.body(), StandardCharsets.UTF_8).trim();
        if (text.endsWith(",")) text = text.substring(0, text.length() - 1).trim();
        String json = text.startsWith("{") ? text : "{" + text + "}";
        JsonNode root = MAPPER.readTree(json);
        String lastKey = null;
        JsonNode lastValue = null;
        Iterator<Map.Entry<String, JsonNode>> it = root.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            lastKey = e.getKey();
            lastValue = e.getValue();
        }
        if (lastKey == null || lastValue == null) throw new IllegalStateException("解析版本列表失败: 未找到版本");
        return new LatestInfo(lastKey, lastValue.path("url").asText(""), lastValue.path("md5").asText(""));
    }

    public AuthEntity authentication(SauthCookie cookie, LoginOtp otp, String latestVersion) throws Exception {
        ObjectNode env = MAPPER.createObjectNode();
        env.put("os_name", "windows");
        env.put("os_ver", "Microsoft Windows 10");
        env.put("mac_addr", "00-00-00-00-00-00");
        env.put("udid", cookie.udidValue());
        env.put("app_ver", latestVersion);
        env.put("sdk_ver", "");
        env.put("network", "");
        env.put("disk", X19Crypto.diskFromAid(otp.aid()));
        env.put("is64bit", 1);
        env.put("video_card1", "NVIDIA GeForce GTX 4060");
        env.put("video_card2", "");
        env.put("video_card3", "");
        env.put("video_card4", "");
        env.put("launcher_type", "PC_java");
        env.put("pay_channel", "netease");
        String envJson = MAPPER.writeValueAsString(env);

        ObjectNode version = MAPPER.createObjectNode();
        version.put("version", latestVersion);
        version.put("launcher_md5", "");
        version.put("updater_md5", "");

        ObjectNode body = MAPPER.createObjectNode();
        body.put("otp_token", otp.otpToken());
        body.put("otp_pwd", "");
        body.put("aid", otp.aid());
        body.put("sauth_json", cookie.sauthJson());
        body.put("sa_data", envJson);
        body.set("version", version);

        String reqJson = MAPPER.writeValueAsString(body);
        byte[] encrypted = X19Crypto.httpEncrypt(reqJson);
        HttpResponse<byte[]> resp = post(CORE_BASE + "/authentication-otp", encrypted, "application/json");
        String plain = X19Crypto.httpDecrypt(resp.body());
        JsonNode root = parseX19Response(plain.getBytes(StandardCharsets.UTF_8));
        JsonNode entity = root.path("entity");
        return new AuthEntity(asLong(entity.path("entity_id")), entity.path("token").asText(""));
    }

    private HttpResponse<byte[]> post(String url, byte[] body, String contentType) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(30))
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", contentType)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body))
            .build();
        HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() != 200) {
            String snippet = snippet(resp.body());
            throw new IllegalStateException("POST " + url + " 状态异常: " + resp.statusCode() + " body=" + snippet);
        }
        return resp;
    }

    private static JsonNode parseX19Response(byte[] body) throws Exception {
        JsonNode root = MAPPER.readTree(body);
        int code = intField(root, "code", -1);
        if (code != 0) {
            throw new IllegalStateException("x19 认证失败: code=" + code + " message=" + root.path("message").asText(""));
        }
        return root;
    }

    public static long asLong(JsonNode node) {
        if (node == null || node.isNull()) return 0;
        if (node.isNumber()) return node.asLong();
        String text = node.asText("").trim();
        if (text.isEmpty()) return 0;
        try {
            return Long.parseLong(text);
        } catch (Throwable t) {
            try {
                return (long) Double.parseDouble(text);
            } catch (Throwable ignored) {
                return 0;
            }
        }
    }

    public static int intField(JsonNode root, String name, int fallback) {
        if (root == null || !root.has(name)) return fallback;
        JsonNode node = root.get(name);
        if (node == null || node.isNull()) return fallback;
        if (node.isNumber()) return node.asInt();
        String text = node.asText("").trim();
        if (text.isEmpty()) return fallback;
        try {
            return Integer.parseInt(text);
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static String snippet(byte[] body) {
        String s = new String(body == null ? new byte[0] : body, StandardCharsets.UTF_8);
        return s.length() <= 300 ? s : s.substring(0, 300) + "...";
    }
}
