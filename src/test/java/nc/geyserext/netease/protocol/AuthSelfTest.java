package nc.geyserext.netease.protocol;

import nc.geyserext.netease.gateway.auth.MpayClient;
import nc.geyserext.netease.gateway.auth.SauthCookie;
import nc.geyserext.netease.gateway.auth.X19Crypto;

import java.nio.charset.StandardCharsets;

/**
 * 无 JUnit 依赖的认证自检：sauth 保序解析、x19/g79 加密往返与设备字段。
 */
public final class AuthSelfTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        testSauthCookie();
        testCrypto();
        testDiskFromAid();
        testMpayCookie();
        System.out.println("AuthSelfTest OK (" + checks + " checks)");
    }

    private static void testSauthCookie() {
        String raw = "\ufeff {\"gameid\":\"x19\",\"sdkuid\":\"u1\",\"sessionid\":\"s1\",\"platform\":\"ad\",\"udid\":\"dev1\",\"extra\":{\"b\":2,\"a\":1}}";
        SauthCookie cookie = SauthCookie.parse(raw);
        check("x19".equals(cookie.get("gameid")), "sauth get gameid");
        check("u1".equals(cookie.get("sdkuid")), "sauth get sdkuid");
        check(cookie.keys().equals(java.util.List.of("gameid", "sdkuid", "sessionid", "platform", "udid", "extra")),
            "sauth field order preserved");
        check(cookie.json().contains("\"extra\":{\"b\":2,\"a\":1}"), "sauth raw nested value preserved");
        check(cookie.sauthJson().contains("\"platform\":\"pc\""), "sauth platform ad -> pc");
        check(cookie.json().contains("\"platform\":\"ad\""), "sauth original platform unchanged");
        check(cookie.authJson().startsWith("{\"sauth_json\":\"{"), "sauth auth_json wrapper");

        String wrapped = "{\"sauth_json\":\"{\\\"gameid\\\":\\\"x19\\\",\\\"udid\\\":\\\"d2\\\"}\"}";
        SauthCookie inner = SauthCookie.parse(wrapped);
        check("d2".equals(inner.get("udid")), "sauth unwrap sauth_json");
        check(inner.udidValue().equals("d2"), "sauth udid fallback");

        SauthCookie defaults = SauthCookie.parse("{\"gameid\":\"x19\"}");
        defaults.ensureDefaults("3.9.0");
        check("pc".equals(defaults.get("platform")), "sauth defaults platform");
        check(defaults.get("client_login_sn").length() == 16, "sauth defaults random client_login_sn");
    }

    private static void testCrypto() {
        String body = "{\"hello\":\"网易\",\"n\":123}";
        byte[] encrypted = X19Crypto.httpEncrypt(body);
        String decrypted = X19Crypto.httpDecrypt(encrypted);
        check(body.equals(decrypted), "x19 httpEncrypt/httpDecrypt roundtrip");

        String x19Token = X19Crypto.x19DynamicToken("token123", "/authentication/update", "{\"entity_id\":1}");
        check("KzQmdX8h6236LLst1".equals(x19Token), "x19 dynamic token matches Go");
        String g79Token = X19Crypto.g79DynamicToken("/pe-user-detail/get", "{}", "token123");
        check("YOqobSy6aa76eyDs1".equals(g79Token), "g79 dynamic token matches Go");
    }

    private static void testDiskFromAid() {
        // 由 Go 侧 wplauncher.diskFromAid(123456) 生成的固定值，用于验证 XorWow 对齐。
        String disk = X19Crypto.diskFromAid(123456L);
        check("616954".equals(disk), "diskFromAid matches Go/Kotlin");
    }

    private static void testMpayCookie() {
        MpayClient.User user = new MpayClient.User("u100", "token100", "nick");
        MpayClient.Device device = new MpayClient.Device("unique123", "dev-id", "00112233445566778899aabbccddeeff", "x19", "c1.25.0");
        SauthCookie c = MpayClient.buildSauthCookie(user, device, "3.9.0");
        check(c.keys().equals(java.util.List.of("aim_info", "realname", "gameid", "app_channel",
            "login_channel", "platform", "sdk_version", "sdkuid", "sessionid", "timestamp",
            "userid", "udid", "deviceid", "client_login_sn")), "mpay sauth field order");
        check("u100".equals(c.get("sdkuid")) && "token100".equals(c.get("sessionid")), "mpay sauth credentials");
        check("dev-id".equals(c.get("deviceid")), "mpay sauth deviceid");
        check("pc".equals(c.get("platform")), "mpay sauth platform");
    }

    private static void check(boolean condition, String name) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + name);
    }
}
