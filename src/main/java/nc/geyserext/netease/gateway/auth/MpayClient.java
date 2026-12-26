/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import nc.geyserext.netease.NeteaseExtension;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * 网易 mpay 账号中台客户端（纯 Java 移植自 internal/netease）。
 *
 * <p>支持网易邮箱 + 密码、手机号 + 密码、手机号 + 短信验证码（含风控上行短信轮询），
 * 登录后组装为可提交给 x19 的 {@link SauthCookie}。</p>
 */
public final class MpayClient {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String MPAY_HOST = "https://service.mkey.163.com";
    private static final String PROJECT = "x19";
    private static final String GAME_VERSION = "c1.25.0";
    private static final String SDK_VERSION = "3.9.0";
    private static final String APP_KEY = "EEkEEXLymcNjM42yLY3Bn6AO15aGy4yq";
    private static final String CV = "c4.2.0";
    private static final String SV = "10.0.22621";
    private static final String UPDATER_CV = "c1.0.0";
    private static final String ARCH = "win_x64";
    private static final String UA = "WPFLauncher/0.0.0.0";
    private static final String SCOPE = "nickname,avatar,realname_status,mobile_bind_status,mask_related_mobile,related_login_status";
    private static final String HEX_CHARSET = "0123456789abcdef";

    public interface SmsCodeProvider {
        String getCode(SmsChallenge challenge) throws Exception;
    }

    public record SmsChallenge(String phone, boolean upstream, String content, String number, String hint) {}
    public record User(String id, String token, String nickname) {}
    public record Device(String uniqueId, String id, String key, String project, String gameVersion) {
        boolean usable(String project) {
            return id != null && !id.isBlank() && uniqueId != null && !uniqueId.isBlank()
                && key != null && !key.isBlank()
                && (this.project == null || this.project.isBlank()
                    || project == null || project.isBlank() || this.project.equals(project));
        }
    }

    public static final class MpayException extends Exception {
        final int statusCode;
        final int code;
        final String verifyUrl;
        final SmsChallenge replySms;
        final String raw;

        MpayException(int statusCode, int code, String reason, String verifyUrl,
                      SmsChallenge replySms, String raw) {
            super(format(statusCode, code, reason, verifyUrl, raw));
            this.statusCode = statusCode;
            this.code = code;
            this.verifyUrl = verifyUrl;
            this.replySms = replySms;
            this.raw = raw;
        }

        public int code() { return code; }
        public boolean isUpstreamSms() { return code == 1373; }
        public SmsChallenge replySms() { return replySms; }

        private static String format(int status, int code, String reason, String verifyUrl, String raw) {
            String msg = reason;
            if (msg == null || msg.isBlank()) {
                msg = raw == null || raw.isBlank() ? "HTTP " + status : "HTTP " + status + ": " + raw;
            }
            if (code != 0) msg = "[" + code + "] " + msg;
            if (code == 1351 && verifyUrl != null && !verifyUrl.isBlank()) {
                msg += " 验证地址: " + verifyUrl;
            }
            return "mpay: " + msg;
        }
    }

    private final HttpClient http;
    private final Path deviceCachePath;
    private final Consumer<String> notice;
    private volatile Device device;

    public MpayClient(String deviceCachePath, Consumer<String> notice) {
        this.http = HttpClient.newBuilder()
            .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(15))
            .build();
        this.deviceCachePath = resolveCachePath(deviceCachePath);
        this.notice = notice;
    }

    private static Path resolveCachePath(String configured) {
        if (configured != null && !configured.isBlank()) return Path.of(configured.trim());
        String home = System.getProperty("user.home", ".");
        return Path.of(home, ".neteasebedrockgateway", "device.json");
    }

    public SauthCookie loginByEmail(String email, String password) throws Exception {
        User user = loginEmailUser(email.trim(), password);
        return buildSauthCookie(user, ensureDevice(), SDK_VERSION);
    }

    public SauthCookie loginByPhonePassword(String phone, String password) throws Exception {
        phone = phone.trim();
        Device dev = ensureDevice();
        // 新版本 mpay 的 verify_pwd 直接返回 user（id/token）；旧版本返回 ticket 时仍兼容 finish。
        PhoneVerify verify = verifyPassword(phone, password);
        User user = verify.user() != null ? verify.user() : finishPhoneLogin(phone, verify.ticket());
        return buildSauthCookie(user, dev, SDK_VERSION);
    }

    public SauthCookie loginByPhoneSms(String phone, SmsCodeProvider provider) throws Exception {
        phone = phone.trim();
        Device dev = ensureDevice();
        PhoneVerify verify = obtainSmsVerify(phone, provider);
        User user = verify.user() != null ? verify.user() : finishPhoneLogin(phone, verify.ticket());
        return buildSauthCookie(user, dev, SDK_VERSION);
    }

    private PhoneVerify obtainSmsVerify(String phone, SmsCodeProvider provider) throws Exception {
        SmsChallenge challenge = requestSms(phone);
        if (provider == null) {
            throw new IllegalStateException(challenge.upstream()
                ? "网易要求先上行短信 (向 " + challenge.number() + " 发送 " + challenge.content() + ")，需要验证码回调"
                : "手机号短信登录需要验证码回调");
        }
        String answer = provider.getCode(challenge);
        if (!challenge.upstream()) {
            if (answer == null || answer.trim().isEmpty()) throw new IllegalStateException("短信验证码为空");
            return verifySms(phone, answer.trim(), "");
        }
        String upContent = challenge.content();
        Exception last = null;
        for (int i = 0; i < 24; i++) {
            if (i > 0) Thread.sleep(5000L);
            try {
                return verifySms(phone, "", upContent);
            } catch (Exception e) {
                last = e;
            }
        }
        throw new IllegalStateException("上行短信验证超时: "
            + (last == null ? "短信验证未完成" : last.getMessage()));
    }

    private User loginEmailUser(String email, String password) throws Exception {
        Device dev = ensureDevice();
        ObjectNode plain = MAPPER.createObjectNode();
        plain.put("username", email);
        plain.put("password", ursPasswordHash(password));
        plain.put("unique_id", dev.uniqueId());
        plain.put("password_level", passwordLevel(password));
        String params = aesEcbPkcs7Hex(MAPPER.writeValueAsBytes(plain), aesKey(dev));

        Map<String, String> v = baseParams();
        v.put("opt_fields", SCOPE);
        v.put("params", params);
        v.put("un", Base64.getEncoder().encodeToString(email.getBytes(StandardCharsets.UTF_8)));
        String path = "/mpay/games/" + PROJECT + "/devices/" + pathEscape(dev.id()) + "/users";
        return decodeUser(postForm(path, v));
    }

    private Device ensureDevice() throws Exception {
        Device local = device;
        if (local != null && local.usable(PROJECT)) return local;
        Device cached = loadCache();
        if (cached != null && cached.usable(PROJECT)) {
            device = cached;
            return cached;
        }
        notice("正在向网易注册设备指纹 ...");
        Device registered = registerDevice();
        device = registered;
        notice("设备注册成功: " + registered.id());
        saveCache(registered);
        return registered;
    }

    private Device registerDevice() throws Exception {
        String uniqueId = X19Crypto.randomString(32, HEX_CHARSET);
        Map<String, String> v = baseParams();
        v.put("unique_id", uniqueId);
        v.put("brand", "Microsoft");
        v.put("device_model", "pc_mode");
        v.put("device_name", "Desktop-" + X19Crypto.randomString(6, X19Crypto.HEX_CHARSET));
        v.put("device_type", "Computer");
        v.put("init_urs_device", "0");
        v.put("mac", randomMac());
        v.put("resolution", "1920x1080");
        v.put("system_name", "windows");
        v.put("system_version", SV);
        byte[] body = postForm("/mpay/games/" + PROJECT + "/devices", v);
        JsonNode root = MAPPER.readTree(body);
        JsonNode dev = root.path("device");
        String id = dev.path("id").asText("");
        String key = dev.path("key").asText("");
        if (id.isBlank()) throw new IllegalStateException("设备注册失败: 响应中没有 device.id");
        return new Device(uniqueId, id, key, PROJECT, GAME_VERSION);
    }

    private SmsChallenge requestSms(String phone) throws Exception {
        Device dev = ensureDevice();
        Map<String, String> v = baseParams();
        v.put("device_id", dev.id());
        v.put("mobile", phone);
        try {
            byte[] body = postForm("/mpay/api/users/login/mobile/get_sms", v);
            JsonNode root = MAPPER.readTree(body);
            return new SmsChallenge(phone, false, "", "", root.path("guide_text").asText(""));
        } catch (MpayException e) {
            if (e.isUpstreamSms() && e.replySms() != null) {
                SmsChallenge reply = e.replySms();
                notice("网易要求先上行短信: 发送 \"" + reply.content() + "\" 到 " + reply.number());
                return new SmsChallenge(phone, true, reply.content(), reply.number(), reply.hint());
            }
            throw e;
        }
    }

    private PhoneVerify verifySms(String phone, String code, String upContent) throws Exception {
        Device dev = ensureDevice();
        Map<String, String> v = baseParams();
        v.put("device_id", dev.id());
        v.put("mobile", phone);
        v.put("smscode", code == null ? "" : code);
        v.put("up_content", upContent == null ? "" : upContent);
        return parsePhoneVerify(postForm("/mpay/api/users/login/mobile/verify_sms", v));
    }

    private PhoneVerify verifyPassword(String phone, String password) throws Exception {
        Device dev = ensureDevice();
        long now = System.currentTimeMillis();
        Map<String, String> v = baseParams();
        v.put("device_id", dev.id());
        v.put("login_for", "1");
        v.put("mcount_transaction_id", "3");
        v.put("mobile", phone);
        v.put("opt_fields", SCOPE);
        v.put("password", ursPasswordHash(password));
        v.put("up_content", "");
        v.put("transid", dev.uniqueId() + "_" + now + "_100022997");
        v.put("uni_transaction_id", dev.uniqueId() + "_" + now + "_100023001");
        v.put("urs_udid", dev.uniqueId());
        String path = "/mpay/api/users/login/mobile/verify_pwd?un="
            + queryEscape(Base64.getEncoder().encodeToString(phone.getBytes(StandardCharsets.UTF_8)));
        return parsePhoneVerify(postForm(path, v));
    }

    private User finishPhoneLogin(String phone, String ticket) throws Exception {
        Device dev = ensureDevice();
        Map<String, String> v = baseParams();
        v.put("device_id", dev.id());
        v.put("opt_fields", SCOPE);
        v.put("ticket", ticket);
        String path = "/mpay/api/users/login/mobile/finish?un="
            + queryEscape(Base64.getEncoder().encodeToString(phone.getBytes(StandardCharsets.UTF_8)));
        return decodeUser(postForm(path, v));
    }

    record PhoneVerify(String ticket, User user) {}

    /**
     * 解析手机号验证响应：旧版返回 ticket（再调 finish），新版补丁 verify_pwd 直接返回 user。
     */
    private PhoneVerify parsePhoneVerify(byte[] body) throws Exception {
        return parsePhoneVerifyJson(body);
    }

    static PhoneVerify parsePhoneVerifyJson(byte[] body) throws Exception {
        JsonNode root = MAPPER.readTree(body);
        String ticket = root.path("ticket").asText("");
        if (!ticket.isBlank()) return new PhoneVerify(ticket, null);
        try {
            return new PhoneVerify("", decodeUserJson(body));
        } catch (Exception ignored) {
        }
        String hint = root.path("guide_text").asText("");
        if (hint.isBlank()) hint = truncate(new String(body, StandardCharsets.UTF_8), 256);
        throw new IllegalStateException("mpay 未返回 ticket: " + hint);
    }

    private User decodeUser(byte[] body) throws Exception {
        return decodeUserJson(body);
    }

    /** 解析 mpay 的 user 响应；兼容新版 verify_pwd 直接返回 user 的字段形态。 */
    static User decodeUserJson(byte[] body) throws Exception {
        JsonNode root = MAPPER.readTree(body);
        JsonNode user = root.path("user");
        if (!user.isObject()) user = root;
        String id = firstText(user.path("id"), user.path("user_id"), user.path("uid"), user.path("sdkuid"));
        String token = firstText(user.path("token"), user.path("sessionid"), user.path("session_id"),
            user.path("ext_access_token"));
        if (id.isBlank() || token.isBlank()) {
            throw new IllegalStateException("mpay 登录失败: 响应中没有有效的 user (fields=" + fieldNames(user) + ")");
        }
        String nickname = firstText(user.path("nickname"), user.path("display_username"), user.path("name"));
        return new User(id, token, nickname);
    }

    private static String firstText(JsonNode... nodes) {
        for (JsonNode node : nodes) {
            if (node != null && !node.isMissingNode() && !node.isNull()) {
                String text = node.asText("");
                if (!text.isBlank()) return text;
            }
        }
        return "";
    }

    private static String fieldNames(JsonNode node) {
        if (node == null || !node.isObject()) return "[]";
        StringBuilder sb = new StringBuilder("[");
        var it = node.fieldNames();
        int count = 0;
        while (it.hasNext() && count < 32) {
            if (count++ > 0) sb.append(',');
            sb.append(it.next());
        }
        return sb.append(']').toString();
    }

    /** URS 密码摘要：hex(MD5(GBK(密码)))；纯 ASCII 与 UTF-8 结果一致。 */
    public static String ursPasswordHash(String password) {
        byte[] bytes;
        try {
            bytes = password.getBytes(Charset.forName("GBK"));
        } catch (Throwable t) {
            bytes = password.getBytes(StandardCharsets.UTF_8);
        }
        return X19Crypto.md5Hex(bytes);
    }

    /** 密码强度等级（0~3），与 URS 客户端 password_level 语义一致。 */
    public static int passwordLevel(String password) {
        int len = password == null ? 0 : password.codePointCount(0, password.length());
        if (len == 0) return 0;
        boolean hasAlpha = false, hasDigit = false, allAlpha = true, allDigit = true, allSpecial = true;
        boolean hasNonAlnum = false, hasNonDigit = false;
        for (int i = 0; i < password.length(); ) {
            int cp = password.codePointAt(i);
            i += Character.charCount(cp);
            boolean alpha = (cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z');
            boolean digit = cp >= '0' && cp <= '9';
            boolean asciiAlnum = alpha || digit;
            hasAlpha |= alpha;
            hasDigit |= digit;
            allAlpha &= alpha;
            allDigit &= digit;
            allSpecial &= !asciiAlnum;
            hasNonAlnum |= !asciiAlnum;
            hasNonDigit |= !digit;
        }
        if (len < 6) return 1;
        if ((allAlpha && len < 8) || allDigit || allSpecial) return 1;
        if (allAlpha) return 2;
        if (hasAlpha && hasNonAlnum && len < 8) return 2;
        if (hasDigit && hasNonDigit && len < 8) return 2;
        if ((hasAlpha && hasNonAlnum && len >= 8) || (hasDigit && hasNonDigit && len >= 8)) return 3;
        return 0;
    }

    private Map<String, String> baseParams() {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("app_channel", "netease");
        v.put("app_mode", "2");
        v.put("app_type", "games");
        v.put("arch", ARCH);
        v.put("cv", CV);
        v.put("mcount_app_key", APP_KEY);
        v.put("mcount_transaction_id", "0");
        v.put("process_id", "1000");
        v.put("sv", SV);
        v.put("updater_cv", UPDATER_CV);
        v.put("game_id", PROJECT);
        v.put("gv", GAME_VERSION);
        return v;
    }

    private byte[] postForm(String path, Map<String, String> values) throws Exception {
        String url = MPAY_HOST + path;
        String body = encodeForm(values);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("User-Agent", UA)
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build();
        HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        int status = resp.statusCode();
        byte[] bytes = resp.body();
        if (status < 200 || status > 299) {
            throw parseError(status, bytes);
        }
        return bytes;
    }

    private static MpayException parseError(int status, byte[] body) {
        String raw = truncate(new String(body, StandardCharsets.UTF_8).trim(), 512);
        int code = 0;
        String reason = "";
        String verifyUrl = "";
        SmsChallenge replySms = null;
        try {
            JsonNode root = MAPPER.readTree(body);
            code = (int) X19Client.asLong(root.path("code"));
            reason = root.path("reason").asText("");
            if (reason.isBlank()) reason = root.path("message").asText("");
            verifyUrl = root.path("verify_url").asText("");
            JsonNode reply = root.path("reply_sms");
            if (reply.isObject()) {
                replySms = new SmsChallenge("", true, reply.path("content").asText(""),
                    reply.path("number").asText(""), reason);
            }
        } catch (Throwable ignored) {
        }
        return new MpayException(status, code, reason, verifyUrl, replySms, raw);
    }

    public static SauthCookie buildSauthCookie(User user, Device device, String sdkVersion) {
        if (sdkVersion == null || sdkVersion.isBlank()) sdkVersion = SDK_VERSION;
        SauthCookie c = new SauthCookie();
        c.set("aim_info", "{\"aim\":\"127.0.0.1\",\"country\":\"CN\",\"tz\":\"+0800\",\"tzid\":\"\"}");
        c.set("realname", "{\"realname_type\":2}");
        c.set("gameid", "x19");
        c.set("app_channel", "netease");
        c.set("login_channel", "netease");
        c.set("platform", "pc");
        c.set("sdk_version", sdkVersion);
        c.set("sdkuid", user.id());
        c.set("sessionid", user.token());
        c.set("timestamp", "null");
        c.set("userid", "null");
        c.set("udid", X19Crypto.randomString(16, X19Crypto.HEX_CHARSET));
        c.set("deviceid", device == null ? "" : device.id());
        c.set("client_login_sn", X19Crypto.randomString(16, X19Crypto.HEX_CHARSET));
        return c;
    }

    private byte[] aesKey(Device dev) {
        String key = dev.key();
        if (key == null || key.isBlank()) throw new IllegalStateException("设备 " + dev.id() + " 缺少密钥");
        try {
            byte[] raw = hexToBytes(key);
            if (raw != null && raw.length == 16) return raw;
        } catch (Throwable ignored) {
        }
        byte[] plain = key.getBytes(StandardCharsets.UTF_8);
        if (plain.length == 16) return plain;
        throw new IllegalStateException("设备密钥长度非法");
    }

    private static String aesEcbPkcs7Hex(byte[] plain, byte[] key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        byte[] out = cipher.doFinal(plain);
        return hex(out);
    }

    private static byte[] hexToBytes(String hex) {
        if (hex.length() % 2 != 0) return null;
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    private static String randomMac() {
        byte[] mac = X19Crypto.randomBytes(6);
        mac[0] = (byte) ((mac[0] & 0xfe) | 0x02);
        String digits = "0123456789ABCDEF";
        StringBuilder sb = new StringBuilder(17);
        for (int i = 0; i < mac.length; i++) {
            if (i > 0) sb.append(':');
            sb.append(digits.charAt((mac[i] >> 4) & 0xf));
            sb.append(digits.charAt(mac[i] & 0xf));
        }
        return sb.toString();
    }

    private static String encodeForm(Map<String, String> values) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : new TreeMap<>(values).entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                .append('=')
                .append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    private static String queryEscape(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String pathEscape(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    private void notice(String message) {
        if (notice != null) {
            try {
                notice.accept(message);
            } catch (Throwable ignored) {
            }
        }
    }

    private Device loadCache() {
        try {
            if (!Files.isRegularFile(deviceCachePath)) return null;
            JsonNode root = MAPPER.readTree(Files.readString(deviceCachePath, StandardCharsets.UTF_8));
            String uniqueId = root.path("unique_id").asText("");
            String id = root.path("id").asText("");
            String key = root.path("key").asText("");
            String project = root.path("project").asText("");
            String gameVersion = root.path("game_version").asText("");
            if (id.isBlank() || uniqueId.isBlank() || key.isBlank()) return null;
            return new Device(uniqueId, id, key, project, gameVersion);
        } catch (Throwable t) {
            return null;
        }
    }

    private void saveCache(Device dev) {
        try {
            Path parent = deviceCachePath.getParent();
            if (parent != null) Files.createDirectories(parent);
            ObjectNode node = MAPPER.createObjectNode();
            node.put("unique_id", dev.uniqueId());
            node.put("id", dev.id());
            node.put("key", dev.key());
            node.put("project", dev.project());
            node.put("game_version", dev.gameVersion());
            Files.writeString(deviceCachePath,
                MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n",
                StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(deviceCachePath, PosixFilePermissions.fromString("rw-------"));
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            notice("警告: 保存设备缓存失败（下次登录会重新注册设备）: " + t.getMessage());
        }
    }
}
