package nc.geyserext.netease.gateway;

import java.util.List;

/** 无 JUnit 自检：房间 Velocity 后端尝试列表的登记/取出/TTL 语义。 */
public final class RoomBackendRouteRegistrySelfTest {
    private static int checks;

    public static void main(String[] args) {
        RoomBackendRouteRegistry.clear();
        RoomBackendRouteRegistry.remember("Alice", List.of(" lobby ", "survival", "lobby"));
        check(List.of("lobby", "survival").equals(RoomBackendRouteRegistry.take("alice")), "take case-insensitive + trim/dedupe");
        check(RoomBackendRouteRegistry.take("Alice").isEmpty(), "take removes entry");
        RoomBackendRouteRegistry.remember("Bob", List.of());
        check(RoomBackendRouteRegistry.take("Bob").isEmpty(), "empty attempts not stored");
        RoomBackendRouteRegistry.remember(null, List.of("lobby"));
        check(RoomBackendRouteRegistry.take(null).isEmpty(), "null name safe");
        System.out.println("RoomBackendRouteRegistrySelfTest OK (" + checks + " checks)");
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + message);
    }
}
