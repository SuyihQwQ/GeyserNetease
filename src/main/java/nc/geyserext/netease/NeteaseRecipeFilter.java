/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease;

import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.geyser.translator.protocol.java.JavaRecipeBookAddTranslator;
import org.geysermc.geyser.translator.protocol.java.JavaUpdateRecipesTranslator;
import org.geysermc.mcprotocollib.protocol.data.game.item.ItemStack;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.HolderSet;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.Ingredient;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.FurnaceRecipeDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.RecipeDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.RecipeDisplayEntry;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.ShapedCraftingRecipeDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.ShapelessCraftingRecipeDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.SmithingRecipeDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.StonecutterRecipeDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.CompositeSlotDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.DyedSlotDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.ItemSlotDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.ItemStackSlotDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.OnlyWithComponentSlotDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.SlotDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.SmithingTrimDemoSlotDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.TagSlotDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.WithAnyPotionSlotDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.WithRemainderSlotDisplay;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundRecipeBookAddPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundUpdateRecipesPacket;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import nc.geyserext.netease.util.NeteaseItemMappings;

/**
 * 在 Geyser 翻译配方前过滤掉引用 26.3 新增物品的配方。
 *
 * <p>这些物品在 1.21.130 上被映射为旧替代物品；如果配方不删除，就会变成重复或
 * 消耗错误材料的配方。配方书添加包和切石机配方都需要过滤。</p>
 */
public final class NeteaseRecipeFilter {
    private NeteaseRecipeFilter() {}

    public static final class RecipeBookAdd extends PacketTranslator<ClientboundRecipeBookAddPacket> {
        private final JavaRecipeBookAddTranslator delegate = new JavaRecipeBookAddTranslator();

        @Override
        public void translate(GeyserSession session, ClientboundRecipeBookAddPacket packet) {
            try {
                List<ClientboundRecipeBookAddPacket.Entry> entries = packet.getEntries();
                if (entries == null || entries.isEmpty()) return;
                List<ClientboundRecipeBookAddPacket.Entry> filtered = new ArrayList<>(entries.size());
                int dropped = 0;
                for (ClientboundRecipeBookAddPacket.Entry entry : entries) {
                    RecipeDisplayEntry contents = entry.contents();
                    if (contents != null && usesFallback(contents)) {
                        dropped++;
                        continue;
                    }
                    filtered.add(entry);
                }
                if (dropped == 0) {
                    delegate.translate(session, packet);
                    return;
                }
                if (!filtered.isEmpty()) {
                    delegate.translate(session, new ClientboundRecipeBookAddPacket(filtered, packet.isReplace()));
                }
                NeteaseExtension.debug("[GeyserNetease] 配方书过滤 26.3 新物品配方: " + dropped + "/" + entries.size());
            } catch (Throwable t) {
                delegate.translate(session, packet);
            }
        }
    }

    public static final class UpdateRecipes extends PacketTranslator<ClientboundUpdateRecipesPacket> {
        private final JavaUpdateRecipesTranslator delegate = new JavaUpdateRecipesTranslator();

        @Override
        public void translate(GeyserSession session, ClientboundUpdateRecipesPacket packet) {
            try {
                List<ClientboundUpdateRecipesPacket.SelectableRecipe> recipes = packet.getStonecutterRecipes();
                if (recipes == null || recipes.isEmpty()) {
                    delegate.translate(session, packet);
                    return;
                }
                List<ClientboundUpdateRecipesPacket.SelectableRecipe> filtered = new ArrayList<>(recipes.size());
                int dropped = 0;
                for (ClientboundUpdateRecipesPacket.SelectableRecipe recipe : recipes) {
                    if (recipe != null && (hasFallback(recipe.recipe()) || ingredientHasFallback(recipe.input()))) {
                        dropped++;
                        continue;
                    }
                    filtered.add(recipe);
                }
                if (dropped == 0) {
                    delegate.translate(session, packet);
                    return;
                }
                delegate.translate(session, packet.withStonecutterRecipes(filtered));
                NeteaseExtension.debug("[GeyserNetease] 切石机配方过滤 26.3 新物品配方: " + dropped + "/" + recipes.size());
            } catch (Throwable t) {
                delegate.translate(session, packet);
            }
        }
    }

    private static boolean usesFallback(RecipeDisplayEntry entry) {
        if (entry == null) return false;
        if (hasFallback(entry.display())) return true;
        List<HolderSet> reqs = entry.craftingRequirements();
        if (reqs != null) {
            for (HolderSet hs : reqs) {
                if (holderSetHasFallback(hs)) return true;
            }
        }
        return false;
    }

    private static boolean ingredientHasFallback(Ingredient ingredient) {
        return ingredient != null && holderSetHasFallback(ingredient.getValues());
    }

    private static boolean hasFallback(RecipeDisplay display) {
        if (display == null) return false;
        if (display instanceof ShapedCraftingRecipeDisplay d) {
            return hasFallback(d.result()) || anySlot(d.ingredients()) || hasFallback(d.craftingStation());
        }
        if (display instanceof ShapelessCraftingRecipeDisplay d) {
            return hasFallback(d.result()) || anySlot(d.ingredients()) || hasFallback(d.craftingStation());
        }
        if (display instanceof FurnaceRecipeDisplay d) {
            return hasFallback(d.ingredient()) || hasFallback(d.fuel())
                || hasFallback(d.result()) || hasFallback(d.craftingStation());
        }
        if (display instanceof SmithingRecipeDisplay d) {
            return hasFallback(d.template()) || hasFallback(d.base()) || hasFallback(d.addition())
                || hasFallback(d.result()) || hasFallback(d.craftingStation());
        }
        if (display instanceof StonecutterRecipeDisplay d) {
            return hasFallback(d.input()) || hasFallback(d.result()) || hasFallback(d.craftingStation());
        }
        return hasFallback(display.result());
    }

    private static boolean anySlot(List<SlotDisplay> slots) {
        if (slots == null) return false;
        for (SlotDisplay s : slots) {
            if (hasFallback(s)) return true;
        }
        return false;
    }

    private static boolean hasFallback(SlotDisplay display) {
        if (display == null) return false;
        if (display instanceof ItemSlotDisplay d) {
            return NeteaseItemMappings.isFallbackJavaId(d.item());
        }
        if (display instanceof ItemStackSlotDisplay d) {
            ItemStack stack = d.itemStack();
            return stack != null && NeteaseItemMappings.isFallbackJavaId(stack.getId());
        }
        if (display instanceof CompositeSlotDisplay d) {
            return anySlot(d.contents());
        }
        if (display instanceof DyedSlotDisplay d) {
            return hasFallback(d.dye()) || hasFallback(d.target());
        }
        if (display instanceof OnlyWithComponentSlotDisplay d) {
            return hasFallback(d.source());
        }
        if (display instanceof WithAnyPotionSlotDisplay d) {
            return hasFallback(d.display());
        }
        if (display instanceof WithRemainderSlotDisplay d) {
            return hasFallback(d.input()) || hasFallback(d.remainder());
        }
        if (display instanceof SmithingTrimDemoSlotDisplay d) {
            return hasFallback(d.base()) || hasFallback(d.material());
        }
        if (display instanceof TagSlotDisplay d) {
            return holderSetHasFallback(d.holderSet());
        }
        return false;
    }

    /** 不直接引用 fastutil 的 IntList，避免 Velocity shade 后的方法描述符不一致。 */
    private static boolean holderSetHasFallback(HolderSet holderSet) {
        if (holderSet == null) return false;
        try {
            Method getHolders = HolderSet.class.getMethod("getHolders");
            Object holders = getHolders.invoke(holderSet);
            if (holders == null) return false;
            Method size = holders.getClass().getMethod("size");
            Method getInt = holders.getClass().getMethod("getInt", int.class);
            int n = ((Number) size.invoke(holders)).intValue();
            for (int i = 0; i < n; i++) {
                if (NeteaseItemMappings.isFallbackJavaId(((Number) getInt.invoke(holders, i)).intValue())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // tag 或反射失败不影响其它过滤。
        }
        return false;
    }
}
