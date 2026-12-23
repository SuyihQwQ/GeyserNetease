package nc.geyserext.netease.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.io.File;

/**
 * 无 JUnit 依赖的配置自检：验证 config.yml 新字段以及旧配置缺省值。
 */
public final class NeteaseConfigSelfTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        ObjectMapper mapper = new ObjectMapper(new YAMLFactory())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        NeteaseConfig defaults = mapper.readValue(new File("src/main/resources/config.yml"), NeteaseConfig.class);
        check(!defaults.onlyNeteaseClients(), "only-netease-clients default false");
        check(!defaults.debugMode(), "debug-mode default false");
        check("This server only accepts NetEase clients.".equals(defaults.disconnectMessage()), "disconnect-message default");
        check(NeteaseConfig.DEFAULT_SERVER_ADDRESS.equals(defaults.serverAddress()), "server-address default placeholder");
        check(!defaults.sniff(), "sniff default false");
        check(defaults.hzlIntegration(), "hzl-integration default true for HZL compatibility");
        NeteaseConfig standalone = mapper.readValue("hzl-integration: false\n", NeteaseConfig.class);
        check(!standalone.hzlIntegration(), "hzl-integration can be disabled for standalone");
        check(defaults.gateway() != null && defaults.gateway().qqbot != null, "gateway.qqbot default block");
        check(!defaults.gateway().qqbot.enabled, "qqbot default disabled");
        check(defaults.gateway().qqbot.groupOpenids != null && defaults.gateway().qqbot.groupOpenids.isEmpty(),
            "qqbot group-openids default empty");
        check(defaults.gateway().qqbot.announce && defaults.gateway().qqbot.replyOnMention,
            "qqbot announce/reply-on-mention default true");
        check(defaults.gateway().qqbot.announceDeadTemplate != null
            && !defaults.gateway().qqbot.announceDeadTemplate.isBlank(), "qqbot announce-dead-template default");
        check(defaults.configVersion() == NeteaseConfig.CURRENT_CONFIG_VERSION, "config-version default current");
        check(defaults.gateway().qqbot.announceEvents != null && defaults.gateway().qqbot.announceEvents.size() == 5,
            "qqbot announce-events default 5");
        check(defaults.gateway().qqbot.announceEvents.contains("room_recovered")
            && !defaults.gateway().qqbot.announceEvents.contains("room_closed"),
            "qqbot announce-events quiet default");
        check(defaults.gateway().qqbot.announceTemplate.contains("{event_label}"), "qqbot template has event_label");

        java.util.Map<String, Object> legacy = new java.util.LinkedHashMap<>();
        legacy.put("only-netease-clients", true);
        check(NeteaseConfigLoader.configVersion(legacy) == 1, "missing config-version -> v1");
        String migrated = NeteaseConfigLoader.migrateToV2("only-netease-clients: true\n", legacy);
        check(migrated.startsWith("config-version: 2\n"), "migrate adds config-version 2");
        check(migrated.contains("server-address: \"example.com:19132\"") && migrated.contains("gateway:"),
            "migrate appends missing defaults");
        NeteaseConfig migratedCfg = mapper.readValue(migrated, NeteaseConfig.class);
        check(migratedCfg.configVersion() == 2, "migrated config-version readable");
        check(migratedCfg.onlyNeteaseClients(), "migrate keeps user value");

        NeteaseConfig old = mapper.readValue("only-netease-clients: true\n", NeteaseConfig.class);
        check(old.onlyNeteaseClients(), "old config only-netease-clients");
        check(NeteaseConfig.DEFAULT_SERVER_ADDRESS.equals(old.serverAddress()), "old config server-address fallback");
        check(!old.sniff(), "old config sniff fallback false");

        NeteaseConfig routed = mapper.readValue("""
            gateway:
              target: "fallback.example.com:19133"
              accounts:
                - id: "room-a"
                  login-mode: "4399"
                  username: "u"
                  password: "p"
                  backend-routing:
                    enabled: true
                    attempts:
                      - "lobby-a.example.com:19133"
                      - "lobby-b.example.com:19133"
                    timeout-millis: 900
                    fallback-target: false
            """, NeteaseConfig.class);
        check(routed.gateway().accounts.size() == 1, "backend-routing account parsed");
        var routing = routed.gateway().accounts.get(0).backendRouting;
        check(routing != null && routing.enabled, "backend-routing enabled parsed");
        check(routing.attempts.size() == 2 && routing.attempts.get(0).equals("lobby-a.example.com:19133"),
            "backend-routing attempts parsed");
        check(routing.timeoutMillis == 900 && !routing.fallbackTarget, "backend-routing options parsed");

        NeteaseConfig custom = mapper.readValue(
            "server-address: mc.example.org:19132\nsniff: true\ndebug-mode: true\n",
            NeteaseConfig.class);
        check("mc.example.org:19132".equals(custom.serverAddress()), "custom server-address");
        check(custom.sniff(), "custom sniff");
        check(custom.debugMode(), "custom debug-mode");

        System.out.println("NeteaseConfigSelfTest OK (" + checks + " checks)");
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) {
            throw new AssertionError("FAILED: " + message);
        }
    }
}
