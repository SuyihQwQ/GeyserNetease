/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.util;

import org.cloudburstmc.nbt.NBTInputStream;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;

import java.io.DataInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把 Geyser 2.12.2 的 26.x 方块状态映射到网易 1.21.130 客户端认识的旧方块状态。
 *
 * <p>网易客户端用 FNV1a32(name + states) 作为方块网络 ID。26.x 新增方块或给旧方块
 * 增加了新属性后，哈希在 1.21.130 客户端的方块表里不存在，区块里会显示为空气/方块丢失。
 * 这里内置 Geyser 2.10.0 的 1.21.130 block_palette，按以下顺序做 fallback：</p>
 * <ol>
 *   <li>同名同状态：直接使用（哈希完全一致）</li>
 *   <li>同名但状态属性不同（如 26.x 给楼梯新增 corner、玻璃板新增 connection_*）：
 *       在旧表同名方块里选公共属性匹配最多的状态</li>
 *   <li>26.x 新方块：按语义映射到旧方块（羊毛/混凝土台阶→对应方块、白杨木→橡木/浅色橡木、
 *       方解石/朱砂/硫磺系列→同色旧方块、冰/雪系列→旧冰/雪方块等）</li>
 * </ol>
 */
public final class NeteaseBlockFallback {
    private static final Map<String, Map<NbtMap, NbtMap>> OLD_STATES = new HashMap<>();
    private static final Map<String, NbtMap> DEFAULT_STATES = new HashMap<>();
    private static final Map<NbtMap, NbtMap> CACHE = new ConcurrentHashMap<>();
    private static final java.util.Set<String> WARNED_UNMAPPED =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static final Pattern COLOR_SLAB = Pattern.compile(
        "^(white|orange|magenta|light_blue|yellow|lime|pink|gray|light_gray|cyan|purple|blue|brown|green|red|black)_(concrete|wool)_(double_slab|slab|stairs)$");

    private static final Map<String, String> DIRECT = new HashMap<>();
    static {
        DIRECT.put("brittle_ice", "ice");
        DIRECT.put("ice_crystal", "packed_ice");
        DIRECT.put("icicle", "pointed_dripstone");
        DIRECT.put("chiseled_soulshale", "soul_soil");
        DIRECT.put("golden_dandelion", "dandelion");
        DIRECT.put("red_shrub", "deadbush");
        DIRECT.put("shelf_mushroom", "brown_mushroom");
        DIRECT.put("straw_bed", "hay_block");
        DIRECT.put("potent_sulfur", "glowstone");
        DIRECT.put("sulfur_spike", "pointed_dripstone");
    }

    private NeteaseBlockFallback() {}

    static {
        try {
            load();
        } catch (Throwable t) {
            if (nc.geyserext.netease.NeteaseExtension.LOG != null) {
                nc.geyserext.netease.NeteaseExtension.LOG.error("[GeyserNetease] 加载 1.21.130 方块表失败，将不启用方块 fallback", t);
            }
        }
    }

    private static void load() throws Exception {
        try (InputStream raw = NeteaseBlockFallback.class.getClassLoader().getResourceAsStream("netease/block_palette.1_21_130.nbt")) {
            if (raw == null) throw new IllegalStateException("missing netease/block_palette.1_21_130.nbt");
            try (NBTInputStream nbt = new NBTInputStream(new DataInputStream(new java.util.zip.GZIPInputStream(raw)))) {
                NbtMap root = (NbtMap) nbt.readTag();
                List<NbtMap> blocks = root.getList("blocks", NbtType.COMPOUND);
                for (NbtMap entry : blocks) {
                    String name = entry.getString("name");
                    NbtMap states = entry.getCompound("states");
                    if (states == null) states = NbtMap.builder().build();
                    NbtMap canonical = NbtMap.builder()
                        .putString("name", name)
                        .putCompound("states", states)
                        .build();
                    Map<NbtMap, NbtMap> byState = OLD_STATES.computeIfAbsent(name, k -> new LinkedHashMap<>());
                    byState.putIfAbsent(states, canonical);
                    if (!DEFAULT_STATES.containsKey(name) || states.isEmpty()) {
                        DEFAULT_STATES.put(name, canonical);
                    }
                }
            }
        }
    }

    public static boolean isAvailable() {
        return !OLD_STATES.isEmpty();
    }

    public static boolean hasOldBlock(String name) {
        return OLD_STATES.containsKey(name);
    }

    /** 返回网易 1.21.130 可识别的方块状态（name + states NBT）；无法映射时返回原状态。 */
    public static NbtMap remapState(NbtMap state) {
        if (state == null || OLD_STATES.isEmpty()) return state;
        NbtMap cached = CACHE.get(state);
        if (cached != null) return cached;

        String name = state.getString("name", "");
        if (name == null || name.isEmpty()) return state;
        if (!name.contains(":")) name = "minecraft:" + name;
        NbtMap states = state.getCompound("states");
        if (states == null) states = NbtMap.builder().build();

        NbtMap result = null;
        Map<NbtMap, NbtMap> byState = OLD_STATES.get(name);
        if (byState != null) {
            result = byState.get(states);
            if (result == null) result = bestMatch(byState, states);
            // 同名方块存在但状态匹配失败时，至少回退到该方块自己的默认状态，
            // 绝不能把原版旧方块（例如 minecraft:obsidian）回退成石头。
            if (result == null) result = DEFAULT_STATES.get(name);
        }
        if (result == null) {
            String fallbackName = resolveFallbackName(name);
            result = DEFAULT_STATES.get(fallbackName);
            if (result == null) result = DEFAULT_STATES.get("minecraft:stone");
            if (result == null) result = state;
        }
        if (result != null && "minecraft:stone".equals(result.getString("name"))
            && !"minecraft:stone".equals(name) && WARNED_UNMAPPED.add(name)) {
            nc.geyserext.netease.NeteaseExtension.debug(
                "[GeyserNetease] block fallback 未命中，已回退 stone: " + name + " " + states);
        }
        CACHE.put(state, result);
        return result;
    }

    public static int hashState(NbtMap state) {
        return BlockHashUtils.fnv1a32Nbt(remapState(state));
    }

    private static NbtMap bestMatch(Map<NbtMap, NbtMap> byState, NbtMap newStates) {
        NbtMap best = null;
        int bestScore = -1;
        int bestProps = Integer.MAX_VALUE;
        for (Map.Entry<NbtMap, NbtMap> e : byState.entrySet()) {
            NbtMap oldStates = e.getKey();
            int score = 0;
            for (Map.Entry<String, Object> p : newStates.entrySet()) {
                Object ov = oldStates.get(p.getKey());
                if (ov != null && ov.equals(p.getValue())) score++;
            }
            int props = oldStates.size();
            // 公共属性匹配优先；同分时选属性更少的旧状态（更通用的默认形态）。
            if (score > bestScore || (score == bestScore && props < bestProps)) {
                bestScore = score;
                bestProps = props;
                best = e.getValue();
            }
        }
        return best;
    }

    private static String resolveFallbackName(String fullName) {
        String base = fullName.startsWith("minecraft:") ? fullName.substring("minecraft:".length()) : fullName;
        String direct = DIRECT.get(base);
        if (direct != null) return "minecraft:" + direct;

        Matcher m = COLOR_SLAB.matcher(base);
        if (m.matches()) {
            String cand = "minecraft:" + m.group(1) + "_" + m.group(2);
            if (OLD_STATES.containsKey(cand)) return cand;
        }

        // 白杨木系列：优先映射到橡木，旧版没有的变体（门/活板门/栅栏门/压力板/按钮/告示牌）
        // 映射到旧版已有的 pale_oak 对应变体。
        if (base.startsWith("stripped_poplar_")) {
            String cand = "minecraft:stripped_oak_" + base.substring("stripped_poplar_".length());
            if (OLD_STATES.containsKey(cand)) return cand;
        }
        if (base.startsWith("poplar_")) {
            String suffix = base.substring("poplar_".length());
            String oak = "minecraft:oak_" + suffix;
            if (OLD_STATES.containsKey(oak)) return oak;
            String pale = "minecraft:pale_oak_" + suffix;
            if (OLD_STATES.containsKey(pale)) return pale;
        }
        if (base.endsWith("_poplar_leaves")) {
            if (OLD_STATES.containsKey("minecraft:oak_leaves")) return "minecraft:oak_leaves";
        }

        if (base.startsWith("calcite_") || base.startsWith("polished_calcite")) return "minecraft:calcite";
        if (base.startsWith("cinnabar_brick")) return "minecraft:red_nether_brick";
        if (base.startsWith("cinnabar") || base.startsWith("chiseled_cinnabar")
            || base.startsWith("polished_cinnabar")) return "minecraft:red_concrete";
        if (base.startsWith("sulfur_brick") || base.equals("sulfur_bricks")) return "minecraft:yellow_terracotta";
        if (base.startsWith("sulfur") || base.startsWith("polished_sulfur") || base.equals("chiseled_sulfur")) {
            return "minecraft:yellow_concrete";
        }
        if (base.startsWith("snow_brick")) return "minecraft:snow";
        if (base.startsWith("packed_ice_brick") || base.equals("chiseled_packed_ice")) return "minecraft:packed_ice";

        // 通用兜底：去掉台阶/楼梯/墙/砖等后缀，再尝试去前缀。
        List<String> candidates = new ArrayList<>();
        String b = base;
        String[] suffixes = {"_double_slab", "_slab", "_stairs", "_wall", "_brick_slab", "_brick_stairs", "_brick_wall"};
        for (String suffix : suffixes) {
            if (b.endsWith(suffix)) candidates.add(b.substring(0, b.length() - suffix.length()));
        }
        if (b.contains("_brick_")) candidates.add(b.replace("_brick_", "_"));
        if (b.startsWith("polished_")) candidates.add(b.substring("polished_".length()));
        if (b.startsWith("chiseled_")) candidates.add(b.substring("chiseled_".length()));
        if (b.startsWith("hard_")) candidates.add(b.substring("hard_".length()));
        if (b.endsWith("s")) candidates.add(b.substring(0, b.length() - 1));
        for (String cand : candidates) {
            String full = "minecraft:" + cand;
            if (OLD_STATES.containsKey(full)) return full;
        }
        return "minecraft:stone";
    }
}
