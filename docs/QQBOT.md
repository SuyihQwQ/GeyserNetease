# 官方 QQ 机器人使用文档

GeyserNetEase 网关支持 **QQ 开放平台官方机器人**（QQ 官方 Bot）用于发布房间号：

- **房间变动公告**：房间创建 / 房间号变更时，向指定的 QQ 群发送房间号公告消息
- **@机器人回复**：机器人在群里被 @ 时，向 @ 机器人的人回复当前房间号；`@所有人` 不回复

> 说明：QQ 开放平台目前只开放了 **查询群公告列表** 接口（`GET /v2/groups/{group_openid}/announces`），
> 没有创建/修改群公告的接口。因此这里的“群公告”是通过机器人向群发送一条**群消息**公告，
> 不是修改 QQ 群资料里的群公告。见 [官方接口索引](https://bot.q.qq.com/wiki/develop/api-v2/autogen/)。

- 配置位置：`config.yml` → `gateway.qqbot`
- 实现代码：[GatewayQqBotService.java](../src/main/java/nc/geyserext/netease/gateway/GatewayQqBotService.java)
- 配置类：[GatewayQqBotConfig.java](../src/main/java/nc/geyserext/netease/config/GatewayQqBotConfig.java)

---

## 1. 前置准备

1. 打开 <https://q.qq.com>（QQ 开放平台），创建/管理机器人应用。
2. 在 **开发设置** 获取：
   - **AppID**
   - **AppSecret**（ClientSecret）
3. 将机器人**加入目标 QQ 群**（群聊能力需已开通）。
4. 确认机器人已开通 **群聊消息** 相关权限/事件：
   - 事件：`GROUP_AT_MESSAGE_CREATE`（群 @ 机器人消息）
   - 事件订阅 intent：`GROUP_AND_C2C_EVENT`（`1 << 25` = 33554432）——本扩展已内置
5. 如需**主动**群公告（不是回复，是房间变动时主动发），群主/管理员需要在群机器人资料卡中打开
   **「机器人主动在群聊内发言」** 开关，否则发送接口会返回 `40034105`。

### 如何获取 group_openid

`group_openid` 不是群号，是 QQ 开放平台给该机器人的群 OpenID。

最简单的方式：启用机器人并打开 `gateway.debug: true`（或 `debug-mode: true`）后，在群里 @ 机器人发一句话，然后看 Geyser 日志：

```text
[QQBot] 收到群@消息 group=<这里的值就是 group_openid> member=<member_openid> msg=<message_id>
```

把 `group=` 后面的值填到 `gateway.qqbot.group-openids` 即可。

另外，把机器人拉进群时会收到 `GROUP_ADD_ROBOT` 事件，日志也会打印：

```text
[QQBot] 机器人加入群聊 group_openid=<...> —— 可填入 gateway.qqbot.group-openids
```

`group-openids` 为空不影响机器人上线和 @ 回复（@ 回复用事件里的 group_openid），只是房间变动公告不会发。

> 同一个群对不同的机器人 `group_openid` 不同（QQ 开放平台的“唯一身份机制”），不能跨机器人复用。

---

## 2. 配置

```yaml
gateway:
  qqbot:
    # 是否启用官方 QQ 机器人
    enabled: true

    # QQ 开放平台应用 AppID / AppSecret（开发设置 → 开发信息）
    app-id: "你的AppID"
    client-secret: "你的AppSecret"

    # 接收房间号公告的群 group_openid 列表（可多个）
    group-openids:
      - "B2C3D4E5F6A1B2C3D4E5F6A1B2C3D4E5"

    # 房间公告总开关；具体发哪些类型由 announce-events 决定
    announce: true
    # 公告事件类型（默认 6 种，包含 room_closed；不含 room_update）
    announce-events: [room_alive, room_changed, room_recovered, room_recreated, room_dead, room_closed]
    # 是否公告 room_closed（关服/重载时仍存活房间）；默认 true，旧配置未列 room_closed 也生效
    announce-room-closed: true
    # 公告文本模板，占位符见下表；{event_label} 会自动填「房间可用/房间号已变更/…」
    announce-template: "【GeyserNetEase】{account} {event_label}：房间号 {room_id}（{room_name}）"
    # 房间失效（room_dead）专用模板
    announce-dead-template: "【GeyserNetEase】{account} 房间已失效，正在重新创建房间…"

    # 机器人在群里被 @ 时是否回复
    reply-on-mention: true
    # @机器人 回复的 Markdown 标题（第一行）
    reply-header: "当前可用房间"
    # @机器人 回复的 Markdown 每行模板，多账号每行一个
    reply-template: "{account}: {room_id}"

    # 开放平台 API 地址 / 获取 access token 地址（一般不用改）
    api-base: "https://api.bot.qq.com"
    token-url: "https://api.bot.qq.com/app/getAppAccessToken"
```

### 配置字段

| 字段 | 默认值 | 说明 |
|---|---|---|
| `enabled` | `false` | 是否启用 QQ 机器人 |
| `app-id` | `""` | QQ 开放平台 AppID |
| `client-secret` | `""` | QQ 开放平台 AppSecret |
| `group-openids` | `[]` | 接收房间号公告的群 group_openid（可多个，YAML 列表） |
| `announce` | `true` | 房间公告总开关 |
| `announce-events` | `[room_alive, room_changed, room_recovered, room_recreated, room_dead, room_closed]` | 公告事件白名单；可选 `room_alive` / `room_changed` / `room_recovered` / `room_recreated` / `room_dead` / `room_closed`，也支持 `all` / `*` |
| `announce-room-closed` | `true` | 是否公告 `room_closed`（代理关闭 / `/geyser reload` 时仍存活房间）；旧配置未列 `room_closed` 也默认生效，设 `false` 关闭 |
| `announce-template` | `【GeyserNetEase】{account} {event_label}：房间号 {room_id}（{room_name}）` | 公告文本模板（所有事件共用，不含特殊模板时） |
| `announce-dead-template` | `【GeyserNetEase】{account} 房间已失效，正在重新创建房间…` | `room_dead` 失效公告模板；留空回退 `announce-template` |
| `reply-on-mention` | `true` | 群里被 @ 时回复当前房间号（Markdown） |
| `reply-header` | `当前可用房间` | @ 回复的 Markdown 第一行标题 |
| `reply-template` | `{account}: {room_id}` | @ 回复的 Markdown 每行模板，多账号每行一个 |
| `api-base` | `https://api.bot.qq.com` | QQ 开放平台 API 地址 |
| `token-url` | `https://api.bot.qq.com/app/getAppAccessToken` | access token 获取地址 |

### 模板占位符

`announce-template`、`reply-template` 支持以下占位符（`reply-header` 是纯文本标题，不支持占位符）：

| 占位符 | 说明 |
|---|---|
| `{account}` | 账号 `id` |
| `{event}` | 事件 key（如 `room_changed`） |
| `{event_label}` | 事件中文名（`房间可用` / `房间号已变更` / `房间已恢复` / `房间已重建` / `房间失效` / `房间已关闭`） |
| `{old_room_id}` | 上一个房间号（`room_changed` 等事件可用，无则空） |
| `{room_id}` | 房间号 |
| `{room_name}` | 房间名称（固定为 `来和我一起玩吧！`，不可配置） |
| `{target}` | Transfer 目标地址 |
| `{host_nether_id}` | 网关 NetherNetID |
| `{status}` | 房间状态（`alive`） |
| `{recreations}` | 房间重建次数 |
| `{updated_at}` | `room.json` 更新时间 |

示例：

```yaml
announce-template: "【GeyserNetEase】网易本地联机房间号：{room_id}，进来一起玩！"
reply-header: "当前可用房间"
reply-template: "{account}: {room_id}"
```

---

## 3. 行为说明

### 3.1 房间状态公告

网关每 2 秒轮询 `room.json`，对配置 `announce-events` 中的事件向 `group-openids` 的每个群发送公告。
默认播 6 种关键状态（`announce-events` 默认包含 `room_closed`，`announce-room-closed: true` 时重载/关服也会通知）：

| 事件 | 默认公告 | 说明 |
|---|---|---|
| `room_alive` | ✅ | 首次拿到有效房间号 |
| `room_changed` | ✅ | 房间号变化（非重建） |
| `room_recovered` | ✅ | 失效后恢复 |
| `room_recreated` | ✅ | 自动重建成功（recreations 增加） |
| `room_dead` | ✅ | 真正有房间失效时公告；使用 `announce-dead-template` |
| `room_closed` | ✅ | 代理关闭/`/geyser reload`：仍存活房间的关闭通知（保留原房间号），默认播报 |
| `account_error` | ❌ | 登录/凭据失败（`login_failed`）或其他账号异常，**不广播到 QQ 群** |
| `room_update` | ❌ | 不公告（房间号/状态未变） |

- `room_dead` / `room_closed` 只在“此前成功公告过存活房间”的账号真正失效时公告一次；
  登录失败重试、启动时第一次读到的旧 `room_dead` 都不广播。
- 不想关服/重载时收到通知，可设 `announce-room-closed: false`；其他不需要的类型从 `announce-events` 删掉。
- 登录/凭据失败会被记录为 `account_error`，尝试次数与退避见账号配置的
  `login-failure-limit` / `login-retry-base-seconds` / `login-retry-max-seconds`。
- 多个群会依次发送；发送是异步的，不阻塞房间轮询。
- 每个账号的房间公告都会带上 `{account}`（模板默认已包含，便于区分多账号）。
- 公告是**主动消息**：受 QQ 开放平台频控限制（每个群每天有上限、时段限制 00:00–05:59 不可发）；
  并且需要群主/管理员在群机器人资料卡打开「机器人主动在群聊内发言」。
- 若发送失败，日志会打印 `QQBot 发送失败 ...`，不会重试。

### 3.2 @机器人回复

- 通过 QQ 开放平台 **WebSocket 网关** 长连接接收事件，订阅 intent：`GROUP_AND_C2C_EVENT (1<<25)`。
- 只处理 `GROUP_AT_MESSAGE_CREATE`（群 @ 机器人消息，content 已自动去掉 @机器人前缀）。
- 回复时使用**被动回复**（带原消息的 `msg_id` + `msg_seq`），在 60 分钟内有效；
  回复消息类型为 QQ 官方 **Markdown**（`msg_type: 2`，`markdown.content`），格式如下（多账号每行一个）：
  ```text
  当前可用房间
  account-1: 370844
  account-2: 370845
  ```
- `reply-header` 是第一行标题，`reply-template` 是每行模板。
- 没有存活房间时回复 `当前可用房间` + `暂无`。
- **不回复的情况**：
  - 事件 `mentions[].scope == "all"`（@全体成员）；
  - content 含 `@所有人` / `@全体成员` / `@everyone` / `<@everyone>` 等文本。
- 同一个 `msg_id` 的重复推送会去重（记录已处理的 message id）。
- 多个账号都有存活房间时，回复按 account 排序，每个账号一行（多账号自动适配）。
- 不在配置 `group-openids` 里的群也可以正常 @ 回复（事件里有 `group_openid` 即可）——
  `group-openids` 只决定**公告**发到哪些群。

### 3.3 调试行为

默认 INFO 级别只保留简洁结果：`[QQBot] 机器人已连接`、`[QQBot] 机器人已恢复会话`、群加入/退出等。
打开 `gateway.debug: true` 后额外输出：

```text
[QQBot] WebSocket 已连接: wss://...
[QQBot] 收到群@消息 group=... member=... msg=...
[QQBot] 群消息已发送 group=... msg_id=... HTTP 200 响应: {...}
[QQBot] access token 已刷新，有效期 7200s
[GeyserNetease] QQ 群消息发送失败 HTTP 400 ... err_code=40034105 ...
```

WebSocket 心跳看门狗：每收到一次网关报文（含 op 11 Heartbeat ACK）刷新 last_message_age_ms；
若超过 3 个心跳周期没有任何网关报文，扩展会主动 abort，并**主动释放 connectOnce 的等待锁**强制进入下一轮重连
（不依赖 Java HttpClient 在 abort 后是否回调 onClose/onError）；连接建立后 20 秒内未收到 Hello 也会强制重连；
旧连接迟到的 onOpen/onText/onClose/onError 会被忽略，不会覆盖新连接状态。重连先 Resume，会话失效（op 9）后清空 session 回到 Identify。
`/status` 的 `qqbot.last_message_age_ms` 可看最近一次网关消息距今毫秒数。

`/status` 中新增：

```json
{
  "qqbot_enabled": true,
  "qqbot_connected": true,
  "qqbot": {
    "enabled": true,
    "connected": true,
    "session_ready": true,
    "last_error": "",
    "group_openids": 1,
    "announce": true,
    "reply_on_mention": true,
    "last_message_age_ms": 12000
  }
}
```

其中 `session_ready=true` 表示已收到 QQ 网关的 READY（WebSocket 已建连并鉴权成功）；
`last_error` 可看最近一次 WebSocket 连接错误；`last_message_age_ms` 是最近一次网关报文（含 op 11 ACK）
距今毫秒数，心跳看门狗以此判断连接是否僵死。

---

## 4. QQ 开放平台协议细节

本扩展直接用 HTTP/WebSocket 调用官方接口，不依赖第三方 SDK。

### 4.1 获取 access_token

```http
POST https://api.bot.qq.com/app/getAppAccessToken
Content-Type: application/json

{"appId": "APPID", "clientSecret": "CLIENTSECRET"}
```

响应：

```json
{"access_token": "...", "expires_in": "7200"}
```

- `expires_in` 为字符串（也可能为数字），默认 7200 秒；
- 过期前 60 秒内再次获取会拿到新 token；本扩展会在过期前自动刷新；
- 失败时 HTTP 仍可能为 200，需看响应体 `code` / `message`；
- 官方文档：<https://bot.q.qq.com/wiki/develop/api-v2/dev-prepare/access-token.html>

后续所有 API 请求头：

```http
Authorization: QQBot <access_token>
```

### 4.2 发送群聊消息

```http
POST https://api.bot.qq.com/v2/groups/{group_openid}/messages
Authorization: QQBot <access_token>
Content-Type: application/json

{
  "msg_type": 0,
  "content": "文本内容",
  "msg_id": "被动回复时填，从 GROUP_AT_MESSAGE_CREATE 的 d.id 获取",
  "msg_seq": 1
}
```

- `msg_type: 0` 为纯文本。
- 不传 `msg_id` 为**主动消息**（房间公告用）；传 `msg_id` 为**被动回复**（@ 回复用，60 分钟内有效）。
- 相同 `msg_id` + `msg_seq` 重复发送会被去重；本扩展 @ 回复使用 `msg_seq: 1`。
- 官方文档：<https://bot.q.qq.com/wiki/develop/api-v2/autogen/api/v2_groups_group_openid_messages.post.html>

常见错误码：

| err_code | 含义 | 处理 |
|---|---|---|
| 40011027 | access_token 无效/过期 | 自动刷新 token 重试一次 |
| 40034105 | 群聊主动消息开关未开 | 群主/管理员在群机器人资料卡打开「机器人主动在群聊内发言」 |
| 40034100 | 主动消息超过频控 | 降低频率 |
| 40034111 | 00:00–05:59 不允许主动消息 | 等时段 |
| 40034101 / 40054003 | 机器人非群成员 | 先把机器人拉进群 |
| 40054013 | 用户拒收 | 停止发送 |
| 40034128 | 被动回复时间/次数超限 | 60 分钟内回复，最多 5 次（管理员 50 次） |
| 40054005 | 消息被去重 | 检查 msg_seq |

### 4.3 事件：GROUP_AT_MESSAGE_CREATE

事件订阅 intent：`GROUP_AND_C2C_EVENT`，值为 `1 << 25 = 33554432`。

事件体（`op: 0`, `t: "GROUP_AT_MESSAGE_CREATE"` 的 `d`）：

```json
{
  "id": "ROBOT1.0_xxx（消息 ID，用于被动回复）",
  "content": " 房间号 ",
  "group_openid": "B2C3...",
  "timestamp": "2026-12-19T22:00:00+08:00",
  "author": {
    "id": "A1B2...",
    "member_openid": "A1B2...",
    "member_role": "member",
    "username": "小明",
    "bot": false
  },
  "mentions": [
    {"member_openid": "...", "scope": "all", "is_you": false}
  ]
}
```

- `content` 已自动去除 @机器人的前缀。
- `author.member_openid` 是 @ 机器人的群成员（回复时用 `<@member_openid>` 前缀）。
- `mentions[].scope`：`all` = @全体成员，`single` = 指定对象；本扩展遇到 `all` 不回复。
- 官方文档：<https://bot.q.qq.com/wiki/develop/api-v2/autogen/event/group_at_message_create.html>

### 4.4 WebSocket 网关流程

1. `GET https://api.bot.qq.com/gateway` → `{"url": "wss://..."}`
2. 连接 WebSocket，收到 `op 10 Hello`，`d.heartbeat_interval` 为心跳间隔（毫秒）
3. 发送 `op 2 Identify`：

```json
{
  "op": 2,
  "d": {
    "token": "QQBot <access_token>",
    "intents": 33554432,
    "shard": [0, 1],
    "properties": {"$os": "linux", "$browser": "geyser-netease", "$device": "geyser-netease"}
  }
}
```

4. 收到 `op 0`、`t: READY`，`d.session_id` 用于 Resume
5. 按周期发送 `op 1` 心跳，`d` 为收到的最新 `s`；平台回 `op 11 Heartbeat ACK`
6. 断线重连时发 `op 6 Resume`（`session_id` + `seq`）；失败则重新 Identify
7. `op 7` = 服务端要求重连；`op 9` = 无效 session（本扩展会自动重连）

官方文档：<https://bot.q.qq.com/wiki/develop/api-v2/dev-prepare/api-call-guide.html>

---

## 5. 完整配置示例

```yaml
gateway:
  enabled: true
  accept-eula: true
  debug: false
  target: "direct.example.com:19133"
  webhook:
    url: ""
    secret: ""
    http-port: 0
  qqbot:
    enabled: true
    app-id: "1020xxxxxx"
    client-secret: "your-client-secret"
    group-openids:
      - "B2C3D4E5F6A1B2C3D4E5F6A1B2C3D4E5"
    announce: true
    announce-template: "【GeyserNetEase】{account} 房间号：{room_id}（{room_name}）"
    announce-dead-template: "【GeyserNetEase】{account} 房间已失效，正在重新创建房间…"
    reply-on-mention: true
    reply-header: "当前可用房间"
    reply-template: "{account}: {room_id}"
    api-base: "https://api.bot.qq.com"
    token-url: "https://api.bot.qq.com/app/getAppAccessToken"
  accounts:
    - id: "account-1"
      enabled: true
      login-mode: "sauth"
      sauth: '...'
```

---

## 6. 排查

| 现象 | 排查 |
|---|---|
| 日志 `qqbot 已启用但 app-id / client-secret 为空` | 填 `gateway.qqbot.app-id` 和 `client-secret` |
| `/status` 里 `qqbot_connected: false` | 看日志 `[QQBot] WebSocket 连接失败: ...`；确认 AppID/Secret 和网络 |
| 房间创建了但群里没有公告 | ① `announce: true`、`group-openids` 有值；② 群主/管理员打开「机器人主动在群聊内发言」；③ 看日志 `QQ 群消息发送失败 ... err_code=40034105` |
| 群里 @ 机器人没反应 | ① `reply-on-mention: true`；② QQ 开放平台开启了 `GROUP_AT_MESSAGE_CREATE` 事件；③ 打开 `gateway.debug: true` 看日志是否有 `收到群@消息`；④ 是否被判定为 @所有人 忽略 |
| 不知道 group_openid | 打开 `gateway.debug: true` 后 @ 一下机器人，看日志 `[QQBot] 收到群@消息 group=...` |
| 机器人回复了但没 @ 到人 | 回复内容开头为 `<@member_openid>`；若客户端不显示，可能需升级 QQ 客户端 |
| 发送报 `40034105` | 群主/管理员在群机器人资料卡打开「机器人主动在群聊内发言」 |
| 报 `40011027` | access token 过期，扩展会自动刷新重试；持续报错查 AppID/Secret |
| 公告发送失败无重试 | 这是设计行为（Webhook 同样无重试）；可配合 `/rooms` HTTP 查询轮询兜底 |
