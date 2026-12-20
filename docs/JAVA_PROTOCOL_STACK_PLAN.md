# 纯 Java 网关迁移记录

迁移已完成：GeyserNetEase 扩展当前**只使用纯 Java 网关**，不再打包或启动 Go 网关二进制。
旧配置中的 `gateway.engine` / `gateway.binary` 字段会被忽略。协议适配只保留最新版本：
Geyser 2.12.2 + 网易 3.10 / 协议 898；旧网易协议 codec（630/686/766/819/860）已移除。

## 已完成内容

| 能力 | 实现 |
|---|---|
| sauth / x19 认证 | `SauthCookie`、`X19Client`、`X19Crypto` |
| g79 用户信息/中转服务器/开房凭据 | `G79Client`、`RoomCredentials` |
| 4399 OAuth 登录 | `I4399Client` |
| 网易邮箱/手机号/短信登录 | `MpayClient`（设备指纹缓存、上行短信轮询） |
| Tan RakNet 登录/开房/新玩家通知 | `TanClient`、`TanPackets`、`TanCodec`、`TanBatchCodec`、`ChaCha8Cipher` |
| 网易 NetherNet 信令 | `NetEaseSignalingClient`、`NetEaseNetherNetSignaling` |
| NetherNet limbo + Transfer | `JavaLimboServer`、`JavaLimboHandler`、`JavaLimboPackets` |
| 多账号/保活/重建/Webhook/HTTP 查询 | `JavaGatewayAccount`、`NeteaseGatewayManager` |
| 移除 Go 二进制 | 删除内置 Linux 二进制、`copyGatewayBinaries`、`GatewayAccountProcess`、`GatewayBinaryResolver` |

## 验证

- `NeteaseCodecSelfTest`：v898 编解码器（唯一注册版本）与 limbo 数据包序列化
- `NeteaseConfigSelfTest`：默认配置与旧配置兼容
- `AuthSelfTest`：sauth 保序、x19/g79 加密 token、mpay sauth 字段顺序
- `TanSelfTest`：ChaCha8 Go 向量、Tan 包线格式（含 ID 3/5/6 与未知包）、批量加解密
- `QqBotSelfTest`：QQ 机器人模板、Markdown 多账号回复、事件
- `BlockFallbackSelfTest`：方块回退（黑曜石等原版旧方块不被误映射）
- 互操作验证：Cloudburst RakNet 协议 8、Go mock Tan 服务端登录/加密/开房/新玩家通知、
  libdatachannel 原生库加载与 Java limbo 启停

## 当前限制

- 4399 图形验证码/实名认证回调尚未接入；遇到时需先在 4399 官方客户端/网页完成验证
- `netease-sms` 需要向账号目录 `smscode.txt` 写入验证码
- 4399/mpay 登录尚未使用真实账号做线上全量验证，建议先用测试账号验证后再切换生产
