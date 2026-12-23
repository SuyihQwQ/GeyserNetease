/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.CreativeItemCategory;
import org.cloudburstmc.protocol.bedrock.data.inventory.CreativeItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.CreativeItemGroup;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemVersion;
import org.cloudburstmc.nbt.NBTInputStream;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtUtils;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import nc.geyserext.netease.NeteaseExtension;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.registry.VersionedRegistry;
import org.geysermc.geyser.registry.type.ItemMapping;
import org.geysermc.geyser.registry.type.ItemMappings;
import org.geysermc.geyser.inventory.item.StoredItemMappings;
import org.geysermc.geyser.item.type.Item;
import sun.misc.Unsafe;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 为网易 1.21.130（协议 898）构建物品映射。
 *
 * <p>Geyser 2.12.2 只自带 26.x 的 runtime_item_states，直接用 26.x 的 ItemMappings
 * 给网易 3.10 客户端发物品会导致大量物品 runtime id 错位（1.21.130 与 26.70 有 500+
 * 个物品 id 不同），表现为合成栏/配方书空白、物品错乱甚至客户端崩溃。</p>
 *
 * <p>这里从扩展内置的 1.21.130 runtime_item_states.json 读取旧 runtime id，克隆
 * Geyser 当前 ItemMappings，只把 ItemDefinition 的 runtime id 换回 1.21.130 的值；
 * 标识符/Java 映射/配方标签仍沿用 Geyser 的版本无关数据。</p>
 */
public final class NeteaseItemMappings {
    private static final Unsafe U;
    private static volatile int fallbackRuntimeId = -161;
    private static final java.util.Set<Integer> FALLBACK_JAVA_IDS =
        java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 替代物品 (runtimeId:markerDamage) -> 原 26.3 物品 identifier，用于还原显示名称。 */
    private static final Map<String, String> FALLBACK_ORIGINAL_BY_MARKER =
        new java.util.concurrent.ConcurrentHashMap<>();

    /** 26.x 新增物品回退到的旧版物品 runtime id（barrier）。 */
    public static int fallbackRuntimeId() {
        return fallbackRuntimeId;
    }

    /** 该 Java 物品 id 是否属于 26.3 新增、1.21.130 不存在的物品（配方需过滤）。 */
    public static boolean isFallbackJavaId(int javaId) {
        return FALLBACK_JAVA_IDS.contains(javaId);
    }

    public static int fallbackCount() {
        return FALLBACK_JAVA_IDS.size();
    }

    public static String fallbackOriginalIdentifier(int runtimeId, int damage) {
        return FALLBACK_ORIGINAL_BY_MARKER.get(runtimeId + ":" + damage);
    }

    static {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            U = (Unsafe) f.get(null);
        } catch (Throwable e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private NeteaseItemMappings() {}

    public static void install(int targetVersion, int fallbackVersion) {
        try {
            ItemMappings source = Registries.ITEMS.forVersion(fallbackVersion);
            if (source == null) {
                throw new IllegalStateException("no fallback item mappings for " + fallbackVersion);
            }
            CURRENT_TARGET_VERSION = targetVersion;
            ItemMappings remapped = create(source, "netease/runtime_item_states.1_21_130.json");
            Registries.ITEMS.register(targetVersion, remapped);
            installOldTags(targetVersion, fallbackVersion, remapped);
            // TAGS 的 key 是 Java item id，版本间基本一致；继续沿用 Geyser 的 TAGS 表即可，
            // 但若已有 898 的旧回退条目，保留（它已经是 raw 表，不触发 fastutil 转换）。
            NeteaseItemMappingsStats stats = LAST_STATS;
            if (stats != null) {
                NeteaseExtension.debug("[GeyserNetease] 已为协议 " + targetVersion + " 构建 1.21.130 物品映射（"
                    + stats.mapped + " 个物品，缺失/回退 " + stats.missing + "）");
                if (targetVersion == 898) {
                    NeteaseExtension.debug("[GeyserNetease] 26.3 新增物品替代映射: " + stats.fallbackMapped + "/" + stats.missing
                        + "；创造物品 in=" + stats.creativeIn + " out=" + stats.creativeOut
                        + " barrier=" + stats.creativeBarrier + " dup=" + stats.creativeDup
                        + " fallback=" + stats.creativeFallback + " unique=" + stats.creativeUnique
                        + " groups=" + stats.groupsIn + "->" + stats.groupsOut);
                }
            }
        } catch (Throwable t) {
            org.geysermc.geyser.GeyserImpl.getInstance().getLogger().error(
                "[GeyserNetease] 构建 1.21.130 物品映射失败，回退到 " + fallbackVersion, t);
        }
    }

    private static final class NeteaseItemMappingsStats {
        int mapped;
        int missing;
        final java.util.Set<String> missingNames = new java.util.LinkedHashSet<>();
        int creativeIn, creativeOut, creativeBarrier, creativeUnique, creativeDup, creativeFallback, groupsIn, groupsOut;
        int fallbackMapped;
    }

    private static volatile NeteaseItemMappingsStats LAST_STATS;
    private static volatile int CURRENT_TARGET_VERSION = -1;

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void installOldTags(int targetVersion, int fallbackVersion, ItemMappings remapped) {
        try {
            VersionedRegistry rawTags = Registries.TAGS;
            Object fallbackTags = rawTags.forVersion(fallbackVersion);
            Class<?> mapClass = fallbackTags.getClass();
            java.lang.reflect.Method strategyMethod = mapClass.getMethod("strategy");
            Object strategy = strategyMethod.invoke(fallbackTags);
            // Velocity 下 fastutil 被 shade、Standalone 下未 shade，不能写死类名；
            // 从实际 map 的构造函数里挑参数类型能接收 strategy 的单参构造。
            java.lang.reflect.Constructor<?> ctor = null;
            for (java.lang.reflect.Constructor<?> c : mapClass.getConstructors()) {
                if (c.getParameterCount() == 1 && c.getParameterTypes()[0].isInstance(strategy)) {
                    ctor = c;
                    break;
                }
            }
            if (ctor == null) throw new IllegalStateException("找不到自定义 hash map 构造函数: " + mapClass);
            Object tagsMap = ctor.newInstance(strategy);
            java.lang.reflect.Method put = mapClass.getMethod("put", Object.class, Object.class);

            // 把 1.21.130 的 item_tags 解析成 Geyser TAGS 表：key 是排序后的 Java item id 数组。
            Map<String, Integer> javaIdByKey = new HashMap<>();
            Map<String, Integer> javaIdByBedrockId = new HashMap<>();
            for (ItemMapping m : remapped.getItems()) {
                if (m == null || m.getJavaItem() == null) continue;
                int javaId = m.getJavaItem().javaId();
                javaKeyToIdPut(javaIdByKey, m, javaId);
                if (m.getBedrockIdentifier() != null) javaIdByBedrockId.putIfAbsent(m.getBedrockIdentifier(), javaId);
            }
            try (InputStream in = NeteaseItemMappings.class.getClassLoader().getResourceAsStream("netease/item_tags.1_21_130.json")) {
                if (in != null) {
                    JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                    int tagCount = 0;
                    for (Map.Entry<String, JsonElement> tag : root.entrySet()) {
                        if (!tag.getValue().isJsonArray()) continue;
                        java.util.TreeSet<Integer> ids = new java.util.TreeSet<>();
                        for (JsonElement el : tag.getValue().getAsJsonArray()) {
                            String itemName = el.getAsString();
                            Integer id = javaIdByKey.get(itemName);
                            if (id == null) id = javaIdByBedrockId.get(itemName);
                            if (id != null) ids.add(id);
                        }
                        if (ids.size() < 2) continue;
                        int[] arr = new int[ids.size()];
                        int i = 0;
                        for (int id : ids) arr[i++] = id;
                        put.invoke(tagsMap, arr, tag.getKey());
                        tagCount++;
                    }
                    rawTags.register(targetVersion, tagsMap);
                    NeteaseExtension.debug("[GeyserNetease] 已为协议 " + targetVersion
                        + " 构建 1.21.130 物品标签（" + tagCount + " 个标签）");
                }
            }
        } catch (Throwable t) {
            org.geysermc.geyser.GeyserImpl.getInstance().getLogger().warning(
                "[GeyserNetease] 构建 1.21.130 物品标签失败，继续使用 26.x 标签回退: " + t);
        }
    }

    private static void javaKeyToIdPut(Map<String, Integer> map, ItemMapping m, int javaId) {
        try {
            map.putIfAbsent(m.getJavaItem().javaKey().asString(), javaId);
        } catch (Throwable ignored) {}
    }

    private static final class RemapContext {
        final java.util.function.Function<ItemDefinition, ItemDefinition> remapDef;
        final Map<String, ItemDefinition> oldDefsByIdentifier;
        final Map<String, ItemMapping> oldMappings;
        final Map<Integer, java.util.Set<Integer>> usedDamage;
        final Map<Integer, java.util.Set<Integer>> allocatedMarkers;
        final Map<Integer, Integer> markerBySourceDefId;
        final ItemDefinition fallbackDef;
        final NeteaseItemMappingsStats stats;

        RemapContext(java.util.function.Function<ItemDefinition, ItemDefinition> remapDef,
                     Map<String, ItemDefinition> oldDefsByIdentifier,
                     Map<String, ItemMapping> oldMappings,
                     Map<Integer, java.util.Set<Integer>> usedDamage,
                     ItemDefinition fallbackDef,
                     NeteaseItemMappingsStats stats) {
            this.remapDef = remapDef;
            this.oldDefsByIdentifier = oldDefsByIdentifier;
            this.oldMappings = oldMappings;
            this.usedDamage = usedDamage;
            this.allocatedMarkers = new HashMap<>();
            this.markerBySourceDefId = new HashMap<>();
            this.fallbackDef = fallbackDef;
            this.stats = stats;
        }

        int allocateMarker(int substituteRuntimeId) {
            java.util.Set<Integer> used = usedDamage.computeIfAbsent(substituteRuntimeId, k -> new java.util.HashSet<>());
            java.util.Set<Integer> alloc = allocatedMarkers.computeIfAbsent(substituteRuntimeId, k -> new java.util.HashSet<>());
            int marker = 1;
            while (used.contains(marker) || !alloc.add(marker)) marker++;
            return marker;
        }
    }

    private static ItemMappings create(ItemMappings source, String resource) throws Throwable {
        Map<String, OldItem> oldItems = loadOldItems(resource);
        if (oldItems.isEmpty()) throw new IllegalStateException("empty " + resource);
        NbtMap oldComponents = loadOldComponents("netease/item_components.1_21_130.nbt");

        // 用 1.21.130 的旧 runtime_item_states + 旧 item_components 精确构造 ItemDefinition，
        // 保证 ItemComponentPacket 下发的是 1.21.130 客户端认识的组件定义（不能混用 26.x 组件）。
        Map<String, ItemDefinition> oldDefsByIdentifier = new LinkedHashMap<>();
        for (OldItem old : oldItems.values()) {
            NbtMap components = oldComponents.getCompound(old.name);
            if (components == null && old.componentBased) {
                components = NbtMap.EMPTY;
            }
            oldDefsByIdentifier.put(old.name, new SimpleItemDefinition(
                old.name, old.id, ItemVersion.from(old.version), old.componentBased, components));
        }

        FALLBACK_JAVA_IDS.clear();
        FALLBACK_ORIGINAL_BY_MARKER.clear();
        // Geyser 2.12 的 itemDefinitions 除原版物品外还包含自定义方块/物品/头颅（runtime id 在 26.x 原版
        // 调色板之后递增）。这些定义必须随 ItemComponentPacket 一起下发，否则客户端不知道这些 runtime id，
        // 自定义物品在背包/GUI 里会显示为缺失贴图（红块/屏障）。
        Field sourceDefsField = ItemMappings.class.getDeclaredField("itemDefinitions");
        Object sourceDefsMap = U.getObject(source, U.objectFieldOffset(sourceDefsField));
        // 直接使用 Geyser 2.10.0 的 1.21.130 creative_items 数据，而不是把 26.x 创造列表
        // 硬映射回来：1.21.130 客户端对创造物品的 damage/NBT/分组/顺序有严格要求，
        // 26.x 列表里的新物品和旧物品变体混在一起会导致搜索/点选崩溃。
        JsonObject creativeRoot = loadCreativeJson("netease/creative_items.1_21_130.json");
        JsonArray creativeGroupsJson = creativeRoot != null && creativeRoot.has("groups")
            ? creativeRoot.getAsJsonArray("groups") : null;
        JsonArray creativeItemsJson = creativeRoot != null && creativeRoot.has("items")
            ? creativeRoot.getAsJsonArray("items") : null;

        NeteaseItemMappingsStats stats = new NeteaseItemMappingsStats();
        Map<String, ItemDefinition> newDefsByIdentifier = new LinkedHashMap<>();

        // 兜底物品：没有替代映射时才使用 barrier。
        OldItem barrierOld = oldItems.get("minecraft:barrier");
        if (barrierOld == null) barrierOld = oldItems.values().iterator().next();
        final OldItem fallbackOld = barrierOld;
        final ItemDefinition fallbackDef = oldDefsByIdentifier.get(fallbackOld.name);
        fallbackRuntimeId = fallbackOld.id;

        java.util.function.Function<ItemDefinition, ItemDefinition> remapDef = def -> {
            if (def == null || def == ItemDefinition.AIR) return def;
            String id = def.getIdentifier();
            // 自定义物品/方块物品（Geyser custom item / custom block item）不属于 1.21.130 原版表，
            // 不能按未知 26.3 物品回退成 barrier；保留原定义及其 runtime id，由 ItemComponentPacket 下发。
            boolean customDefinition = id != null && !id.startsWith("minecraft:");
            return newDefsByIdentifier.computeIfAbsent(id, k -> {
                ItemDefinition oldDef = oldDefsByIdentifier.get(k);
                if (oldDef != null) {
                    stats.mapped++;
                    return oldDef;
                }
                if (customDefinition) {
                    return def;
                }
                stats.missing++;
                stats.missingNames.add(k);
                String substituteId = NeteaseItemFallback.resolve(k);
                if (substituteId != null) {
                    ItemDefinition substitute = oldDefsByIdentifier.get(substituteId);
                    if (substitute != null) {
                        stats.fallbackMapped++;
                        return substitute;
                    }
                }
                return fallbackDef;
            });
        };

        ItemMapping[] srcItems = source.getItems();
        if (srcItems == null) throw new IllegalStateException("source ItemMappings.items is null");

        // 记录旧物品的原始 ItemMapping，作为替代物品的模板（blockDefinition/翻译名等）。
        Map<String, ItemMapping> oldMappings = new HashMap<>();
        Map<Integer, java.util.Set<Integer>> usedDamage = new HashMap<>();
        for (ItemMapping m : srcItems) {
            if (m == null) continue;
            if (m.getBedrockIdentifier() != null && oldDefsByIdentifier.containsKey(m.getBedrockIdentifier())) {
                oldMappings.putIfAbsent(m.getBedrockIdentifier(), m);
            }
            if (m.getBedrockDefinition() != null && m.getBedrockDefinition() != ItemDefinition.AIR) {
                usedDamage.computeIfAbsent(m.getBedrockDefinition().getRuntimeId(), k -> new java.util.HashSet<>())
                    .add(m.getBedrockData());
            }
        }
        // 创造物品里的旧物品可能带非 0 damage；marker 分配必须避开这些值，
        // 否则旧物品会被误认成替代物品（名称/反向映射都错）。
        if (creativeItemsJson != null) {
            for (JsonElement el : creativeItemsJson) {
                JsonObject o = el.getAsJsonObject();
                if (!o.has("id")) continue;
                ItemDefinition oldDef = oldDefsByIdentifier.get(o.get("id").getAsString());
                if (oldDef == null) continue;
                int damage = o.has("damage") ? o.get("damage").getAsInt() : 0;
                usedDamage.computeIfAbsent(oldDef.getRuntimeId(), k -> new java.util.HashSet<>()).add(damage);
            }
        }
        RemapContext ctx = new RemapContext(remapDef, oldDefsByIdentifier, oldMappings, usedDamage, fallbackDef, stats);

        ItemMapping[] newItems = new ItemMapping[srcItems.length];
        for (int i = 0; i < srcItems.length; i++) {
            newItems[i] = remapItemMapping(ctx, srcItems[i]);
        }
        // StoredItemMappings 里缓存的是 Item 引用对应的 ItemMapping；必须从重映射后的 newItems 重建，
        // 不能沿用 source 的 26.70 版本（否则 GliderUtils.toBedrockChest 用 26.70 的 elytra
        // runtime id 574 注入，1.21.130 的 574 是 music_disc_cat，鞘翅会变成唱片）。
        Map<Item, ItemMapping> newJavaItemToMapping = new HashMap<>();
        for (ItemMapping m : newItems) {
            if (m != null && m.getJavaItem() != null) newJavaItemToMapping.put(m.getJavaItem(), m);
        }
        StoredItemMappings newStoredItems = new StoredItemMappings(newJavaItemToMapping);

        ItemMapping lodestone = remapItemMapping(ctx, source.getLodestoneCompass());

        List<ItemDefinition> newBuckets = remapDefList(source.getBuckets(), remapDef);
        List<ItemDefinition> newBoats = remapDefList(source.getBoats(), remapDef);

        // 精确构建 1.21.130 创造物品栏（1843 项 / 123 分类，netId 连续 1..N）。
        List<CreativeItemData> newCreativeItems = new ArrayList<>();
        List<CreativeItemGroup> newCreativeGroups = new ArrayList<>();
        if (creativeGroupsJson != null) {
            stats.groupsIn = creativeGroupsJson.size();
            for (JsonElement el : creativeGroupsJson) {
                try {
                    JsonObject g = el.getAsJsonObject();
                    CreativeItemCategory category = CreativeItemCategory.valueOf(
                        g.get("category").getAsString().toUpperCase(java.util.Locale.ROOT));
                    String name = g.get("name").getAsString();
                    JsonObject icon = g.getAsJsonObject("icon");
                    String iconId = icon != null && icon.has("id") ? icon.get("id").getAsString() : "minecraft:air";
                    ItemData iconData;
                    if ("minecraft:air".equals(iconId)) {
                        iconData = ItemData.AIR;
                    } else {
                        ItemDefinition iconDef = oldDefsByIdentifier.get(iconId);
                        if (iconDef == null) continue;
                        iconData = ItemData.builder().definition(iconDef).count(1).damage(0).build();
                    }
                    newCreativeGroups.add(new CreativeItemGroup(category, name, iconData));
                } catch (Throwable ignored) {}
            }
            stats.groupsOut = newCreativeGroups.size();
        }
        if (creativeItemsJson != null) {
            stats.creativeIn = creativeItemsJson.size();
            int netId = 1;
            for (JsonElement el : creativeItemsJson) {
                try {
                    JsonObject o = el.getAsJsonObject();
                    String id = o.get("id").getAsString();
                    ItemDefinition def = oldDefsByIdentifier.get(id);
                    if (def == null) {
                        stats.creativeBarrier++;
                        continue;
                    }
                    int damage = o.has("damage") ? o.get("damage").getAsInt() : 0;
                    int count = o.has("count") ? o.get("count").getAsInt() : 1;
                    int groupId = o.has("groupId") ? o.get("groupId").getAsInt() : 0;
                    NbtMap tag = null;
                    if (o.has("nbt_b64")) {
                        try {
                            byte[] nbtBytes = java.util.Base64.getDecoder().decode(o.get("nbt_b64").getAsString());
                            try (NBTInputStream nbt = NbtUtils.createReaderLE(new java.io.ByteArrayInputStream(nbtBytes))) {
                                tag = (NbtMap) nbt.readTag();
                            }
                        } catch (Throwable ignored) {}
                    }
                    ItemData item = ItemData.builder()
                        .definition(def)
                        .damage(damage)
                        .count(count)
                        .tag(tag)
                        .build();
                    newCreativeItems.add(new CreativeItemData(item, netId++, groupId));
                } catch (Throwable ignored) {}
            }
            stats.creativeOut = newCreativeItems.size();
            stats.creativeUnique = newCreativeItems.size();
        }
        if (CURRENT_TARGET_VERSION == 898) {
            NeteaseExtension.debug("[GeyserNetease] 1.21.130 创造物品: items=" + newCreativeItems.size()
                + " groups=" + newCreativeGroups.size());
        }

        // 用 Geyser 自己的 fastutil 实现创建 Int2ObjectMap，避免扩展类加载器的未 shade fastutil
        // 与 Geyser shaded 类型冲突。
        // 注意：不能直接调用 ItemMappings.getItemDefinitions()——编译期 core 产物的方法签名
        // 是未 shade 的 fastutil 类型，而 Velocity 运行时 Geyser 方法签名是 shaded 类型，
        // 直接调用会抛 NoSuchMethodError。这里用 Unsafe 读字段，完全绕开方法描述符。
        Class<?> mapClass = sourceDefsMap != null ? sourceDefsMap.getClass()
            : Class.forName("org.geysermc.geyser.platform.velocity.shaded.it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap");
        Object newDefsMap = mapClass.getDeclaredConstructor().newInstance();
        Method put = mapClass.getMethod("put", int.class, Object.class);

        // 所有源定义（含未映射到 Java 物品的）都换成旧 id 定义，保证客户端上报的旧 id 能解码。
        Map<Integer, ItemDefinition> sourceIdToNew = new HashMap<>();
        for (ItemMapping m : srcItems) {
            if (m == null) continue;
            ItemDefinition oldDef = m.getBedrockDefinition();
            if (oldDef == null || oldDef == ItemDefinition.AIR) continue;
            sourceIdToNew.put(oldDef.getRuntimeId(), remapDef.apply(oldDef));
        }
        if (newBuckets != null) {
            for (ItemDefinition d : newBuckets) if (d != null) sourceIdToNew.putIfAbsent(d.getRuntimeId(), d);
        }
        if (newBoats != null) {
            for (ItemDefinition d : newBoats) if (d != null) sourceIdToNew.putIfAbsent(d.getRuntimeId(), d);
        }

        // 与 Geyser 2.10.0 的 ItemRegistryPopulator 一致：itemDefinitions 表包含全部
        // 1.21.130 物品（1905 个），每个 ItemDefinition 都带旧版 item_components 数据。
        java.util.Set<Integer> oldRuntimeIds = new java.util.HashSet<>();
        for (ItemDefinition d : oldDefsByIdentifier.values()) {
            put.invoke(newDefsMap, d.getRuntimeId(), d);
            oldRuntimeIds.add(d.getRuntimeId());
        }
        // 自定义物品/自定义方块物品定义：即使 remapDef 已保留定义，也必须确保进入新 itemDefinitions 表，
        // 否则 ItemComponentPacket 不下发对应组件，背包/箱子/GUI 会显示缺失贴图或红块。
        for (ItemMapping m : newItems) {
            if (m == null) continue;
            ItemDefinition d = m.getBedrockDefinition();
            if (d == null || d == ItemDefinition.AIR) continue;
            String ident = d.getIdentifier();
            if (ident != null && !ident.startsWith("minecraft:")
                    && oldRuntimeIds.add(d.getRuntimeId())) {
                put.invoke(newDefsMap, d.getRuntimeId(), d);
            }
        }
        // 保留 Geyser 运行时注册的自定义方块/物品/头颅定义（26.x 原版调色板之后分配的 runtime id）。
        // 这些定义不在 1.21.130 原版物品表里，但服务端插件/扩展会通过物品包下发它们；缺了就会红块/屏障。
        int customDefs = preserveCustomDefinitions(source, sourceDefsMap, oldRuntimeIds, put, newDefsMap);
        if (customDefs > 0) {
            NeteaseExtension.debug("[GeyserNetease] 已保留 Geyser 自定义物品定义 " + customDefs + " 个");
        }

        ItemMappings copy = (ItemMappings) U.allocateInstance(ItemMappings.class);
        for (Field f : ItemMappings.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            long off = U.objectFieldOffset(f);
            switch (f.getName()) {
                case "cachedJavaMappings" -> U.putObject(copy, off, new WeakHashMap<>());
                case "items" -> U.putObject(copy, off, newItems);
                case "lodestoneCompass" -> U.putObject(copy, off, lodestone);
                case "itemDefinitions" -> U.putObject(copy, off, newDefsMap);
                case "creativeItems" -> U.putObject(copy, off, newCreativeItems);
                case "creativeItemGroups" -> U.putObject(copy, off, newCreativeGroups);
                case "buckets" -> U.putObject(copy, off, newBuckets);
                case "boats" -> U.putObject(copy, off, newBoats);
                case "storedItems" -> U.putObject(copy, off, newStoredItems);
                default -> U.putObject(copy, off, U.getObject(source, off));
            }
        }
        LAST_STATS = stats;
        return copy;
    }


    /**
     * 把 Geyser 运行时注册的自定义物品/自定义方块物品/自定义头颅定义补进新的 itemDefinitions 表。
     * 原版 1.21.130 定义已经占用的 runtime id 不会被覆盖。
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static int preserveCustomDefinitions(ItemMappings source, Object sourceDefsMap,
                                                 java.util.Set<Integer> oldRuntimeIds,
                                                 Method put, Object newDefsMap) {
        int added = 0;
        java.util.Set<Integer> seen = new java.util.HashSet<>(oldRuntimeIds);

        // 1) 直接从源 itemDefinitions 里找 runtime id 超过原版范围的定义（自定义定义由 Geyser 在原版后分配）。
        int maxVanillaId = Integer.MIN_VALUE;
        try {
            for (ItemMapping m : source.getItems()) {
                if (m == null) continue;
                String ident = m.getBedrockIdentifier();
                ItemDefinition def = m.getBedrockDefinition();
                if (ident != null && ident.startsWith("minecraft:") && def != null
                        && def != ItemDefinition.AIR) {
                    maxVanillaId = Math.max(maxVanillaId, def.getRuntimeId());
                }
            }
            for (ItemDefinition d : source.getBuckets()) {
                if (d != null && d.getRuntimeId() > maxVanillaId && d.getIdentifier().startsWith("minecraft:")) {
                    maxVanillaId = d.getRuntimeId();
                }
            }
            for (ItemDefinition d : source.getBoats()) {
                if (d != null && d.getRuntimeId() > maxVanillaId && d.getIdentifier().startsWith("minecraft:")) {
                    maxVanillaId = d.getRuntimeId();
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            if (sourceDefsMap != null) {
                Method values = sourceDefsMap.getClass().getMethod("values");
                Object valuesObj = values.invoke(sourceDefsMap);
                if (valuesObj instanceof Iterable<?> it) {
                    for (Object o : it) {
                        if (o instanceof ItemDefinition d && d != ItemDefinition.AIR
                                && d.getRuntimeId() > maxVanillaId && seen.add(d.getRuntimeId())) {
                            put.invoke(newDefsMap, d.getRuntimeId(), d);
                            added++;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // 2) 显式读取 customBlockItemDefinitions / customItemDefinitions，避免依赖阈值判断。
        try {
            Field blockDefsField = ItemMappings.class.getDeclaredField("customBlockItemDefinitions");
            Object blockDefs = U.getObject(source, U.objectFieldOffset(blockDefsField));
            if (blockDefs != null) {
                Method values = blockDefs.getClass().getMethod("values");
                Object valuesObj = values.invoke(blockDefs);
                if (valuesObj instanceof Iterable<?> it) {
                    for (Object o : it) {
                        if (o instanceof ItemDefinition d && d != ItemDefinition.AIR && seen.add(d.getRuntimeId())) {
                            put.invoke(newDefsMap, d.getRuntimeId(), d);
                            added++;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Field customField = ItemMapping.class.getDeclaredField("customItemDefinitions");
            long off = U.objectFieldOffset(customField);
            for (ItemMapping m : source.getItems()) {
                if (m == null) continue;
                Object multimap = U.getObject(m, off);
                if (multimap == null) continue;
                Object valuesObj = multimap.getClass().getMethod("values").invoke(multimap);
                if (!(valuesObj instanceof Iterable<?> it)) continue;
                for (Object o : it) {
                    if (o == null) continue;
                    Object defObj = o.getClass().getMethod("itemDefinition").invoke(o);
                    if (defObj instanceof ItemDefinition d && d != ItemDefinition.AIR && seen.add(d.getRuntimeId())) {
                        put.invoke(newDefsMap, d.getRuntimeId(), d);
                        added++;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return added;
    }

    private static List<ItemDefinition> remapDefList(List<ItemDefinition> src,
                                                     java.util.function.Function<ItemDefinition, ItemDefinition> remap) {
        if (src == null) return null;
        List<ItemDefinition> out = new ArrayList<>(src.size());
        for (ItemDefinition d : src) out.add(remap.apply(d));
        return out;
    }

    private static ItemData remapItemData(RemapContext ctx, ItemData item) {
        if (item == null) return null;
        ItemDefinition srcDef = item.getDefinition();
        ItemDefinition newDef = ctx.remapDef.apply(srcDef);
        ItemData.Builder builder = item.toBuilder().definition(newDef);
        Integer marker = srcDef != null ? ctx.markerBySourceDefId.get(srcDef.getRuntimeId()) : null;
        if (marker != null) builder.damage(marker);
        return builder.build();
    }

    private static ItemMapping remapItemMapping(RemapContext ctx, ItemMapping orig) throws Throwable {
        if (orig == null || orig == ItemMapping.AIR) return orig;
        String bedId = orig.getBedrockDefinition() != null ? orig.getBedrockDefinition().getIdentifier() : null;
        String substituteId = NeteaseItemFallback.resolve(bedId);
        if (substituteId != null && ctx.oldMappings.containsKey(substituteId)
                && ctx.oldDefsByIdentifier.containsKey(substituteId)) {
            ItemMapping base = ctx.oldMappings.get(substituteId);
            ItemDefinition subDef = ctx.oldDefsByIdentifier.get(substituteId);
            int marker = ctx.allocateMarker(subDef.getRuntimeId());
            ItemMapping copy = cloneMapping(base, subDef, substituteId, marker, orig.getJavaItem());
            if (orig.getJavaItem() != null) FALLBACK_JAVA_IDS.add(orig.getJavaItem().javaId());
            if (orig.getBedrockDefinition() != null) {
                ctx.markerBySourceDefId.put(orig.getBedrockDefinition().getRuntimeId(), marker);
                FALLBACK_ORIGINAL_BY_MARKER.put(subDef.getRuntimeId() + ":" + marker,
                    orig.getBedrockDefinition().getIdentifier());
            }
            return copy;
        }
        ItemDefinition newDef = ctx.remapDef.apply(orig.getBedrockDefinition());
        if (orig.getBedrockDefinition() != null && newDef != null
                && newDef.getRuntimeId() == ctx.fallbackDef.getRuntimeId()) {
            if (orig.getJavaItem() != null) FALLBACK_JAVA_IDS.add(orig.getJavaItem().javaId());
        }
        String identifier = newDef != null ? newDef.getIdentifier() : orig.getBedrockIdentifier();
        return cloneMapping(orig, newDef, identifier, orig.getBedrockData(), orig.getJavaItem());
    }

    private static ItemMapping cloneMapping(ItemMapping base, ItemDefinition def, String identifier,
                                             int bedrockData, Object javaItem) throws Throwable {
        ItemMapping copy = (ItemMapping) U.allocateInstance(ItemMapping.class);
        for (Field f : ItemMapping.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            long off = U.objectFieldOffset(f);
            switch (f.getName()) {
                case "bedrockDefinition" -> U.putObject(copy, off, def);
                case "bedrockIdentifier" -> U.putObject(copy, off, identifier);
                case "bedrockData" -> U.putInt(copy, off, bedrockData);
                case "javaItem" -> U.putObject(copy, off, javaItem);
                default -> {
                    Class<?> type = f.getType();
                    if (type == int.class) U.putInt(copy, off, U.getInt(base, off));
                    else if (type == boolean.class) U.putBoolean(copy, off, U.getBoolean(base, off));
                    else if (type == long.class) U.putLong(copy, off, U.getLong(base, off));
                    else if (type == float.class) U.putFloat(copy, off, U.getFloat(base, off));
                    else if (type == double.class) U.putDouble(copy, off, U.getDouble(base, off));
                    else if (type == short.class) U.putShort(copy, off, U.getShort(base, off));
                    else if (type == byte.class) U.putByte(copy, off, U.getByte(base, off));
                    else if (type == char.class) U.putChar(copy, off, U.getChar(base, off));
                    else U.putObject(copy, off, U.getObject(base, off));
                }
            }
        }
        return copy;
    }

    private static final class OldItem {
        final String name;
        final int id;
        final int version;
        final boolean componentBased;
        OldItem(String name, int id, int version, boolean componentBased) {
            this.name = name; this.id = id; this.version = version; this.componentBased = componentBased;
        }
    }

    private static JsonObject loadCreativeJson(String resource) {
        try (InputStream in = NeteaseItemMappings.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) return null;
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Throwable t) {
            return null;
        }
    }

    private static NbtMap loadOldComponents(String resource) throws Exception {
        try (InputStream in = NeteaseItemMappings.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("missing resource " + resource);
            try (NBTInputStream nbt = new NBTInputStream(new java.io.DataInputStream(
                    new java.util.zip.GZIPInputStream(in)))) {
                return (NbtMap) nbt.readTag();
            }
        }
    }

    private static Map<String, OldItem> loadOldItems(String resource) throws Exception {
        Map<String, OldItem> out = new LinkedHashMap<>();
        try (InputStream in = NeteaseItemMappings.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("missing resource " + resource);
            JsonArray arr = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonArray();
            for (JsonElement el : arr) {
                JsonObject o = el.getAsJsonObject();
                String name = o.get("name").getAsString();
                int id = o.get("id").getAsInt();
                int version = o.has("version") ? o.get("version").getAsInt() : 0;
                boolean componentBased = o.has("componentBased") && o.get("componentBased").getAsBoolean();
                if (version < 0 || version >= ItemVersion.values().length) version = 0;
                out.put(name, new OldItem(name, id, version, componentBased));
            }
        }
        return out;
    }
}
