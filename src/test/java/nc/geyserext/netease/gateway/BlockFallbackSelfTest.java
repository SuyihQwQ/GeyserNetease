package nc.geyserext.netease.gateway;

import nc.geyserext.netease.util.NeteaseBlockFallback;
import org.cloudburstmc.nbt.NbtMap;

/**
 * 无 JUnit 依赖的方块回退自检：确认原版旧方块（黑曜石等）不会被误回退成石头。
 */
public final class BlockFallbackSelfTest {
    private static int checks;

    public static void main(String[] args) {
        check(NeteaseBlockFallback.isAvailable(), "block palette available");
        check(NeteaseBlockFallback.hasOldBlock("minecraft:obsidian"), "has obsidian");
        NbtMap obsidian = state("minecraft:obsidian");
        NbtMap mapped = NeteaseBlockFallback.remapState(obsidian);
        check("minecraft:obsidian".equals(mapped.getString("name")), "obsidian stays obsidian");
        check(NeteaseBlockFallback.hashState(obsidian) == -1513117254, "obsidian hash equals old network_id");
        check(!"minecraft:stone".equals(NeteaseBlockFallback.remapState(
            state("minecraft:obsidian")).getString("name")), "obsidian not stone");
        check("minecraft:obsidian".equals(NeteaseBlockFallback.remapState(
            state("obsidian")).getString("name")), "unprefixed obsidian stays obsidian");
        check("minecraft:crying_obsidian".equals(NeteaseBlockFallback.remapState(
            state("minecraft:crying_obsidian")).getString("name")), "crying obsidian");
        System.out.println("BlockFallbackSelfTest OK (" + checks + " checks)");
    }

    private static NbtMap state(String name) {
        return NbtMap.builder().putString("name", name).putCompound("states", NbtMap.builder().build()).build();
    }

    private static void check(boolean condition, String name) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + name);
    }
}
