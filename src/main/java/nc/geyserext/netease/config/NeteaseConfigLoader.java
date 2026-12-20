/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.config;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.geysermc.geyser.api.extension.Extension;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class NeteaseConfigLoader {
    /** 旧版本 config.yml 缺少新配置项时，追加到文件末尾的默认块（保留已有内容与注释）。 */
    private static final Map<String, String> NEW_KEYS = new LinkedHashMap<>();
    static {
        NEW_KEYS.put("server-address", """
            
            # Real address (host:port) used to fix the NetEase client's ServerAddress (usually ":0").
            # Required when Geyser connects to Velocity with forward-hostname enabled or when using Floodgate.
            # Replace this placeholder with your own server address.
            server-address: "example.com:19132"
            """);
        NEW_KEYS.put("sniff", """
            
            # Enable per-packet Java-side sniffer (diagnostic). When true, writes geyser-netease-java.log
            # in the working directory. Keep false in production.
            sniff: false
            """);
    }

    private static String readResource(String resource) {
        try (InputStream in = NeteaseConfigLoader.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) return null;
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("ResultOfMethodCallIgnored")
    public static NeteaseConfig load(Extension ext, Class<?> mainClass) {
        File f = ext.dataFolder().resolve("config.yml").toFile();
        ext.dataFolder().toFile().mkdirs();
        if (!f.exists()) {
            try (FileWriter w = new FileWriter(f);
                 FileSystem fs = FileSystems.newFileSystem(
                     new File(mainClass.getProtectionDomain().getCodeSource().getLocation().toURI()).toPath(),
                     Collections.emptyMap());
                 InputStream in = Files.newInputStream(fs.getPath("config.yml"))) {
                w.write(new String(in.readAllBytes()));
            } catch (Exception e) { ext.logger().error("Failed to create default config", e); return null; }
        }
        ObjectMapper mapper = new ObjectMapper(new YAMLFactory())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        try {
            // 老版本 config.yml 没有新配置项：只追加缺失的块，不覆盖用户已有值。
            Map<?, ?> existing = mapper.readValue(f, Map.class);
            StringBuilder append = new StringBuilder();
            for (Map.Entry<String, String> e : NEW_KEYS.entrySet()) {
                if (!existing.containsKey(e.getKey())) {
                    append.append(e.getValue());
                }
            }
            if (!existing.containsKey("gateway")) {
                String gatewayDefaults = readResource("gateway-defaults.yml");
                if (gatewayDefaults != null && !gatewayDefaults.isBlank()) {
                    append.append(gatewayDefaults);
                }
            }
            if (append.length() > 0) {
                Files.writeString(f.toPath(), append.toString(), StandardCharsets.UTF_8, StandardOpenOption.APPEND);
            }
            return mapper.readValue(f, NeteaseConfig.class);
        } catch (IOException e) { ext.logger().error("Failed to load config", e); return null; }
    }
}
