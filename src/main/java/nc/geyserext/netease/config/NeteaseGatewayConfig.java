/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.config;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

/**
 * 插件内嵌网关配置。
 *
 * <p>插件负责纯 Java 多账号网关、房间号 webhook 与 HTTP 查询；网关固定使用
 * Transfer/limbo 直连模式，不再提供代理中转，也不再依赖 Go 二进制。</p>
 */
public final class NeteaseGatewayConfig {
    /** 是否启用插件内嵌网关。 */
    @JsonProperty("enabled")
    public boolean enabled;

    /**
     * 必须显式设为 true 才允许启动网关（表示已阅读并同意
     * https://eula.redstone.xin/neteasegateway）。
     */
    @JsonProperty("accept-eula")
    public boolean acceptEula;

    /** 是否向控制台输出网关详细日志（登录/Tan/信令/limbo 调试信息）。 */
    @JsonProperty("debug")
    public boolean debug;

    /** 玩家 Transfer 后的目标 Geyser/BDS 地址，格式 host:port。 */
    @JsonProperty("target")
    public String target = "";

    /** 上报给网易的房主地址；留空等于 target。 */
    @JsonProperty("server-address")
    public String serverAddress = "";

    /** TransferPacket 下发的地址；留空等于 target 主机部分。 */
    @JsonProperty("transfer-address")
    public String transferAddress = "";

    /** TransferPacket 下发的端口；0 等于 target 端口。 */
    @JsonProperty("transfer-port")
    public int transferPort;

    /** Webhook 推送与 HTTP 查询配置。 */
    @JsonProperty("webhook")
    public GatewayWebhookConfig webhook = new GatewayWebhookConfig();

    /** 官方 QQ 机器人：房间变动群公告 + @机器人回复房间号。 */
    @JsonProperty("qqbot")
    public GatewayQqBotConfig qqbot = new GatewayQqBotConfig();

    /** 多账号列表；每个启用的账号创建一个独立房间。 */
    @JsonProperty("accounts")
    public List<GatewayAccountConfig> accounts = new ArrayList<>();
}
