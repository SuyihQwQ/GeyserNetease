/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.util;

import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.RecipeUnlockingRequirement;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapedRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapelessRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.SmithingTransformRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.SmithingTrimRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.DefaultDescriptor;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.ItemDescriptorWithCount;
import org.cloudburstmc.protocol.bedrock.packet.CraftingDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnlockedRecipesPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 网易 1.21.130 客户端的配方兼容修正。
 *
 * <p>Geyser 2.12.2 给所有工作台配方写入的是
 * {@link RecipeUnlockingRequirement#INVALID}（context=NONE 且没有解锁材料）。
 * 1.21.130 客户端要求 1.20+ 配方带解锁数据，缺失时不会把配方放进配方书。
 * 同时，26.x 新增物品被回退成 barrier 的配方也应该隐藏，避免客户端把旧材料
 * 误当成新材料或拒绝整包配方。</p>
 */
public final class NeteaseRecipeFix {
    private NeteaseRecipeFix() {}

    private static final RecipeUnlockingRequirement ALWAYS_UNLOCKED =
        new RecipeUnlockingRequirement(RecipeUnlockingRequirement.UnlockingContext.ALWAYS_UNLOCKED);

    public static final class Stats {
        public int shapedIn, shapedOut, shapelessIn, shapelessOut, dropped;
    }

    public static Stats rewriteCraftingData(CraftingDataPacket cd, Set<String> availableRecipeIds) {
        Stats stats = new Stats();
        int fallback = NeteaseItemMappings.fallbackRuntimeId();
        if (cd.isCleanRecipes()) {
            availableRecipeIds.clear();
        }

        List<ShapedRecipeData> shapedIn = cd.getShapedData();
        List<ShapedRecipeData> shapedOut = new ArrayList<>(shapedIn.size());
        stats.shapedIn = shapedIn.size();
        for (ShapedRecipeData r : shapedIn) {
            if (r == null) continue;
            if (containsFallback(r.getIngredients(), r.getResults(), fallback)) {
                stats.dropped++;
                continue;
            }
            ShapedRecipeData fixed = ShapedRecipeData.of(r.getType(), r.getId(), r.getWidth(), r.getHeight(),
                r.getIngredients(), r.getResults(), r.getUuid(), r.getTag(), r.getPriority(), r.getNetId(),
                r.isAssumeSymmetry(), ALWAYS_UNLOCKED);
            shapedOut.add(fixed);
            availableRecipeIds.add(fixed.getId());
        }
        shapedIn.clear();
        shapedIn.addAll(shapedOut);
        stats.shapedOut = shapedOut.size();

        List<ShapelessRecipeData> shapelessIn = cd.getShapelessData();
        List<ShapelessRecipeData> shapelessOut = new ArrayList<>(shapelessIn.size());
        stats.shapelessIn = shapelessIn.size();
        for (ShapelessRecipeData r : shapelessIn) {
            if (r == null) continue;
            if (containsFallback(r.getIngredients(), r.getResults(), fallback)) {
                stats.dropped++;
                continue;
            }
            ShapelessRecipeData fixed = ShapelessRecipeData.of(r.getType(), r.getId(), r.getIngredients(),
                r.getResults(), r.getUuid(), r.getTag(), r.getPriority(), r.getNetId(), ALWAYS_UNLOCKED);
            shapelessOut.add(fixed);
            availableRecipeIds.add(fixed.getId());
        }
        shapelessIn.clear();
        shapelessIn.addAll(shapelessOut);
        stats.shapelessOut = shapelessOut.size();

        // Geyser 2.12.2 把配方放进 shapedData/shapelessData 等拆分列表（给 26.x 的 v2168
        // 序列化器用）；但网易 1.21.130 的 v898 序列化器（v465）仍然读取旧的统一
        // craftingData 列表。不填充这个列表时，发出去的 CraftingData 实际配方数是 0，
        // 客户端就会表现为配方书空白、无法合成。
        List<org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.RecipeData> unified = cd.getCraftingData();
        unified.clear();
        unified.addAll(cd.getShapedData());
        unified.addAll(cd.getShapelessData());
        unified.addAll(cd.getMultiData());
        unified.addAll(cd.getShapelessUserData());
        unified.addAll(cd.getShapelessChemistryData());
        unified.addAll(cd.getShapedChemistryData());
        unified.addAll(cd.getSmithingTransformData());
        // v898 实际走 CraftingDataSerializer_v465：只序列化统一 craftingData 列表。
        // 之前漏掉 SmithingTrimRecipeData，导致所有盔甲纹饰配方在网易客户端消失（锻造台不可用）。
        unified.addAll(cd.getSmithingTrimData());
        for (SmithingTransformRecipeData r : cd.getSmithingTransformData()) {
            if (r != null) availableRecipeIds.add(r.getId());
        }
        for (SmithingTrimRecipeData r : cd.getSmithingTrimData()) {
            if (r != null) availableRecipeIds.add(r.getId());
        }
        return stats;
    }

    public static int rewriteUnlockedRecipes(UnlockedRecipesPacket ur, Set<String> availableRecipeIds) {
        if (ur.getAction() != UnlockedRecipesPacket.ActionType.INITIALLY_UNLOCKED
            && ur.getAction() != UnlockedRecipesPacket.ActionType.NEWLY_UNLOCKED) {
            return 0;
        }
        int before = ur.getUnlockedRecipes().size();
        ur.getUnlockedRecipes().removeIf(id -> !availableRecipeIds.contains(id));
        return before - ur.getUnlockedRecipes().size();
    }

    private static boolean containsFallback(List<ItemDescriptorWithCount> ingredients,
                                            List<ItemData> results, int fallbackId) {
        if (ingredients != null) {
            for (ItemDescriptorWithCount d : ingredients) {
                if (d == null) continue;
                var descriptor = d.getDescriptor();
                if (descriptor instanceof DefaultDescriptor dd && dd.getItemId() != null
                    && dd.getItemId().getRuntimeId() == fallbackId) {
                    return true;
                }
            }
        }
        if (results != null) {
            for (ItemData item : results) {
                if (item != null && item.getDefinition() != null
                    && item.getDefinition().getRuntimeId() == fallbackId) {
                    return true;
                }
            }
        }
        return false;
    }
}
