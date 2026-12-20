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
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 26.3 新增物品到 1.21.130 旧物品的替代映射（类似 ViaBackwards 的 item replacement）。
 *
 * <p>旧客户端不认识 26.3 物品，直接回退 barrier 会让创造/生存物品栏大量出现屏障。
 * 这里按 NEMCBridge 的思路映射到语义最接近的旧物品；配方中引用这些新物品的条目
 * 会在翻译前被过滤，避免生成重复/冲突配方。</p>
 */
public final class NeteaseItemFallback {
    private static final Map<String, String> FALLBACKS = load();

    private NeteaseItemFallback() {}

    public static String resolve(String javaIdentifier) {
        if (javaIdentifier == null) return null;
        return FALLBACKS.get(javaIdentifier);
    }

    public static int size() {
        return FALLBACKS.size();
    }

    private static Map<String, String> load() {
        Map<String, String> out = new LinkedHashMap<>();
        try (InputStream in = NeteaseItemFallback.class.getClassLoader()
                .getResourceAsStream("netease/item_fallback.1_21_130.json")) {
            if (in == null) return out;
            JsonObject root = JsonParser.parseReader(
                new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : root.entrySet()) {
                if (e.getValue().isJsonPrimitive()) {
                    out.put(e.getKey(), e.getValue().getAsString());
                }
            }
        } catch (Throwable ignored) {
            // 加载失败时仍可回退 barrier，不能因为资源问题阻断启动。
        }
        return out;
    }
}
