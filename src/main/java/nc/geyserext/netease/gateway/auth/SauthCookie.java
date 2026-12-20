/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * 网易登录态 sauth_json 的保序表示。
 *
 * <p>网易 x19 认证会逐字节校验上报的 JSON 文本，字段顺序或类型变化都可能导致失败。
 * 因此这里不把登录态反序列化成 Map 再序列化，而是按字段保存原始 JSON 值，
 * 输出时原样拼回。</p>
 */
public final class SauthCookie {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final List<Field> fields = new ArrayList<>();

    private record Field(String key, String rawValue) {}

    public static SauthCookie parse(String raw) {
        if (raw == null) throw new IllegalArgumentException("sauth 内容为空");
        String s = stripLeading(raw);
        if (s.isEmpty()) throw new IllegalArgumentException("sauth 内容为空");

        // 启动器常见包裹：{"sauth_json":"{\"gameid\":...}"}
        if (s.startsWith("{") && s.contains("\"sauth_json\"")) {
            try {
                JsonNode wrapper = MAPPER.readTree(s);
                JsonNode inner = wrapper.get("sauth_json");
                if (inner != null && inner.isTextual() && !inner.asText().trim().isEmpty()) {
                    s = inner.asText().trim();
                }
            } catch (Throwable ignored) {
                // 不是包裹形式，按裸 JSON 继续解析。
            }
        }

        SauthCookie cookie = new SauthCookie();
        int end = findObjectEnd(s);
        if (end < 0) throw new IllegalArgumentException("解析 sauth 失败: 不是 JSON 对象");
        int pos = skipWs(s, 1);
        while (pos < end) {
            if (s.charAt(pos) == '}') break;
            if (s.charAt(pos) != '"') throw new IllegalArgumentException("解析 sauth 失败: 字段名不是字符串");
            int keyEnd = scanString(s, pos);
            if (keyEnd < 0) throw new IllegalArgumentException("解析 sauth 失败: 字段名未结束");
            String key;
            try {
                key = MAPPER.readValue(s.substring(pos, keyEnd + 1), String.class);
            } catch (Throwable t) {
                throw new IllegalArgumentException("解析 sauth 失败: 字段名无效", t);
            }
            pos = skipWs(s, keyEnd + 1);
            if (pos >= end || s.charAt(pos) != ':') {
                throw new IllegalArgumentException("解析 sauth 失败: 缺少冒号");
            }
            pos = skipWs(s, pos + 1);
            int valueEnd = scanValue(s, pos);
            if (valueEnd < 0) throw new IllegalArgumentException("解析 sauth 字段 " + key + " 失败");
            cookie.setRaw(key, s.substring(pos, valueEnd).trim());
            pos = skipWs(s, valueEnd);
            if (pos < end && s.charAt(pos) == ',') pos = skipWs(s, pos + 1);
        }
        if (cookie.fields.isEmpty()) throw new IllegalArgumentException("解析 sauth 失败: 没有字段");
        if (cookie.fields.size() == 1 && "sauth_json".equals(cookie.fields.get(0).key)) {
            throw new IllegalArgumentException("解析 sauth 失败: sauth_json 内容为空");
        }
        return cookie;
    }

    public String get(String key) {
        for (Field f : fields) {
            if (!f.key.equals(key)) continue;
            try {
                JsonNode node = MAPPER.readTree(f.rawValue);
                if (node != null && node.isTextual()) return node.asText();
            } catch (Throwable ignored) {
            }
            return f.rawValue;
        }
        return null;
    }

    public boolean has(String key) {
        return get(key) != null;
    }

    public void set(String key, String value) {
        setRaw(key, quote(value));
    }

    public void setIfAbsent(String key, String value) {
        if (!has(key)) set(key, value);
    }

    public void delete(String key) {
        fields.removeIf(f -> f.key.equals(key));
    }

    public SauthCookie cloneCookie() {
        SauthCookie copy = new SauthCookie();
        for (Field f : fields) copy.fields.add(new Field(f.key, f.rawValue));
        return copy;
    }

    public List<String> keys() {
        List<String> out = new ArrayList<>(fields.size());
        for (Field f : fields) out.add(f.key);
        return out;
    }

    public String json() {
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) sb.append(',');
            Field f = fields.get(i);
            sb.append(quote(f.key)).append(':').append(f.rawValue);
        }
        sb.append('}');
        return sb.toString();
    }

    public String rawJson() {
        return json();
    }

    /** login-otp 需要的 {"sauth_json":"<登录态 JSON>"} 包裹形式。 */
    public String authJson() {
        return "{\"sauth_json\":" + quote(json()) + "}";
    }

    /** authentication-otp 需要上报的 sauth_json；安卓渠道 platform=ad 时替换为 pc。 */
    public String sauthJson() {
        if ("ad".equals(get("platform"))) {
            SauthCookie copy = cloneCookie();
            copy.set("platform", "pc");
            return copy.json();
        }
        return json();
    }

    public String udidValue() {
        String v = get("udid");
        if (v != null && !v.isEmpty()) return v;
        v = get("deviceid");
        return v == null ? "" : v;
    }

    public String sessionId() {
        String v = get("sessionid");
        return v == null ? "" : v;
    }

    public String sdkUid() {
        String v = get("sdkuid");
        return v == null ? "" : v;
    }

    public void ensureDefaults(String sdkVersion) {
        if (sdkVersion == null || sdkVersion.isBlank()) sdkVersion = "3.9.0";
        setIfAbsent("aim_info", "{\"aim\":\"127.0.0.1\",\"country\":\"CN\",\"tz\":\"+0800\",\"tzid\":\"\"}");
        setIfAbsent("gameid", "x19");
        setIfAbsent("app_channel", "netease");
        setIfAbsent("login_channel", "netease");
        setIfAbsent("platform", "pc");
        setIfAbsent("sdk_version", sdkVersion);
        setIfAbsent("udid", X19Crypto.randomString(16, X19Crypto.HEX_CHARSET));
        setIfAbsent("client_login_sn", X19Crypto.randomString(16, X19Crypto.HEX_CHARSET));
    }

    private void setRaw(String key, String rawValue) {
        for (int i = 0; i < fields.size(); i++) {
            if (fields.get(i).key.equals(key)) {
                fields.set(i, new Field(key, rawValue));
                return;
            }
        }
        fields.add(new Field(key, rawValue));
    }

    private static String quote(String value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Throwable t) {
            return "\"" + value.replace("\"", "\\\"").replace("\\", "\\\\") + "\"";
        }
    }

    private static String stripLeading(String s) {
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\ufeff') i++;
            else break;
        }
        return s.substring(i);
    }

    private static int skipWs(String s, int pos) {
        while (pos < s.length()) {
            char c = s.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++;
            else break;
        }
        return pos;
    }

    /** 找到顶层 JSON 对象的结束位置（返回 '}' 的下标）。 */
    private static int findObjectEnd(String s) {
        int pos = skipWs(s, 0);
        if (pos >= s.length() || s.charAt(pos) != '{') return -1;
        int depth = 0;
        for (int i = pos; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                int end = scanString(s, i);
                if (end < 0) return -1;
                i = end;
            } else if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
                if (depth == 0) return c == '}' ? i : -1;
            }
        }
        return -1;
    }

    /** 从引号开始扫描字符串，返回结束引号下标。 */
    private static int scanString(String s, int start) {
        boolean escape = false;
        for (int i = start + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (escape) {
                escape = false;
            } else if (c == '\\') {
                escape = true;
            } else if (c == '"') {
                return i;
            }
        }
        return -1;
    }

    /** 扫描一个 JSON 值（字符串/对象/数组/字面量），返回值结束后的下标。 */
    private static int scanValue(String s, int start) {
        if (start >= s.length()) return -1;
        char c = s.charAt(start);
        if (c == '"') {
            int end = scanString(s, start);
            return end < 0 ? -1 : end + 1;
        }
        if (c == '{' || c == '[') {
            int depth = 0;
            for (int i = start; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (ch == '"') {
                    int end = scanString(s, i);
                    if (end < 0) return -1;
                    i = end;
                } else if (ch == '{' || ch == '[') {
                    depth++;
                } else if (ch == '}' || ch == ']') {
                    depth--;
                    if (depth == 0) return i + 1;
                }
            }
            return -1;
        }
        int i = start;
        while (i < s.length()) {
            char ch = s.charAt(i);
            if (ch == ',' || ch == '}' || ch == ']' || ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') break;
            i++;
        }
        return i > start ? i : -1;
    }
}
