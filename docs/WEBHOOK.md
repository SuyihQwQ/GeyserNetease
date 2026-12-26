# GeyserNetEase 网关 Webhook 文档

本文档说明 GeyserNetEase 扩展内嵌纯 Java 网关的房间号 Webhook（主动推送）以及可选的 HTTP 拉取接口。

- 配置文件：[config.yml](../src/main/resources/config.yml) 的 `gateway.webhook` 与 `gateway.accounts[].webhook-url`
- 相关代码：[GatewayWebhookClient.java](../src/main/java/nc/geyserext/netease/gateway/GatewayWebhookClient.java)、[NeteaseGatewayManager.java](../src/main/java/nc/geyserext/netease/gateway/NeteaseGatewayManager.java)、[GatewayHttpServer.java](../src/main/java/nc/geyserext/netease/gateway/GatewayHttpServer.java)
- 网关总览：[GATEWAY.md](GATEWAY.md)

---

## 1. 工作原理

```text
账号运行时创建/重建/失效房间
        │
        ▼
写入 gateway/accounts/<id>/room.json
        │
        ▼  每 2 秒轮询
NeteaseGatewayManager 检测到可见状态变化
        │
        ├── POST JSON 到 webhook.url（或账号级 webhook-url）
        └── 同时更新 /rooms、/status 的内存快照
```

要点：

- 插件每 **2 秒**读取一次每个账号的 `room.json`。
- 只有可见状态变化才会触发事件；判断字段包括：
  - `room_id`
  - `status`
  - `room_name`
  - `host_nether_id`
  - `recreations`
  - `updated_at`
- Webhook 使用**单个后台线程**异步发送，不会阻塞房间轮询。
- **没有自动重试**，也不会持久化发送队列；接收端失败只写日志。
- 请求连接超时 5 秒，单次请求超时 8 秒。
- 接收端返回任意 `2xx` 视为成功；非 `2xx` 会在日志中记录警告和响应片段。
- 插件停止时队列中尚未发送的事件可能被丢弃。

---

## 2. 配置

### 2.1 全局 Webhook 配置

```yaml
gateway:
  webhook:
    # 房间事件 POST 地址；留空不推送
    url: "https://bot.example.com/netease/room"

    # 非空时请求附带 X-Gateway-Secret: <secret>
    secret: "your-secret"

    # 可选 HTTP 拉取接口；0 表示关闭
    http-port: 0
    http-bind: "127.0.0.1"
    http-token: ""
```

| 字段 | 默认值 | 说明 |
|---|---|---|
| `url` | `""` | 全局 Webhook POST 地址；留空时只使用账号级 `webhook-url` |
| `secret` | `""` | 非空时请求头附带 `X-Gateway-Secret` |
| `http-port` | `0` | 大于 0 时开启 HTTP 拉取接口（`/rooms`、`/status` 等） |
| `http-bind` | `127.0.0.1` | HTTP 接口监听地址 |
| `http-token` | `""` | 非空时 `/rooms`、`/status` 需要 token 认证 |

### 2.2 账号级覆盖

每个账号可以单独指定推送地址：

```yaml
gateway:
  accounts:
    - id: "account-1"
      webhook-url: "https://bot.example.com/netease/room-1"
    - id: "account-2"
      webhook-url: "https://bot.example.com/netease/room-2"
```

规则：

- 账号 `webhook-url` 非空时优先使用它；
- 否则使用全局 `gateway.webhook.url`；
- 两者都为空时不推送；
- `X-Gateway-Secret` 始终使用全局 `gateway.webhook.secret`，账号级只覆盖 URL。

---

## 3. 主动推送（POST）

### 3.1 请求格式

```http
POST /your/webhook HTTP/1.1
Host: bot.example.com
Content-Type: application/json; charset=utf-8
User-Agent: GeyserNetease/<BUILD_TAG>
X-Gateway-Secret: your-secret

{ ... JSON 请求体 ... }
```

- `X-Gateway-Secret` 仅在 `gateway.webhook.secret` 非空时出现。
- 请求体为 UTF-8 JSON，字段顺序固定，但接收端不应依赖字段顺序。

### 3.2 请求体字段

```json
{
  "event": "room_alive",
  "account": "account-1",
  "room_id": 547013,
  "room_name": "来和我一起玩吧！",
  "target": "play.example.com:19132",
  "host_nether_id": "14385294316050338839",
  "status": "alive",
  "recreations": 0,
  "updated_at": "2026-12-19T12:00:00Z",
  "timestamp": 1766116800000,
  "time": "2026-12-19T12:00:01.123Z"
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `event` | string | 事件类型，见下文 |
| `account` | string | 账号 `id` |
| `room_id` | number | 当前房间号；失效/重建期间为 `0` |
| `room_name` | string | 房间名称 |
| `target` | string | 玩家 Transfer 后直连的 Geyser/BDS 地址 |
| `host_nether_id` | string | 网关的 NetherNetID |
| `status` | string | `alive` 或 `dead` |
| `recreations` | number | 房间重建次数（每次房间失效后 +1） |
| `updated_at` | string | 网关写入 `room.json` 的时间（ISO-8601，UTC） |
| `timestamp` | number | Webhook 发送时的毫秒时间戳 |
| `time` | string | Webhook 发送时的 ISO-8601 时间（UTC） |

> `updated_at` 来自 `room.json`；`timestamp` / `time` 是实际推送时生成的时间。

### 3.3 事件类型

事件由 `NeteaseGatewayManager.classifyEvent()` 生成：

| `event` | 触发条件 | 典型 `room_id` | 典型 `status` |
|---|---|---|---|
| `room_alive` | 首次创建房间 | 新房间号 | `alive` |
| `room_changed` | 房间号变化（非重建） | 新房间号 | `alive` |
| `room_recovered` | 此前房间失效、再次可用 | 新房间号 | `alive` |
| `room_recreated` | 自动重建成功（recreations 增加） | 新房间号 | `alive` |
| `room_dead` | 房间失效、重建前，或房间号被清为 0 | `0` | `dead` |
| `room_closed` | 代理关闭/`/geyser reload` 时仍存活的房间 | 原房间号 | `dead` |
| `room_update` | 房间号未变，但其他可见字段发生变化 | 原房间号 | 原状态 |
| `account_error` | 登录/凭据失败（不是房间失效，不会触发 QQ 群公告） | 原房间号 | `login_failed` |

判断顺序：

1. `status == login_failed` → `account_error`
2. `status == dead` 或 `room_id == 0` → `room_dead`
3. 首次状态 → `room_alive`
4. `recreations` 增加 → `room_recreated`
5. 之前 `room_id == 0` → `room_recovered`
6. `room_id` 变化 → `room_changed`
7. 其他可见字段变化 → `room_update`

> 去重说明：登录/建房失败重试会反复写 `room.json`，但连续相同的 `account_error` / `room_dead`
> 只在首次进入该状态时向 Webhook 和 QQ 推送一次；后续重试只更新内部状态，不重复推送。
> QQ 公告另外只对之前成功公告过存活房间的账号广播 `room_dead`，`account_error` 永不广播到 QQ。
>
> 代理/服务器关闭或 `/geyser reload` 时，网关会对仍存活的房间额外推送一次 `room_closed`（Webhook + QQ，保留原房间号）；
> QQ 默认播报该事件（可用 `announce-room-closed: false` 关闭）；等待发送队列 flush 再关闭；重载后新房间创建成功会再推送 `room_alive`。

### 3.4 各事件示例

#### 房间创建成功

```json
{
  "event": "room_alive",
  "account": "account-1",
  "room_id": 952597,
  "room_name": "来和我一起玩吧！",
  "target": "direct.example.com:19133",
  "host_nether_id": "9372982035170577749",
  "status": "alive",
  "recreations": 0,
  "updated_at": "2026-12-19T14:06:02.120Z",
  "timestamp": 1766124362123,
  "time": "2026-12-19T14:06:02.123Z"
}
```

#### 房间失效/重建前

```json
{
  "event": "room_dead",
  "account": "account-1",
  "room_id": 0,
  "room_name": "来和我一起玩吧！",
  "target": "direct.example.com:19133",
  "host_nether_id": "9372982035170577749",
  "status": "dead",
  "recreations": 1,
  "updated_at": "2026-12-19T14:20:00Z",
  "timestamp": 1766125200123,
  "time": "2026-12-19T14:20:00.123Z"
}
```

#### 重建后拿到新房间号

```json
{
  "event": "room_changed",
  "account": "account-1",
  "room_id": 953102,
  "room_name": "来和我一起玩吧！",
  "target": "direct.example.com:19133",
  "host_nether_id": "9372982035170577749",
  "status": "alive",
  "recreations": 1,
  "updated_at": "2026-12-19T14:20:05Z",
  "timestamp": 1766125205123,
  "time": "2026-12-19T14:20:05.123Z"
}
```

> 注意：`room_dead` 会先把 `room_id` 写为 `0`，随后重建成功如 recreations 增加收到 `room_recreated`，否则收到 `room_recovered`。

---

## 4. 接收端实现建议

### 4.1 最小示例（Python）

```python
from http.server import BaseHTTPRequestHandler, HTTPServer
import json

SECRET = "your-secret"

class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.headers.get("X-Gateway-Secret") != SECRET:
            self.send_response(401)
            self.end_headers()
            return

        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length)
        event = json.loads(body)

        print(event["event"], event["account"], event["room_id"], event["status"])

        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(b'{"ok":true}')

HTTPServer(("0.0.0.0", 9000), Handler).serve_forever()
```

配置：

```yaml
gateway:
  webhook:
    url: "http://你的服务器:9000/webhook"
    secret: "your-secret"
```

### 4.2 处理原则

- 尽快返回 `2xx`，不要在 Webhook 处理中执行长时间任务。
- 建议校验 `X-Gateway-Secret`。
- 网关**没有重试**；如果需要高可靠，接收端应持久化状态，并配合定时轮询 `/rooms` 兜底。
- 接收端应具备幂等性：同一房间事件可能因为重启或网络原因重复到达。
- 建议按 `account` 维护当前房间号；收到 `room_dead` / `room_closed` 时标记失效，收到 `room_alive` / `room_changed` / `room_recovered` / `room_recreated` 时更新。
- 生产环境建议使用 HTTPS，避免 secret 和房间号明文传输。
- 不要把 Webhook URL 暴露为可被公网随意写入的接口；至少校验 secret，并限制来源 IP。

---

## 5. HTTP 拉取接口（可选）

除了主动 POST，还可以开启 HTTP 查询接口：

```yaml
gateway:
  webhook:
    http-port: 8765
    http-bind: "127.0.0.1"
    http-token: "query-token"
```

### 5.0 跨域（CORS）

查询接口的所有 JSON 响应都带跨域头，浏览器页面（如官网）可以直接 `fetch` 读取房间号：

```text
Access-Control-Allow-Origin: *
Access-Control-Allow-Methods: GET, OPTIONS
Access-Control-Allow-Headers: X-Webhook-Secret, Content-Type
```

`OPTIONS` 预检请求返回 `204`（`/rooms`、`/status`、`/health` 均支持）。

### 5.1 认证

`/rooms` 与 `/status` 支持：

```http
X-Webhook-Secret: query-token
```

或：

```text
GET /rooms?token=query-token
```

`http-token` 为空时不需要认证。

> `/health` 不校验 token。

### 5.2 `GET /rooms` / `GET /webhook/rooms`

返回当前所有账号的房间快照：

```bash
curl "http://127.0.0.1:8765/rooms?token=query-token"
```

```json
{
  "rooms": [
    {
      "account": "account-1",
      "room_id": 952597,
      "room_name": "来和我一起玩吧！",
      "target": "direct.example.com:19133",
      "host_nether_id": "9372982035170577749",
      "status": "alive",
      "recreations": 0,
      "updated_at": "2026-12-19T14:06:02.120Z",
      "process_alive": true
    }
  ],
  "timestamp": 1766124362123
}
```

字段说明：

| 字段 | 说明 |
|---|---|
| `rooms[].account` | 账号 ID |
| `rooms[].room_id` | 房间号；未创建/失效时为 `0` |
| `rooms[].room_name` | 房间名称 |
| `rooms[].target` | Transfer 目标地址 |
| `rooms[].host_nether_id` | 网关 NetherNetID |
| `rooms[].status` | `alive` / `dead` / `starting` |
| `rooms[].recreations` | 重建次数 |
| `rooms[].updated_at` | 最近状态更新时间 |
| `rooms[].process_alive` | Java 账号运行时线程是否存活 |
| `timestamp` | 本次查询的毫秒时间戳 |

### 5.3 `GET /health`

```bash
curl "http://127.0.0.1:8765/health"
```

```json
{"ok":true,"accounts":1}
```

### 5.4 `GET /status`

需要 token（如配置了 `http-token`）：

```bash
curl -H "X-Webhook-Secret: query-token" "http://127.0.0.1:8765/status"
```

示例：

```json
{
  "ok": true,
  "engine": "java",
  "mode": "transfer-limbo",
  "started_at": "2026-12-19T14:06:00Z",
  "target": "direct.example.com:19133",
  "debug": false,
  "webhook_enabled": true,
  "http_port": 8765,
  "accounts": [
    {
      "account": "account-1",
      "engine": "java",
      "pid": -1,
      "alive": true,
      "restarts": 0,
      "started_at": "2026-12-19T14:06:00Z",
      "next_restart_at": "",
      "last_exit_code": null,
      "last_exit_at": "",
      "last_error": "",
      "room_id": 952597,
      "host_nether_id": "9372982035170577749",
      "recreations": 0,
      "room_status": "alive",
      "room_updated_at": "2026-12-19T14:06:02.120Z"
    }
  ]
}
```

---

## 6. 调试与排查

临时开启详细日志：

```yaml
gateway:
  debug: true
```

日志前缀与关键字：

```text
[Webhook] 发送 room_alive | account=account-1 | room_id=... | http://...
[Webhook] 已发送 room_alive | account=account-1 | room_id=... | HTTP 200 | 12ms
[Webhook] 发送失败 | HTTP 500 | account=account-1 | ...
```

注意：

- 日志中的 URL 会去除 query，避免泄露 token。
- `gateway.debug` 开启后同时会输出登录、Tan、信令、limbo 等网关调试日志。
- 若没有收到 Webhook：
  1. 确认 `gateway.enabled: true` 且账号已创建房间（`room.json` 中 `room_id > 0`）
  2. 确认全局 `webhook.url` 或账号 `webhook-url` 非空
  3. 检查日志中是否出现 `Webhook 发送` / `Webhook 推送失败`
  4. 检查接收端是否返回 2xx、secret 是否正确
  5. 检查服务器防火墙/出站 HTTPS 是否允许
- 如果只需要查询当前房间号，不依赖推送可靠性，可以开启 `http-port` 并定时轮询 `/rooms`。

---

## 7. 完整配置示例

```yaml
gateway:
  enabled: true
  accept-eula: true
  debug: false
  target: "direct.example.com:19133"
  webhook:
    url: "https://bot.example.com/netease/room"
    secret: "change-me"
    http-port: 8765
    http-bind: "127.0.0.1"
    http-token: "query-token"
  accounts:
    - id: "account-1"
      enabled: true
      login-mode: "netease-email"
      username: "a@example.com"
      password: "password"
      webhook-url: ""
    - id: "account-2"
      enabled: true
      login-mode: "sauth"
      sauth: '{"gameid":"x19","sdkuid":"...","sessionid":"..."}'
      webhook-url: "https://bot.example.com/netease/room-2"
```
