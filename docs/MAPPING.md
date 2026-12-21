# 映射方式：网易 898 必须使用 1.21.130 回退映射

> 结论：**不要**把网易 898 直接指向 Geyser 2.12.2 的默认 26.70 BlockMappings/ItemMappings。
> 网易 3.10 客户端是基岩 1.21.130（协议 898），只认识 1.21.130 的方块表与物品 runtime id；
> 直接下发 26.70 调色板会导致方块映射全部乱套（v1.11.0 曾误改为原版映射，v1.12.1 已恢复）。

## 正确的映射链路

1. `NeteaseExtension.installVersionedRegistryFallbacks()`
   - `BlockRegistries.BLOCKS` / `Registries.TAGS` 的 898 版本先指向 Geyser 默认 26.70 表作为源；
   - `NeteaseItemMappings.install(898, 2259)` 用内置的
     `runtime_item_states.1_21_130.json`、`creative_items.1_21_130.json`、
     `item_components.1_21_130.nbt`、`item_tags.1_21_130.json` 重建 1.21.130 物品映射与标签。
2. `NetEaseUpstreamHandler.handle(LoginPacket)`
   - `cloneBlockMappings(shared)` 克隆一份 26.70 的 BlockMappings；
   - `SpoofedUpstream.patchAll(...)` 把 Java→Bedrock / bedrockRuntimeMap 中的方块状态
     用 `NeteaseBlockFallback.remapState` 回退到 1.21.130 旧方块状态；
   - 构建 `rtToHash` / `hValid`（FNV1a32(name+states)），以 `hashing=true` 注入 `SpoofedUpstream`。
3. `SpoofedUpstream`
   - `StartGamePacket.blockNetworkIdsHashed=true`、清空 `blockRegistryChecksum`；
   - 过滤客户端不认识的 26.x data-driven block properties；
   - 把 StartGame `blockPalette` 逐项回退并按 hash 重排；
   - `UpdateBlockPacket.definition`、实体方块元数据统一改写成 1.21.130 hash runtime id；
   - 物品/配方/名称仍由 `NeteaseItemMappings`、`NeteaseRecipeFix` 处理。

## 为什么不能直接用 26.70 表

- 1.21.130 的 `block_palette` 只有 15,845 个状态；26.70 是 25,047 个，且同一方块的状态属性也有新增。
- 网易客户端通过 `StartGame` 的方块调色板 + 哈希 ID 索引方块；把 26.70 的 runtime id/状态直接发过去，
  客户端会按自己的旧表解析，出现方块错位、空气、贴图/碰撞全乱。
- 物品 runtime id 同理：1.21.130 与 26.70 有 500+ 个物品 ID 不同，必须用 1.21.130 表重映射。
- “原版 Geyser 映射”只在**客户端协议与映射表版本一致**时成立；网易 898 对应的是 1.21.130。

## 旧 1.21.130 数据的边界

- 同名的旧方块保持原状态；旧方块新增的属性用公共属性最接近的状态；
- 26.x 新增方块按语义回退到旧方块（未知回退 stone），引用它们的配方会被 `NeteaseRecipeFilter` 过滤；
- 旧实现（`NeteaseBlockFallback` / `NeteaseItemMappings` / `NeteaseItemFallback` / `NeteaseItemDisplayNames`）已恢复启用，不能停用。
