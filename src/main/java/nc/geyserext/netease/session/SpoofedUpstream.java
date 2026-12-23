/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.session;

import nc.geyserext.netease.NeteaseExtension;
import nc.geyserext.netease.util.BlockHashUtils;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.data.SoundEvent;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataMap;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.skin.SerializedSkin;
import org.cloudburstmc.protocol.bedrock.data.inventory.CreativeItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.response.ItemStackResponse;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.response.ItemStackResponseContainer;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.response.ItemStackResponseSlot;
import org.cloudburstmc.protocol.bedrock.packet.*;
import org.cloudburstmc.protocol.common.DefinitionRegistry;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.registry.type.BlockMappings;
import org.geysermc.geyser.registry.type.GeyserBedrockBlock;
import org.geysermc.geyser.session.UpstreamSession;
import sun.misc.Unsafe;
import java.lang.reflect.Field;
import java.util.*;

public class SpoofedUpstream extends UpstreamSession {

    /** Geyser 扩展命令的根命令名；网易客户端会把命令补全渲染成 "geyser:xxx" 提示，需要从下发的命令表里剔除。 */
    private static final String GEYSER_COMMAND_ROOT = "geyser";

    /**
     * Geyser 用 TIP 类型的 TextPacket 向客户端"隐藏"地传 JSON UI 数据（<code>GeyserSession#sendJsonUIData</code>
     * 拼出 "geyseropt:cooldown:non"），依赖 Geyser 集成资源包里改过的 hud_screen.json 把它解析成冷却指示器。
     * 网易客户端不加载 / 不认这套 JSON UI 补丁，会把这串文本直接显示在屏幕上，因此在下发前丢弃。
     */
    private static final String GEYSER_UI_TEXT_PREFIX = "geyseropt:";

    private final UpstreamSession real;
    private final int[] rtToHash;
    private final boolean[] hValid;
    private final boolean hashing;
    private final long neteaseUid;
    private final org.geysermc.geyser.session.GeyserSession geyserSession;
    private volatile List<String> backendAttempts = List.of();
    private final Map<Integer, String> itemNamesByNetId = new HashMap<>();
    private boolean skinConfirmed;
    /** 网易客户端用哈希方块 ID；把 Geyser 的方块定义注册表包一层，避免实体元数据里的
     *  BlockDefinition 因哈希 ID 找不到原对象而在编码阶段抛 "Definition is not registered"。 */
    private NetEaseBlockDefinitionRegistry blockDefinitionRegistry;
    /** 已经警告过的“当前 codec 不认识的包类型”，避免同类包把日志刷爆。 */
    private final Set<Class<?>> unknownPacketWarned = new HashSet<>();
    /** v898 网易 codec 的 LevelSoundEvent TypeMap 中不存在的音效名（避免 26.x 新音效导致编码崩溃）。 */
    private final Set<SoundEvent> warnedUnsupportedSounds = new HashSet<>();
    private Set<SoundEvent> supportedSoundEvents;
    /** 当前已下发给网易客户端的可用配方 ID（用于过滤 UnlockedRecipes 中的无效项）。 */
    private final Set<String> availableRecipeIds = new HashSet<>();

    public SpoofedUpstream(UpstreamSession real, BedrockServerSession s,
            int[] rt, boolean[] hv, boolean hashing, long neteaseUid,
            org.geysermc.geyser.session.GeyserSession geyserSession) {
        super(s);
        this.real = real;
        this.rtToHash = rt;
        this.hValid = hv;
        this.hashing = hashing;
        this.neteaseUid = neteaseUid;
        this.geyserSession = geyserSession;
    }

    @Override public void disconnect(String r) { real.disconnect(r); }
    @Override public BedrockServerSession getSession() { return real.getSession(); }
    @Override public boolean isClosed() { return real.isClosed(); }

    /** 本房间（gateway account）配置的 Velocity 后端尝试列表（server 名）。 */
    public List<String> backendAttempts() { return backendAttempts; }
    public void setBackendAttempts(List<String> attempts) {
        this.backendAttempts = attempts == null ? List.of() : List.copyOf(attempts);
    }
    @Override public void sendPacket(BedrockPacket p) {
        if (skipUnknownPacket(p)) return;
        if (dropGeyserUiText(p)) return;
        stripGeyserCommands(p);
        BedrockPacket out = rewrite(p);
        logRecipePacket(out);
        real.sendPacket(out);
        hook(p, false);
    }
    @Override public void sendPacketImmediately(BedrockPacket p) {
        if (skipUnknownPacket(p)) return;
        if (dropGeyserUiText(p)) return;
        stripGeyserCommands(p);
        BedrockPacket out = rewrite(p);
        logRecipePacket(out);
        real.sendPacketImmediately(out);
        hook(p, true);
    }

    private void logRecipePacket(BedrockPacket p) {
        try {
            if (p instanceof CraftingDataPacket cd) {
                NeteaseExtension.debug("[GeyserNetease] 下发 CraftingData: shaped=" + cd.getShapedData().size()
                    + " shapeless=" + cd.getShapelessData().size() + " multi=" + cd.getMultiData().size()
                    + " smithing=" + (cd.getSmithingTransformData().size() + cd.getSmithingTrimData().size())
                    + " unified=" + cd.getCraftingData().size()
                    + " clean=" + cd.isCleanRecipes());
            } else if (p instanceof UnlockedRecipesPacket ur) {
                NeteaseExtension.debug("[GeyserNetease] 下发 UnlockedRecipes: action=" + ur.getAction()
                    + " count=" + ur.getUnlockedRecipes().size());
                if (ur.getAction() == UnlockedRecipesPacket.ActionType.INITIALLY_UNLOCKED
                    || ur.getAction() == UnlockedRecipesPacket.ActionType.NEWLY_UNLOCKED) {
                    NeteaseExtension.debug("[GeyserNetease] 可用配方总数: " + availableRecipeIds.size());
                }
            } else if (p instanceof ItemComponentPacket ic) {
                NeteaseExtension.debug("[GeyserNetease] 下发 ItemComponent: count=" + ic.getItems().size());
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 双保险：正常情况下 {@link #getProtocolVersion()} 直接取真实 codec 版本，Geyser 不会发当前
     * codec 里没有的包。但若将来 Geyser 换版本、或某个包没在网易 codec 中注册，
     * 编码阶段会抛 {@code NullPointerException: getPacketDefinition(...) is null} 并直接踢掉玩家
     * （表现为 “Exception caught in session of ...”，随后与 Java 服断开）。
     * 这类包不能硬发，只能跳过并记一条日志，保证玩家还能继续游玩。
     */
    private boolean skipUnknownPacket(BedrockPacket p) {
        BedrockServerSession s = real.getSession();
        if (s == null) return false;
        var codec = s.getCodec();
        if (codec == null || codec.getPacketDefinition(p.getClass()) != null) return false;
        if (unknownPacketWarned.add(p.getClass())) {
            NeteaseExtension.debug("[netease] 当前 codec(v" + codec.getProtocolVersion()
                + ") 未注册包 " + p.getClass().getSimpleName()
                + "，已跳过（Geyser 版本与本扩展的 bedrock-codec 版本可能不一致）");
        }
        return true;
    }

    /**
     * 网易客户端不使用标准 Bedrock 的命令补全表：<code>AvailableCommandsPacket</code> 里由
     * Geyser 扩展导出的 <code>geyser</code> 根命令（help/list/quickactions 等）会在玩家点击屏幕时
     * 以 "geyser:xxx" 的形式弹在聊天栏下方。这里在下发前把该根命令剔除，Java 服务器的原生命令保持不变。
     */
    private static void stripGeyserCommands(BedrockPacket p) {
        if (p instanceof AvailableCommandsPacket available) {
            available.getCommands().removeIf(command -> GEYSER_COMMAND_ROOT.equals(command.getName()));
        }
    }

    /**
     * 丢弃 Geyser 用来驱动 JSON UI 的 TIP 文本（如 <code>geyseropt:cooldown:non</code>）。
     * 网易客户端会把这些文本原样渲染出来（表现为屏幕下方出现 "geyser:cooldown:non" 之类的提示）。
     */
    private static boolean dropGeyserUiText(BedrockPacket p) {
        if (!(p instanceof TextPacket text)) return false;
        if (text.getType() != TextPacket.Type.TIP) return false;
        CharSequence message = text.getMessage();
        if (message == null || !message.toString().startsWith(GEYSER_UI_TEXT_PREFIX)) return false;
        return true;
    }

    private BedrockPacket rewrite(BedrockPacket p) {
        if (p instanceof CraftingDataPacket cd) {
            var stats = nc.geyserext.netease.util.NeteaseRecipeFix.rewriteCraftingData(cd, availableRecipeIds);
            if (stats.shapedIn != stats.shapedOut || stats.shapelessIn != stats.shapelessOut) {
                NeteaseExtension.debug("[GeyserNetease] 配方修正: shaped " + stats.shapedIn + "->" + stats.shapedOut
                    + " shapeless " + stats.shapelessIn + "->" + stats.shapelessOut
                    + "（过滤回退物品配方 " + stats.dropped + "，解锁需求改为 ALWAYS_UNLOCKED）");
            }
        } else if (p instanceof UnlockedRecipesPacket ur) {
            int dropped = nc.geyserext.netease.util.NeteaseRecipeFix.rewriteUnlockedRecipes(ur, availableRecipeIds);
            if (dropped > 0) {
                NeteaseExtension.debug("[GeyserNetease] 已过滤 " + dropped + " 个没有对应配方数据的解锁项");
            }
        }
        if (hashing) {
            if (p instanceof UpdateBlockPacket ub) ub.setDefinition(wrapDef(ub.getDefinition()));
            else if (p instanceof StartGamePacket sg) rewriteStartGame(sg);
        }
        if (p instanceof LevelSoundEventPacket ls) {
            rewriteUnsupportedSoundEvent(ls);
        }
        fixEntityBlockMetadata(p);
        rewriteItemNames(p);
        return p;
    }

    /**
     * 26.3 新物品映射到旧物品后，图标/方块用旧版，但名称仍显示原 26.3 物品名
     * （类似 ViaBackwards：旧客户端图标 + 新物品名）。
     */
    private void rewriteItemNames(BedrockPacket p) {
        try {
            if (p instanceof InventoryContentPacket ic) {
                rewriteItemList(ic.getContents());
                ic.setStorageItem(addItemDisplayName(ic.getStorageItem()));
            } else if (p instanceof InventorySlotPacket is) {
                is.setItem(addItemDisplayName(is.getItem()));
                is.setStorageItem(addItemDisplayName(is.getStorageItem()));
            } else if (p instanceof MobEquipmentPacket me) {
                me.setItem(addItemDisplayName(me.getItem()));
            } else if (p instanceof AddItemEntityPacket aie) {
                aie.setItemInHand(addItemDisplayName(aie.getItemInHand()));
            } else if (p instanceof MobArmorEquipmentPacket mae) {
                mae.setHelmet(addItemDisplayName(mae.getHelmet()));
                mae.setChestplate(addItemDisplayName(mae.getChestplate()));
                mae.setLeggings(addItemDisplayName(mae.getLeggings()));
                mae.setBoots(addItemDisplayName(mae.getBoots()));
                mae.setBody(addItemDisplayName(mae.getBody()));
            } else if (p instanceof AddPlayerPacket ap) {
                ap.setHand(addItemDisplayName(ap.getHand()));
            } else if (p instanceof VirtualContainerOpenPacket vc) {
                rewriteItemList(vc.getSlots());
            } else if (p instanceof CraftingEventPacket ce) {
                rewriteItemList(ce.getInputs());
                rewriteItemList(ce.getOutputs());
            } else if (p instanceof CreativeContentPacket cc) {
                List<CreativeItemData> contents = cc.getContents();
                for (int i = 0; i < contents.size(); i++) {
                    CreativeItemData cid = contents.get(i);
                    ItemData named = addItemDisplayName(cid.getItem());
                    if (named != cid.getItem()) {
                        contents.set(i, new CreativeItemData(named, cid.getNetId(), cid.getGroupId()));
                    }
                }
            } else if (p instanceof ItemStackResponsePacket isr) {
                for (ItemStackResponse response : isr.getEntries()) {
                    for (ItemStackResponseContainer container : response.getContainers()) {
                        for (ItemStackResponseSlot slot : container.getItems()) {
                            if (slot.getStackNetworkId() <= 0) continue;
                            String existing = slot.getCustomName();
                            if (existing != null && !existing.isEmpty()) continue;
                            String name = itemNamesByNetId.get(slot.getStackNetworkId());
                            if (name != null && !name.isEmpty()) {
                                slot.setCustomName(name);
                                if (slot.getFilteredCustomName() == null || slot.getFilteredCustomName().isEmpty()) {
                                    slot.setFilteredCustomName(name);
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            NeteaseExtension.debug("[netease] 注入 26.3 物品名称失败: " + t);
        }
    }

    private void rewriteItemList(List<ItemData> list) {
        if (list == null) return;
        for (int i = 0; i < list.size(); i++) {
            ItemData item = list.get(i);
            ItemData named = addItemDisplayName(item);
            if (named != item) list.set(i, named);
        }
    }

    private ItemData addItemDisplayName(ItemData item) {
        if (item == null || item.getDefinition() == null || item.getDefinition() == org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition.AIR) {
            return item;
        }
        String original = nc.geyserext.netease.util.NeteaseItemMappings
            .fallbackOriginalIdentifier(item.getDefinition().getRuntimeId(), item.getDamage());
        if (original == null) return item;
        String locale = geyserSession != null ? geyserSession.locale() : null;
        String name = nc.geyserext.netease.util.NeteaseItemDisplayNames.nameFor(original, locale);
        if (name == null || name.isEmpty()) return item;

        NbtMap tag = item.getTag();
        NbtMap display = tag != null ? tag.getCompound("display") : null;
        if (display != null) {
            Object existing = display.get("Name");
            if (existing instanceof String s && !s.isEmpty()) {
                return item; // 服务端自定义名称优先，不覆盖。
            }
        }
        NbtMapBuilder displayBuilder = display != null ? display.toBuilder() : NbtMap.builder();
        displayBuilder.putString("Name", name);
        NbtMapBuilder tagBuilder = tag != null ? tag.toBuilder() : NbtMap.builder();
        tagBuilder.put("display", displayBuilder.build());
        ItemData named = item.toBuilder().tag(tagBuilder.build()).build();
        if (named.isUsingNetId() && named.getNetId() > 0) {
            if (itemNamesByNetId.size() > 4096) itemNamesByNetId.clear();
            itemNamesByNetId.put(named.getNetId(), name);
        }
        return named;
    }

    private void fixEntityBlockMetadata(BedrockPacket p) {
        if (!(p instanceof AddEntityPacket || p instanceof SetEntityDataPacket
                || p instanceof AddPlayerPacket || p instanceof AddItemEntityPacket)) return;
        // GeyserSession.startGame 会在发送 StartGame 前把 helper 的 blockDefinitions 设成
        // session.getBlockMappings()。这里再懒检查一次，确保即使 StartGame hook 因时序
        // 没装上，编码 AddEntity/SetEntityData 前也一定已经换成兼容注册表。
        ensureBlockDefinitionRegistry();
        if (blockDefinitionRegistry == null) return;
        if (p instanceof AddEntityPacket ae) fixEntityData(ae.getMetadata());
        else if (p instanceof SetEntityDataPacket se) fixEntityData(se.getMetadata());
        else if (p instanceof AddPlayerPacket ap) fixEntityData(ap.getMetadata());
        else if (p instanceof AddItemEntityPacket aie) fixEntityData(aie.getMetadata());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void fixEntityData(EntityDataMap metadata) {
        if (metadata == null || metadata.isEmpty()) return;
        List<Object> badKeys = null;
        Map<Object, BlockDefinition> replacements = null;
        for (Map.Entry<?, ?> e : metadata.entrySet()) {
            if (e.getValue() instanceof BlockDefinition bd) {
                if (bd instanceof GeyserBedrockBlock gb && gb.getState() != null) {
                    // 实体携带方块（如猪灵拿方块）时也按网易客户端的哈希方块 ID 下发。
                    int hash = nc.geyserext.netease.util.NeteaseBlockFallback.hashState(gb.getState());
                    if (replacements == null) replacements = new HashMap<>();
                    replacements.put(e.getKey(), (BlockDefinition) () -> hash);
                } else if (!blockDefinitionRegistry.isRegistered(bd)) {
                    if (badKeys == null) badKeys = new ArrayList<>();
                    badKeys.add(e.getKey());
                }
            }
        }
        if (replacements != null) {
            for (var e : replacements.entrySet()) {
                metadata.put((org.cloudburstmc.protocol.bedrock.data.entity.EntityDataType<?>) e.getKey(), e.getValue());
            }
        }
        if (badKeys != null) {
            for (Object key : badKeys) metadata.put((org.cloudburstmc.protocol.bedrock.data.entity.EntityDataType<?>) key,
                blockDefinitionRegistry.fallback());
        }
    }

    private void hook(BedrockPacket p, boolean immediate) {
        if (!hashing) return;
        // 注意：这里刻意不再在 StartGame 时发“空占位”ConfirmSkin。
        // ConfirmSkinSerializer 会对 uuid / skinBytes / geoStr 做 checkNotNull，
        // 早期实现只填了 valid + uidStr，编码阶段必然抛异常，导致网易客户端等不到确认。
        // 本地玩家皮肤由随后的 PlayerSkinPacket 分支补发。
        if (p instanceof StartGamePacket) {
            skinConfirmed = true;
            installBlockDefinitionRegistry();
        } else if (p instanceof PlayerSkinPacket ps && ps.getSkin() != null) {
            sendSkinCsp(ps.getUuid(), ps.getSkin(), immediate);
        } else if (p instanceof PlayerListPacket pl && pl.getAction() == PlayerListPacket.Action.ADD) {
            for (PlayerListPacket.Entry entry : pl.getEntries()) {
                if (entry.getSkin() != null) {
                    sendSkinCsp(entry.getUuid(), entry.getSkin(), immediate);
                }
            }
        }
    }

    private void installBlockDefinitionRegistry() {
        ensureBlockDefinitionRegistry();
    }

    private void ensureBlockDefinitionRegistry() {
        try {
            BedrockCodecHelper helper = real.getSession().getPeer().getCodecHelper();
            DefinitionRegistry<BlockDefinition> current = helper.getBlockDefinitions();
            if (current instanceof BlockMappings mappings) {
                BlockMappings shared = null;
                try {
                    shared = BlockRegistries.BLOCKS.forVersion(real.getProtocolVersion());
                } catch (Throwable ignored) {}
                blockDefinitionRegistry = new NetEaseBlockDefinitionRegistry(mappings, shared);
                helper.setBlockDefinitions(blockDefinitionRegistry);
            } else if (current instanceof NetEaseBlockDefinitionRegistry registry) {
                blockDefinitionRegistry = registry;
            } else if (current != null && blockDefinitionRegistry == null) {
                NeteaseExtension.debug("[netease] 未知方块定义注册表类型: " + current.getClass().getName());
            }
        } catch (Throwable t) {
            NeteaseExtension.debug("[netease] 安装方块定义注册表失败: " + t);
        }
    }

    private void sendSkinCsp(UUID uuid, SerializedSkin skin, boolean immediate) {
        if (uuid == null) return;

        byte[] image = null;
        String geo = null;
        try {
            if (skin.getSkinData() != null) {
                image = skin.getSkinData().getImage();
            }
            geo = skin.getGeometryData();
        } catch (Throwable ignored) {
            // 老版本 / 异常皮肤数据，按“无皮肤图”处理
        }

        ConfirmSkinPacket csp = new ConfirmSkinPacket();
        ConfirmSkinPacket.SkinEntry e = new ConfirmSkinPacket.SkinEntry();
        e.setUuid(uuid);
        e.setUidStr(String.valueOf(Math.abs(uuid.toString().replace("-", "").hashCode())));

        if (image != null && image.length > 0) {
            e.setValid(true);
            e.setSkinBytes(image);
            e.setGeoStr(geo != null ? geo : "");
        } else {
            // Persona / 4D 皮肤没有 64x64 皮肤图。ConfirmSkinSerializer 对 null 字段会抛异常
            // （writeByteArray / writeString 内部 checkNotNull），必须显式发 valid=false 的空条目，
            // 让对端回退到默认皮肤，而不是一直等待一个永远发不出去的确认包。
            e.setValid(false);
            e.setSkinBytes(new byte[0]);
            e.setGeoStr("");
        }

        csp.getEntries().add(e);
        if (immediate) real.sendPacketImmediately(csp); else real.sendPacket(csp);
    }

    private void rewriteStartGame(StartGamePacket sg) {
        sg.setBlockNetworkIdsHashed(true);
        sg.setBlockRegistryChecksum(0L);
        // 26.x 的 data-driven 方块定义（如新羊毛/混凝土台阶）在 1.21.130 客户端上不存在；
        // 这些方块已经被 fallback 到旧方块，直接去掉对应 block property，避免客户端解析未知定义。
        if (sg.getBlockProperties() != null) {
            sg.getBlockProperties().removeIf(p -> p != null && p.getName() != null
                && p.getName().startsWith("minecraft:")
                && !nc.geyserext.netease.util.NeteaseBlockFallback.hasOldBlock(p.getName()));
        }
        List<NbtMap> pal = sg.getBlockPalette();
        if (pal == null || pal.isEmpty()) return;
        for (int i = 0; i < pal.size(); i++) {
            pal.set(i, nc.geyserext.netease.util.NeteaseBlockFallback.remapState(pal.get(i)));
        }
        TreeMap<Integer, NbtMap> sorted = new TreeMap<>();
        int idx = 0;
        for (NbtMap e : pal) {
            if (idx < hValid.length && hValid[idx]) sorted.put(rtToHash[idx], e);
            else if (idx < rtToHash.length) sorted.put(idx, e);
            idx++;
        }
        pal.clear();
        sorted.values().forEach(pal::add);
    }

    /**
     * 26.x 新增了一批 SoundEvent（如 ABSORB_BLOCK / EJECT_BLOCK），
     * v898 网易 codec 的 LevelSoundEvent TypeMap 没有这些 id，序列化时会抛
     * "No id found for ..." 直接踢掉玩家。未知音效统一降到 {@link SoundEvent#UNDEFINED}。
     */
    private void rewriteUnsupportedSoundEvent(LevelSoundEventPacket p) {
        SoundEvent sound = p.getSound();
        if (sound == null) return;
        if (isSoundEventSupported(sound)) return;
        if (warnedUnsupportedSounds.add(sound)) {
            NeteaseExtension.debug("[GeyserNetease] 未知音效事件 " + sound + "（v898 codec 不支持），已改用 UNDEFINED");
        }
        p.setSound(SoundEvent.UNDEFINED);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private boolean isSoundEventSupported(SoundEvent sound) {
        Set<SoundEvent> supported = supportedSoundEvents;
        if (supported == null) {
            supported = buildSupportedSoundEvents();
            supportedSoundEvents = supported;
        }
        return supported.contains(sound);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Set<SoundEvent> buildSupportedSoundEvents() {
        try {
            var codec = real.getSession().getCodec();
            if (codec == null) return EnumSet.allOf(SoundEvent.class);
            var definition = codec.getPacketDefinition(LevelSoundEventPacket.class);
            if (definition == null) return EnumSet.allOf(SoundEvent.class);
            Object serializer = definition.getSerializer();
            java.lang.reflect.Method method = serializer.getClass().getMethod("getTypeMap");
            Object raw = method.invoke(serializer);
            if (!(raw instanceof org.cloudburstmc.protocol.common.util.TypeMap typeMap)) {
                return EnumSet.allOf(SoundEvent.class);
            }
            Set<SoundEvent> set = EnumSet.noneOf(SoundEvent.class);
            for (SoundEvent event : SoundEvent.values()) {
                try {
                    typeMap.getId(event);
                    set.add(event);
                } catch (IllegalArgumentException ignored) {
                }
            }
            return set;
        } catch (Throwable t) {
            return EnumSet.allOf(SoundEvent.class);
        }
    }

    private BlockDefinition wrapDef(BlockDefinition def) {
        if (def == null) return null;
        int id = def.getRuntimeId();
        if (id >= 0 && id < hValid.length && hValid[id]) {
            int h = rtToHash[id];
            return new BlockDefinition() { public int getRuntimeId() { return h; } };
        }
        return def;
    }

    private static final Unsafe U;
    static {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            U = (Unsafe) f.get(null);
        } catch (Throwable e) { throw new ExceptionInInitializerError(e); }
    }

    private static GeyserBedrockBlock remapBlock(GeyserBedrockBlock b) {
        if (b == null || b.getState() == null) return b;
        NbtMap mapped = nc.geyserext.netease.util.NeteaseBlockFallback.remapState(b.getState());
        if (mapped == null) mapped = b.getState();
        return new GeyserBedrockBlock(BlockHashUtils.fnv1a32Nbt(mapped), mapped);
    }

    public static boolean patchAll(BlockMappings orig) throws Throwable {
        boolean ok = patchOne(orig, "javaToBedrockBlocks");
        ok |= patchOne(orig, "bedrockRuntimeMap");
        ok |= patchOne(orig, "javaToVanillaBedrockBlocks");
        patchSingletonBlockDef(orig, "bedrockAir");
        patchSingletonBlockDef(orig, "bedrockWater");
        patchSingletonBlockDef(orig, "bedrockMovingBlock");
        return ok;
    }

    private static void patchSingletonBlockDef(BlockMappings orig, String fieldName) {
        try {
            Field f = BlockMappings.class.getDeclaredField(fieldName);
            long offset = U.objectFieldOffset(f);
            Object old = U.getObject(orig, offset);
            if (old instanceof GeyserBedrockBlock gb && gb.getState() != null) {
                U.putObject(orig, offset, remapBlock(gb));
            }
        } catch (Throwable ignored) {}
    }

    private static boolean patchOne(BlockMappings orig, String fieldName) {
        try {
            Field f = BlockMappings.class.getDeclaredField(fieldName);
            long offset = U.objectFieldOffset(f);
            GeyserBedrockBlock[] old = (GeyserBedrockBlock[]) U.getObject(orig, offset);
            if (old == null) return false;
            GeyserBedrockBlock[] rep = new GeyserBedrockBlock[old.length];
            for (int i = 0; i < old.length; i++) {
                GeyserBedrockBlock b = old[i];
                rep[i] = remapBlock(b);
            }
            U.putObject(orig, offset, rep);
            return true;
        } catch (Throwable e) { return false; }
    }

    public static BlockMappings cloneBlockMappings(BlockMappings orig) throws Throwable {
        BlockMappings copy = (BlockMappings) U.allocateInstance(BlockMappings.class);
        for (Field f : BlockMappings.class.getDeclaredFields()) {
            long off = U.objectFieldOffset(f);
            U.putObject(copy, off, U.getObject(orig, off));
        }
        for (String name : new String[]{"javaToBedrockBlocks", "bedrockRuntimeMap", "javaToVanillaBedrockBlocks"}) {
            Field f = BlockMappings.class.getDeclaredField(name);
            long off = U.objectFieldOffset(f);
            Object[] arr = (Object[]) U.getObject(orig, off);
            if (arr != null) U.putObject(copy, off, arr.clone());
        }
        return copy;
    }

    /** 兼容 Geyser 2.12 的 26.x 方块表与网易客户端哈希方块 ID 的定义注册表。 */
    static final class NetEaseBlockDefinitionRegistry implements DefinitionRegistry<BlockDefinition> {
        private final BlockMappings mappings;
        private final BlockMappings shared;
        private final Map<Integer, BlockDefinition> byId = new HashMap<>();
        private final BlockDefinition fallback;

        NetEaseBlockDefinitionRegistry(BlockMappings mappings, BlockMappings shared) {
            this.mappings = mappings;
            this.shared = shared;
            // 序列化实体元数据时需要 patched（哈希 runtime id）定义；解码客户端数据时返回
            // Geyser 全局 ItemMappings 中引用的原始定义对象，保证 ItemMappings.getMapping
            // 里 BlockDefinition 的引用相等判断能通过。
            BlockDefinition patchedAir = mappings.getBedrockAir();
            if (patchedAir == null) patchedAir = mappings.getDefinition(0);
            this.fallback = patchedAir;
            var runtime = mappings.getBedrockRuntimeMap();
            if (runtime != null) {
                for (int i = 0; i < runtime.length; i++) {
                    var def = runtime[i];
                    if (def == null) continue;
                    BlockDefinition decoded = shared != null ? shared.getDefinition(i) : null;
                    if (decoded == null) decoded = def;
                    byId.putIfAbsent(i, decoded);
                    byId.putIfAbsent(def.getRuntimeId(), decoded);
                }
            }
            var javaBlocks = mappings.getJavaToBedrockBlocks();
            if (javaBlocks != null) {
                for (var def : javaBlocks) {
                    if (def == null) continue;
                    byId.putIfAbsent(def.getRuntimeId(), shared != null ? shared.getDefinition(def.getState()) : def);
                }
            }
        }

        @Override
        public BlockDefinition getDefinition(int id) {
            BlockDefinition def = byId.get(id);
            if (def != null) return def;
            if (shared != null) {
                def = shared.getDefinition(id);
                if (def != null) return def;
            }
            def = mappings.getDefinition(id);
            return def != null ? def : fallback;
        }

        @Override
        public boolean isRegistered(BlockDefinition definition) {
            // 编码实体元数据时定义会被替换成哈希 runtime id 的匿名 BlockDefinition，
            // 这里不做引用比较，只拒绝 null；真正的哈希/回退替换在 fixEntityData 中完成。
            return definition != null;
        }

        BlockDefinition fallback() {
            return fallback;
        }
    }
}
