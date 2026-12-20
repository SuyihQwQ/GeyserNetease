/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.config;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 房间号 webhook 配置。
 *
 * <p>支持两种获取方式：房间变化时主动 POST 到 {@link #url}；或开启
 * {@link #httpPort} 后通过 HTTP {@code GET /rooms} 查询当前所有房间号。</p>
 */
public final class GatewayWebhookConfig {
    /** 房间创建/变更/失效时 POST JSON 的地址；留空不推送。 */
    @JsonProperty("url")
    public String url = "";

    /** 推送时附带 {@code X-Gateway-Secret} 请求头的密钥；可留空。 */
    @JsonProperty("secret")
    public String secret = "";

    /** 查询接口端口；0 表示关闭 HTTP 查询服务。 */
    @JsonProperty("http-port")
    public int httpPort;

    /** 查询接口监听地址；默认只监听本机。 */
    @JsonProperty("http-bind")
    public String httpBind = "127.0.0.1";

    /** 查询接口 token；非空时要求 {@code ?token=} 或 {@code X-Webhook-Secret}。 */
    @JsonProperty("http-token")
    public String httpToken = "";
}
