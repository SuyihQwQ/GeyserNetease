package nc.geyserext.netease.util;

import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.SmithingTrimRecipeData;
import org.cloudburstmc.protocol.bedrock.packet.CraftingDataPacket;

import java.util.HashSet;
import java.util.Set;

/** 无 JUnit 自检：v898 统一 craftingData 列表必须包含 SmithingTrim 配方。 */
public final class NeteaseRecipeFixSelfTest {
    private static int checks;

    public static void main(String[] args) {
        CraftingDataPacket cd = new CraftingDataPacket();
        SmithingTrimRecipeData trim = SmithingTrimRecipeData.of("trim_self_test", null, null, null, "", 1);
        cd.getSmithingTrimData().add(trim);
        Set<String> available = new HashSet<>();
        NeteaseRecipeFix.rewriteCraftingData(cd, available);
        check(cd.getCraftingData().contains(trim), "trim recipe is in unified list");
        check(available.contains("trim_self_test"), "trim recipe id tracked as available");
        System.out.println("NeteaseRecipeFixSelfTest OK (" + checks + " checks)");
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + message);
    }
}
