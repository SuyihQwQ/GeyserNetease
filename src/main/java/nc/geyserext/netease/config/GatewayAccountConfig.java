/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.config;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 单个网易开房账号的配置。
 *
 * <p>每个启用的账号会在扩展目录 {@code gateway/accounts/<id>/} 下运行一个独立房间实例；
 * 不同账号使用不同网易登录态，互不共享凭据。</p>
 */
public final class GatewayAccountConfig {
    /** 账号唯一标识，同时用作目录名和 webhook 中的 account 字段。 */
    @JsonProperty("id")
    public String id = "";

    /** 是否启用该账号。 */
    @JsonProperty("enabled")
    public boolean enabled = true;

    /** 登录方式：4399 / netease-email / netease-phone / netease-sms / sauth。 */
    @JsonProperty("login-mode")
    public String loginMode = "4399";

    /** 4399 用户名 / 网易邮箱 / 网易手机号。 */
    @JsonProperty("username")
    public String username = "";

    /** 4399 密码 / 网易密码；短信和 sauth 方式可留空。 */
    @JsonProperty("password")
    public String password = "";

    /** sauth 登录态 JSON；仅 login-mode=sauth 时使用。 */
    @JsonProperty("sauth")
    public String sauth = "";

    /** 网易登录设备指纹缓存文件；留空使用网关默认缓存。 */
    @JsonProperty("device-cache")
    public String deviceCache = "";

    /** 房间容量。 */
    @JsonProperty("capacity")
    public int capacity = 8;

    /** 房间密码；可留空。 */
    @JsonProperty("room-password")
    public String roomPassword = "";

    /** 房间 ProtocolID；网易 3.10 为 43。 */
    @JsonProperty("protocol-id")
    public int protocolId = 43;

    /** 房间 LevelID（base64 的 8 字节世界 ID）；留空会导致客户端无法开始游戏。 */
    @JsonProperty("level-id")
    public String levelId = "r6YhQdny6LU=";

    /** 房间版本字符串；网易 3.10 为 1.21.130.0。 */
    @JsonProperty("version-string")
    public String versionString = "1.21.130.0";

    /** 房间 GameType。 */
    @JsonProperty("game-type")
    public int gameType;

    /** 房间 MapID。 */
    @JsonProperty("map-id")
    public long mapId;

    /** 房间存活检查间隔（秒），连续 3 次查不到会自动重建。 */
    @JsonProperty("keepalive-seconds")
    public int keepaliveSeconds = 25;

    /** 可选：该账号单独使用的 webhook URL；留空使用全局 gateway.webhook.url。 */
    @JsonProperty("webhook-url")
    public String webhookUrl = "";

    /** 可选：该房间独立后端路由（开关 + 后端尝试列表）；关闭时使用全局 gateway.target。 */
    @JsonProperty("backend-routing")
    public GatewayBackendRoutingConfig backendRouting = new GatewayBackendRoutingConfig();

    /** 连续登录/凭据失败达到该次数后关闭该账号并报错，不再重试；<=0 使用默认值 8。 */
    @JsonProperty("login-failure-limit")
    public int loginFailureLimit = 8;

    /** 登录失败后的首次重试等待秒数，之后按 2 倍指数退避。 */
    @JsonProperty("login-retry-base-seconds")
    public int loginRetryBaseSeconds = 30;

    /** 登录失败重试等待上限（秒）。 */
    @JsonProperty("login-retry-max-seconds")
    public int loginRetryMaxSeconds = 300;
}
