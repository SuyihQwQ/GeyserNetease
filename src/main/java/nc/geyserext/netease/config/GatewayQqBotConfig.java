/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.config;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

/**
 * 官方 QQ 机器人（QQ 开放平台）配置。
 *
 * <p>功能：</p>
 * <ul>
 *   <li>房间号创建/变更时，向 {@code group-openids} 中的群发送房间号公告</li>
 *   <li>机器人在群里被 @ 时，向 @ 的人回复当前房间号（@所有人 不回复）</li>
 * </ul>
 */
public final class GatewayQqBotConfig {
    /** 是否启用官方 QQ 机器人。 */
    @JsonProperty("enabled")
    public boolean enabled;

    /** QQ 开放平台应用 AppID。 */
    @JsonProperty("app-id")
    public String appId = "";

    /** QQ 开放平台应用 AppSecret（Client Secret）。 */
    @JsonProperty("client-secret")
    public String clientSecret = "";

    /** 接收房间号公告的群 group_openid 列表（可多个）。 */
    @JsonProperty("group-openids")
    public List<String> groupOpenids = new ArrayList<>();

    /** 房间公告总开关。为 true 时按 announce-events 中的事件类型公告。 */
    @JsonProperty("announce")
    public boolean announce = true;

    /**
     * 哪些房间事件向群里公告。默认只公告必要状态变化（不包含 room_closed，避免每次重载都打扰）；
     * 可选 room_alive / room_changed / room_recovered / room_recreated / room_dead / room_closed。
     */
    @JsonProperty("announce-events")
    public List<String> announceEvents = new ArrayList<>(List.of(
        "room_alive", "room_changed", "room_recovered", "room_recreated", "room_dead", "room_closed"));

    /** 是否公告 room_closed（代理关闭 / `/geyser reload` 时仍存活房间的关闭通知）；默认 true。 */
    @JsonProperty("announce-room-closed")
    public boolean announceRoomClosed = true;

    /** 公告文本模板，支持 {event_label} {event} {old_room_id} 等占位符（完整列表见 docs/QQBOT.md）。 */
    @JsonProperty("announce-template")
    public String announceTemplate = "【GeyserNetEase】{account} {event_label}：房间号 {room_id}（{room_name}）";

    /** room_dead（房间失效）公告模板；留空则回退使用 announce-template。 */
    @JsonProperty("announce-dead-template")
    public String announceDeadTemplate = "【GeyserNetEase】{account} 房间已失效，正在重新创建房间…";

    /** 机器人在群里被 @ 时是否回复当前房间号。 */
    @JsonProperty("reply-on-mention")
    public boolean replyOnMention = true;

    /** @机器人 回复的 Markdown 第一行标题。 */
    @JsonProperty("reply-header")
    public String replyHeader = "当前可用房间";

    /** @机器人 每行房间的 Markdown 模板，占位符同 announce-template；多账号时每行一个。 */
    @JsonProperty("reply-template")
    public String replyTemplate = "{account}: {room_id}";

    /** QQ 开放平台 API 地址（一般无需修改）。 */
    @JsonProperty("api-base")
    public String apiBase = "https://api.bot.qq.com";

    /** 获取 access token 的地址（一般无需修改）。 */
    @JsonProperty("token-url")
    public String tokenUrl = "https://api.bot.qq.com/app/getAppAccessToken";
}
