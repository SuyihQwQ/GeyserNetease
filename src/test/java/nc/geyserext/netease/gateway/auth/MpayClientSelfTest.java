package nc.geyserext.netease.gateway.auth;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** 无 JUnit 自检：新版 mpay verify_pwd 直接返回 user 的解析与 URS 密码摘要。 */
public final class MpayClientSelfTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        String json = "{\"user\":{\"ext_access_token\":\"yd_token\",\"is_channel_adult\":false,"
            + "\"realname_verify_status\":2,\"login_channel\":\"netease\",\"realname_status\":1,"
            + "\"related_login_status\":-1,\"need_mask\":false,\"mobile_bind_status\":2,"
            + "\"id\":\"u100\",\"token\":\"session-token\",\"display_username\":\"玩家\"}}";
        MpayClient.User user = MpayClient.decodeUserJson(json.getBytes(StandardCharsets.UTF_8));
        check("u100".equals(user.id()), "verify_pwd user.id");
        check("session-token".equals(user.token()), "verify_pwd user.token");
        check("玩家".equals(user.nickname()), "display_username fallback");
        MpayClient.User old = MpayClient.decodeUserJson(
            "{\"user\":{\"id\":\"u2\",\"token\":\"t2\",\"nickname\":\"nick\"}}".getBytes(StandardCharsets.UTF_8));
        check("u2".equals(old.id()) && "t2".equals(old.token()) && "nick".equals(old.nickname()), "old user shape");
        MpayClient.PhoneVerify direct = MpayClient.parsePhoneVerifyJson(json.getBytes(StandardCharsets.UTF_8));
        check(direct.user() != null && "u100".equals(direct.user().id()), "verify_pwd direct user parsed");
        MpayClient.PhoneVerify ticket = MpayClient.parsePhoneVerifyJson(
            "{\"ticket\":\"ticket-old\"}".getBytes(StandardCharsets.UTF_8));
        check(ticket.user() == null && "ticket-old".equals(ticket.ticket()), "old ticket response still supported");
        check("e10adc3949ba59abbe56e057f20f883e".equals(MpayClient.ursPasswordHash("123456")), "ASCII md5");
        byte[] gbk = "密码".getBytes(Charset.forName("GBK"));
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        StringBuilder sb = new StringBuilder();
        for (byte b : md5.digest(gbk)) sb.append(String.format("%02x", b & 0xff));
        check(sb.toString().equals(MpayClient.ursPasswordHash("密码")), "GBK md5");
        check(MpayClient.passwordLevel("pw123456") == 3, "password level strong");
        check(MpayClient.passwordLevel("123456") == 1, "password level numeric");
        System.out.println("MpayClientSelfTest OK (" + checks + " checks)");
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + message);
    }
}
