# 安全性与健壮性检查（2026-12-21）

范围：配置加载、HTTP 查询接口、Webhook、QQ 机器人、账号目录、网关关闭流程。

## 已修复

| 问题 | 修复 |
|---|---|
| `gateway.webhook.http-bind` 设成非回环地址但 `http-token` 为空时，房间号接口无鉴权暴露 | `GatewayHttpServer.start` 检测非 loopback + 空 token 直接拒绝启动并 WARN |
| 查询 token 用普通 String.equals，可被计时探测 | 改用 `MessageDigest.isEqual` 常量时间比较 |
| HTTP 查询的 cached thread pool 无引用、stop 时不关闭 | 保存 `httpExecutor`，`stop()` 时 `shutdownNow()` |
| `device-cache` 相对路径可 `../../` 越出账号目录 | `normalize()` 后必须位于账号目录内，否则 WARN 并忽略 |
| Webhook URL 未校验协议 | 只接受 http/https 且 host 非空；日志中 URL 只输出 scheme+host+path（去 query） |
| 新建配置文件默认权限可能过宽 | POSIX 新建 `config.yml` 设 600；迁移用临时文件原子替换并备份 v1 |
| 多次 reload 给 JVM 添加的 shutdown hook 不会移除 | 保存 hook，`stop()` 中 `removeShutdownHook` |
| 配置结构升级无版本号、旧配置手改易出错 | 新增 `config-version: 2`，自动 v1→v2 迁移、备份 `config.yml.v1.bak` |

## 已检查（现状可接受）

- QQ `client-secret`、access token 只在内存/请求体使用，不写日志、不进 `/status` 快照；
- `/status` 只有账号状态和 last_error，无密码/sauth；
- Webhook `secret` 只作为 `X-Gateway-Secret` 头，不出现在日志（URL 脱敏）；
- 账号 id 经 `sanitizeId`（`[a-zA-Z0-9._-]`）后才用于 `accounts/<id>` 目录，`..`/`.` 被拒；
- HTTP 只注册 GET/OPTIONS 路由，方法不符返回 405，响应带 `X-Content-Type-Options: nosniff` / `Referrer-Policy: no-referrer`；
- 所有外部 HTTP 请求设 connect/read timeout；异常只记 WARN，不影响主线程；
- 玩家输入/群消息只作为字符串匹配，无 SQL/命令执行面。

## 使用建议

- `http-bind` 保持 `127.0.0.1`；公网暴露时必设强 `http-token`；
- `config.yml`、`gateway/accounts/*/room.json`、`smscode.txt` 只有服务账号可读；
- 登录密码按网易/4399 账号本身风险使用低权限账号，勿复用主密码。
