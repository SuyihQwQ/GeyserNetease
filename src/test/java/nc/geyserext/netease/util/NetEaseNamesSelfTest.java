package nc.geyserext.netease.util;

/** 无 JUnit 自检：网易显示名 → Java 合法档案名。 */
public final class NetEaseNamesSelfTest {
    private static int checks;

    public static void main(String[] args) {
        long uid = 0xa7783ed2L;
        String n = NetEaseNames.sanitizeJavaName("投93", uid);
        check("93_783ed2".equals(n), "投93 -> " + n);
        check(NetEaseNames.isValidJavaName(n), "valid ascii name");
        check(NetEaseNames.sanitizeJavaName("Steve", uid).equals("Steve"), "valid name unchanged");
        check(NetEaseNames.isValidJavaName(NetEaseNames.sanitizeJavaName("臭果冻香果冻大号", 2885503307L)), "all Chinese valid");
        check(NetEaseNames.isValidJavaName(NetEaseNames.sanitizeJavaName("王伏运wfy", 2818502388L)), "mixed valid");
        check(NetEaseNames.isValidJavaName(NetEaseNames.sanitizeJavaName("a_very_long_netease_name_123", uid)), "long valid");
        check(NetEaseNames.sanitizeJavaName("投93", uid).equals(NetEaseNames.sanitizeJavaName("投93", uid)), "stable");
        System.out.println("NetEaseNamesSelfTest OK (" + checks + " checks)");
    }

    private static void check(boolean b, String m) {
        checks++;
        if (!b) throw new AssertionError("FAILED: " + m);
    }
}
