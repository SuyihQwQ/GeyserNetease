package nc.geyserext.netease.gateway;

import nc.geyserext.netease.config.GatewayAccountConfig;
import nc.geyserext.netease.config.NeteaseGatewayConfig;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;

/** 无 JUnit 自检：房间后端尝试列表解析、顺序探测与回退。 */
public final class GatewayBackendRoutingSelfTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        ServerSocket open = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        int openPort = open.getLocalPort();
        int closedPort;
        try (ServerSocket tmp = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            closedPort = tmp.getLocalPort();
        }
        try {
            GatewayAccountConfig account = new GatewayAccountConfig();
            account.backendRouting.enabled = true;
            account.backendRouting.timeoutMillis = 300;
            account.backendRouting.attempts = List.of(
                "127.0.0.1:" + closedPort,
                "127.0.0.1:" + openPort
            );
            NeteaseGatewayConfig global = new NeteaseGatewayConfig();
            global.target = "127.0.0.1:19133";

            BackendRouter router = BackendRouter.create(account, global, global.target);
            BackendRouter.Endpoint selected = router.select();
            check(selected != null && selected.port() == openPort, "selects first reachable attempt: " + selected);

            account.backendRouting.enabled = false;
            selected = BackendRouter.create(account, global, global.target).select();
            check(selected != null && selected.port() == 19133, "disabled uses global target");

            account.backendRouting.enabled = true;
            account.backendRouting.fallbackTarget = false;
            account.backendRouting.attempts = List.of("127.0.0.1:" + closedPort);
            check(BackendRouter.create(account, global, global.target).select() == null,
                "no fallback returns null when all attempts unreachable");

            account.backendRouting.fallbackTarget = true;
            selected = BackendRouter.create(account, global, global.target).select();
            check(selected != null && selected.port() == 19133, "all failed falls back to global target");

            BackendRouter.Endpoint v6 = BackendRouter.parse("[::1]:25565");
            check(v6 != null && "::1".equals(v6.host()) && v6.port() == 25565, "parse IPv6");
            check(BackendRouter.parse("bad-address") == null, "invalid address rejected");
            BackendRouter.Endpoint override = BackendRouter.resolveGlobal("1.2.3.4:25565", "5.6.7.8", 0);
            check(override != null && "5.6.7.8".equals(override.host()) && override.port() == 25565,
                "transfer-address override");
        } finally {
            open.close();
        }
        System.out.println("GatewayBackendRoutingSelfTest OK (" + checks + " checks)");
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + message);
    }
}
