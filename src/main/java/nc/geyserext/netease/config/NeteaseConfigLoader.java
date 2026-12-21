/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.geysermc.geyser.api.extension.Extension;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * config.yml 加载器。
 *
 * <p>第一行含 {@code config-version: N} 表示配置结构版本；旧配置（无该字段时视为 v1）
 * 加载前自动迁移到当前版本并备份为 config.yml.v1.bak。见 docs/CONFIG.md。</p>
 */
public final class NeteaseConfigLoader {
    public static final int CONFIG_VERSION = NeteaseConfig.CURRENT_CONFIG_VERSION;

    private static final Pattern CONFIG_VERSION_LINE = Pattern.compile("(?m)^config-version\\s*:.*$");
    private static final String LEGACY_SERVER_ADDRESS = """
            
            # Real address (host:port) used to fix the NetEase client's ServerAddress (usually ":0").
            server-address: "example.com:19132"
            """;
    private static final String LEGACY_SNIFF = """
            
            # Java-side per-packet sniffer for diagnostics (writes geyser-netease-java.log); keep false in production.
            sniff: false
            """;

    private NeteaseConfigLoader() {}

    private static String readResource(String resource) {
        try (InputStream in = NeteaseConfigLoader.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) return null;
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 读取（必要时创建/迁移）config.yml。 */
    public static NeteaseConfig load(Extension ext, Class<?> mainClass) {
        Path dir = ext.dataFolder();
        Path f = dir.resolve("config.yml");
        try {
            Files.createDirectories(dir);
            if (!Files.exists(f)) {
                String defaults = readResource("config.yml");
                if (defaults == null) throw new IOException("missing embedded config.yml");
                Files.writeString(f, defaults, StandardCharsets.UTF_8);
                restrictPermissions(f);
            }
        } catch (Exception e) {
            ext.logger().error("Failed to create default config", e);
            return null;
        }

        ObjectMapper mapper = new ObjectMapper(new YAMLFactory())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        try {
            String text = Files.readString(f, StandardCharsets.UTF_8);
            Map<?, ?> raw = mapper.readValue(text, LinkedHashMap.class);
            int version = configVersion(raw);
            if (version < CONFIG_VERSION) {
                Path backup = dir.resolve("config.yml.v1.bak");
                if (!Files.exists(backup)) Files.copy(f, backup);
                text = migrateToV2(text, raw);
                writeAtomically(f, text);
                ext.logger().info("[GeyserNetease] config.yml 已升级 v" + version + " → v" + CONFIG_VERSION
                    + "（旧文件备份 config.yml.v1.bak）");
            } else if (version > CONFIG_VERSION) {
                ext.logger().warning("[GeyserNetease] config.yml 版本 v" + version
                    + " 高于本扩展支持的 v" + CONFIG_VERSION + "，部分新字段可能无法识别");
            }
            return mapper.readValue(text, NeteaseConfig.class);
        } catch (IOException e) {
            ext.logger().error("Failed to load config", e);
            return null;
        }
    }

    static int configVersion(Map<?, ?> raw) {
        Object value = raw == null ? null : raw.get("config-version");
        if (value instanceof Number n) return n.intValue();
        if (value != null) {
            try { return Integer.parseInt(value.toString().trim()); } catch (NumberFormatException ignored) { }
        }
        return 1;
    }

    /** v1 → v2：补 config-version、旧版缺失字段，以及缺失的 gateway 块；不改用户已有值。 */
    static String migrateToV2(String text, Map<?, ?> raw) {
        String upgraded;
        if (raw.containsKey("config-version")) {
            upgraded = CONFIG_VERSION_LINE.matcher(text).replaceFirst("config-version: " + CONFIG_VERSION);
        } else {
            upgraded = "config-version: " + CONFIG_VERSION + "\n" + text;
        }
        StringBuilder extra = new StringBuilder(upgraded);
        boolean appended = false;
        if (!raw.containsKey("server-address")) { extra.append(LEGACY_SERVER_ADDRESS); appended = true; }
        if (!raw.containsKey("sniff")) { extra.append(LEGACY_SNIFF); appended = true; }
        if (!raw.containsKey("gateway")) {
            String gatewayDefaults = readResource("gateway-defaults.yml");
            if (gatewayDefaults != null && !gatewayDefaults.isBlank()) {
                if (extra.length() > 0 && extra.charAt(extra.length() - 1) != '\n') extra.append('\n');
                extra.append(gatewayDefaults);
                appended = true;
            }
        }
        return appended ? extra.toString() : upgraded;
    }

    private static void writeAtomically(Path target, String text) throws IOException {
        Path tmp = Files.createTempFile(target.getParent(), "config.", ".tmp");
        try {
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
        }
    }

    /** 配置含账号密码/AppSecret，新建文件时在 POSIX 系统收紧为 600。 */
    private static void restrictPermissions(Path path) {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
        } catch (Throwable ignored) {
            // Windows 等不支持 POSIX 权限的系统忽略。
        }
    }
}
