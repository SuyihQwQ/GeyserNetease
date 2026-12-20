/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 26.3 新增物品在 1.21.130 替代显示时使用的名称表。
 *
 * <p>图标/方块外观使用旧物品，但名称按原 26.3 物品显示（类似 ViaBackwards 保留新物品名）。</p>
 */
public final class NeteaseItemDisplayNames {
    private static final Map<String, String[]> NAMES = load();

    private NeteaseItemDisplayNames() {}

    public static String nameFor(String javaIdentifier, String locale) {
        if (javaIdentifier == null) return null;
        String[] names = NAMES.get(javaIdentifier);
        if (names == null) return null;
        boolean chinese = locale != null && locale.toLowerCase(Locale.ROOT).startsWith("zh");
        String name = chinese ? names[1] : names[0];
        return name != null ? "26.3 " + name : null;
    }

    private static Map<String, String[]> load() {
        Map<String, String[]> out = new HashMap<>();
        try (InputStream in = NeteaseItemDisplayNames.class.getClassLoader()
                .getResourceAsStream("netease/item_display_names.1_21_130.json")) {
            if (in == null) return out;
            JsonObject root = JsonParser.parseReader(
                new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : root.entrySet()) {
                if (!e.getValue().isJsonObject()) continue;
                JsonObject obj = e.getValue().getAsJsonObject();
                String en = obj.has("en") ? obj.get("en").getAsString() : null;
                String zh = obj.has("zh") ? obj.get("zh").getAsString() : null;
                if (en != null || zh != null) {
                    out.put(e.getKey(), new String[]{en != null ? en : zh, zh != null ? zh : en});
                }
            }
        } catch (Throwable ignored) {
            // 名称表加载失败时保持客户端默认旧物品名。
        }
        return out;
    }
}
