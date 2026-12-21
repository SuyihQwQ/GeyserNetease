# 日志约定

日志按模块前缀区分，INFO 只保留一行结果，排错细节走 `debug-mode` / `gateway.debug`：

| 前缀 | 内容 |
|---|---|
| `[GeyserNetease]` | 扩展生命周期 |
| `[Gateway]` | 网关编排、房间状态变化 |
| `[JavaGateway/<account-id>]` | 单账号登录、凭据、建房、重试 |
| `[QQBot]` | QQ 机器人连接、公告、发送 |
| `[Webhook]` | Webhook 推送 |
| `[JavaLimbo]` / `[Tan]` | 协议栈细节（多为 debug） |

约定：

- INFO：`[模块] 主体 状态 \| key=value`，例如 `[Gateway] account-1 房间可用 | room_id=952597`；
- WARN：`[模块] 问题: 原因`，一条说明原因，不重复堆栈；
- 同一次失败的重复轮询只打印首次（`account_error` / `room_dead` 已在管理器去重）；
- 不打印密码、client-secret、access token、完整 webhook URL 的 query；URL 统一用 scheme+host+path；
- 详细字段（包、认证步骤、Tan 信令等）只在 `gateway.debug: true` 或 `debug-mode: true` 时输出。

常用正常日志（INFO）：

```text
[GeyserNetease] geyser2.12.2-netease898-... 
[Gateway] 已启动 | 账号=1 | 目标=direct.example.com:19133
[JavaGateway/account-1] 登录成功 | mode=4399 | uid=... | name=...
[JavaGateway/account-1] 房间创建成功 | room_id=952597 | target=...
[Gateway] account-1 房间可用 | room_id=952597
[QQBot] 已连接
```
