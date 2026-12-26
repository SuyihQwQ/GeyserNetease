# 配置结构版本

`config.yml` 顶部有 `config-version: 2`（当前结构版本）。扩展加载时按它自动迁移旧配置：

1. 没有 `config-version` 的配置视为 **v1**；
2. 先把原文件备份为 `config.yml.v1.bak`（不覆盖已有备份）；
3. 补上 `config-version: 2`，并补上旧配置缺少的 `server-address`、`sniff`、`gateway` 默认块；
   用户已有的值一律不改；
4. 以临时文件 + 原子替换写回，加载新配置。

未来修改配置字段时：`NeteaseConfig.CURRENT_CONFIG_VERSION` +1，并在 `NeteaseConfigLoader`
里增加对应迁移；不要直接改字段名破坏旧配置。

## 结构（v2，简化版）

```yaml
config-version: 2
only-netease-clients: false
disconnect-message: "This server only accepts NetEase clients."
debug-mode: false
server-address: "example.com:19132"
sniff: false
hzl-integration: true
gateway:
  enabled: false
  accept-eula: false
  debug: false
  target: ""
  server-address: ""
  transfer-address: ""
  transfer-port: 0
  webhook: { url: "", secret: "", http-port: 0, http-bind: "127.0.0.1", http-token: "" }
  qqbot: { enabled: false, app-id: "", client-secret: "", group-openids: [], announce: true,
           announce-events: [room_alive, room_changed, room_recovered, room_recreated, room_dead, room_closed],
           announce-room-closed: true,
           announce-template: "...", announce-dead-template: "...", reply-on-mention: true, ... }
  accounts: [ { id: "account-1", enabled: false, login-mode: "4399", username: "", password: "" } ]
```

默认 `config.yml` 只列常用字段；`gateway.webhook.*`、`gateway.qqbot.*`、账号全部可选字段见
[GATEWAY.md](GATEWAY.md) 与 [QQBOT.md](QQBOT.md)。未写的字段使用配置类里的默认值。

## 独立运行（不安装 HZL）

`hzl-integration` 默认 `true` 仅为兼容 HyperZoneLogin（HZL）部署；不安装 HZL 的独立 Geyser 设 `hzl-integration: false` 即可完全关闭
`hzl:client-type` / `hzl:skin` 两个自定义负载。扩展不引用任何 HZL 类，关闭后独立运行不受影响；即便误留 `true`，未知服务端 custom payload 也会被 Java 服务器忽略，且发送路径全部 try/catch。

## v1 → v2 要点

- 新增 `config-version: 2`；
- 新增 `gateway.qqbot.announce-events`（默认 6 种关键状态，含 `room_closed`；`announce-room-closed` 默认 true，关服/重载也会通知）；
- `announce-template` 默认改用 `{event_label}`，让广播自带状态（房间可用 / 房间号已变更 / 房间已恢复 / 房间已重建 / 房间失效）。
