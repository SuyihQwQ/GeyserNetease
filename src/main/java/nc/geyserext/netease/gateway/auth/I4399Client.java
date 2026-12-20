/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import nc.geyserext.netease.NeteaseExtension;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 4399 第三方 OAuth 登录客户端（纯 Java 移植自 wplauncher/i4399.go）。
 *
 * <p>流程：registerDevice（oauth.html 获取隐藏表单）→ authorize.do → loginAndAuthorize.do
 * → 跟随 GET 重定向 → 解析 code=100 的 uid/state → 生成 Cookie4399 对应的 SauthCookie。</p>
 */
public final class I4399Client {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String BASE = "https://ptlogin.4399.com";
    private static final String OAUTH_URL = "https://m.4399api.com/openapiv2/oauth.html";
    private static final String GAME_KEY = "115716";
    private static final String GAME_VERSION = "3.6.29.285648";
    private static final String BID = "com.netease.mc.m4399";
    private static final String DEFAULT_BEFORE = "<label for=\"protocol\">我已同意</label>";
    private static final Pattern INPUT_TAG = Pattern.compile("(?i)<input\\b[^>]*>");
    private static final Pattern NAME_ATTR = Pattern.compile("(?i)\\bname\\s*=\\s*\"([0-9a-zA-Z_]+)\"");
    private static final Pattern VALUE_ATTR = Pattern.compile("(?i)\\bvalue\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern LOGIN_ERR = Pattern.compile(
        "(?s)<p\\s+class=\"warning_tips\\s+global_ico\"\\s+id=\"login_err_msg\">\\s*(.*?)\\s*</p>");
    private static final Pattern CAPTCHA_ERR = Pattern.compile(
        "(?s)<p\\s+class=\"ipt_tips ipt_tips_err global_ico\"\\s+id=\"captcha1_err_msg\">\\s*(.*?)\\s*</p>");

    private final HttpClient http;
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private Map<String, String> session;

    public I4399Client() {
        this.http = HttpClient.newBuilder()
            .cookieHandler(cookies)
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(15))
            .build();
    }

    public SauthCookie login(String username, String password) throws Exception {
        NeteaseExtension.gatewayDebug("[4399] 开始登录");
        registerDevice();
        NeteaseExtension.gatewayDebug("[4399] oauth 会话已建立，开始提交账号密码");
        SauthCookie cookie = loginInternal(username, password, false);
        NeteaseExtension.gatewayDebug("[4399] OAuth 登录成功");
        return cookie;
    }

    private void registerDevice() throws Exception {
        Map<String, String> form = new TreeMap<>();
        form.put("usernames", "");
        form.put("top_bar", "1");
        form.put("state", "");
        form.put("device", "{\"GAME_KEY\":\"" + GAME_KEY + "\",\"GAME_VERSION\":\"" + GAME_VERSION
            + "\",\"BID\":\"" + BID + "\",\"DEVICE_IDENTIFIER\":\"\"}");
        HttpResponse<byte[]> resp = sendForm(OAUTH_URL, form);
        String body = new String(resp.body(), StandardCharsets.UTF_8);
        JsonNode root = MAPPER.readTree(body);
        String loginUrl = root.path("result").path("login_url").asText("");
        NeteaseExtension.gatewayDebug("[4399] oauth.html HTTP " + resp.statusCode()
            + " code=" + root.path("code").asText("") + " login_url_len=" + loginUrl.length());
        if (loginUrl.isBlank()) {
            throw new IllegalStateException("获取 login_url 失败: code=" + root.path("code").asText("")
                + " message=" + root.path("message").asText(""));
        }
        String html = getText(loginUrl, true);
        session = decodeForms(html, DEFAULT_BEFORE);
        NeteaseExtension.gatewayDebug("[4399] 登录页 html_len=" + html.length()
            + " hidden_fields=" + session.size());
        if (session.isEmpty()) throw new IllegalStateException("解析 OAuth 会话表单失败 (未找到隐藏字段)");
    }

    private SauthCookie loginInternal(String username, String password, boolean retried) throws Exception {
        if (session == null) throw new IllegalStateException("session 尚未初始化");
        boolean preFullSession = cookies.getCookieStore().get(URI.create(BASE + "/")).size() > 2;

        Map<String, String> forms1 = new LinkedHashMap<>(session);
        forms1.put("auth_action", "ORILOGIN");
        HttpResponse<byte[]> authorizeResp = sendForm(BASE + "/oauth2/authorize.do?channel=&sdk=op", new TreeMap<>(forms1));
        String html2 = new String(authorizeResp.body(), StandardCharsets.UTF_8);
        Map<String, String> forms2 = decodeForms(html2, DEFAULT_BEFORE);
        NeteaseExtension.gatewayDebug("[4399] authorize.do HTTP " + authorizeResp.statusCode()
            + " html_len=" + html2.length() + " hidden_fields=" + forms2.size()
            + " captcha=" + forms2.containsKey("captcha_id"));

        if (forms2.containsKey("captcha_id")) {
            throw new IllegalStateException("4399 需要图形验证码；插件内嵌网关暂不支持验证码回调，"
                + "请先用 4399 官方客户端/网页完成验证，或改用 netease-email / netease-phone / netease-sms / sauth");
        }
        forms2.put("username", username);
        forms2.put("password", password);

        HttpResponse<byte[]> loginResp = sendForm(
            BASE + "/oauth2/loginAndAuthorize.do?channel=&sdk=op", new TreeMap<>(forms2));
        int status = loginResp.statusCode();
        NeteaseExtension.gatewayDebug("[4399] loginAndAuthorize.do HTTP " + status
            + " body_len=" + loginResp.body().length);
        String text;
        if (status == 202) {
            throw new IllegalStateException(new String(loginResp.body(), StandardCharsets.UTF_8));
        } else if (status == 200) {
            text = new String(loginResp.body(), StandardCharsets.UTF_8);
            Matcher m = LOGIN_ERR.matcher(text);
            if (m.find()) throw new IllegalStateException(m.group(1).trim());
            m = CAPTCHA_ERR.matcher(text);
            if (m.find()) throw new IllegalStateException(m.group(1).trim());
            if (text.contains("/oauth2/setIdcardAndRealname.do")) {
                throw new IllegalStateException("4399 账号需要实名认证；插件内嵌网关暂不支持实名认证回调，"
                    + "请先在 4399 官方客户端/网页完成实名，或改用网易账号登录");
            }
            throw new IllegalStateException("4399 登录返回未知错误");
        } else if (status == 302) {
            String location = header(loginResp, "Location");
            if (location == null || location.isBlank()) throw new IllegalStateException("缺少重定向 Location");
            text = getText(URI.create(BASE + "/").resolve(location).toString(), true);
        } else {
            throw new IllegalStateException("4399 登录状态异常: HTTP " + status);
        }

        JsonNode done = MAPPER.readTree(text);
        int code = (int) X19Client.asLong(done.path("code"));
        String message = done.path("message").asText("");
        NeteaseExtension.gatewayDebug("[4399] 登录结果: code=" + code + " message=" + message);
        if ("该账号异常，无法登录".equals(message) && !preFullSession && !retried) {
            return loginInternal(username, password, true);
        }
        if (code != 100) {
            String resultText = done.has("result") && !done.get("result").isNull()
                ? done.get("result").toString() : "";
            StringBuilder sb = new StringBuilder("4399 登录失败: code=" + code + ": ")
                .append(message.isBlank() ? "未知错误" : message);
            if (!resultText.isBlank()) sb.append("；result=").append(truncate(resultText, 500));
            if (code == 105 || message.contains("该账号异常")) {
                sb.append("（账号触发 4399 风控/异常验证，请先完成手机号验证/申诉，"
                    + "或改用 netease-email / netease-phone / netease-sms / sauth）");
            }
            throw new IllegalStateException(sb.toString());
        }
        JsonNode result = done.path("result");
        long uid = X19Client.asLong(result.path("uid"));
        String state = result.path("state").asText("");
        if (uid == 0 || state.isBlank()) {
            throw new IllegalStateException("4399 登录返回 code=100 但缺少 uid/state");
        }
        NeteaseExtension.gatewayDebug("[4399] 登录结果成功: uid=" + uid + " stateLen=" + state.length());
        return buildCookie4399(Long.toUnsignedString(uid), state);
    }

    private SauthCookie buildCookie4399(String uid, String state) {
        SauthCookie c = new SauthCookie();
        c.set("aim_info", "{\"aim\":\"127.0.0.1\",\"country\":\"CN\",\"tz\":\"+0800\",\"tzid\":\"\"}");
        c.set("realname", "{\"realname_type\":2}");
        c.set("gameid", "x19");
        c.set("app_channel", "4399com");
        c.set("login_channel", "4399com");
        c.set("platform", "ad");
        c.set("sdk_version", "3.12.2");
        c.set("sdkuid", uid);
        c.set("sessionid", state);
        c.set("udid", X19Crypto.randomString(16, X19Crypto.HEX_CHARSET));
        c.set("client_login_sn", X19Crypto.randomString(16, X19Crypto.HEX_CHARSET));
        c.set("deviceid", X19Crypto.randomString(16, X19Crypto.HEX_CHARSET));
        return c;
    }

    private Map<String, String> decodeForms(String html, String before) {
        if (before != null && !before.isEmpty()) {
            int idx = html.indexOf(before);
            if (idx >= 0) html = html.substring(0, idx);
        }
        Map<String, String> forms = new LinkedHashMap<>();
        Matcher tags = INPUT_TAG.matcher(html);
        while (tags.find()) {
            String tag = tags.group();
            if (!tag.contains("type=\"hidden\"")) continue;
            Matcher name = NAME_ATTR.matcher(tag);
            if (!name.find()) continue;
            Matcher value = VALUE_ATTR.matcher(tag);
            if (!value.find()) continue;
            forms.put(name.group(1), value.group(1));
        }
        return forms;
    }

    private HttpResponse<byte[]> sendForm(String url, Map<String, String> form) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(30))
            .header("User-Agent", fakeUA())
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(encodeForm(form), StandardCharsets.UTF_8))
            .build();
        return http.send(req, HttpResponse.BodyHandlers.ofByteArray());
    }

    private String getText(String url, boolean follow) throws Exception {
        URI current = URI.create(url);
        for (int i = 0; i < 10; i++) {
            HttpRequest req = HttpRequest.newBuilder(current)
                .timeout(Duration.ofSeconds(30))
                .header("User-Agent", fakeUA())
                .GET().build();
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            int status = resp.statusCode();
            if (follow && (status == 301 || status == 302 || status == 303 || status == 307 || status == 308)) {
                String loc = header(resp, "Location");
                if (loc == null || loc.isBlank()) throw new IllegalStateException("缺少重定向 Location");
                current = current.resolve(loc);
                continue;
            }
            if (status != 200) throw new IllegalStateException("GET " + current + " 状态异常: " + status);
            return new String(resp.body(), StandardCharsets.UTF_8);
        }
        throw new IllegalStateException("重定向次数过多");
    }

    private static String header(HttpResponse<?> resp, String name) {
        return resp.headers().firstValue(name).orElse(null);
    }

    private static String encodeForm(Map<String, String> form) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, String> e : form.entrySet()) {
            parts.add(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), StandardCharsets.UTF_8));
        }
        return String.join("&", parts);
    }

    private static String fakeUA() {
        return "Mozilla/5.0 " + X19Crypto.randomString(16, X19Crypto.HEX_CHARSET)
            + "/" + X19Crypto.randomString(16, X19Crypto.HEX_CHARSET);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
