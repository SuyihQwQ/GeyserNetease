/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.util;

import java.util.regex.Pattern;

/**
 * 网易基岩玩家名 → Java 合法玩家名的稳定转换。
 *
 * <p>Paper 1.20.5+（含 1.21.11）的 {@code CraftPlayerProfile.createAuthLibProfile} 只接受
 * {@code [A-Za-z0-9_]{1,16}}；网易客户端允许中文/特殊字符显示名，直接转发会导致后端登录阶段
 * 抛 {@code IllegalArgumentException: The name of the profile contains invalid characters}。</p>
 *
 * <p>算法与 HyperZoneLogin 的 {@code JavaNameUtils.sanitize(name, uuid)} 保持一致：
 * 保留 ASCII 字母/数字/下划线，截断到 9 位以内，再追加网易 UID 的末尾 6 位十六进制作为稳定后缀。
 * 例如 {@code 投93}（UID a7783ed2）→ {@code 93_783ed2}。</p>
 */
public final class NetEaseNames {
    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9_]{1,16}$");
    private static final int MAX_LENGTH = 16;
    private static final int SUFFIX_LENGTH = 6;

    private NetEaseNames() {}

    public static boolean isValidJavaName(String name) {
        return name != null && VALID.matcher(name).matches();
    }

    public static String sanitizeJavaName(String raw, long uid) {
        if (isValidJavaName(raw)) return raw;
        String cleaned = raw == null ? "" : raw.replaceAll("[^A-Za-z0-9_]", "_");
        cleaned = cleaned.replaceAll("_+", "_");
        while (cleaned.startsWith("_")) cleaned = cleaned.substring(1);
        while (cleaned.endsWith("_")) cleaned = cleaned.substring(0, cleaned.length() - 1);

        String suffix = Long.toHexString(uid);
        if (suffix.length() > SUFFIX_LENGTH) suffix = suffix.substring(suffix.length() - SUFFIX_LENGTH);
        if (suffix.isEmpty()) suffix = "0";

        int maxBase = MAX_LENGTH - 1 - suffix.length();
        if (maxBase < 1) maxBase = 1;
        if (cleaned.length() > maxBase) cleaned = cleaned.substring(0, maxBase);
        cleaned = cleaned.replaceAll("_+$", "");
        if (cleaned.isEmpty()) cleaned = "NE";
        String result = cleaned + "_" + suffix;
        return result.length() > MAX_LENGTH ? result.substring(0, MAX_LENGTH) : result;
    }
}
