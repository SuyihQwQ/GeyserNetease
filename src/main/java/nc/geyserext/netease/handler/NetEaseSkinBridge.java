/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.handler;

import com.google.gson.JsonObject;
import nc.geyserext.netease.NeteaseExtension;
import org.cloudburstmc.protocol.bedrock.data.skin.ImageData;
import org.cloudburstmc.protocol.bedrock.data.skin.SerializedSkin;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.auth.BedrockClientData;
import org.geysermc.mcprotocollib.protocol.data.ProtocolState;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import net.kyori.adventure.key.Key;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 网易基岩皮肤 → HZL 的桥。
 *
 * <p>Floodgate 的 Global API 皮肤上传要求 Mojang 签名的登录链，网易登录链（NetEase 公钥）会被拒绝，
 * 所以 Geyser 的 FloodgateSkinUploader 对网易玩家不会产生 SkinApplyEvent。这里在 Java 登录完成后，
 * 把网易客户端 LoginPacket 的 SkinData 转成 64×64 PNG，通过 {@code hzl:skin} 自定义负载交给
 * HyperZoneLogin 的 profile-skin 模块，由 HZL 自己的 MineSkin 客户端生成 signed textures。</p>
 *
 * <p>负载（UTF-8 JSON）：{@code {"v":1,"model":"classic|slim","width":64,"height":32|64,"png":"<base64>"}}。</p>
 */
public final class NetEaseSkinBridge {
    public static final String CHANNEL = "hzl:skin";
    private static final int PROTOCOL_VERSION = 1;
    private static final int MAX_JAVA_SKIN_SIDE = 64;

    private NetEaseSkinBridge() {}

    /** 登录完成后从 Geyser 的 BedrockClientData 取网易客户端登录包里的皮肤。 */
    public static void sendFromClientData(GeyserSession session) {
        if (!NeteaseExtension.hzlIntegrationEnabled()) return;
        try {
            BedrockClientData data = session.getClientData();
            if (data == null) { NeteaseExtension.debug("[GeyserNetease] hzl:skin 跳过: 无 clientData"); return; }
            if (data.getSkinData() == null || data.getSkinData().length == 0) {
                NeteaseExtension.debug("[GeyserNetease] hzl:skin 跳过: SkinData 为空 | " + data.getSkinImageWidth() + "x" + data.getSkinImageHeight());
                return;
            }
            // 与原版 Geyser SkinManager.handleBedrockSkin 保持一致：4D/persona 皮肤不写入 Java 皮肤，
            // 由 Java 端按默认皮肤回退（Geyser 不会把 persona atlas 当普通 64x64 皮肤转换）。
            if (data.isPersonaSkin()) {
                NeteaseExtension.debug("[GeyserNetease] 跳过 4D/persona 皮肤（按原版 Geyser 行为） | "
                    + data.getSkinImageWidth() + "x" + data.getSkinImageHeight());
                return;
            }
            sendSkin(session, data.getSkinData(), data.getSkinImageWidth(), data.getSkinImageHeight(),
                data.getArmSize(), null);
        } catch (Throwable t) {
            NeteaseExtension.debug("[GeyserNetease] 发送 hzl:skin 失败: " + t.getMessage());
        }
    }

    /** 从客户端 PlayerSkinPacket 的 SerializedSkin 取皮肤并发送（登录后客户端主动更新皮肤时）。 */
    public static void sendFromSerializedSkin(GeyserSession session, SerializedSkin skin) {
        if (!NeteaseExtension.hzlIntegrationEnabled()) return;
        try {
            if (skin == null || skin.getSkinData() == null) return;
            if (skin.isPersona() || (skin.getPersonaPieces() != null && !skin.getPersonaPieces().isEmpty())) {
                NeteaseExtension.debug("[GeyserNetease] 跳过 4D/persona 皮肤更新（按原版 Geyser 行为）");
                return;
            }
            ImageData image = skin.getSkinData();
            sendSkin(session, image.getImage(), image.getWidth(), image.getHeight(),
                skin.getArmSize(), skin.getSkinResourcePatch());
        } catch (Throwable t) {
            NeteaseExtension.debug("[GeyserNetease] 发送 hzl:skin 失败: " + t.getMessage());
        }
    }

    private static void sendSkin(GeyserSession session, byte[] rgba, int width, int height,
                                 String armSize, String resourcePatch) throws Exception {
        byte[] payload = buildPayload(rgba, width, height, armSize, resourcePatch);
        if (payload == null) return;
        session.sendDownstreamPacket(new ServerboundCustomPayloadPacket(Key.key(CHANNEL), payload),
            ProtocolState.CONFIGURATION);
        NeteaseExtension.debug("[GeyserNetease] 已发送 hzl:skin 网易皮肤 | " + width + "x" + height
            + " -> 64x" + (width == height * 2 ? 32 : 64) + " | " + payload.length + " bytes");
    }

    /** 把 Bedrock RGBA 皮肤转为 HZL 接收的 JSON 负载；无效数据返回 null。 */
    static byte[] buildPayload(byte[] rgba, int width, int height, String armSize, String resourcePatch) throws Exception {
        if (rgba == null || width <= 0 || height <= 0 || rgba.length < width * height * 4) return null;
        BufferedImage source = rgbaToImage(rgba, width, height);
        if (source == null) return null;

        // Java 皮肤只接受 64x64 或 64x32。Bedrock 128/256 高清皮肤缩到 Java 原版尺寸。
        int targetHeight = width == height * 2 ? 32 : 64;
        BufferedImage output = source;
        if (source.getWidth() != MAX_JAVA_SKIN_SIDE || source.getHeight() != targetHeight) {
            output = scaleImage(source, MAX_JAVA_SKIN_SIDE, targetHeight);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(output, "png", out)) return null;

        JsonObject root = new JsonObject();
        root.addProperty("v", PROTOCOL_VERSION);
        root.addProperty("model", detectModel(armSize, resourcePatch));
        root.addProperty("width", MAX_JAVA_SKIN_SIDE);
        root.addProperty("height", targetHeight);
        root.addProperty("png", Base64.getEncoder().encodeToString(out.toByteArray()));
        return root.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static BufferedImage rgbaToImage(byte[] data, int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int index = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = data[index] & 0xFF;
                int g = data[index + 1] & 0xFF;
                int b = data[index + 2] & 0xFF;
                int a = data[index + 3] & 0xFF;
                image.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
                index += 4;
            }
        }
        return image;
    }

    private static BufferedImage scaleImage(BufferedImage source, int width, int height) {
        BufferedImage output = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = output.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return output;
    }

    private static String detectModel(String armSize, String resourcePatch) {
        if (armSize != null && armSize.equalsIgnoreCase("slim")) return "slim";
        if (resourcePatch != null && resourcePatch.toLowerCase().contains("customslim")) return "slim";
        return "classic";
    }
}
