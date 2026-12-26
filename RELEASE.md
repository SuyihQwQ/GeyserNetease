# GeyserNetease 扩展 1.15.1（2026-12-23 21:11:11 构建）

让网易版 Minecraft（中国版 3.10 / 基岩版 1.21.130 / 协议 898）原版客户端通过「本地联机」房间号
直接进入 Geyser 服务器。玩家侧不需要 mod / 改包 / 插件。

## 当前支持范围

- 兼容 Geyser 2.12.2 最新快照：`GeyserSession#setCertChainData` 已移除，改为反射兼容（新版跳过、旧版保留），同时通过最新 Geyser API 编译
- 适配网易补丁后的手机号密码登录：mpay `verify_pwd` 直接返回 `user`（不再返回 ticket），手机号+密码直接解析 `user.id/token`；URS 密码摘要使用 GBK MD5
- 修复 `/geyser reload` / 关服时没有房间通知：`room_closed` 默认开启（`announce-room-closed: true`，旧配置也生效），关闭通知保留原房间号；Webhook/QQ 队列先 flush 再停止
- **Geyser 2.12.2**（`extension.yml` 的 `api: 2.12.2`，Java 21，bedrock-codec 3.0.0.Beta15）
- **网易 3.10 / 基岩版 1.21.130 / 协议 898**（仅 v898 codec；旧网易协议 630/686/766/819/860 适配已移除）
- **Floodgate 2.2.x**（可选）
- 纯 Java 内嵌开房网关：sauth / 4399 / 网易邮箱 / 手机号 / 短信登录、x19、g79、Tan、NetherNet limbo、Transfer

## 近期更新

- 移除旧版 Geyser / 旧网易协议 codec 适配，只保留最新版本（Geyser 2.12.2 + 网易协议 898）
- 简化插件与网关日志：移除每玩家刷屏的配方/映射/翻译器 INFO 日志与误导性的 `TanNewGuestResponse errorCode` 输出；
  仅在关键节点和错误时输出，详细排查统一使用 `debug-mode` / `gateway.debug`
- 登录/凭据/房间运行失败统一重试计数与指数退避；连续失败达到 `login-failure-limit` 后关闭该账号并报错
- 登录失败/凭据失败记为 `login_failed` → `account_error`，不当作 `room_dead`，不广播 QQ 群
- QQ 机器人：仅对真正失效的房间发一次 `room_dead`；修复长连接空闲后离线（WebSocket 心跳看门狗、RESUME/IDENTIFY 重连、`RESUMED` 处理）
- 修复 26.3 新增方块失败回退到石头的问题，黑曜石等原版旧方块保持自身映射
- 未知 `LevelSoundEvent`（26.3 新音效）降级为 `UNDEFINED`，避免网易 v898 codec 序列化崩溃踢人
- Tan 补齐 `TanEnterRoomResponse`(3) / `TanLeaveRoomResponse`(5) / `TanKickOutResponse`(6)，未知服务端包不再抛异常
- 修复 `/geyser reload` 不重新读取扩展 `config.yml`、不重启网关的问题
- 修复玩家死亡时重复播放死亡音效/粒子：对同一轮死亡的 `SetHealth(0)`、`LIVING_DEATH`、`MAKE_POOF_PARTICLES` 去重；客户端确认重生后取消跨维度补发
- 修复 NetherNet `no network path`：Java limbo 只绑定本机 IPv4 收集 ICE 候选（优先公网地址），避免无 IPv6 路由的主机向 IPv6 发包失败；debug 日志增加 ICE URL（不含凭据）
- 修复 QQ 机器人挂久后后台离线：心跳看门狗超时后强制释放连接等待锁并重连（不再依赖 abort 回调），增加 20 秒 Hello 握手超时与旧连接回调隔离
- 修复背包/GUI 中自定义物品/方块贴图消失：`NeteaseItemMappings` 重建 `itemDefinitions` 时保留 Geyser 运行时注册的自定义方块/物品/头颅定义，并随 `ItemComponentPacket` 下发
- HyperZoneLogin（HZL）协作：网易会话在 `ClientboundLoginFinished` 后于 CONFIGURATION 阶段发送 `hzl:client-type` 插件消息（UTF-8 `netease`），供代理区分网易/国际基岩版登录方式；国际基岩客户端不发送
- 逆向 3.10.35 安装包 + 3.10.37 更新包：确认协议仍为 898、engineVersion 未变（仅资源/UI 热更）；补齐网易私有包 236 `SYNC_SKIN_PACKET`、20 个未知私有包占位与 `PlayerListPacket` 网易尾部字段（详见 docs/NETEASE_APK_REVERSE.md）
- 许可证与第三方组件声明：`LICENSE` 与上游 GeyserNetease 保持一致；新增 `THIRD_PARTY_NOTICES.md`
- QQ 机器人广播增加状态类型：`room_recovered` / `room_recreated` / `room_closed`；`room_closed` 默认开启（`announce-room-closed`，关服/重载通知保留原房间号）；支持 `{event_label}` 等占位符
- 配置结构版本 v2：`config-version: 2` 自动迁移 v1（备份 config.yml.v1.bak）、简化 config.yml 并增加注释；新增 `gateway.qqbot.announce-events`
- 安全性/健壮性：非回环 HTTP 查询必须 token、常量时间比较、device-cache 路径限制、Webhook URL 校验、HTTP executor 与 shutdown hook 清理；日志统一 `[Gateway]`/`[QQBot]`/`[Webhook]` 前缀并精简
- 修复 v1.11.0 误用原版 Geyser 26.70 方块/物品映射导致网易客户端方块全部乱套：恢复 1.21.130 block palette / item runtime id / 方块哈希回退映射（详见 docs/MAPPING.md）
- 中文显示名保持原样（不转 ASCII）；Paper 1.21.11 的中文名校验由后端 CnUsername 等补丁处理
- 修复网易锻造台不可用：`NeteaseRecipeFix` 把 `SmithingTrimRecipeData` 加回 v898 实际序列化的统一 craftingData 列表
- 修复鞘翅变唱片：`NeteaseItemMappings` 重建 `StoredItemMappings`，不再沿用 26.70 的 elytra runtime id
- Java 玩家推挤基岩玩家保持原版 Geyser 行为（Geyser #3702 未实现，不做扩展侧模拟）
- 4D/persona 皮肤按原版 Geyser 处理：检测到 `isPersonaSkin` 时跳过转换与 `hzl:skin` 发送，Java 玩家看到默认回退皮肤，不再把 256×256 persona atlas 误转成 64×64 花屏
- 网易基岩皮肤：通过 `hzl:skin` 传给 HyperZoneLogin（64×64 PNG → HZL profile-skin/MineSkin → signed textures → 晚到广播），解决 Floodgate Global API 拒绝网易登录链导致 Java 玩家看不到网易玩家皮肤
- 逻辑检查：修复游戏内 `PlayerSkinPacket` 的 `hzl:skin` 因 ProtocolState 不匹配被静默丢弃；`buildPayload` 尺寸用 long 并限制 1024 防溢出
- 独立运行：新增 `hzl-integration`（默认 true）；不装 HZL 的 Geyser 设 false 完全关闭 `hzl:client-type`/`hzl:skin` 自定义负载，扩展不引用 HZL 类
- 仅保留最新 Geyser 2.12.2 与网易协议 898 的 README / 文档

## 构建与验证

| 组件 | 版本 | 结果 |
|---|---|---|
| Geyser | 2.12.2-b1342 | 按 2.12.2 API 编译通过；v898 codec 与协议栈自检通过 |
| Floodgate | 2.2.5-SNAPSHOT | 按 Geyser 2.12.2 的 Floodgate 认证链路适配 |

安装位置、配置项与完整排查见 [README](README.md) 与 [docs/GATEWAY.md](docs/GATEWAY.md)。
许可与第三方组件见 [LICENSE](LICENSE) 与 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
