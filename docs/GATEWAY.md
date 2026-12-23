# 插件内嵌网关使用文档

> 配置文件带结构版本：`config.yml` 的 `config-version: 2`（见 [CONFIG.md](CONFIG.md)）。
> 旧配置无该字段时视为 v1，加载前自动迁移并备份为 `config.yml.v1.bak`。

GeyserNetEase 扩展 jar 内置**纯 Java 网易开房网关**，负责多账号、房间号检测、Webhook
推送和 HTTP 查询。网易登录、Tan 开房与 NetherNet 信令/limbo 全部由 Java 协议栈执行，
不再打包或启动 Go 网关二进制。部署时只需要一个 `GeyserNeteaseExtension.jar`。

> 仅适配 Geyser 2.12.2 与网易 3.10（协议 898）；旧 Geyser / 旧网易协议适配已移除。

网关固定使用 **Transfer/limbo 直连模式**：

```text
网易客户端 → 网关本地 limbo（登录/资源包/最小 StartGame）
           → TransferPacket → 目标 Geyser/BDS（真实客户端 IP）
```

不再提供 PROXY Protocol / 字节级代理中转模式。

> 引擎说明：当前版本只使用纯 Java 网关，不再提供 `gateway.engine` / `gateway.binary`
> 配置项；旧配置中的这两个字段会被忽略。

---

## 1. 快速开始

1. 确认 Geyser 2.12.2、Java 21（libdatachannel 原生库由 Geyser 提供）。
2. 把扩展 jar 放入 Geyser 的 `extensions/` 目录并启动一次，生成
   `extensions/geyser-netease/config.yml`。
3. 编辑 `config.yml`：

```yaml
gateway:
  enabled: true
  accept-eula: true                 # 同意 https://eula.redstone.xin/neteasegateway
  target: "direct.example.com:19133" # 玩家 Transfer 后的目标 Geyser/BDS 地址
  accounts:
    - id: "account-1"
      enabled: true
      login-mode: "4399"
      username: "你的4399账号"
      password: "你的密码"
```

4. 重启 Geyser（或重启服务器）。日志中应看到：

```text
[GeyserNetease] 内嵌网关已启动：账号=1，目标=direct.example.com:19133
[JavaGateway/account-1] 登录成功（方式=4399）uid=...
[JavaGateway/account-1] 房间创建成功 room_id=xxxxxx ...
[GeyserNetease] account-1 房间可用 room_id=xxxxxx
```

5. 在网易客户端「本地联机」输入日志/Webhook/HTTP 接口给出的房间号即可进入。

---

## 2. 配置项

### 2.1 `gateway` 全局配置

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `enabled` | `false` | 是否启用插件内嵌网关 |
| `accept-eula` | `false` | 必须显式设为 `true`（阅读并同意 https://eula.redstone.xin/neteasegateway） |
| `debug` | `false` | 输出网关详细日志（登录/Tan/信令/limbo 调试信息） |
| `target` | `""` | **必填**，玩家 Transfer 后直连的目标 Geyser/BDS，格式 `host:port` |
| `server-address` | `""` | 上报给网易的房主地址；留空等于 `target` |
| `transfer-address` | `""` | TransferPacket 地址；留空等于 `target` 主机部分 |
| `transfer-port` | `0` | TransferPacket 端口；`0` 等于 `target` 端口 |

### 2.2 `gateway.webhook`

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `url` | `""` | 房间创建/变更/失效时 POST JSON 的地址；留空不推送 |
| `secret` | `""` | 非空时推送附带 `X-Gateway-Secret` 请求头 |
| `http-port` | `0` | 开启 HTTP 查询接口的端口；`0` 关闭 |
| `http-bind` | `127.0.0.1` | 查询接口监听地址；公网使用请加防火墙/反向代理 |
| `http-token` | `""` | 非空时查询接口要求 `?token=` 或 `X-Webhook-Secret`；`http-bind` 非回环地址时必填，否则拒绝启动 |

### 2.2.1 `gateway.qqbot`（官方 QQ 机器人）

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `enabled` | `false` | 是否启用官方 QQ 机器人 |
| `app-id` | `""` | QQ 开放平台 AppID |
| `client-secret` | `""` | QQ 开放平台 AppSecret |
| `group-openids` | `[]` | 接收房间号公告的群 group_openid 列表 |
| `announce` | `true` | 房间公告总开关 |
| `announce-events` | 5 种关键事件 | 公告事件白名单，见下方事件表 |
| `announce-template` | 见 config.yml | 公告模板，含 `{event_label}` 等占位符 |
| `announce-dead-template` | 见 config.yml | `room_dead` 失效公告模板；留空回退 `announce-template` |
| `reply-on-mention` | `true` | 被 @ 时回复当前房间号（@所有人 不回复） |
| `reply-header` | `当前可用房间` | @ 回复的 Markdown 第一行标题 |
| `reply-template` | `{account}: {room_id}` | @ 回复的 Markdown 每行模板，多账号每行一个 |
| `api-base` | `https://api.bot.qq.com` | QQ 开放平台 API 地址 |
| `token-url` | `https://api.bot.qq.com/app/getAppAccessToken` | access token 地址 |

完整说明见 **[QQBOT.md](QQBOT.md)**。

### 2.3 `gateway.accounts[]` 账号配置

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `id` | `""` | 唯一账号标识，用作目录名与 Webhook 的 `account` 字段；非法字符会替换为 `_` |
| `enabled` | `true` | 是否启动该账号 |
| `login-mode` | `4399` | `4399` / `netease-email` / `netease-phone` / `netease-sms` / `sauth` |
| `username` | `""` | 4399 用户名 / 网易邮箱 / 网易手机号 |
| `password` | `""` | 密码；`netease-sms` 与 `sauth` 可留空 |
| `sauth` | `""` | `login-mode: sauth` 时的 sauth 登录态 JSON |
| `device-cache` | `""` | 网易设备指纹缓存文件；留空使用网关默认缓存 |
| `capacity` | `8` | 房间容量 |
| `room-password` | `""` | 房间密码；可留空 |
| `protocol-id` | `43` | 网易 3.10 为 43 |
| `level-id` | `r6YhQdny6LU=` | 房间 LevelID；留空会导致客户端无法开始游戏 |
| `version-string` | `1.21.130.0` | 房间版本字符串 |
| `game-type` | `0` | 房间 GameType |
| `map-id` | `0` | 房间 MapID |
| `keepalive-seconds` | `25` | 存活检查间隔；连续 3 次查不到自动重建房间 |
| `login-failure-limit` | `8` | 连续失败（登录/凭据/房间运行）达到该次数后关闭该账号并报错，不再重试（<=0 默认 8） |
| `login-retry-base-seconds` | `30` | 登录失败后的首次重试等待秒数，之后按 2 倍指数退避 |
| `login-retry-max-seconds` | `300` | 登录失败重试等待上限（秒） |
| `webhook-url` | `""` | 可选：该账号单独使用的 Webhook URL；留空使用全局 `gateway.webhook.url` |
| `backend-routing.enabled` | `false` | 可选：是否启用该房间独立后端路由；关闭时沿用全局 `gateway.target` |
| `backend-routing.attempts` | `[]` | 后端尝试列表（按顺序 TCP 探测，第一个可达的用于 TransferPacket）；格式 `host:port` |
| `backend-routing.timeout-millis` | `1500` | 单个后端 TCP 探测超时（毫秒） |
| `backend-routing.fallback-target` | `true` | 尝试列表全部不可达时是否回退到全局 `gateway.target`（沿用 `transfer-address` / `transfer-port` 覆盖） |

> `room-name` 已从账号配置中移除：网易端无法正常修改房间名称，房间名固定使用客户端内置标题「来和我一起玩吧！」。
> 旧配置里残留的 `room-name` 字段会被忽略。

### 2.3.1 房间独立后端路由

默认所有房间的玩家都通过全局 `gateway.target` 做 Transfer。若希望**每个房间**把进入的玩家送到不同的后端，或按列表做故障转移，可在账号下配置 `backend-routing`：

```yaml
gateway:
  target: "direct.example.com:19133"
  accounts:
    - id: "lobby-a"
      enabled: true
      # ...
      backend-routing:
        enabled: true
        attempts:
          - "direct-a.example.com:19133"   # 先探测这个
          - "direct-b.example.com:19133"   # 不可达时再探测这个
        timeout-millis: 1500
        fallback-target: true               # 全部不可达时回退到全局 target
```

行为：

- `enabled: false`（默认）：完全忽略 `attempts`，与旧版本一致使用全局 `gateway.target` 与 `transfer-address` / `transfer-port` 覆盖。
- `enabled: true`：玩家在房间 limbo 完成资源包流程后，网关按 `attempts` 顺序对每个 `host:port` 做 TCP 连接探测（超时 `timeout-millis`），选中**第一个可达后端**并发送 `TransferPacket`。
- 尝试列表全部不可达时：
  - `fallback-target: true`：回退到全局 `gateway.target`（沿用全局 `transfer-address` / `transfer-port` 覆盖）；
  - `fallback-target: false`：断开并记录 `[JavaLimbo] 没有可用后端`。
- `attempts` 中的地址直接作为 Transfer 地址使用（不再套用全局 `transfer-address` / `transfer-port`）；格式 `host:port`，IPv6 使用 `[addr]:port`。
- 每个房间独立判断；不同账号可配置不同后端列表。后端探测发生在玩家进入房间时，因此后端临时故障时后续玩家会自动尝试下一个。

### 2.4 登录方式说明

| `login-mode` | 需要字段 | 说明 |
|---|---|---|
| `4399` | `username`、`password` | 4399 账号登录 |
| `netease-email` | `username`（完整邮箱）、`password` | 网易邮箱 + 密码 |
| `netease-phone` | `username`（11 位手机号）、`password` | 网易手机号 + 密码 |
| `netease-sms` | `username`（11 位手机号） | 需要验证码：在账号目录写入 `smscode.txt`（网关会轮询读取） |
| `sauth` | `sauth` | 直接使用已有 sauth 登录态 JSON |

> 4399/网易登录有频率限制；账号登录失败后 Java 运行时会等待并自动重试。连续失败时请检查
> 账号密码/风控，避免频繁重试触发更严格限制。

---

## 3. 多账号与运行目录

每个启用的账号在扩展目录下拥有独立目录：

```text
extensions/geyser-netease/
└── gateway/
    └── accounts/
        ├── account-1/
        │   ├── room.json     # 房间状态（room_id/status/updated_at/...）
        │   ├── room.txt      # 仅房间号
        │   └── smscode.txt   # 仅 netease-sms 等待验证码时出现
        └── account-2/
            └── ...
```

- 每个账号对应一个独立 Java 运行时和独立房间，可同时在线。
- 插件每 2 秒读取一次 `room.json`，房间号或状态变化时更新状态并推送 Webhook。
- 房间断开/失效后自动重建；插件停止时会优雅结束所有账号运行时。
- **代理/服务器关闭或 `/geyser reload` 时**：管理器会对仍存活的房间广播 `room_closed`（Webhook + QQ 群），等待发送队列 flush 后再停止账号、QQ 机器人与 Webhook；重载后新房间会广播 `room_alive`。
- `config.yml` 内含账号明文密码，请限制扩展目录访问权限。

---

## 4. 房间号 Webhook

### 4.1 主动推送

> Webhook 的完整字段说明、事件示例、接收端代码和排查方法见 **[WEBHOOK.md](WEBHOOK.md)**。

配置 `gateway.webhook.url`（或账号级 `webhook-url`）后，房间状态变化时插件会 POST：

```json
{
  "event": "room_alive",
  "account": "account-1",
  "room_id": 547013,
  "room_name": "来和我一起玩吧！",
  "target": "direct.example.com:19133",
  "host_nether_id": "14385294316050338839",
  "status": "alive",
  "recreations": 0,
  "updated_at": "2026-12-19T12:00:00+08:00",
  "timestamp": 1766116800000,
  "time": "2026-12-19T04:00:00Z"
}
```

`event` 含义：

| 事件 | 触发条件 |
|---|---|
| `room_alive` | 首次拿到有效房间号 |
| `room_changed` | 房间号变化（非重建） |
| `room_recovered` | 失效后恢复同一房间号 |
| `room_recreated` | 自动重建成功（recreations 增加） |
| `room_dead` | 房间失效/房间号变为 0 |
| `room_closed` | 代理关闭/`/geyser reload` 时仍存活的房间 |
| `room_update` | 房间号不变但状态字段变化 |
| `account_error` | 登录/凭据失败（`status: login_failed`，不广播 QQ 群） |

请求头：

```text
Content-Type: application/json; charset=utf-8
User-Agent: GeyserNetease/<BUILD_TAG>
X-Gateway-Secret: <gateway.webhook.secret，非空时>
```

推送失败只记录日志，不阻塞网关。

### 4.2 HTTP 查询（拉取模式）

开启 `gateway.webhook.http-port` 后：

```bash
# 获取所有账号当前房间号
curl http://127.0.0.1:8765/rooms

# 启用 http-token 后
curl -H "X-Webhook-Secret: 你的token" http://127.0.0.1:8765/rooms
# 或
curl "http://127.0.0.1:8765/rooms?token=你的token"

# 健康检查
curl http://127.0.0.1:8765/health

# 诊断信息（账号状态、重建次数、房间状态等）
curl http://127.0.0.1:8765/status
```

`GET /webhook/rooms` 与 `/rooms` 返回相同内容；`/status` 返回账号运行时与房间诊断信息。
查询接口响应带 `Access-Control-Allow-Origin: *` 并支持 `OPTIONS` 预检，可供网页直接跨域读取。`/rooms` 返回示例：

```json
{
  "rooms": [
    {
      "account": "account-1",
      "room_id": 547013,
      "room_name": "来和我一起玩吧！",
      "target": "direct.example.com:19133",
      "host_nether_id": "14385294316050338839",
      "status": "alive",
      "recreations": 0,
      "updated_at": "2026-12-19T12:00:00+08:00",
      "process_alive": true
    }
  ],
  "timestamp": 1766116800000
}
```

`/status` 返回示例：

```json
{
  "ok": true,
  "mode": "transfer-limbo",
  "started_at": "2026-12-19T04:00:00Z",
  "target": "direct.example.com:19133",
  "debug": false,
  "webhook_enabled": true,
  "http_port": 8765,
  "accounts": [
    {
      "account": "account-1",
      "pid": 2842475,
      "alive": true,
      "restarts": 0,
      "started_at": "2026-12-19T04:00:01Z",
      "next_restart_at": "",
      "last_exit_code": null,
      "last_exit_at": "",
      "last_error": "",
      "room_id": 547013,
      "room_status": "alive",
      "room_updated_at": "2026-12-19T04:00:05+08:00"
    }
  ]
}
```

---

## 5. Transfer/limbo 流程

1. 网关创建网易本地联机房间，并向网易上报房主 `NetherNetID` 和 `ServerAddress`。
2. 玩家输入房间号加入后，通过 NetherNet 连到网关。
3. 网关本地处理 Bedrock 登录、资源包协商和最小 `StartGame`（limbo）。
4. 网关发送 `TransferPacket`，客户端直接连接 `gateway.target`。
5. 目标 Geyser 看到的是玩家真实 IP，不经过网关代理中转，也不受网关转发链路限制。

注意：

- `target` 必须从玩家网络可达；若 `target` 与上报给网易的地址不同，单独配置 `server-address`。
- 目标 Geyser 需要安装本扩展（直连后的网易登录链与 UUID 逻辑相同）。
- 若 Geyser 配置过 `advanced.bedrock.haproxy-protocol-whitelisted-ips`，使用 Transfer 直连时请清空，否则直连玩家可能被拒绝。

---

## 6. 构建

```bash
./gradlew shadowJar
```

产物：`build/libs/GeyserNeteaseExtension.jar`，已包含纯 Java 网关协议栈，无需额外构建或复制 Go 二进制。

---

## 7. 故障排查

| 现象 | 排查 |
|---|---|
| 日志提示 `gateway.accept-eula 不是 true` | 把 `gateway.accept-eula` 改为 `true` 并重启 |
| 日志提示 `gateway.target 为空` | 填写玩家可访问的 `host:port` |
| 账号启动后登录失败 | 查看 `[JavaGateway/<id>]` 日志：账号密码错误、登录风控、sauth 失效等；运行时会自动重试，连续失败达到 `login-failure-limit` 后关闭该账号并打 ERROR 日志，不再重试 |
| 房间号一直不出现 | 确认账号登录成功、`房间创建成功` 日志出现；检查 `gateway/accounts/<id>/room.json` |
| Webhook 没收到 | 检查 `gateway.webhook.url`、网络可达性、日志中的 HTTP 状态码/推送失败信息 |
| `/rooms` 访问 401 | 检查 `http-token`，使用 `?token=` 或 `X-Webhook-Secret` |
| 玩家加入房间后没有 Transfer | 检查网关日志中的 limbo/status=4/Transfer 日志；确认目标 Geyser 已装本扩展且 `target` 对玩家可达 |
| 日志出现 `no network path to this server was found` / `juice: Send failed, errno=101` | Java limbo 已只绑定 IPv4 候选；放行服务器 UDP（limbo 使用独立随机端口，不是 19132/19133），开启 `gateway.debug: true` 查看 `ICE URL` 与 `ICE 仅使用 IPv4 绑定地址` 日志；确认主机可访问网易 TURN/STUN 服务器 |
| 多账号只想启用部分 | 把对应账号的 `enabled` 设为 `false`；`id` 必须唯一 |
| 代理关闭或 `/geyser reload` 时群里没有“房间已关闭” | 默认 `announce-events` 不含 `room_closed`（避免打扰）；需要时把它加入即可。确认该账号此前成功公告过存活房间，关闭/重载时会先 flush QQ/Webhook 队列再停止 |

更多日志排查可临时设置 `gateway.debug: true`（输出较详细，排查完建议关闭）。

### 4399 登录失败排查

先设置 `gateway.debug: true`，在日志中过滤 `[JavaGateway/账号id]` 和 `[4399]`：

```text
[4399] 开始登录
[4399] oauth.html HTTP 200 code=... login_url_len=...
[4399] 登录页 html_len=... hidden_fields=...
[4399] authorize.do HTTP ... hidden_fields=... captcha=false
[4399] loginAndAuthorize.do HTTP ... body_len=...
[4399] 登录结果: code=100 message=...
[4399] 登录结果成功: uid=... stateLen=...
```

- 看不到 `[4399]` 日志 → 不是 4399 登录流程（检查 `login-mode` 和 build tag）
- `captcha=true` → 4399 要求图形验证码，内嵌网关不支持验证码回调；先在 4399 客户端/网页完成验证
- 登录结果 `code=105` 或 `message` 含「该账号异常」→ 4399 风控，先去 4399 官方客户端完成手机号验证/申诉
- 提示实名认证 → 先在 4399 官方客户端/网页完成实名
- `login-otp 成功` 之前的错误 → x19 认证；之后的错误看 `x19 认证成功` / `g79 用户信息` / `登录成功` 判断
- 4399 OAuth 成功（`[4399] 登录结果成功`）后才进入 x19：后续失败看 `[JavaAuth] login-otp 成功`、`启动器最新版本` 等日志


### 调试日志说明

默认（INFO）只保留关键事件，启动和房间状态日志已简化：

- 启动：`build` 信息、`内嵌网关已启动`、账号登录成功、房间创建/可用/失效
- 失败：登录重试、达到阈值关闭账号、Webhook/QQ 发送失败
- 其余逐条认证、Tan、信令、limbo、配方/方块映射细节都移动到 debug

设置 `gateway.debug: true` 或顶层 `debug-mode: true` 后输出详细诊断日志（排查完建议关闭）。
`gateway.debug` 只影响网关相关日志；`debug-mode` 同时影响扩展其它模块。

为减少刷屏，高频日志已简化：`CANDIDATEADD` 不逐条打印、`/rooms` 200 成功请求不打印、
正常轮询不输出、`TanNewGuestResponse` 不再打印误导性的 `errorCode`（其线格式未完全确认，
负数 errorCode 是无害噪音）。重复的 `account_error` / `room_dead` 只在首次进入该状态时推送一次。

#### 日志前缀

```text
[GeyserNetease] ...               扩展启动 / 网关编排 / 房间可用·失效 / 信令
[JavaGateway/<account-id>] ...    对应账号的纯 Java 运行时（登录 / 凭据 / 建房 / 重试）
[Tan] ...                         Tan RakNet 客户端（endpoint=...）
[JavaLimbo] ...                   Java limbo 玩家状态机（conn=... addr=...）
[QQBot] ...                       官方 QQ 机器人（WebSocket / 群消息）
```

#### 关键调试字段

- **账号登录**：`开始登录：方式=` → `登录态获取成功` → `x19 认证成功：entityId=... tokenLength=...`
  → `g79 用户信息：uid=... name=...` → `登录成功（方式=...）uid=... name=...`
- **账号失败与重试**：`房间运行失败（连续第 N/limit 次）...；Ns 后重试`、`登录失败 连续 N 次，已关闭该账号并停止重试`
- **房间状态**：`房间可用 room_id=...`、`房间失效 room_id=...`；登录/凭据失败只产生 `account_error`，不广播 QQ
- **Tan**：`endpoint=host:port`、`uid`、`room_id`
- **NetherNet 信令**：`from=... connectionId=... type=...`、`handlers=<当前 handler 数>`
- **JavaLimbo**：`conn=<connectionId> addr=<远端地址>`、`protocol=`、`GameVersion=`
- **QQBot**：`group=... member=... msg=... content=...`、`msg_id=...`、`耗时 ...ms`、`message_id=...`、`err_code=...`
- **Webhook**：`event=... url=... body=...`、HTTP 状态码、耗时、响应片段
- **HTTP 查询**：来源地址、`/rooms` 返回条数、401/200

#### `/status` 诊断快照

`GET /status` 现在包含：

```json
{
  "ok": true,
  "build": "geyser2.12.2-netease898-...",
  "engine": "java",
  "mode": "transfer-limbo",
  "started_at": "2026-12-19T14:06:00Z",
  "uptime_seconds": 120,
  "target": "direct.example.com:19133",
  "debug": true,
  "webhook_enabled": true,
  "http_port": 8765,
  "qqbot_enabled": true,
  "qqbot_connected": true,
  "qqbot": {
    "enabled": true,
    "connected": true,
    "session_ready": true,
    "last_error": "",
    "group_openids": 1,
    "announce": true,
    "announce_events": ["room_alive", "room_changed", "room_recovered", "room_recreated", "room_dead"],
    "reply_on_mention": true,
    "last_message_age_ms": 12000
  },
  "accounts": [
    {
      "account": "account-1",
      "engine": "java",
      "alive": true,
      "restarts": 0,
      "room_id": 952597,
      "room_status": "alive",
      "room_updated_at": "2026-12-19T14:06:02Z",
      "last_error": "",
      "disabled": false,
      "disabled_reason": "",
      "login_failures": 0,
      "login_failure_limit": 8,
      "login_retry_base_seconds": 30,
      "login_retry_max_seconds": 300
    }
  ]
}
```

`build` 用于确认当前运行的扩展构建；`uptime_seconds` 用于判断是否频繁重启；
`qqbot.session_ready=true` 表示已收到 READY（WebSocket 已建连并鉴权成功）。
