/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.config;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

/**
 * 单个房间（账号）独立的后端路由配置。
 *
 * <p>开启后，玩家进入该房间的 limbo 时按 {@link #attempts} 顺序尝试 TCP 连接，
 * 选择第一个可达的 Java 后端地址并发送 {@code TransferPacket}；全部不可达时可按
 * {@link #fallbackTarget} 回退到全局 {@code gateway.target}。</p>
 */
public final class GatewayBackendRoutingConfig {
    /** 是否启用该房间独立后端路由；关闭时完全沿用全局 gateway.target / transfer-*。 */
    @JsonProperty("enabled")
    public boolean enabled;

    /** 后端尝试列表，按顺序探测；格式 host:port（IPv6 使用 [addr]:port）。 */
    @JsonProperty("attempts")
    public List<String> attempts = new ArrayList<>();

    /** 单个后端 TCP 探测超时（毫秒），默认 1500。 */
    @JsonProperty("timeout-millis")
    public int timeoutMillis = 1500;

    /** 尝试列表全部不可达时是否回退到全局 gateway.target；默认 true。 */
    @JsonProperty("fallback-target")
    public boolean fallbackTarget = true;
}
