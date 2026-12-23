/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.config;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

/**
 * 单个房间（账号）的 Velocity 后端尝试列表。
 *
 * <p>开启后，GeyserNetease 网关在玩家进入该房间时，把 {@link #attempts} 中的
 * Velocity server 名（`velocity.toml` 的 `[servers]` 注册名，按顺序）通过
 * `hzl:backend-route` 自定义负载交给 HyperZoneLogin（HZL）；HZL 在玩家放行时
 * 按顺序尝试连接这些服务器，全部失败时回退 Velocity 原有初始服务器选择。</p>
 */
public final class GatewayBackendRoutingConfig {
    /** 是否启用该房间的 Velocity 后端尝试列表；关闭时不影响 Velocity 原有初始选服。 */
    @JsonProperty("enabled")
    public boolean enabled;

    /** Velocity 后端尝试列表（server 名，按顺序）；例如 ["lobby", "survival"]。 */
    @JsonProperty("attempts")
    public List<String> attempts = new ArrayList<>();
}
