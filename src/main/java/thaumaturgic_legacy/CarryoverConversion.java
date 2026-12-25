package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaCrystalAccess;
import com.leclowndu93150.thaumaturge.api.aspect.AspectInstance;
import com.leclowndu93150.thaumaturge.api.aspect.AspectList;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaList;
import com.leclowndu93150.thaumaturge.api.nodes.NodeModifier;
import com.leclowndu93150.thaumaturge.api.nodes.NodeType;
import com.leclowndu93150.thaumaturge.content.aura.node.NodeData;
import com.leclowndu93150.thaumaturge.content.casters.FocusPouchItem;
import com.leclowndu93150.thaumaturge.content.casters.SocketedFocus;
import com.leclowndu93150.thaumaturge.content.golem.GolemProperties;
import com.leclowndu93150.thaumaturge.content.item.PhialItem;
import com.leclowndu93150.thaumaturge.content.research.note.HexGrid;
import com.leclowndu93150.thaumaturge.content.research.note.ResearchNoteData;
import com.leclowndu93150.thaumaturge.registry.TTDataComponents;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Data-preserving carryover conversion for the 28 element-suppressor convert targets
 * (card 0mxx2st256k0l0h2d4c3e1i2b4f10, eldest question 0mxx2stxx630g4916072n0g4w4a6i).
 *
 * <p>Per eldest ruling D8/D6 on the inventory card 0mxx1oqz55h5v0z2q2h3e6z6w300e: the 28 items are
 * NOT exempted; Legacy converts them via {@code isSuppressed()} so their per-instance data
 * (wand rod/cap/vis, phial/crystal aspect, shard meta aspect, jar/node contents, research
 * notes, pouch foci, golem properties, mirror link, mana-bean aspect) survives instead of
 * being dropped by the kernel's count-only {@code SuppressEvents.stackFor}.
 *
 * <p>Ordering (the pickup race, D6 note): the kernel converts on
 * {@code ItemEntityPickupEvent.Pre} at NORMAL priority and in {@code PlayerTickEvent.Post}
 * every 20 ticks. Legacy runs its carryover conversion strictly earlier:
 * <ul>
 *   <li>pickup: {@code ItemEntityPickupEvent.Pre} at {@code EventPriority.HIGHEST}, so the
 *       ground stack is already a {@code thaumaturge:*} stack (not suppressed) when the
 *       kernel's NORMAL handler runs;</li>
 *   <li>inventory: {@code PlayerTickEvent.Pre} every 20 ticks, which always precedes the
 *       kernel's {@code Post} pass in the same tick.</li>
 * </ul>
 * The actual event order is an E2 confirmation item (integration card
 * 0mxx1gwps291i3c0x2k113f5r6q03); if the order ever inverts, the kernel's pass still
 * converts the stack (count preserved, data lost) exactly as before this patch.
 *
 * <p>Gating: conversion only runs for stacks whose modern id is suppressed in scope
 * CONVERT (checked reflectively via {@code element_suppressor.ElementSuppressor#isSuppressed},
 * so Legacy keeps no compile-time dependency on the kernel). When the kernel is absent
 * or the rule is not suppressed, this class is a no-op and Legacy behaves as before.
 * The existing unconditional {@code EssentiaItems.convertInventory} Post pass is left
 * untouched as a fallback.
 *
 * <p>Failure policy: any single conversion failure is caught, logged, and the stack is
 * left untouched (the kernel then converts or blocks it as before). A failed conversion
 * never voids a stack and never throws out of an event handler.
 *
 * <p>TC4 NBT keys used here were read from the real Thaumcraft 4 bytecode (tc4.jar,
 * see REPORT.md for the per-key evidence). Where the TC4 side could not be verified
 * locally, the code says so in the method javadoc and the REPORT marks it Unverified.
 */
public final class CarryoverConversion {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private CarryoverConversion() {}

    // ------------------------------------------------------------------ target table
    //
    // Source path (TC4 modern id path under Mappings.tc4Namespace()) -> replacement
    // (Thaumaturge id), taken 1:1 from convert365.tsv / the inventory E1 TABLE.md.
    // Namespace is normalized at match time, so this also covers the TC4+TC6
    // side-by-side deployment where TC4 lives under thaumcraft_l1710 (D1).
    private static final Map<String, String> TARGETS = Map.ofEntries(
            Map.entry("wand", "thaumaturge:wand"),
            Map.entry("itemwandcasting", "thaumaturge:wand"),
            Map.entry("itemessence", "thaumaturge:phial"),
            Map.entry("itemessence_1", "thaumaturge:phial"),
            Map.entry("itemcrystalessence", "thaumaturge:essentia_crystal"),
            Map.entry("itemshard", "thaumaturge:essentia_crystal"),
            Map.entry("itemshard_1", "thaumaturge:essentia_crystal"),
            Map.entry("itemshard_2", "thaumaturge:essentia_crystal"),
            Map.entry("itemshard_3", "thaumaturge:essentia_crystal"),
            Map.entry("itemshard_4", "thaumaturge:essentia_crystal"),
            Map.entry("itemshard_5", "thaumaturge:essentia_crystal"),
            Map.entry("itemshard_6", "thaumaturge:essentia_crystal"),
            Map.entry("itemwispessence", "thaumaturge:essentia_crystal"),
            Map.entry("blockjarfilleditem", "thaumaturge:jar_normal"),
            Map.entry("blockjarnodeitem", "thaumaturge:jar_node"),
            Map.entry("researchnotes", "thaumaturge:research_note"),
            Map.entry("discovery", "thaumaturge:research_note"),
            Map.entry("focuspouch", "thaumaturge:focus_pouch"),
            Map.entry("itemgolemplacer", "thaumaturge:golem"),
            Map.entry("itemgolemplacer_1", "thaumaturge:golem"),
            Map.entry("itemgolemplacer_2", "thaumaturge:golem"),
            Map.entry("itemgolemplacer_3", "thaumaturge:golem"),
            Map.entry("itemgolemplacer_4", "thaumaturge:golem"),
            Map.entry("itemgolemplacer_5", "thaumaturge:golem"),
            Map.entry("itemgolemplacer_6", "thaumaturge:golem"),
            Map.entry("itemgolemplacer_7", "thaumaturge:golem"),
            Map.entry("handmirror", "thaumaturge:hand_mirror"),
            Map.entry("itemmanabean", "thaumaturge:mana_bean"),
            // Meaning-name real registry IDs (LC meta variants): the _meta IDs above
            // are not in the modern registry (E2 2026-12-25, existCount 10/28), so the
            // canonical variant IDs must be targeted as well.
            Map.entry("wandcasting", "thaumaturge:wand"),
            Map.entry("wand_casting", "thaumaturge:wand"),
            Map.entry("phial_of_essentia", "thaumaturge:phial"),
            Map.entry("fire_shard", "thaumaturge:essentia_crystal"),
            Map.entry("water_shard", "thaumaturge:essentia_crystal"),
            Map.entry("earth_shard", "thaumaturge:essentia_crystal"),
            Map.entry("order_shard", "thaumaturge:essentia_crystal"),
            Map.entry("entropy_shard", "thaumaturge:essentia_crystal"),
            Map.entry("balanced_shard", "thaumaturge:essentia_crystal"),
            Map.entry("itemresearchnotes", "thaumaturge:research_note"),
            Map.entry("wood_golem", "thaumaturge:golem"),
            Map.entry("tallow_golem", "thaumaturge:golem"),
            Map.entry("clay_golem", "thaumaturge:golem"),
            Map.entry("flesh_golem", "thaumaturge:golem"),
            Map.entry("stone_golem", "thaumaturge:golem"),
            Map.entry("iron_golem", "thaumaturge:golem"),
            Map.entry("thaumium_golem", "thaumaturge:golem"));

    /**
     * TC4 shard meta -&gt; primal aspect tag. Verified against the TC4 lang file
     * (assets/thaumcraft/lang/en_US.lang in tc4.jar):
     * 0 Air, 1 Fire, 2 Water, 3 Earth, 4 Order, 5 Entropy.
     * Meta 6 is the Balanced Shard (a wildcard with no single aspect) and is
     * deliberately NOT in this table: it converts to a plain essentia_crystal.
     */
    private static final String[] SHARD_ASPECTS = {"aer", "ignis", "aqua", "terra", "ordo", "perditio"};

    // ------------------------------------------------------------------ registration

    /** Registers the pre-stage handlers. Called once from the mod constructor mixin. */
    public static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, CarryoverConversion::onPickupPre);
        NeoForge.EVENT_BUS.addListener(CarryoverConversion::onPlayerTickPre);
        LOG.info("Carryover conversion registered for {} suppressor targets", TARGETS.size());
    }

    // ------------------------------------------------------------------ event handlers

    /**
     * Pre-stage pickup conversion. Runs at HIGHEST, before the kernel's NORMAL
     * {@code SuppressEvents.onPickupPre}: a suppressed 28-item ground stack is replaced
     * in place by its data-preserving Thaumaturge equivalent, so the kernel then sees a
     * non-suppressed id and leaves it alone.
     */
    static void onPickupPre(ItemEntityPickupEvent.Pre event) {
        ItemEntity entity = event.getItemEntity();
        ItemStack stack = entity.getItem();
        if (stack.isEmpty()) return;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!isCarryoverTarget(id)) return;
        try {
            Registry<IAspect> registry = entity.level().registryAccess()
                    .registry(IAspect.REGISTRY_KEY).orElse(null);
            ItemStack replacement = convertStack(stack, registry);
            if (replacement != null && !replacement.isEmpty()) {
                entity.setItem(replacement);
            }
        } catch (Throwable t) {
            LOG.warn("Carryover pickup conversion failed for {}: {}", id, t.toString());
        }
    }

    /**
     * Pre-stage inventory conversion. Runs in {@code PlayerTickEvent.Pre} every 20 ticks,
     * strictly before the kernel's {@code Post} pass in the same tick, so in-inventory
     * suppressed 28-item stacks are converted with data before the kernel can see them.
     */
    static void onPlayerTickPre(PlayerTickEvent.Pre event) {
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) return;
        if (player.tickCount % 20 != 0) return;
        Registry<IAspect> registry = player.level().registryAccess()
                .registry(IAspect.REGISTRY_KEY).orElse(null);
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (!isCarryoverTarget(id)) continue;
            try {
                ItemStack replacement = convertStack(stack, registry);
                if (replacement != null && !replacement.isEmpty()
                        && replacement.getItem() != stack.getItem()) {
                    inventory.setItem(i, replacement);
                }
            } catch (Throwable t) {
                LOG.warn("Carryover inventory conversion failed for {} (slot {}): {}", id, i, t.toString());
            }
        }
    }

    // ------------------------------------------------------------------ gating

    /** True when the id is one of the 28 targets under TC4's namespace and suppressed in CONVERT. */
    static boolean isCarryoverTarget(ResourceLocation id) {
        if (id == null) return false;
        if (!TARGETS.containsKey(id.getPath())) return false;
        if (!id.getNamespace().equals(Mappings.tc4Namespace())) return false;
        return isSuppressedConvert(id);
    }

    // Reflective isSuppressed() gate: no compile-time dependency on element-suppressor.
    // Any failure (kernel absent, API drift) fails CLOSED: no conversion, legacy behaviour.
    private static volatile java.lang.reflect.Method isSuppressedMethod;
    private static volatile Object convertScope;
    private static volatile boolean suppressorProbed;

    private static boolean isSuppressedConvert(ResourceLocation id) {
        try {
            if (!suppressorProbed) {
                synchronized (CarryoverConversion.class) {
                    if (!suppressorProbed) {
                        try {
                            Class<?> suppressor = Class.forName("element_suppressor.ElementSuppressor");
                            Class<?> scopeClass = Class.forName("element_suppressor.api.Scope");
                            @SuppressWarnings({"unchecked", "rawtypes"})
                            Object scope = Enum.valueOf((Class<Enum>) scopeClass, "CONVERT");
                            convertScope = scope;
                            isSuppressedMethod = suppressor.getMethod(
                                    "isSuppressed", ResourceLocation.class, scopeClass);
                        } catch (Throwable t) {
                            LOG.debug("element-suppressor not available for carryover gate: {}", t.toString());
                            isSuppressedMethod = null;
                        }
                        suppressorProbed = true;
                    }
                }
            }
            if (isSuppressedMethod == null) return false;
            Object result = isSuppressedMethod.invoke(null, id, convertScope);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            LOG.debug("isSuppressed() gate failed for {}: {}", id, t.toString());
            return false;
        }
    }

    // ------------------------------------------------------------------ dispatch

    /**
     * Converts one modern TC4 stack to its Thaumaturge replacement with data preserved.
     * Returns null when the stack carries no convertible data (caller falls back to the
     * plain count-preserving replacement) or when conversion is not applicable.
     * The caller guarantees {@link #isCarryoverTarget} already passed.
     */
    static ItemStack convertStack(ItemStack modern, Registry<IAspect> registry) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(modern.getItem());
        String path = id.getPath();
        var legacy = Mappings.legacyStack(modern);
        if (legacy == null) return plainReplacement(path, modern.getCount());
        return switch (path) {
            case "wand", "itemwandcasting", "wandcasting", "wand_casting" -> convertWand(path, legacy, modern);
            case "itemessence", "itemessence_1", "phial_of_essentia", "itemcrystalessence" -> convertEssentia(path, legacy, modern, registry);
            case "itemshard", "itemshard_1", "itemshard_2", "itemshard_3", "itemshard_4",
                    "itemshard_5", "itemshard_6", "fire_shard", "water_shard", "earth_shard",
                    "order_shard", "entropy_shard", "balanced_shard" ->
                    convertShard(path, legacy, modern, registry);
            case "itemwispessence" -> convertWisp(legacy, modern, registry);
            case "blockjarfilleditem" -> convertJarFilled(legacy, modern, registry);
            case "blockjarnodeitem" -> convertJarNode(legacy, modern, registry);
            case "researchnotes", "itemresearchnotes", "discovery" -> convertNote(path, legacy, modern, registry);
            case "focuspouch" -> convertPouch(legacy, modern, registry);
            case "itemgolemplacer", "itemgolemplacer_1", "itemgolemplacer_2", "itemgolemplacer_3",
                    "itemgolemplacer_4", "itemgolemplacer_5", "itemgolemplacer_6", "itemgolemplacer_7" ->
                    convertPlacer(legacy, modern);
            case "handmirror" -> convertMirror(legacy, modern);
            case "itemmanabean" -> convertManaBean(legacy, modern, registry);
            default -> plainReplacement(path, modern.getCount());
        };
    }

    /** Plain count-preserving replacement (what the kernel would produce). Never null. */
    static ItemStack plainReplacement(String path, int count) {
        String replacement = TARGETS.get(path);
        if (replacement == null) return ItemStack.EMPTY;
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(replacement));
        if (item == null) return ItemStack.EMPTY;
        return new ItemStack(item, Math.max(1, count));
    }

    // ------------------------------------------------------------------ A1 wands
    //
    // Reuses Mappings.wandStackFromLegacy (rod/cap/sceptre + primal centivis).
    // D2: a socketed focus, when present in the wand NBT ("focus" compound, verified
    // in ItemWandCasting.getFocusItem bytecode), is converted and socketed via
    // SOCKETED_FOCUS. When absent, the wand converts without a focus (eldest: pass through).

    private static ItemStack convertWand(String path,
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ItemStack modern) {
        ItemStack wand = Mappings.wandStackFromLegacy(legacy);
        if (wand.isEmpty()) return plainReplacement(path, modern.getCount());
        ItemStack focus = convertLegacyFocusCompound(legacy, "focus");
        if (focus != null && !focus.isEmpty()) {
            wand.set(TTDataComponents.SOCKETED_FOCUS.get(), new SocketedFocus(focus));
        }
        return wand;
    }

    /**
     * Converts a legacy ItemStack NBT compound stored under {@code key} (wand "focus"
     * slot) to a Thaumaturge focus stack via the legacy registry name + Foci bridge map.
     * Returns null when absent or unconvertible. E2 must confirm the focus actually
     * survives a round trip (the legacyconnector static used here is only exercised
     * reflectively and cannot be stub-verified locally).
     */
    static ItemStack convertLegacyFocusCompound(
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, String key) {
        try {
            Object tag = legacy.getTagCompound();
            if (tag == null) return null;
            if (!Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", key))) return null;
            Object focusTag = LegacyAccess.invoke(tag, "getCompoundTag", key);
            if (focusTag == null) return null;
            return convertLegacyFocusTag(focusTag);
        } catch (Throwable t) {
            LOG.debug("Legacy focus compound read failed: {}", t.toString());
            return null;
        }
    }

    /**
     * Converts one 1.7.10 ItemStack NBT compound ({@code id} numeric short,
     * {@code Damage}, {@code Count}) holding a TC4 focus into a Thaumaturge bridge
     * focus stack. The numeric id is resolved through the legacy registry exactly
     * like {@link Mappings#legacyByRegistryName}.
     */
    static ItemStack convertLegacyFocusTag(Object focusTag) {
        try {
            int numericId = ((Number) LegacyAccess.invoke(focusTag, "getShort", "id")).intValue();
            Object item = LegacyAccess.invokeStatic(
                    legacyconnector.v1_7_10.net.minecraft.item.Item.class, "getItemById", numericId);
            if (item == null) return null;
            Object name = LegacyAccess.invokeStatic(
                    legacyconnector.v1_7_10.cpw.mods.fml.common.registry.GameRegistry.class,
                    "findUniqueIdentifierFor", item);
            if (name == null) return null;
            ResourceLocation modernId = ResourceLocation.tryParse(
                    name.toString().toLowerCase(java.util.Locale.ROOT));
            if (modernId == null) return null;
            var focusItem = BuiltInRegistries.ITEM.getOptional(modernId);
            if (focusItem.isEmpty()) return null;
            int count = 1;
            try {
                count = Math.max(1, ((Number) LegacyAccess.invoke(focusTag, "getByte", "Count")).intValue());
            } catch (Throwable ignored) {
                // Count absent: single focus.
            }
            ItemStack modernFocus = new ItemStack(focusItem.get(), count);
            return Foci.mapFocusStack(modernFocus);
        } catch (Throwable t) {
            LOG.debug("Legacy focus tag conversion failed: {}", t.toString());
            return null;
        }
    }

    // ------------------------------------------------------------------ A2 phial / crystal
    //
    // Dual read, because the two sides disagree (verified):
    // - Legacy's existing path reads a plain "aspect"/"Aspect" string
    //   (EssentiaItems.tc4AspectTag); keep it first, it is Legacy's established behaviour.
    // - Real TC4 phials/crystals store an AspectList under NBT "Aspects"
    //   (ItemEssence/ItemCrystalEssence.getAspects bytecode: AspectList.readFromNBT).
    //   When the string path finds nothing, the Aspects list is used.
    // A filled phial holds 10 essentia (EssentiaItems.PHIAL_AMOUNT).

    private static ItemStack convertEssentia(String path,
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ItemStack modern,
            Registry<IAspect> registry) {
        boolean phial = path.equals("itemessence") || path.equals("itemessence_1")
                || path.equals("phial_of_essentia");
        if (registry != null) {
            ItemStack viaString = phial
                    ? EssentiaItems.tc4Phial(legacy, registry, modern.getCount())
                    : EssentiaItems.tc4Crystal(legacy, registry, modern.getCount());
            if (viaString != null && !viaString.isEmpty()) return viaString;
            List<AspectAmt> aspects = readAspectList(legacy);
            if (!aspects.isEmpty()) {
                Holder<IAspect> holder = Mappings.holder(registry, aspects.get(0).tag());
                if (holder != null) {
                    if (phial) {
                        ItemStack filled = PhialItem.makeFilled(holder,
                                Math.max(1, aspects.get(0).amount()));
                        filled.setCount(Math.max(1, modern.getCount()));
                        return filled;
                    }
                    return EssentiaCrystalAccess.create(holder, Math.max(1, modern.getCount()));
                }
            }
        }
        return plainReplacement(path, modern.getCount());
    }

    // ------------------------------------------------------------------ A3 shards / wisp
    //
    // Shards: aspect from the item damage via the lang-verified table above
    // (meta 6 Balanced has no single aspect -> plain crystal, count preserved).
    // Wisp essence: aspect from the NBT "Aspects" list (ItemWispEssence.getAspects
    // bytecode), first entry; amount is carried as the crystal count is 1 per stack
    // unit, so the stack count is preserved and the aspect amount is 1 per crystal.

    private static ItemStack convertShard(String path,
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ItemStack modern,
            Registry<IAspect> registry) {
        // Meaning-name variants carry the aspect in the id itself.
        String named = switch (path) {
            case "fire_shard" -> "ignis";
            case "water_shard" -> "aqua";
            case "earth_shard" -> "terra";
            case "order_shard" -> "ordo";
            case "entropy_shard" -> "perditio";
            default -> null;
        };
        if (registry != null && named != null) {
            Holder<IAspect> holder = Mappings.holder(registry, named);
            if (holder != null) {
                return EssentiaCrystalAccess.create(holder, Math.max(1, modern.getCount()));
            }
        }
        if (path.equals("balanced_shard")) return plainReplacement("itemshard", modern.getCount());
        int meta = legacy.getItemDamage();
        if (registry != null && meta >= 0 && meta < SHARD_ASPECTS.length) {
            Holder<IAspect> holder = Mappings.holder(registry, SHARD_ASPECTS[meta]);
            if (holder != null) {
                return EssentiaCrystalAccess.create(holder, Math.max(1, modern.getCount()));
            }
            LOG.debug("Shard meta {} aspect {} has no holder", meta, SHARD_ASPECTS[meta]);
        }
        // Meta 6 (Balanced) or unresolvable: plain crystal, count preserved.
        return plainReplacement("itemshard", modern.getCount());
    }

    private static ItemStack convertWisp(
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ItemStack modern,
            Registry<IAspect> registry) {
        if (registry != null) {
            List<AspectAmt> aspects = readAspectList(legacy);
            if (!aspects.isEmpty()) {
                Holder<IAspect> holder = Mappings.holder(registry, aspects.get(0).tag());
                if (holder != null) {
                    return EssentiaCrystalAccess.create(holder, Math.max(1, modern.getCount()));
                }
            }
        }
        return plainReplacement("itemwispessence", modern.getCount());
    }

    // ------------------------------------------------------------------ B1 jars
    //
    // ItemJarFilled bytecode: aspects via AspectList.readFromNBT (NBT "Aspects"),
    // optional filter aspect as a plain string under "AspectFilter".
    // ItemJarNode bytecode: node type/modifier/id written as NBTTagInt "nodetype"
    // (NodeType.ordinal), NBTTagInt "nodemod" (NodeModifier.ordinal), NBTTagString
    // "nodeid"; aspects also via AspectList.readFromNBT.
    // Ordinal order matches Thaumaturge's NodeType/NodeModifier enums exactly
    // (NORMAL/UNSTABLE/DARK/TAINTED/HUNGRY/PURE; BRIGHT/PALE/FADING) - verified.
    // Known gap: Thaumaturge NodeData has no node-id field, so "nodeid" cannot be
    // carried and is dropped (logged). JarItem reads ESSENTIA_CONTENTS (+ ASPECT_FILTER);
    // JarNodeItem reads NODE_DATA.

    private static ItemStack convertJarFilled(
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ItemStack modern,
            Registry<IAspect> registry) {
        ItemStack jar = plainReplacement("blockjarfilleditem", modern.getCount());
        if (registry == null) return jar;
        AspectList contents = aspectListOf(readAspectList(legacy), registry);
        if (!contents.equals(AspectList.EMPTY)) {
            jar.set(TTDataComponents.ESSENTIA_CONTENTS.get(), new EssentiaList(contents));
        }
        try {
            Object tag = legacy.getTagCompound();
            if (tag != null && Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "AspectFilter"))) {
                String filter = (String) LegacyAccess.invoke(tag, "getString", "AspectFilter");
                if (filter != null && !filter.isBlank()) {
                    ResourceLocation filterId = Mappings.aspectId(filter);
                    if (filterId != null) {
                        jar.set(TTDataComponents.ASPECT_FILTER.get(),
                                ResourceKey.create(IAspect.REGISTRY_KEY, filterId));
                    }
                }
            }
        } catch (Throwable t) {
            LOG.debug("Jar AspectFilter read failed: {}", t.toString());
        }
        return jar;
    }

    private static ItemStack convertJarNode(
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ItemStack modern,
            Registry<IAspect> registry) {
        ItemStack jar = plainReplacement("blockjarnodeitem", modern.getCount());
        if (registry == null) return jar;
        NodeType type = NodeType.NORMAL;
        Optional<NodeModifier> modifier = Optional.empty();
        try {
            Object tag = legacy.getTagCompound();
            if (tag != null) {
                if (Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "nodetype"))) {
                    int ordinal = ((Number) LegacyAccess.invoke(tag, "getInteger", "nodetype")).intValue();
                    NodeType[] types = NodeType.values();
                    if (ordinal >= 0 && ordinal < types.length) type = types[ordinal];
                    else LOG.warn("Jar node nodetype ordinal out of range: {}", ordinal);
                }
                if (Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "nodemod"))) {
                    int ordinal = ((Number) LegacyAccess.invoke(tag, "getInteger", "nodemod")).intValue();
                    NodeModifier[] modifiers = NodeModifier.values();
                    if (ordinal >= 0 && ordinal < modifiers.length) modifier = Optional.of(modifiers[ordinal]);
                    else LOG.warn("Jar node nodemod ordinal out of range: {}", ordinal);
                }
                if (Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "nodeid"))) {
                    LOG.debug("Jar node nodeid dropped: NodeData has no id field");
                }
            }
        } catch (Throwable t) {
            LOG.debug("Jar node type/modifier read failed: {}", t.toString());
        }
        AspectList aspects = aspectListOf(readAspectList(legacy), registry);
        jar.set(TTDataComponents.NODE_DATA.get(), new NodeData(type, modifier, aspects, aspects));
        return jar;
    }

    // ------------------------------------------------------------------ B2 research notes
    //
    // ResearchManager.getData bytecode: NBT "key" (String), "color" (int),
    // "complete" (boolean), "copies" (int), "hexgrid" (list of {hexq, hexr, type
    // (bytes), aspect (String)}). Mapped 1:1 onto Thaumaturge ResearchNoteData;
    // the hex type byte passes through unchanged (TC4 createNote uses 0/1, TT
    // TYPE_BLANK/ROOT/PLACED are 0/1/2 - E2 to confirm the numbering matches).
    // Entry id via Mappings.resolveResearch; when it cannot be resolved the note
    // converts to a plain research_note item (count preserved) instead of failing.
    // D5: "discovery" identity stays an E2 confirmation item (same conversion path).

    private static ItemStack convertNote(String path,
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ItemStack modern,
            Registry<IAspect> registry) {
        ItemStack note = plainReplacement(path, modern.getCount());
        if (registry == null) return note;
        try {
            Object tag = legacy.getTagCompound();
            if (tag == null) return note;
            String key = (String) LegacyAccess.invoke(tag, "getString", "key");
            if (key == null || key.isBlank()) return note;
            ResourceLocation entry = Mappings.resolveResearch(key);
            if (entry == null) {
                LOG.debug("Research note key '{}' has no Thaumaturge entry; plain note", key);
                return note;
            }
            int color = readInt(tag, "color", 0);
            boolean complete = readBoolean(tag, "complete", false);
            int copies = readInt(tag, "copies", 0);
            List<ResearchNoteData.Cell> cells = new ArrayList<>();
            Object hexgrid = LegacyAccess.invoke(tag, "getTagList", "hexgrid", 10);
            if (hexgrid != null) {
                int n = ((Number) LegacyAccess.invoke(hexgrid, "tagCount")).intValue();
                for (int i = 0; i < n; i++) {
                    Object cellTag = LegacyAccess.invoke(hexgrid, "getCompoundTagAt", i);
                    int q = ((Number) LegacyAccess.invoke(cellTag, "getByte", "hexq")).intValue();
                    int r = ((Number) LegacyAccess.invoke(cellTag, "getByte", "hexr")).intValue();
                    int type = ((Number) LegacyAccess.invoke(cellTag, "getByte", "type")).intValue();
                    String aspectTag = (String) LegacyAccess.invoke(cellTag, "getString", "aspect");
                    Optional<Holder<IAspect>> aspect = Optional.empty();
                    if (aspectTag != null && !aspectTag.isBlank()) {
                        Holder<IAspect> holder = Mappings.holder(registry, aspectTag);
                        if (holder != null) aspect = Optional.of(holder);
                    }
                    cells.add(new ResearchNoteData.Cell(new HexGrid.Hex(q, r), type, aspect));
                }
            }
            note.set(TTDataComponents.RESEARCH_NOTE.get(),
                    new ResearchNoteData(entry, 0, color, complete, copies, cells));
            return note;
        } catch (Throwable t) {
            LOG.debug("Research note conversion failed, plain note kept: {}", t.toString());
            return note;
        }
    }

    // ------------------------------------------------------------------ B3 focus pouch
    //
    // ItemFocusPouch bytecode: foci in NBT "Inventory" (list of ItemStack compounds,
    // each with a "Slot" byte); pouch capacity 18, matching FocusPouchItem.SIZE.
    // Each stored focus converts through the same legacy-focus path as a wand focus;
    // slots are preserved, unconvertible slots stay empty.

    private static ItemStack convertPouch(
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ItemStack modern,
            Registry<IAspect> registry) {
        ItemStack pouch = plainReplacement("focuspouch", modern.getCount());
        try {
            Object tag = legacy.getTagCompound();
            if (tag == null) return pouch;
            if (!Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "Inventory"))) return pouch;
            Object inventory = LegacyAccess.invoke(tag, "getTagList", "Inventory", 10);
            if (inventory == null) return pouch;
            NonNullList<ItemStack> foci = NonNullList.withSize(FocusPouchItem.SIZE, ItemStack.EMPTY);
            int n = ((Number) LegacyAccess.invoke(inventory, "tagCount")).intValue();
            for (int i = 0; i < n; i++) {
                Object entry = LegacyAccess.invoke(inventory, "getCompoundTagAt", i);
                int slot = ((Number) LegacyAccess.invoke(entry, "getByte", "Slot")).intValue();
                if (slot < 0 || slot >= foci.size()) continue;
                ItemStack focus = convertLegacyFocusTag(entry);
                if (focus != null && !focus.isEmpty()) foci.set(slot, focus);
            }
            FocusPouchItem.setInventory(pouch, foci);
            return pouch;
        } catch (Throwable t) {
            LOG.debug("Focus pouch conversion failed, plain pouch kept: {}", t.toString());
            return pouch;
        }
    }

    // ------------------------------------------------------------------ B4 golem placers
    //
    // KNOWN GAP (flagged for eldest, not silently decided): TC4 placer data
    // (item damage -> EnumGolemType STRAW/WOOD/TALLOW/CLAY/FLESH/STONE/IRON/THAUMIUM,
    // NBT "core" byte, "upgrades" byte[], "deco" string, "advanced" flag, "markers"
    // list, "Inventory") has NO equivalent in Thaumaturge's GolemProperties
    // (material/head/arms/legs/addon/rank). Only 3 of the 8 types have a plausible
    // material (WOOD/CLAY/IRON/THAUMIUM exist; STRAW/TALLOW/FLESH/STONE do not), so
    // inventing a mapping would be guessing. The placer converts to a golem item
    // with GolemProperties.createDefault() (count preserved) so the item survives
    // as a usable placer; the per-golem configuration is dropped and logged.
    // If eldest wants a type->material mapping or exemption for placers, this is
    // the place to change it.

    private static ItemStack convertPlacer(
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ItemStack modern) {
        ItemStack placer = plainReplacement("itemgolemplacer", modern.getCount());
        try {
            int type = legacy.getItemDamage();
            Object tag = legacy.getTagCompound();
            boolean hasData = tag != null && (Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "core"))
                    || Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "upgrades"))
                    || Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "deco"))
                    || Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "advanced"))
                    || Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "markers"))
                    || Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "Inventory")));
            if (hasData) {
                LOG.warn("Golem placer type {} carries TC4 configuration with no Thaumaturge "
                        + "equivalent; converting with default properties", type);
            }
        } catch (Throwable t) {
            LOG.debug("Golem placer data check failed: {}", t.toString());
        }
        placer.set(TTDataComponents.GOLEM_PROPERTIES.get(), GolemProperties.createDefault());
        return placer;
    }

    // ------------------------------------------------------------------ B5 hand mirror
    //
    // ItemHandMirror bytecode: link written/read as NBTTagInt "linkX"/"linkY"/
    // "linkZ"/"linkDim". Mapped onto MIRROR_LINK (GlobalPos). Dimension ids 0/-1/1
    // map to Overworld/Nether/End; any other dimension id cannot be mapped without
    // the 1.7.10 dimension registry, so the mirror converts unlinked (logged).

    private static ItemStack convertMirror(
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ItemStack modern) {
        ItemStack mirror = plainReplacement("handmirror", modern.getCount());
        try {
            Object tag = legacy.getTagCompound();
            if (tag == null) return mirror;
            if (!Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "linkX"))) return mirror;
            int x = readInt(tag, "linkX", 0);
            int y = readInt(tag, "linkY", 0);
            int z = readInt(tag, "linkZ", 0);
            int dim = readInt(tag, "linkDim", 0);
            ResourceKey<Level> dimension = switch (dim) {
                case 0 -> Level.OVERWORLD;
                case -1 -> Level.NETHER;
                case 1 -> Level.END;
                default -> null;
            };
            if (dimension == null) {
                LOG.debug("Hand mirror linkDim {} has no 1.21 dimension mapping; unlinked", dim);
                return mirror;
            }
            mirror.set(TTDataComponents.MIRROR_LINK.get(),
                    GlobalPos.of(dimension, new BlockPos(x, y, z)));
            return mirror;
        } catch (Throwable t) {
            LOG.debug("Hand mirror conversion failed, plain mirror kept: {}", t.toString());
            return mirror;
        }
    }

    // ------------------------------------------------------------------ B6 mana bean
    //
    // ItemManaBean.getAspects bytecode: aspect from the NBT "Aspects" list
    // (AspectList.readFromNBT), first entry, amount 1 (assigned lazily on use).
    // Mapped onto CRYSTAL_ASPECT (ItemManaBean.aspectOf reads it back).

    private static ItemStack convertManaBean(
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ItemStack modern,
            Registry<IAspect> registry) {
        ItemStack bean = plainReplacement("itemmanabean", modern.getCount());
        if (registry == null) return bean;
        List<AspectAmt> aspects = readAspectList(legacy);
        if (!aspects.isEmpty()) {
            Holder<IAspect> holder = Mappings.holder(registry, aspects.get(0).tag());
            if (holder != null) {
                bean.set(TTDataComponents.CRYSTAL_ASPECT.get(),
                        new AspectInstance(holder, Math.max(1, aspects.get(0).amount())));
            }
        }
        return bean;
    }

    // ------------------------------------------------------------------ NBT helpers
    //
    // TC4 stores essentia aspects as an AspectList under NBT "Aspects": a list of
    // compounds {"key": <aspect tag>, "amount": <int>} (AspectList.readFromNBT /
    // writeToNBT bytecode). All reads go through LegacyAccess like EssentiaItems
    // does, and every read failure degrades to "no data" (plain replacement).

    /** One entry of a TC4 NBT "Aspects" list. */
    record AspectAmt(String tag, int amount) {}

    /** Reads the NBT "Aspects" AspectList of a legacy stack, or an empty list. */
    static List<AspectAmt> readAspectList(
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy) {
        List<AspectAmt> out = new ArrayList<>();
        try {
            Object tag = legacy.getTagCompound();
            if (tag == null) return out;
            if (!Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "Aspects"))) return out;
            Object list = LegacyAccess.invoke(tag, "getTagList", "Aspects", 10);
            if (list == null) return out;
            int n = ((Number) LegacyAccess.invoke(list, "tagCount")).intValue();
            for (int i = 0; i < n; i++) {
                Object entry = LegacyAccess.invoke(list, "getCompoundTagAt", i);
                String key = (String) LegacyAccess.invoke(entry, "getString", "key");
                if (key == null || key.isBlank()) continue;
                int amount = 1;
                try {
                    amount = ((Number) LegacyAccess.invoke(entry, "getInteger", "amount")).intValue();
                } catch (Throwable ignored) {
                    // Amount absent: single unit.
                }
                out.add(new AspectAmt(key, Math.max(1, amount)));
            }
        } catch (Throwable t) {
            LOG.debug("Aspects list read failed: {}", t.toString());
        }
        return out;
    }

    /** Builds a Thaumaturge AspectList from TC4 AspectAmt entries, skipping unknowns. */
    static AspectList aspectListOf(List<AspectAmt> amounts, Registry<IAspect> registry) {
        List<AspectInstance> entries = new ArrayList<>();
        for (AspectAmt amt : amounts) {
            Holder<IAspect> holder = Mappings.holder(registry, amt.tag());
            if (holder != null) entries.add(new AspectInstance(holder, Math.max(1, amt.amount())));
        }
        return AspectList.ofEntries(entries);
    }

    private static int readInt(Object tag, String key, int fallback) {
        try {
            if (!Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", key))) return fallback;
            return ((Number) LegacyAccess.invoke(tag, "getInteger", key)).intValue();
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static boolean readBoolean(Object tag, String key, boolean fallback) {
        try {
            if (!Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", key))) return fallback;
            return Boolean.TRUE.equals(LegacyAccess.invoke(tag, "getBoolean", key));
        } catch (Throwable t) {
            return fallback;
        }
    }
}
