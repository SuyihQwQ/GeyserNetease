/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import nc.geyserext.netease.NeteaseExtension;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 网易 g79 用户信息、全局中转服务器与开房凭据客户端（纯 Java 移植）。
 *
 * <p>只实现 sauth 登录 → x19 认证 → 开房所需的接口：release 配置、transfer 服务器列表、
 * pe-user-detail/get、room-with-name 查询和开房凭据生成。</p>
 */
public final class G79Client {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String RELEASE_URL = "https://g79.update.netease.com/serverlist/adr_release.0.17.json";
    private static final String DEFAULT_CORE = "https://g79obtapigtcoregray.minecraft.cn";
    private static final String DEFAULT_TRANSFER_LIST = "https://g79.update.netease.com/transferserver_obt_new.list";
    private static final String DEFAULT_TRANSFER_HTTP = "https://g79mcltransfer.minecraft.cn";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String userId;
    private final String userToken;
    private final HttpClient http;
    private volatile Release release;
    private volatile String playerName;

    public record Release(String coreServerUrl, String transferServerUrl, String transferServerNewHttpUrl) {}
    public record TransferServer(String ip, int signalWebPort, List<Integer> ports) {}
    public record SelectedServer(String raknetAddress, String signalingAddress) {}

    public G79Client(String userId, String userToken) {
        this.userId = userId == null ? "" : userId.trim();
        this.userToken = userToken == null ? "" : userToken;
        this.http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    public String userId() {
        return userId;
    }

    public String userToken() {
        return userToken;
    }

    public Release ensureRelease() throws Exception {
        Release local = release;
        if (local != null) return local;
        synchronized (this) {
            if (release != null) return release;
            HttpRequest req = HttpRequest.newBuilder(URI.create(RELEASE_URL))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", "libhttpclient/1.0.0.0")
                .GET().build();
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() != 200) {
                throw new IllegalStateException("获取 g79 release 配置失败: HTTP " + resp.statusCode());
            }
            JsonNode root = MAPPER.readTree(resp.body());
            String core = root.path("CoreServerUrl").asText(DEFAULT_CORE);
            String transferList = root.path("TransferServerUrl").asText(DEFAULT_TRANSFER_LIST);
            String transferHttp = root.path("TransferServerNewHttpUrl").asText(DEFAULT_TRANSFER_HTTP);
            release = new Release(blankTo(core, DEFAULT_CORE), blankTo(transferList, DEFAULT_TRANSFER_LIST),
                blankTo(transferHttp, DEFAULT_TRANSFER_HTTP));
            return release;
        }
    }

    public List<TransferServer> fetchTransferServers() throws Exception {
        Release r = ensureRelease();
        HttpRequest req = HttpRequest.newBuilder(URI.create(r.transferServerUrl()))
            .timeout(Duration.ofSeconds(20))
            .header("User-Agent", "libhttpclient/1.0.0.0")
            .GET().build();
        HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("获取中转服务器列表失败: HTTP " + resp.statusCode());
        }
        JsonNode root = MAPPER.readTree(resp.body());
        List<TransferServer> list = new ArrayList<>();
        if (root.isArray()) {
            for (JsonNode node : root) {
                String ip = node.path("ip").asText("");
                int signalPort = (int) X19Client.asLong(node.path("SignalWebPort"));
                List<Integer> ports = new ArrayList<>();
                JsonNode portsNode = node.path("ports");
                if (portsNode.isArray()) {
                    for (JsonNode p : portsNode) ports.add((int) X19Client.asLong(p));
                }
                if (!ip.isEmpty() && signalPort != 0 && !ports.isEmpty()) {
                    list.add(new TransferServer(ip, signalPort, List.copyOf(ports)));
                }
            }
        }
        return list;
    }

    public SelectedServer selectTransferServer() throws Exception {
        List<TransferServer> list = fetchTransferServers();
        if (list.isEmpty()) throw new IllegalStateException("没有可用的中转服务器");
        TransferServer server = list.get(RANDOM.nextInt(list.size()));
        int port = server.ports().get(RANDOM.nextInt(server.ports().size()));
        return new SelectedServer(server.ip() + ":" + port, server.ip() + ":" + server.signalWebPort());
    }

    public String getUserDetailName() throws Exception {
        if (playerName != null) return playerName;
        Release r = ensureRelease();
        String api = "/pe-user-detail/get";
        String body = "{}";
        HttpRequest req = HttpRequest.newBuilder(URI.create(r.coreServerUrl() + api))
            .timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/json; charset=utf-8")
            .header("User-Agent", "WPFLauncher/0.0.0.0")
            .header("user-id", userId)
            .header("user-token", X19Crypto.g79DynamicToken(api, body, userToken))
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build();
        HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("获取用户详情失败: HTTP " + resp.statusCode());
        }
        JsonNode root = MAPPER.readTree(resp.body());
        String name = root.path("entity").path("name").asText("");
        if (name.isBlank()) name = userId;
        playerName = name;
        return playerName;
    }

    public boolean roomExists(long roomId) {
        try {
            Release r = ensureRelease();
            String api = "/room-with-name";
            ObjectNode body = MAPPER.createObjectNode();
            body.put("name", Long.toString(roomId));
            body.put("uid", Long.parseLong(userId));
            String json = MAPPER.writeValueAsString(body);
            HttpRequest req = HttpRequest.newBuilder(URI.create(r.transferServerNewHttpUrl() + api))
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", "libhttpclient/1.0.0.0")
                .header("Content-Type", "application/json")
                .header("user-id", userId)
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() != 200) return false;
            JsonNode root = MAPPER.readTree(resp.body());
            JsonNode list = root.path("list");
            return list.isArray() && !list.isEmpty();
        } catch (Throwable t) {
            NeteaseExtension.gatewayDebug("[JavaAuth] 查询房间失败: " + t.getMessage());
            return false;
        }
    }

    /**
     * 生成 Tan 开房凭据：随机选一台中转服务器，生成 RakNet/Signaling 加密材料。
     */
    public RoomCredentials createRoomCredentials() throws Exception {
        if (userToken.isEmpty()) throw new IllegalStateException("缺少 user token");
        SelectedServer server = selectTransferServer();
        String raknetAddress = server.raknetAddress();
        String signalingAddress = server.signalingAddress();

        byte[] encryptedToken = X19Crypto.md5(userToken);
        byte[] raknetRand = X19Crypto.randomBytes(16);
        byte[] raknetAesRand = truncate16(aesEcbPkcs7(raknetRand, encryptedToken));
        byte[] encryptKeyBytes = concat(encryptedToken, raknetRand);
        byte[] decryptKeyBytes = concat(raknetRand, encryptedToken);

        byte[] signalingSeed = X19Crypto.randomBytes(16);
        byte[] signalingTicket = truncate16(aesEcbPkcs7(signalingSeed, userToken.getBytes(StandardCharsets.UTF_8)));

        long uid;
        try {
            uid = Long.parseUnsignedLong(userId);
        } catch (Throwable t) {
            throw new IllegalStateException("无效的 user id: " + userId);
        }
        String name = getUserDetailName();
        return new RoomCredentials(uid, name, raknetAddress, raknetRand, raknetAesRand,
            encryptKeyBytes, decryptKeyBytes, signalingAddress, signalingSeed, signalingTicket);
    }

    private static byte[] aesEcbPkcs7(byte[] data, byte[] key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        return cipher.doFinal(data);
    }

    private static byte[] truncate16(byte[] data) {
        return data.length <= 16 ? data : Arrays.copyOf(data, 16);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
