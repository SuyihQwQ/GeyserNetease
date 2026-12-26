# GeyserNetease 项目记忆（menory.md）

> 本文件保存项目长期记忆（结构、运行逻辑、配置、构建与已知坑），供后续开发/排查快速进入状态。
> 约定：本项目记忆文件名为 `menory.md`（不使用 `AGENTS.md`）。

## 基线

- 仓库：`SuyihQwQ/GeyserNetease`（当前同步目标）；原上游 `DHY0627/GeyserNetease`。
- 扩展版本：`1.15.2`（`build.gradle.kts` 与 `src/main/resources/extension.yml` 保持一致）。
- 仅支持**最新版本**：
  - Geyser **2.12.2**（扩展 API `2.12.2`，Java 21，bedrock-codec `3.0.0.Beta15`）
  - 网易 3.10 / 基岩版 1.21.130 / 协议 **898**（唯一 codec：`v898_netease`）
- 旧 Geyser（2.9.x / 2.11.x）和旧网易协议 codec（630/686/766/819/860）已删除，不再维护。
- 当前 build tag：`geyser2.12.2-netease898-20261222-standalone`（版本 1.13.5）。

## 构建与自检

```bash
# 编译
./gradlew compileJava compileTestJava --offline --no-daemon

# 打包 + 同步 dist
./gradlew shadowJar --offline --no-daemon
cp build/libs/GeyserNeteaseExtension.jar dist/GeyserNeteaseExtension.jar

# 自检（无 JUnit，main 方法）
# 先取 test runtime classpath，再拼 Geyser core/api/common：
./gradlew -q -I /tmp/printcp.gradle printTestCp --offline --no-daemon > /tmp/testcp.txt
# 运行：
#   nc.geyserext.netease.protocol.NeteaseCodecSelfTest
#   nc.geyserext.netease.config.NeteaseConfigSelfTest
#   nc.geyserext.netease.protocol.AuthSelfTest
#   nc.geyserext.netease.protocol.TanSelfTest
#   nc.geyserext.netease.gateway.QqBotSelfTest
#   nc.geyserext.netease.gateway.BlockFallbackSelfTest
#   nc.geyserext.netease.handler.NetEaseSkinBridgeSelfTest
#   nc.geyserext.netease.util.NeteaseRecipeFixSelfTest
```

## 核心结构

- `NeteaseExtension`：入口；`onPostInit` 加载配置、注册版本化注册表回退（BLOCKS/TAGS 回退到 Geyser 2259，ITEMS 用 1.21.130 重映射）、装翻译器、启动内嵌网关、重绑 RakNet（协议 8/11）；`onPostReload` 重新读配置并重启网关。
- `NetEaseUpstreamHandler`：网易登录流程；修正 `ServerAddress`；跳过 `ServerToClientHandshake`；克隆/改写 BlockMappings 并构建 `rtToHash`/方块哈希后注入 `SpoofedUpstream`；补齐 `GameVersion=1.21.130`；Floodgate 兼容。
- `SpoofedUpstream`：StartGame 调色板改写、UpdateBlock 定义包装、实体方块元数据、物品名称/配方处理、未知音效降级。
- `net/block` 兼容：`NeteaseBlockFallback`（黑曜石等原版旧方块保持自身映射；未知才 stone）、`NeteaseItemMappings`（runtime_item_states/creative_items/item_components/item_tags/fallback）、`NeteaseRecipeFix`。**必须启用**：网易 1.21.130 不能直接用 Geyser 26.70 默认表，否则方块全部乱套。见 docs/MAPPING.md。
- `v898_netease`：唯一网易 codec；`netease/serializer` 为共享/私有包序列化器。
- 内嵌纯 Java 网关：`gateway/`（`NeteaseGatewayManager`、`JavaGatewayAccount`、`GatewayQqBotService`、`auth/`、`tan/`、`protocol/`），已移除 Go 网关依赖。
- 配置：`config.yml`（`only-netease-clients`、`disconnect-message`、`debug-mode`、`server-address`、`sniff`、`gateway.*`）；不再有 `text-extra-field`、`room-name`、`gateway.engine`/`gateway.binary`、`announce-cooldown-seconds`。

## 关键行为约定

- Geyser 2.12.2 最新快照（2026-12-23）移除了 `GeyserSession#setCertChainData`；`NetEaseUpstreamHandler` 改为反射兼容调用（新版跳过，旧版继续设置），避免 CI/新运行时 NoSuchMethodError。
- 网易补丁 mpay：新版 `verify_pwd` 直接返回 `user`（含 `id`/`token`/`ext_access_token`/`display_username`），不再返回 ticket+finish；`MpayClient.loginByPhonePassword` 直接 `decodeUser`；URS 密码摘要改为 `hex(MD5(GBK(密码)))`；`verify_sms` 仍 ticket+finish。

- 房间/登录方式后端尝试列表配置归 HZL 侧（用户 0288f13）：HZL `[v-server.backend-attempt-list-override]`（enabled 默认 false + yggdrasil-official/yggdrasil-skin-site/floodgate-international/floodgate-netease/offline）与独立 `floodgate-gn` 模块（处理 `hzl:client-type`、兼容 `hzl:backend-route`）。GeyserNetease 1.14/1.15 的 `gateway.accounts[].backend-routing` 与 `hzl:backend-route` 发送已全部撤回删除。

- 独立运行：`config.yml` 顶级 `hzl-integration`（默认 true，兼容 HZL 部署）；隐藏 HZL 的独立 Geyser 设 false 后跳过全部 `hzl:client-type` / `hzl:skin` 自定义负载。扩展不引用任何 HZL 类，所有 HZL 发送路径 try/catch；无 HZL 时独立功能（映射/配方/4D跳过）不受影响。

- 账号失败：登录 / 凭据 / 房间运行失败统一计数并按 `login-retry-base-seconds` 指数退避，达到 `login-failure-limit` 后关闭账号并打 ERROR，不再重试；仅房间创建成功清零计数。
- 失败状态：登录/凭据失败写 `room.json` 的 `status=login_failed` → 事件 `account_error`，**不算 `room_dead`，不广播 QQ**；只有真实房间失效才 `dead`/`room_dead`。
- QQ 公告：仅 `room_alive` / `room_changed` / 真正 `room_dead`；`room_dead` 只对之前成功公告过 alive 的账号发一次；重复失败事件由网关去重。
- QQ 连接：WebSocket 心跳看门狗（3 个心跳周期无任何网关消息则 abort 重连，先 Resume 后 Identify）；`/status` 有 `last_message_age_ms`。看门狗/op7/op9 关闭路径会 `currentClosed.countDown()` 强制唤醒 `connectOnce`（不能依赖 Java WebSocket abort 触发 onClose，否则会卡在 await 且每 41s 重复报超时）；连接后 20s 未 Hello 也强制重连；onOpen/onText/onClose/onError 按 `webSocket == ws` / `currentClosed == closed` 隔离旧连接。
- 代理关闭/重载广播：`NeteaseGatewayManager.stop()`（`onShutdown`、JVM shutdown hook、`onPostReload` 的 `/geyser reload`）在停止账号前，对仍存活房间生成 `room_dead`（room_id=0）推 Webhook 并调 `qqBot.onRoomEvent("room_dead")`（复用 `announce-dead-template`），随后 `flush` 队列再停 Webhook/QQ。`JavaGatewayAccount.stop` 在 `stopped` 时只持久化 dead，不再安排重建。`/geyser reload` 重载完成后新房间会正常广播 `room_alive`。
- 日志：默认 INFO 只保留启动/关键结果/失败；逐包、逐玩家、认证细节、映射统计等由 `debug-mode` 或 `gateway.debug` 打开。`TanNewGuestResponse` 的负数 `errorCode` 是已确认无害噪音，不再输出误导日志。
- Tan 服务端包：支持 ID 3/5/6；未知 ID 不抛异常，返回 `UnknownServerPacket`。
- 未知 `SoundEvent` 降级为 `UNDEFINED`，避免 v898 codec 序列化崩溃踢人。
- 网易私有协议包：0xC8–0xEC 共 25 个（见 docs/NETEASE_APK_REVERSE.md）；已注册 200/202/203/228/236 与 20 个 `NetEaseRawPacket` 占位（201/204-210/223-227/229-235）防 `UnknownPacket` NPE。236 SyncSkin 用 `SyncSkinPacket` 四轮交错条目+尾部 SerializedSkin；PlayerList 在 v819-898 的 ADD 后有 5 组网易尾部字段（新 `PlayerListSerializer_v898_NetEase`）。
- 2026-12-21 映射修复：v1.11.0 误改为原版 Geyser 26.70 映射导致网易客户端方块全部乱套，已恢复 1.21.130 回退链路（`NeteaseItemMappings.install` + clone/patchAll + hashing=true）。不要再次禁用。
- QQ 广播类型：`GatewayRoomEvent` 枚举（room_alive / room_changed / room_recovered / room_recreated / room_dead / room_closed / account_error / room_update）。`announce-events` 默认 6 种含 `room_closed`；`announce-room-closed` 默认 true（旧配置未列 room_closed 也生效），关服/重载广播 `room_closed` 保留原房间号（Webhook/QQ）；`{event_label}` `{event}` `{old_room_id}` 模板占位符让状态清楚。
- 配置结构版本：`NeteaseConfig.CURRENT_CONFIG_VERSION=2`，config.yml 首行 `config-version: 2`；`NeteaseConfigLoader.load` 对无版本旧配置自动 v1→v2（备份 config.yml.v1.bak，补 config-version、缺失 server-address/sniff/gateway 默认块，原子写回，POSIX 新建 600）。`gateway.qqbot.announce-events` 为 v2 新字段。
- 安全/健壮性：http-bind 非回环必须 http-token（否则拒绝启动）；token 常量时间比较；HTTP executor 关闭；device-cache 路径限制账号目录内；webhook URL 仅 http/https + 日志去 query；shutdown hook 可移除；详见 docs/SECURITY_AUDIT.md 与 docs/LOGGING.md。
- 日志约定：`[Gateway]`/`[QQBot]`/`[Webhook]`/`[JavaGateway/id]` 前缀，INFO 一行结果，debug 才详细；docs/LOGGING.md。
- 安装包 3.10.35.303118 / 更新包 3.10.37.303431 → 3.10.46.304054（2026-12-25，中间 3.10.38/3.10.39）：engineVersion 同为 3.10.0.300675，协议仍 898；3.10.46 assets 1063→1213（+150 / ~38 / -0，ccui_packs、vip_resource、vanilla.mcp），无引擎/协议变化；最新安装包仍 3.10.35.303118。
- 网易锻造台：`CraftingDataSerializer_v465`（v898 实际 serializer）只写统一 `CraftingDataPacket.getCraftingData()`；`NeteaseRecipeFix` 之前漏 `getSmithingTrimData()` → 所有盔甲纹饰/锻造台配方丢失。现补 `unified.addAll(cd.getSmithingTrimData())` 并记录 smithing transform/trim recipe id 到 availableRecipeIds。
- 鞘翅变唱片：`NeteaseItemMappings` 克隆 ItemMappings 时 `storedItems` 走 default 复制 26.70 的旧映射；`GliderUtils.toBedrockChest` 用 stale elytra definition(574→1.21.130 music_disc_cat) 注入。现从 newItems 重建 `StoredItemMappings`，elytra→603。
- 玩家推挤：保持原版 Geyser 行为，不实现 Java→Bedrock 的玩家碰撞推挤（Geyser #3702 未实现；中文名也保持原样，由后端 CnUsername 等补丁处理）。
- 4D/persona 皮肤按原版 Geyser `SkinManager.handleBedrockSkin` 行为：`BedrockClientData.isPersonaSkin()`（及 PlayerSkinPacket `isPersona`/personaPieces）直接跳过，不转 PNG、不发 hzl:skin，Java 端回退默认皮肤。
- 网易基岩皮肤：Floodgate 的 Global API 皮肤上传只接受 Mojang 链，网易链会被拒；GeyserNetease 在 `ClientTypeMarkerTranslator`（登录完成 CONFIGURATION）把 LoginPacket SkinData 转 64×64/64×32 PNG，通过 `hzl:skin` JSON `{v,model,width,height,png}` 交给 HZL `ProfileSkinService.acceptRawBedrockSkinAsync` → MineSkin `restoreUploaded` → signed textures → 缓存/晚到广播；`PlayerSkinPacket` 也转发。HZL 侧新增 `NetEaseSkinChannelHandler` 并由 profile-skin 模块注册 `api.net.clientChannelHandlers`。
- HyperZoneLogin（HZL）协作：`ClientTypeMarkerTranslator` 包装 `ClientboundLoginFinishedPacket` 翻译器，先调用 Geyser 默认 `JavaLoginFinishedTranslator`，再对 `SpoofedUpstream`（网易会话）在 CONFIGURATION 阶段发送 `ServerboundCustomPayloadPacket`：channel `hzl:client-type`、payload `netease`；国际基岩客户端不发送。HZL 侧 `ClientTypeMarkerHandler` 据此更新登录方式展示（FLOODGATE_NETEASE）。注册在 `NeteaseExtension.installTranslators()`，/geyser reload 会重新注册包装器。
- 自定义物品定义：`NeteaseItemMappings.preserveCustomDefinitions()` 保留 Geyser 运行时注册的自定义方块/物品/头颅定义，随 `ItemComponentPacket` 下发，避免红块/缺贴图。
- Java limbo ICE：`JavaLimboServer` 启动时通过 `pickLocalIpv4(target)` 选择本机 IPv4（优先 target 解析到的本机 IPv4，其次非 site-local，随后 site-local），设置 `NETHER_SERVER_ICE_ADDRESS=ip:0`，让 libdatachannel 只收集 IPv4 候选；等价于 Go 版的 `SetNetworkTypes(UDP4)`，避免无 IPv6 默认路由时 `juice: Send failed, errno=101` 最终报 `no network path`。`gateway.debug` 下会打印 ICE URL（不含用户名密码）供排查。
- 死亡去重：`SpectatorRespawnTranslator` 对同一轮死亡的 `SetHealth<=0` 只放行一次；`DeathEventDedupTranslator` 对本地玩家的 `LIVING_DEATH` 与 `MAKE_POOF_PARTICLES` 各只放行一次，血量恢复（重生）时 `onAlive` 重置；`RespawnSyncTranslator` 收到客户端 `PlayerAction(RESPAWN)` 后通过 `onClientRespawnAck` 取消跨维度补发，防止客户端已正常重生后再次发 Respawn/MovePlayer。
- Reload：`/geyser reload` 重新读取扩展 config.yml 并重启内嵌网关。

## 已知坑与排查

- `ServerAddress` 必须配置真实 `server-address`，否则 Velocity/Floodgate 场景 Java 握手 hostname 为空，静默断流。
- 4399 登录：设置 `gateway.debug: true` 看 `[4399]` 步骤日志；`captcha=true` 表示需要验证码；`Tan 登录失败: code=3` 是 Tan 中转拒绝，不是 4399 密码错（4399 OAuth/x19 已成功）。
- `no network path to this server was found`：NetherNet UDP 打洞失败，检查服务器 UDP 防火墙（libdatachannel 独立端口，不是 Geyser 19132/19133）和 STUN 公网映射。
- QQ 群 `group_openid`：需 `gateway.debug: true` 后 @ 机器人看 `[QQBot] 收到群@消息 group=...`；群机器人需开启主动发言权限。
- 仓库内 `NeteaseBedrockGateway/` 是独立历史 Go 项目，不属于本扩展，不要对它做同步/发布；目标仓库不包含它。

## 发布同步

- 目标仓库：`https://github.com/SuyihQwQ/GeyserNetease.git`（仅 `main` 分支；原仓库的 `2.11.3` 是旧 Geyser 分支，按要求不同步）。
- 同步方式：rsync 工作区到目标 clone（排除 `.git`、`build`、`.gradle`、`NeteaseBedrockGateway`、`*.log`），提交并 push。
- 许可证：`LICENSE` 与上游一致（MIT，Copyright EiluDick/ZDarkZ）；第三方组件见 `THIRD_PARTY_NOTICES.md`。
