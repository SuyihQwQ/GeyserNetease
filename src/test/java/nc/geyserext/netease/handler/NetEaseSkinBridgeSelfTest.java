package nc.geyserext.netease.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Base64;

/** 无 JUnit 自检：网易 RGBA 皮肤 -> hzl:skin JSON -> PNG 尺寸/模型。 */
public final class NetEaseSkinBridgeSelfTest {
    private static int checks;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        byte[] rgba = new byte[64 * 64 * 4];
        for (int i = 0; i < rgba.length; i++) rgba[i] = (byte) 0xFF;
        byte[] payload = NetEaseSkinBridge.buildPayload(rgba, 64, 64, "wide", null);
        check(payload != null, "payload built");
        JsonNode root = MAPPER.readTree(payload);
        check(root.get("v").asInt() == 1, "payload v1");
        check("classic".equals(root.get("model").asText()), "wide -> classic");
        check(root.get("width").asInt() == 64 && root.get("height").asInt() == 64, "64x64");
        byte[] png = Base64.getDecoder().decode(root.get("png").asText());
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(png));
        check(img != null && img.getWidth() == 64 && img.getHeight() == 64, "png 64x64");
        check(png.length > 8 && (png[0] & 0xff) == 0x89 && png[1] == 'P', "png signature");

        byte[] legacy = new byte[64 * 32 * 4];
        JsonNode legacyRoot = MAPPER.readTree(NetEaseSkinBridge.buildPayload(legacy, 64, 32, "slim", null));
        check("slim".equals(legacyRoot.get("model").asText()), "slim model");
        check(legacyRoot.get("height").asInt() == 32, "64x32 legacy");

        byte[] hd = new byte[128 * 128 * 4];
        JsonNode hdRoot = MAPPER.readTree(NetEaseSkinBridge.buildPayload(hd, 128, 128, "wide", null));
        BufferedImage hdImg = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(hdRoot.get("png").asText())));
        check(hdImg.getWidth() == 64 && hdImg.getHeight() == 64, "hd scaled to 64x64");
        check(NetEaseSkinBridge.buildPayload(new byte[1], 64, 64, "wide", null) == null, "invalid rgba -> null");
        check(NetEaseSkinBridge.buildPayload(new byte[1], Integer.MAX_VALUE, Integer.MAX_VALUE, "wide", null) == null,
            "overflow dimensions rejected before allocation");

        System.out.println("NetEaseSkinBridgeSelfTest OK (" + checks + " checks)");
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + message);
    }
}
