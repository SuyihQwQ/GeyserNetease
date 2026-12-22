/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.config;

import com.fasterxml.jackson.annotation.JsonProperty;


public final class NeteaseConfig {
    /** 当前配置结构版本；修改字段/结构时 +1 并在 NeteaseConfigLoader 中补迁移。 */
    public static final int CURRENT_CONFIG_VERSION = 2;

    /** 默认占位地址；用户必须在扩展 config.yml 中改成自己的真实地址。 */
    public static final String DEFAULT_SERVER_ADDRESS = "example.com:19132";

    /** 配置结构版本（不带时视为 v1，由加载器自动迁移）。 */
    @JsonProperty("config-version")
    private int configVersion = CURRENT_CONFIG_VERSION;

    @JsonProperty("only-netease-clients")
    private boolean onlyNeteaseClients;
    @JsonProperty("debug-mode")
    private boolean debugMode;
    @JsonProperty("disconnect-message")
    private String disconnectMessage = "This server only accepts NetEase clients.";
    /** 修正网易客户端 ServerAddress（":0"）用的真实 host:port。 */
    @JsonProperty("server-address")
    private String serverAddress = DEFAULT_SERVER_ADDRESS;
    /** 是否开启 Java 侧逐包嗅探（写入 geyser-netease-java.log）。 */
    @JsonProperty("sniff")
    private boolean sniff;
    /** 是否发送 HyperZoneLogin（HZL）协作自定义负载（hzl:client-type / hzl:skin）。
     * 默认 true 保持与 HZL 部署兼容；未安装 HZL 的独立 Geyser 可设 false。 */
    @JsonProperty("hzl-integration")
    private boolean hzlIntegration = true;
    /** 插件内嵌网关（多账号开房 + 房间号 webhook + 仅 Transfer 直连模式）。 */
    @JsonProperty("gateway")
    private NeteaseGatewayConfig gateway = new NeteaseGatewayConfig();

    public int configVersion() { return configVersion; }
    public boolean onlyNeteaseClients() { return onlyNeteaseClients; }
    public boolean debugMode() { return debugMode; }
    public String disconnectMessage() { return disconnectMessage; }
    public String serverAddress() {
        return serverAddress == null || serverAddress.isBlank()
            ? DEFAULT_SERVER_ADDRESS : serverAddress.trim();
    }
    public boolean sniff() { return sniff; }
    public boolean hzlIntegration() { return hzlIntegration; }
    public NeteaseGatewayConfig gateway() {
        return gateway != null ? gateway : new NeteaseGatewayConfig();
    }
}
