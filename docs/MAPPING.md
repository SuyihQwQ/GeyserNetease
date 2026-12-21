# 映射方式：全面使用原版 Geyser 映射

从 v1.11.0 起，网易协议 898 的方块、物品、标签、配方映射**不再使用任何 1.21.130 专用旧表**，
而是和原版 Geyser 2.12.2 的基岩版客户端走同一条映射管线。

## 之前的问题

之前为了适配网易 1.21.130（Java 1.21.11 同期内容）客户端，扩展内置了
`block_palette.1_21_130.nbt`、`runtime_item_states.1_21_130.json`、`creative_items.1_21_130.json`、
`item_components.1_21_130.nbt`、`item_tags.1_21_130.json`，并在 `NetEaseUpstreamHandler` 登录时
`cloneBlockMappings(shared)` + `SpoofedUpstream.patchAll(...)`，把 26.70 的方块状态用
`NeteaseBlockFallback` 猜着回退成 1.21.130 的旧方块状态，物品 runtime id 也重建。

当 Java 后端是 1.21.11 以上（26.4，协议 778）时，服务器有 26.x 的内容；这套旧表回退会把
新方块/新生物/新物品猜成旧方块（甚至 stone），所以方块、生物等不兼容。

## 现在的做法（原版 Geyser mapping）

`NeteaseExtension.installVersionedRegistryFallbacks()` 对网易协议 898 直接注册原版 Geyser
默认协议 2259（基岩 26.70）的映射对象：

```java
int fallbackVersion = GameProtocol.DEFAULT_BEDROCK_PROTOCOL; // 2259
BlockRegistries.BLOCKS.register(898, BlockRegistries.BLOCKS.forVersion(fallbackVersion));
Registries.ITEMS.register(898, Registries.ITEMS.forVersion(fallbackVersion));
Registries.TAGS.register(898, Registries.TAGS.forVersion(fallbackVersion));
```

登录时（`NetEaseUpstreamHandler.handle(LoginPacket)`）直接把 `BlockRegistries.BLOCKS.forVersion(898)`
交给 `session.setBlockMappings(...)`，`Registries.ITEMS.forVersion(898)` 交给
`session.setItemMappings(...)`：

- 不再 `cloneBlockMappings`，不再 `patchAll`，不再构建 `rtToHash`/`hValid` 的哈希方块表；
- `SpoofedUpstream` 以 `hashing=false` 构造：`StartGame.blockNetworkIdsHashed` 不改、
  `UpdateBlockPacket.definition` 不改、`StartGame.blockPalette` 不重排、实体方块元数据不重写；
- 不再调用 `NeteaseItemMappings.install(...)`：物品 runtime id、creative items、item components、
  item tags 全部是 Geyser 2.12.2 的 26.70 原版表；
- 不再删除 StartGame 的 block properties。

## 保留的网易协议特化

与原版 Geyser 无关、仍必须保留的网易协议本身差异不变：`v898_netease` codec 的字段布局、
`GameVersion=1.21.130` 填充（Floodgate 显示用）、`SoundEvent` 未知降级、配方解锁字段修正、
死亡/重生/时间/保活翻译器、`SpoofedUpstream` 的网易 UI 文本过滤与命令清理等。

旧的 `NeteaseBlockFallback` / `NeteaseItemMappings` / `NeteaseItemFallback` / `NeteaseItemDisplayNames`
及其资源文件只作为历史实现保留，**不在登录/映射路径中调用**。
