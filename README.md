# GeyserNetease 扩展

让 **网易版 Minecraft（中国版基岩版）** 客户端通过 Geyser 加入你的服务器。

> **推荐与 [SuyihQwQ/HyperzoneLogin](https://github.com/SuyihQwQ/HyperzoneLogin) 配合使用。**
> 需要网易账号登录、统一档案系统、网易皮肤桥接（`hzl:client-type` / `hzl:skin`）与进服广播等完整代理功能时，推荐搭配该 HyperZoneLogin 分支使用。

安装后，服务器可同时接受：

- ✅ Java 版玩家
- ✅ 国际版基岩版玩家
- ✅ **网易版基岩版玩家**（本扩展）
- ✅ 可配合 **Floodgate**（网易玩家可进入在线模式 Java 服）

> 作者：EiluDick / ZDarkZ
>
> 本仓库当前版本只适配 **Geyser 2.12.2** 与 **网易 3.10 / 基岩版 1.21.130 / 协议 898**。
> 旧版本 Geyser（2.9.x / 2.11.x 等）与旧网易协议（630 / 686 / 766 / 819 / 860）的适配已移除，不再提供。

---

## 兼容范围

| 项目 | 支持情况 |
|---|---|
| Geyser | **2.12.2**（扩展 API `2.12.2`，Java 21，bedrock-codec 3.0.0.Beta15） |
| 网易版 Minecraft | **3.10.x**（基岩版 1.21.130 / 协议 **898**） |
| 网易协议 codec | 仅 `v898_netease` |
| Floodgate | 2.2.x（例如 2.2.5-SNAPSHOT） |
| 平台 | Geyser Standalone / Velocity / BungeeCord / Spigot / Paper / Fabric / NeoForge |
| 扩展版本 | 1.15.2 |

---

## 原理概览

网易版与国际版基岩版协议存在差异，默认 Geyser 无法直接接入：

| 差异 | 扩展的处理 |
|---|---|
| RakNet 协议版本为 **8**（国际版为 11） | 重绑 Geyser 的 RakNet 监听，同时接受网易 v8 与国际版 v11 |
| Geyser 2.12 默认启用 NetherNet | 启动前自动把 `bedrock.transport` 调为 `both`，并避免 WebRTC 与 RakNet 端口冲突 |
| 网易协议版本 898 数据包布局不同 | 内置 `v898_netease` 编解码器，覆盖 PlayerAuthInput / Text / Animate / CommandRequest / ResourcePackStack / ContainerOpen / SetPlayerInventoryOptions / BiomeDefinitionList 等差异 |
| 不做 Bedrock 层加密 | 跳过 `ServerToClientHandshake`，直接进入资源包阶段 |
| 方块哈希与官方不同 | `SpoofedUpstream` 重写方块 runtime ID、StartGame 调色板、实体元数据与 ConfirmSkin |
| 客户端 `ServerAddress` 为 `":0"` | 修正为 `server-address`，避免 Java 握手 hostname 为空被代理静默断开 |
| 客户端缺少 `GameVersion` | 补齐为 `1.21.130`，Floodgate 的 `%floodgate_version%` 可正常显示 |
| 26.3 新方块/物品/配方与 1.21.130 不一致 | 内置 1.21.130 block palette、物品/标签/组件/创造物品数据并做回退映射与配方过滤（见 [docs/MAPPING.md](docs/MAPPING.md)） |
| 时间、重生、保活等客户端差异 | 内置 SetTime、旁观者重生、跨维度重生补发、KeepAlive 延迟回包等翻译器 |
| 网易开房与房间号 | 扩展内置纯 Java 网关：登录 → x19/g79 → Tan 开房 → NetherNet limbo → Transfer 直连 |

---

## 前置要求

1. **Geyser 2.12.2**（本扩展不能单独运行）
2. **Java 21**
3. 可选：**Floodgate 2.2.x**
4. 如使用自带开房网关：阅读并同意 <https://eula.redstone.xin/neteasegateway>

---

## 直接下载

预编译 jar 随仓库提交：

**[`dist/GeyserNeteaseExtension.jar`](dist/GeyserNeteaseExtension.jar)**

| 项 | 值 |
|---|---|
| 文件大小 | 3,672,123 字节（3586 KB） |
| 构建时间 | 2026-12-26 21:06:42 |
| SHA256 | `4f5474d8627b68edd99aa79ba84c2275816398014cd83bd7e3cd1f12ee18aeb9` |
| 适配 Geyser | 2.12.2（扩展 API 2.12.2） |
| 适配网易 | 3.10.x（1.21.130 / 协议 898，仅 v898） |
| 扩展版本 | 1.15.2 |

`extension.yml`：

```yaml
id: geyser-netease
name: GeyserNetEase
main: nc.geyserext.netease.NeteaseExtension
api: 2.12.2
version: 1.15.2
authors: [EiluDick/ZDarkZ]
```

核对文件：

```bash
sha256sum dist/GeyserNeteaseExtension.jar
```

> ⚠️ **首次启动后，请把扩展目录 `config.yml` 中的 `server-address` 改为你的真实地址（`域名:端口`）。**
> 默认值 `example.com:19132` 只是占位符；不修改可能导致 Java 握手 hostname 为空而被代理静默断开。

---

## 构建

需要 JDK 21。依赖仓库使用国内 Maven 镜像，Geyser / Cloudburst 快照仓库直连 `repo.opencollab.dev`。

```bash
# Linux / macOS
./gradlew shadowJar

# Windows
gradlew.bat shadowJar
```

产物：`build/libs/GeyserNeteaseExtension.jar`。更新仓库内预编译包：

```bash
cp build/libs/GeyserNeteaseExtension.jar dist/GeyserNeteaseExtension.jar
```

若 Geyser 快照仓库下载慢，可配置 Gradle 代理，例如：

```bash
GRADLE_OPTS='-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=10808 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=10808' ./gradlew shadowJar
```

### 自检

```bash
./gradlew compileTestJava
# 将 test runtime classpath 打印到 /tmp/testcp.txt 后，用 Geyser core/api/common 组成 classpath：
./gradlew -q -I /tmp/printcp.gradle printTestCp --offline --no-daemon
```

自检入口（运行 main 方法即可）：

- `nc.geyserext.netease.protocol.NeteaseCodecSelfTest`：v898 codec 注册、67 位 PlayerAuthInput 标志、Text/Animate/CommandRequest/ResourcePackStack 线格式、limbo 包
- `nc.geyserext.netease.config.NeteaseConfigSelfTest`：`config.yml` 默认值与字段
- `nc.geyserext.netease.protocol.AuthSelfTest`：sauth 保序、x19/g79 加密 token、mpay sauth
- `nc.geyserext.netease.gateway.auth.MpayClientSelfTest`：新版 mpay `verify_pwd` 直接返回 user、GBK 密码摘要
- `nc.geyserext.netease.protocol.TanSelfTest`：ChaCha8、Tan 包与批量加解密
- `nc.geyserext.netease.gateway.QqBotSelfTest`：QQ 机器人 Markdown/模板/事件
- `nc.geyserext.netease.gateway.BlockFallbackSelfTest`：方块回退（黑曜石等）
- `nc.geyserext.netease.handler.NetEaseSkinBridgeSelfTest`：网易 RGBA 皮肤 → hzl:skin JSON → 64×64 PNG 转换
- `nc.geyserext.netease.util.NeteaseRecipeFixSelfTest`：锻造台 SmithingTrim 配方进入统一列表

---

## 安装

1. 将 jar 放进 **Geyser 的扩展目录**（不是 `plugins/` 根目录）：

   | 平台 | 路径 |
   |---|---|
   | Standalone | `extensions/GeyserNeteaseExtension.jar` |
   | Velocity | `plugins/Geyser-Velocity/extensions/GeyserNeteaseExtension.jar` |
   | BungeeCord | `plugins/Geyser-BungeeCord/extensions/GeyserNeteaseExtension.jar` |
   | Spigot / Paper | `plugins/Geyser-Spigot/extensions/GeyserNeteaseExtension.jar` |

2. 文件名必须为 `GeyserNeteaseExtension.jar`
3. 重启服务器，启动日志出现以下两行即加载成功：

```text
[geyser-netease] [GeyserNetease] build geyser2.12.2-netease898-... (Geyser 2.12.2 / 网易协议 898)
[geyser-netease] [GeyserNetease] 内嵌网关已启动：账号=N，目标=...
```

> 如果日志里出现旧 build tag（例如 `md-debugsimplify`），说明加载的是旧 jar，请检查扩展目录和文件名。

---

## 配置

> 配置文件结构版本：`config-version: 2`。旧配置自动迁移并备份（详见 [docs/CONFIG.md](docs/CONFIG.md)）。

首次启动会在扩展目录生成 `config.yml`。完整模板见 [`src/main/resources/config.yml`](src/main/resources/config.yml)。

### 主配置

```yaml
config-version: 2
only-netease-clients: false
disconnect-message: "This server only accepts NetEase clients."
debug-mode: false
server-address: "example.com:19132"
sniff: false
hzl-integration: true
```

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `only-netease-clients` | `false` | `true` 时只允许网易客户端，国际版基岩玩家会被断开 |
| `disconnect-message` | `This server only accepts NetEase clients.` | 拒绝国际版玩家时的提示 |
| `debug-mode` | `false` | 扩展详细日志（网易路径、方块/物品映射、翻译器等）；排错时打开 |
| `server-address` | `example.com:19132` | ⚠️ 必须改为真实 `host:port`；用于修复网易客户端 `ServerAddress=":0"` |
| `sniff` | `false` | Java 侧逐包嗅探（写入 `geyser-netease-java.log`）；排错用 |
| `hzl-integration` | `true` | 是否发送 HyperZoneLogin（HZL）协作负载 `hzl:client-type` / `hzl:skin`；**不使用 HZL 的独立 Geyser 设 `false` 即可完全关闭，扩展不依赖 HZL 也能独立运行** |

### 插件内嵌纯 Java 网关

扩展 jar 内置纯 Java 网关，不需要另行下载或运行 Go 程序。支持 4399 / 网易邮箱 / 网易手机号 / 短信 / sauth 登录、x19/g79 认证、Tan 开房、NetherNet 信令与 Java limbo、Transfer 直连。

```yaml
gateway:
  enabled: true
  accept-eula: true
  debug: false
  target: "direct.example.com:19133"
  server-address: ""
  transfer-address: ""
  transfer-port: 0
  webhook:
    url: ""
    secret: ""
    http-port: 8765
    http-bind: "127.0.0.1"
    http-token: ""
  qqbot:
    enabled: false
    app-id: ""
    client-secret: ""
    group-openids: []
    announce: true
    announce-events: [room_alive, room_changed, room_recovered, room_recreated, room_dead, room_closed]
    announce-room-closed: true   # 关服/重载时公告 room_closed（旧配置未列也默认生效）
    announce-template: "【GeyserNetEase】{account} {event_label}：房间号 {room_id}（{room_name}）"
    announce-dead-template: "【GeyserNetEase】{account} 房间已失效，正在重新创建房间…"
    reply-on-mention: true
    reply-header: "当前可用房间"
    reply-template: "{account}: {room_id}"
    api-base: "https://api.bot.qq.com"
    token-url: "https://api.bot.qq.com/app/getAppAccessToken"
  accounts:
    - id: "account-1"
      enabled: true
      login-mode: "4399"      # 4399 / netease-email / netease-phone / netease-sms / sauth
      username: "你的账号"
      password: "你的密码"
      sauth: ""
      device-cache: ""
      capacity: 8
      room-password: ""
      protocol-id: 43
      level-id: "r6YhQdny6LU="
      version-string: "1.21.130.0"
      game-type: 0
      map-id: 0
      keepalive-seconds: 25
      login-failure-limit: 8
      login-retry-base-seconds: 30
      login-retry-max-seconds: 300
      webhook-url: ""
```

要点：

- 每个启用的账号创建独立房间；`id` 必须唯一。
- 房间失效/重建/登录失败重试都会写 `gateway/accounts/<id>/room.json`。
- 连续失败（登录 / 凭据 / 房间运行）达到 `login-failure-limit` 后该账号会**关闭并报错**，不再无限重试；重试间隔按 `login-retry-base-seconds` 起指数退避。
- 登录/凭据失败记为 `login_failed`，事件为 `account_error`，**不会当作 room_dead 推向 QQ 群**。
- QQ 机器人按 `announce-events` 发不同状态公告（默认 `room_alive` / `room_changed` / `room_recovered` / `room_recreated` / `room_dead` / `room_closed`），模板用 `{event_label}` 显示状态；`room_closed` 由 `announce-room-closed`（默认 `true`）控制，旧配置未列 `room_closed` 也会在关服/重载时通知，设 `announce-room-closed: false` 可关闭。同一轮失败不会重复刷群；长时间无网关消息时心跳看门狗会自动重连。
- **代理关闭 / `/geyser reload` 时**：仍存活的所有房间会向 Webhook 和 QQ 群广播 `room_closed`（保留原房间号）；再停止旧网关、重新创建房间。
- `room-name` 已移除：网易端无法可靠修改房间名，固定使用客户端内置标题「来和我一起玩吧！」。

完整字段、HTTP 接口、Webhook/QQ 机器人和状态诊断见：

- [docs/CONFIG.md](docs/CONFIG.md) — 配置结构版本与自动迁移说明
- [docs/GATEWAY.md](docs/GATEWAY.md) — 网关、Webhook、HTTP 查询、`/status`、故障排查
- [docs/QQBOT.md](docs/QQBOT.md) — QQ 官方机器人配置与行为
- [docs/WEBHOOK.md](docs/WEBHOOK.md) — Webhook 事件、字段说明和接收示例
- [docs/JAVA_PROTOCOL_STACK_PLAN.md](docs/JAVA_PROTOCOL_STACK_PLAN.md) — 纯 Java 协议栈迁移记录

### 为什么必须设置 `server-address`

网易局域网客户端上报的 `ServerAddress` 是 `":0"`。Geyser 的 `joinAddress()` 取最后一个 `:` 之前的部分会得到空字符串；配合 `forward-hostname: true` 时，Java 握手会带空 hostname 给代理，Velocity 等代理在登录阶段静默关闭连接，客户端只显示「数据流终止」。

把扩展 `config.yml` 的 `server-address` 设为你的真实地址即可，例如：

```yaml
server-address: "你的域名:19132"
```

### Geyser 2.12 传输方式

Geyser 2.12 默认 `bedrock.transport` 为 `nethernet`，不会启动 RakNet；网易客户端只走 RakNet v8。扩展会自动：

1. 将 `transport` 调整为 `both`；
2. 若 `webrtc-port` 与 RakNet 端口冲突，自动为 NetherNet 选择空闲 UDP 端口；
3. 在 `onPostInit` 中替换 Geyser 的 RakNet Server 初始化器，协议列表为 `{8, 11}`；
4. 把调整结果写入系统属性，`/geyser reload` 后仍保持。

一般无需手动修改 Geyser 配置。显式配置示例：

```yaml
bedrock:
  transport: both
  port: 19132          # RakNet / 网易客户端
  webrtc-port: 19133   # NetherNet；不能与 port 相同
```

### Floodgate

安装 Floodgate 2.2.x 后 Geyser 会自动使用 Floodgate 认证：

- **网易玩家**：扩展写入网易账号的 `name` / `xuid` / 稳定 UUID（`00000000-0000-0000-0000-<netease_uid 十六进制>`）并补齐 `GameVersion=1.21.130`，随后走标准 Floodgate 握手。
- **国际版玩家**：沿用 Geyser 原生流程。
- **Velocity + Floodgate**：依赖正确设置 `server-address`。

扩展无需额外 Floodgate 配置；确保 Floodgate 插件已安装且 `key.pem` 两端一致。

- **HyperZoneLogin（HZL）集成（可选，推荐搭配 [SuyihQwQ/HyperzoneLogin](https://github.com/SuyihQwQ/HyperzoneLogin)）**：`hzl-integration: true` 时，登录完成进入 CONFIGURATION 阶段后，网易会话会额外发送
  `hzl:client-type` 插件消息（载荷 UTF-8 `netease`）和 `hzl:skin` 皮肤桥负载；国际基岩客户端不发送。
  HZL 据此在进服广播中区分“网易基岩版 / 国际基岩版”并接收网易皮肤。`hzl:client-type` 由 HZL 的独立 `floodgate-gn` 模块（`core.toml` 的 `modules.floodgate-gn`，默认启用）处理。
  **后端尝试列表由 HZL 侧配置**：`[v-server.backend-attempt-list-override]` 的 `enabled` + `yggdrasil-official` / `yggdrasil-skin-site` / `floodgate-international` / `floodgate-netease` / `offline`（Velocity server 名，按顺序），GeyserNetease 不再提供 `gateway.accounts[].backend-routing` 也不再发送 `hzl:backend-route`。
  **不使用 HZL 的独立 Geyser 请设 `hzl-integration: false`**：扩展不引用任何 HZL 类，关闭后不会发送任何 `hzl:*` 负载，全部功能（映射/配方/4D 跳过等）照常独立运行。

---

## 网易 3.10 / 协议 898 兼容说明

> 安装包 3.10.35.303118 与更新包 3.10.37 → 3.10.46.304054 的逆向记录（版本/引擎/asset 差异、网易私有包 0xC8–0xEC 清单）见
> [docs/NETEASE_APK_REVERSE.md](docs/NETEASE_APK_REVERSE.md)。


当前只实现网易 3.10（1.21.130 / 协议 898）。在官方 `Bedrock_v898` 基础上叠加的网易差异：

- `PlayerAuthInput`：67 位输入标志（`STOP_FLYING` 后保留 2 个网易位、后续标志后移 2 位）、delta 后网易字段与原生尾部
- `Text`：`chat / whisper / announcement` 在 XUID 前带 Parameter List
- `Animate`：所有动作附带 zigzag VarInt64 `mAttackId`（服务端补 `-1`）
- `CommandRequest`：`Command → Origin → Internal → UnLimit(bool) → Version("latest")`
- `ResourcePackStack`：单列表 + 两个网易 VIP 空列表
- `ContainerOpen`：官方字段后追加 bool + string + string + bool
- `SetPlayerInventoryOptions`：额外 VarInt 字段
- `BiomeDefinitionList`：额外维度与 vanilla 字段
- `ClientCacheBlobStatus` 上限 4095、`ResourcePackClientResponse` 兼容 status=5
- 网易私有包：`PyRpc`(200)、`StoreBuySuccess`(202)、`NetEaseJson`(203)、`ConfirmSkin`(228)
- 未知 `SoundEvent`（26.3 新增音效）降级为 `UNDEFINED`，避免网易 v898 codec 序列化崩溃
- 网易私有包：补全 236 `SYNC_SKIN_PACKET`（`SyncSkinPacket` 四轮交错结构）与 20 个未知私有包占位
  `NetEaseRawPacket`（0xC9–0xEB 未注册 ID 不再触发 `PacketSerializeException`）；`PlayerListPacket` 补网易尾部字段
- 方块/物品/标签/配方兼容：内置 1.21.130 block palette、runtime_item_states、creative_items、item_components、item_tags 与 fallback 映射（不能直接使用 Geyser 26.70 默认表，否则网易客户端方块全部错乱，见 docs/MAPPING.md）
- 死亡/重生：同一轮死亡只向客户端放行一次血量 0 与死亡事件（DEATH / DEATH_SMOKE_CLOUD），血量恢复后重置，避免死亡音效和粒子循环；客户端确认重生后取消跨维度补发
- 网关 limbo ICE：绑定本机 IPv4（优先公网地址）只收集 IPv4 候选，解决无 IPv6 路由主机上 `juice` 向 IPv6 发包失败、NetherNet 报 `no network path`
- 保留 Geyser 运行时注册的自定义方块/物品/头颅定义并随 `ItemComponentPacket` 下发，修复背包、箱子、Slimefun/自定义 GUI 中自定义物品显示为红块或缺失贴图
- 网易基岩皮肤：登录完成时把 LoginPacket `SkinData` 转 64×64 PNG 经 `hzl:skin` 发给 HyperZoneLogin，由 HZL 的 MineSkin 流程生成 signed textures 并广播（Floodgate Global API 不接受网易登录链）；4D/persona 皮肤按原版 Geyser 行为跳过，不转换

参考实现：

- [mc-dreamland/Geyser](https://github.com/mc-dreamland/Geyser)（布吉岛开源 Geyser 分支）
- [NEMCBridge 网易 3.10 协议记录](https://github.com/UCKETX/NEMCBridge/blob/main/docs/netease-3.10.md)
- [MapleFeath-LC/GeyserNetease-Fixed](https://github.com/MapleFeath-LC/GeyserNetease-Fixed)

---

## 已知问题 / 排错

### 1. 客户端「数据流终止」，代理无日志

原因：网易客户端 `ServerAddress=":0"` 导致 Java 握手 hostname 为空。修复：在扩展 `config.yml` 中设置真实 `server-address`。

### 2. 网易客户端连上但无数据、超时

检查：
- `server-address` 是否真实可达；
- 网关账号是否登录/建房成功；
- 若日志出现 `no network path to this server was found`，是 NetherNet UDP 打洞/防火墙问题：放行服务器 UDP 端口（Java limbo 的 libdatachannel 使用独立 UDP 端口，不是 Geyser 的 19132/19133），并确认启动日志中的 STUN 已映射到公网地址。网关 limbo 现已只绑定 IPv4 收集 ICE 候选，避免主机没有 IPv6 默认路由时 `juice: Send failed, errno=101` 导致无可用路径；
- 4399 账号若登录受限，见 [docs/GATEWAY.md 的 4399 排查](docs/GATEWAY.md#4399-登录失败排查)。

### 3. 国际版玩家进不来

检查 `only-netease-clients` 是否为 `true`。

### 4. 扩展没有加载

- 确认 jar 在 **扩展目录**，不是 `plugins/` 根目录
- 确认文件名是 `GeyserNeteaseExtension.jar`
- 确认 Geyser 版本为 **2.12.2**（不支持 2.9.x / 2.11.x）
- 确认启动日志 build tag 是最新的

### 5. Geyser 2.12 提示 transport / RakNet / NetherNet 端口冲突

扩展会自动切到 `both` 并分配端口。若仍有冲突警告，手动在 Geyser `config.yml` 设置不同的 `bedrock.port` 与 `bedrock.webrtc-port`。

### 6. 方块/物品异常、合成栏变白、黑曜石被映射成其他方块

> 若背包/GUI 里只有**自定义方块/自定义物品**显示红块/缺失贴图，而原版物品正常：`NeteaseItemMappings` 之前重建 `itemDefinitions` 时漏掉了 Geyser 运行时注册的自定义定义（7 个自定义方块 / 1 个自定义物品等）。现已保留并随 `ItemComponentPacket` 下发。若仍缺失，检查对应自定义内容扩展的资源包是否已发送并被客户端接受（`gateway`/`debug-mode` 日志中的 `ItemComponent` 数量应包含自定义定义）。

- 确认使用最新 jar（build tag 见启动日志）
- 打开 `debug-mode: true`，查看是否出现 `block fallback 未命中` 日志
- 本扩展内置 1.21.130 方块/物品表；26.3 新增方块/物品会回退为语义接近的旧方块/物品，引用它们的配方会被过滤
- ⚠️ 网易 898 客户端不能使用 Geyser 26.70 默认 BlockMappings（方块会全部错乱）；如出现全图方块异常请确认 jar 是恢复映射后的版本

### 7. 死亡时重复播放死亡音效/粒子

已对玩家死亡相关包做去重：同一轮死亡只放行第一次血量 0、`LIVING_DEATH` 与 `MAKE_POOF_PARTICLES`，重生（血量恢复）后重置；客户端回 `PlayerAction(RESPAWN)` 后不再额外补发 `RespawnPacket/MovePlayer`。打开 `debug-mode: true` 可看到 `忽略重复的玩家死亡...` / `客户端已确认重生` 日志。

### 8. QQ 机器人后台离线 / 群公告刷屏

- 已加 WebSocket 心跳看门狗：长时间无网关消息时主动 abort 并**强制释放连接等待锁**，不再依赖 abort 的 onClose 回调；同时有 20 秒 Hello 握手超时，旧连接的迟到回调不会覆盖新连接；重连后自动 Resume，失效时回到 Identify
- 登录失败事件 `account_error` 不再广播 QQ，不重复推 `room_dead`
- 更多见 [docs/QQBOT.md](docs/QQBOT.md)

---

## 仓库结构

```text
GeyserNetease/
├── src/main/java/nc/geyserext/netease/
│   ├── NeteaseExtension.java                       扩展入口（transport 调整 / 翻译器 / 网关）
│   ├── initializer/NeteaseServerInitializer.java   网易链路 pipeline
│   ├── util/ServerRestartUtil.java                 替换 Geyser RakNet 监听（协议 8/11）
│   ├── util/protocol/NeteaseCodecRegistry.java     网易协议 codec（仅 v898）
│   ├── handler/NetEaseUpstreamHandler.java         网易登录流程
│   ├── handler/*Translator.java                    时间 / 重生 / 旁观者 / KeepAlive 翻译器
│   ├── session/SpoofedUpstream.java                方块哈希 / StartGame / 实体元数据改写
│   ├── gateway/                                    插件内嵌纯 Java 网关
│   │   ├── NeteaseGatewayManager.java              多账号编排 / 事件 / Webhook / HTTP
│   │   ├── JavaGatewayAccount.java                 单账号运行时 / 重试 / 重建
│   │   ├── GatewayQqBotService.java                官方 QQ 机器人
│   │   ├── auth/                                   sauth / x19 / g79 / 4399 / mpay
│   │   ├── tan/                                    Tan RakNet 登录 / 开房 / 新玩家
│   │   └── protocol/                               NetherNet 信令 / Java limbo / Transfer
│   └── config/                                     扩展配置
├── src/main/java/org/cloudburstmc/protocol/bedrock/codec/
│   ├── v898_netease/                               网易 898 codec 与序列化器
│   └── netease/serializer/                         网易私有包与共享序列化器
├── src/main/resources/                             extension.yml / config.yml / 1.21.130 协议数据
├── src/test/java/                                  无 JUnit 自检
├── docs/                                           GATEWAY / QQBOT / WEBHOOK / 迁移记录
├── dist/GeyserNeteaseExtension.jar                 预编译扩展
├── LICENSE / THIRD_PARTY_NOTICES.md                许可证与第三方组件声明
├── menory.md                                       项目记忆（结构 / 行为约定 / 排查 / 发布）
└── build.gradle.kts / settings.gradle.kts / gradlew*
```

---

## 常见问题

**Q：装了这个会影响国际版玩家吗？**
A：默认不会，`only-netease-clients: false` 时国际版与网易版都能进；扩展会自动启用 `transport: both`。

**Q：能同时用 Floodgate 吗？**
A：可以，安装 Floodgate 2.2.x 即可。

**Q：支持旧版 Geyser 或旧网易协议吗？**
A：不支持。本仓库只保留 Geyser 2.12.2 + 网易 3.10/协议 898 适配，旧版本适配已移除。

**Q：网易玩家进服后能玩所有内容吗？**
A：大部分正常。网易特有内容（部分皮肤、商城物品等）可能无法完全兼容；26.3 新增方块/物品会回退到 1.21.130 可用项。

**Q：这个扩展是官方的吗？**
A：不是，是社区第三方扩展。

**Q：jackson etc. 是什么许可？**
A：本仓库代码为 MIT；随 jar 分发的第三方组件见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## 配套项目

- [NeteaseBedrockGateway](https://github.com/DHY0627/NeteaseBedrockGateway)：历史 Go 房主网关（扩展已改为纯 Java 实现，不再依赖）
- [GeyserMC/Geyser](https://github.com/GeyserMC/Geyser)
- [GeyserMC/Floodgate](https://github.com/GeyserMC/Floodgate)
- [mc-dreamland/Geyser](https://github.com/mc-dreamland/Geyser)
- [UCKETX/NEMCBridge](https://github.com/UCKETX/NEMCBridge)

## 许可

本仓库以 **MIT License** 发布，与上游 GeyserNetease 相同。完整许可证见 [LICENSE](LICENSE)；第三方组件与协议数据来源见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

作者：EiluDick / ZDarkZ
