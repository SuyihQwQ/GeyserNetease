package nc.geyserext.netease.handler;

import org.cloudburstmc.math.vector.Vector3f;
import java.lang.reflect.Method;

/** 无 JUnit 自检：1.21.11 Entity.push 的玩家推挤速度公式。 */
public final class PlayerPushTranslatorSelfTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Class<?> cls = Class.forName("nc.geyserext.netease.handler.PlayerPushTranslator");
        Method compute = cls.getMethod("computePush", Vector3f.class, Vector3f.class);
        Vector3f p = (Vector3f) compute.invoke(null, Vector3f.from(1.0f, 0, 0), Vector3f.from(0.5f, 0, 0));
        check(p != null, "push computed");
        check(Math.abs(p.getX() - 0.035355f) < 1e-5f, "x=0.035355, got " + p);
        check(p.getY() == 0 && p.getZ() == 0, "vertical zero");
        check(compute.invoke(null, Vector3f.from(0, 0, 0), Vector3f.from(0.001f, 0, 0)) == null,
            "under 0.01 ignored");
        Vector3f both = (Vector3f) compute.invoke(null, Vector3f.from(1, 0, 1), Vector3f.from(0.5f, 0, 0.5f));
        check(both != null && both.getX() > 0 && both.getZ() > 0, "both axes");
        System.out.println("PlayerPushTranslatorSelfTest OK (" + checks + " checks)");
    }

    private static void check(boolean b, String m) {
        checks++;
        if (!b) throw new AssertionError("FAILED: " + m);
    }
}
