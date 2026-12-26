# 网易基岩安装包 & 更新包逆向记录（3.10.35 → 3.10.46）

本文记录对网易《我的世界》中国版 Android 安装包与更新包的分析结论，作为 v898 协议支持的依据。

## 1. 安装包（3.10.35.303118）

| 项 | 值 |
|---|---|
| 文件 | `mcpe-release2_20261208-3.10.35.303118-Publish-arm64_haldra-release2_20261208_encrypted_netease_112.apk` |
| 大小 | 2,091,801,657 字节 |
| SHA256 | `6917d1c564b5d89150f1a37c8fe17862b6722092056ceec6d8aaaf64fb369a7c` |
| Android 包名 | `com.netease.x19` |
| versionName | `3.10.35.303118` |
| 资源版本（`assets/__version`） | `release-v1.15.0.4`，svnVer `155174`，taskId `g79_dxln0956_20261208105444_K2A8e` |
| asset manifest | `version` = `3.10.35.303118`，`engineVersion` = `3.10.0.300675` |
| asset 条目数 | 1026 |
| 主 native 库 | `lib/arm64-v8a/libminecraftpe.so`（324,032,256 字节） |

确认：3.10.35 仍基于基岩版 1.21.130，协议号 898，与之前实现的 `v898_netease` 一致。

## 2. 更新包（3.10.37.303431）

更新包入口来自网易 g79 更新清单：

`https://g79-102.gph.netease.com/android_3.10.37.303431/3.10.37.303431/android/manifest.zip`

| 项 | 值 |
|---|---|
| manifest.zip | 52,744 字节，SHA256 `e4857d75877b70c21ee50c639fb6a820fb210e134cc92342365465117f24594c` |
| manifest 内 version | `3.10.37.303431` |
| engineVersion | `3.10.0.300675`（与 3.10.35 相同，引擎二进制未变） |
| 新增 assets | 37 个（24 个 ccui_packs 资源 + 13 个 `storge/vip_resource` 皮肤/资源包） |
| 删除 assets | 0 |
| 修改 assets | 8 个：`vanilla.mcp` + 7 个 ccui_packs 资源 |

结论：3.10.37 是**资源/UI 热更新**，没有改动 `libminecraftpe.so` 引擎版本（仍为 3.10.0.300675），
协议版本仍为 898，无协议字段/包变化。更新包中的 `vanilla.mcp`（28,539,449 字节，SHA256
`e06ee4c37c0f68990bad9987fba174369dd15b9cda1fdbb487a0a8152b94c746`）只是资源内容。

对照：国际版 `Minecraft+PE+1.26.71.1+v8a.apk`（770,286,266 字节，SHA256
`e1871baaab5ffe929dfcb505188c0f5864af44ca518107f240e71f85c1423f36`）的协议号是 2259，
与 26.70 相同，Geyser 2.12.2 自带 `Bedrock_v2259` 已覆盖，也不构成新协议。

## 2.1 后续热更新（3.10.38 → 3.10.46）

2026-12-26 重新查询网易 g79 更新清单（`https://g79.update.netease.com/patch_list/production/g79_rn_patchlist`），
Android 补丁版本已从 `3.10.37.303431` 更新到 **`3.10.46.304054`**（中间还有 `3.10.38.303810`、`3.10.39.303943`）：

| 项 | 值 |
|---|---|
| 最新补丁 | `3.10.46.304054` |
| manifest.zip | 60,955 字节，SHA256 `63e50b478f165c9bc22cde0264d4b44a8151b9fe1641cbabd613000860b57d65` |
| manifest 内 version | `3.10.46.304054` |
| engineVersion | `3.10.0.300675`（与 3.10.35 / 3.10.37 相同） |
| asset 条目数 | 1063 → 1213（新增 150、修改 38、删除 0） |
| 新增/修改分布 | 148 个 `ccui_packs` 资源 + 2 个 `storge/vip_resource` 新增；34 个 `ccui_packs`、3 个 `storge/vip_resource` 与 `vanilla.mcp` 修改 |
| `vanilla.mcp` | 28,539,449 → 28,772,920 字节，MD5 `839736d1e81e2f0ef5ba712bdc342635` → `bf536c09e90987c21df87c5baef37e4d` |

结论：`3.10.38`～`3.10.46` 仍是**资源/UI 热更新**，`libminecraftpe.so` 引擎版本仍为 `3.10.0.300675`，
基岩版协议仍为 **898**，无需改 codec / 方块物品映射。最新安装包仍是 `3.10.35.303118`（pack list 未变）。

复现：

```bash
curl -4 -sS https://g79.update.netease.com/patch_list/production/g79_rn_patchlist | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["android"][-1], d["urlNew"])'
curl -4 -sSL -o manifest.zip https://g79-102.gph.netease.com/android_3.10.46.304054/3.10.46.304054/android/manifest.zip
unzip -p manifest.zip manifest.temp | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["version"], d["engineVersion"], len(d["assets"]))'
```

## 3. 从安装包确认的网易私有协议包（0xC8–0xEC）

`libminecraftpe.so` 的符号/类型字符串中可见 23+ 个网易私有包名；结合公开的 CloudburstMC
议题 #321 的 ID 表，完整清单：

| ID | 名称 | ID | 名称 |
|---|---|---|---|
| 200 | PY_RPC_PACKET | 224 | COMBINE_PACKET |
| 201 | CHANGE_MODEL_PACKET | 225 | V_CONNECTION_PACKET |
| 202 | STORE_BUY_SUCC_PACKET | 226 | TRANSPORT_PACKET |
| 203 | NETEASE_JSON_PACKET | 227 | CUSTOM_PACKET |
| 204 | CHANGE_MODEL_TEXTURE_PACKET | 228 | CONFIRM_SKIN_PACKET |
| 205 | CHANGE_MODEL_OFFSET_PACKET | 229 | TRANSPORT_NO_COMPRESS_PACKET |
| 206 | CHANGE_MODEL_BIND_PACKET | 230 | MOD_EFFECT_PACKET |
| 207 | HUNGER_ATTR_PACKET | 231 | MOD_BLOCK_ACTOR_CHANGED_PACKET |
| 208 | SET_DIMENSION_LOCAL_TIME_PACKET | 232 | CHANGE_ACTOR_MOTION_PACKET |
| 209 | WITHDRAW_FURNACE_XP_PACKET | 233 | ANIMATE_EMOTE_ENTITY_PACKET |
| 210 | SET_DIMENSION_LOCAL_WEATHER_PACKET | 234 | CHANGE_BIOME_PACKET |
| 223 | CUSTOM_PACKET | 235 | UPDATE_BIOME_PACKET |
|  |  | 236 | SYNC_SKIN_PACKET |

此前 v898_netease 只注册了 200 / 202 / 203 / 228。未注册的 ID 会走 Cloudburst
`BedrockCodec.tryDecode` 的 `UnknownPacket`（serializer=null）分支并在调用
`serializer.deserialize` 时抛 `PacketSerializeException`，导致整条会话断开。

本轮补齐（`Bedrock_v898_NetEase`）：

- **236 SYNC_SKIN_PACKET**：`SyncSkinPacket` + `SyncSkinSerializer`（item entries 四轮交错：
  flag/uuid/skinBytes → udid → extraData → itemId，尾部再跟 SerializedSkin），`PacketRecipient.BOTH`
- **201/204–210/223–227/229–235**：20 个未知私有包注册 `NetEaseRawPacket` 占位
  （只保存/回写原始 payload，不再因未知包崩溃）
- **PlayerListPacket NetEase 尾部**：v819–v898 的 `Action.ADD` 在标准 PlayerList 之后追加
  五组按条目交错的网易字段（vipFormatName bool / nameTagName bool / bloomData byte[] /
  growthLevel intLE / hideUserDataScreen bool）；新增 `PlayerListSerializer_v898_NetEase`，
  发送端无数据源时写安全默认值，读取时跳过。
- 上述包在 `Bedrock_v898_NetEase.CODEC` 中注册；`NeteaseCodecSelfTest` 增加注册与回环检查
  （66 checks）。

## 4. 复现命令（摘要）

```bash
# 安装包版本
unzip -p ...apk AndroidManifest.xml | strings -el | grep -E '^[0-9]+\.[0-9]+'
unzip -p ...apk assets/assets/manifest | python3 -c 'import sys,json; d=json.load(sys.stdin); print(d["version"], d["engineVersion"])'
unzip -p ...apk assets/__version

# 更新包
curl -L -o manifest.zip https://g79-102.gph.netease.com/android_3.10.37.303431/3.10.37.303431/android/manifest.zip
unzip -p manifest.zip manifest.temp | python3 -c 'import sys,json; print(json.load(sys.stdin)["version"])'
# 与 APK 的 assets/assets/manifest 对比 assets md5/size -> 37 added / 8 changed / 0 removed
```
