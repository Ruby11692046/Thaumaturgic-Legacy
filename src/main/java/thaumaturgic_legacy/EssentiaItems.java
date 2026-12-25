package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaCrystalAccess;
import com.leclowndu93150.thaumaturge.content.item.PhialItem;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Essentia-carrying item conversion: legacy phials and essentia crystals keep their
 * aspect when remapped onto the Thaumaturge phial/crystal. Real TC4 phials and crystals
 * store an AspectList in stack NBT ({@code Aspects}: a list of {@code {key, amount}}
 * compounds, read by {@code AspectList.readFromNBT}); older bridge stacks may instead
 * carry a plain {@code aspect}/{@code Aspect} string tag, which is still read first for
 * backward compatibility. TC6 phials store an AspectList compound and crystals an aspect
 * tag. Amounts: a filled legacy phial holds 10 essentia.
 *
 * <p>Conversion never silently discards essentia: a stack whose aspect does not resolve
 * to a registered Thaumaturge aspect, or that carries more than one aspect (the
 * Thaumaturge crystal holds a single {@code AspectInstance}; the phial component is an
 * {@code AspectList} but {@code PhialItem} name/interaction only ever read its first
 * entry, so extra entries would be stranded), is left unconverted in the inventory and
 * logged once with the aspect name(s) and amount(s). Only a phial with no aspect data
 * at all converts to an empty Thaumaturge phial.
 */
final class EssentiaItems {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");
    static final int PHIAL_AMOUNT = 10;

    private EssentiaItems() {}

    /** TC4: aspect tag from a legacy stack's NBT, or null. */
    static String tc4AspectTag(legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy) {
        try {
            Object tag = LegacyAccess.invoke(legacy, "getTagCompound");
            if (tag == null) return null;
            Object aspect = LegacyAccess.invoke(tag, "getString", "aspect");
            if (aspect instanceof String s && !s.isBlank()) return s;
            Object capital = LegacyAccess.invoke(tag, "getString", "Aspect");
            return capital instanceof String s && !s.isBlank() ? s : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** One entry of a TC4 NBT {@code Aspects} list. */
    record Tc4AspectAmount(String tag, int amount) {}

    /**
     * TC4: aspect amounts from a legacy stack's NBT {@code Aspects} list
     * ({@code {key, amount}} compounds), or an empty list. This is the form real TC4
     * phials/crystals carry; the plain string tag read by {@link #tc4AspectTag} does not
     * match them. Read failures degrade to "no data", never to an exception.
     */
    static List<Tc4AspectAmount> tc4AspectAmounts(
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy) {
        List<Tc4AspectAmount> out = new java.util.ArrayList<>();
        try {
            Object tag = LegacyAccess.invoke(legacy, "getTagCompound");
            if (tag == null) return out;
            if (!Boolean.TRUE.equals(LegacyAccess.invoke(tag, "hasKey", "Aspects"))) return out;
            Object list = LegacyAccess.invoke(tag, "getTagList", "Aspects", 10);
            if (list == null) return out;
            int n = ((Number) LegacyAccess.invoke(list, "tagCount")).intValue();
            for (int i = 0; i < n; i++) {
                Object entry = LegacyAccess.invoke(list, "getCompoundTagAt", i);
                Object key = LegacyAccess.invoke(entry, "getString", "key");
                if (!(key instanceof String k) || k.isBlank()) continue;
                int amount = 1;
                try {
                    amount = ((Number) LegacyAccess.invoke(entry, "getInteger", "amount")).intValue();
                } catch (Throwable ignored) {
                    // Amount absent: single unit.
                }
                out.add(new Tc4AspectAmount(k, Math.max(1, amount)));
            }
        } catch (Throwable t) {
            LOG.debug("TC4 Aspects list read failed: {}", t.toString());
        }
        return out;
    }

    /** TC6: aspect amounts from a legacy stack's NBT (AspectList compound or aspect tag). */
    static List<Tc6.AspectAmount> tc6AspectAmounts(Object legacyStack) {
        try {
            Object tag = LegacyAccess.invoke(legacyStack, "getTagCompound");
            if (tag == null) return List.of();
            Class<?> listCls = Tc6.cls("thaumcraft.api.aspects.AspectList");
            Object list = listCls.getDeclaredConstructor().newInstance();
            LegacyAccess.invoke(list, "readFromNBT", tag);
            List<Tc6.AspectAmount> amounts = Tc6.aspectAmounts(list);
            if (!amounts.isEmpty()) return amounts;
            Object aspect = LegacyAccess.invoke(tag, "getString", "aspect");
            if (aspect instanceof String s && !s.isBlank()) {
                return List.of(new Tc6.AspectAmount(s.toLowerCase(java.util.Locale.ROOT), PHIAL_AMOUNT));
            }
        } catch (Throwable t) {
            LOG.debug("TC6 essentia item aspect read failed: {}", t.toString());
        }
        return List.of();
    }

    /** Whether a TC4 legacy stack carries any aspect data (string tag or Aspects list). */
    static boolean tc4HasAspectData(legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy) {
        return tc4AspectTag(legacy) != null || !tc4AspectAmounts(legacy).isEmpty();
    }

    /** Logs (once per kind+detail) that a legacy essentia stack is preserved unconverted. */
    private static void logPreserved(String kind, String detail) {
        Mappings.logOnce("essentiaPreserve:" + kind + ":" + detail,
                "Legacy {} preserved unconverted ({}); essentia not discarded", kind, detail);
    }

    /**
     * Thaumaturge phial stack for a TC4 phial legacy stack, or null when no aspect
     * resolves. The plain string tag is read first (established bridge behaviour, amount
     * {@link #PHIAL_AMOUNT}); only when it yields no holder is the NBT {@code Aspects}
     * list read, using its first entry and that entry's amount. A stack with multiple
     * aspects, conflicting string/list aspects, or an aspect that does not resolve
     * returns null and is preserved by the caller (see class doc); it is never turned
     * into an empty phial.
     */
    static ItemStack tc4Phial(legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy,
                              Registry<IAspect> registry, int count) {
        String tag = tc4AspectTag(legacy);
        List<Tc4AspectAmount> amounts = tc4AspectAmounts(legacy);
        if (amounts.size() > 1) {
            logPreserved("TC4 phial", "multiple aspects " + amounts);
            return null;
        }
        Holder<IAspect> holder = tag == null ? null : Mappings.holder(registry, tag);
        int amount = PHIAL_AMOUNT;
        if (holder != null && amounts.size() == 1
                && !java.util.Objects.equals(Mappings.aspectId(tag), Mappings.aspectId(amounts.get(0).tag()))) {
            logPreserved("TC4 phial", "conflicting aspects string=" + tag + " list=" + amounts);
            return null;
        }
        if (holder == null) {
            if (amounts.isEmpty()) {
                if (tag != null) logPreserved("TC4 phial", "unresolved aspect=" + tag + " amount=" + PHIAL_AMOUNT);
                return null;
            }
            holder = Mappings.holder(registry, amounts.get(0).tag());
            if (holder == null) {
                logPreserved("TC4 phial", "unresolved aspects=" + amounts
                        + (tag == null ? "" : " string=" + tag));
                return null;
            }
            amount = Math.max(1, amounts.get(0).amount());
        }
        ItemStack phial = PhialItem.makeFilled(holder, amount);
        phial.setCount(Math.max(1, count));
        return phial;
    }

    /**
     * Thaumaturge crystal stack for a TC4 crystal legacy stack, or null when no aspect
     * resolves. Same string-first / {@code Aspects}-list fallback order as
     * {@link #tc4Phial}; a crystal carries one aspect per stack unit, so the stack count
     * is preserved and the list amount is not multiplied in.
     */
    static ItemStack tc4Crystal(legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy,
                                Registry<IAspect> registry, int count) {
        String tag = tc4AspectTag(legacy);
        List<Tc4AspectAmount> amounts = tc4AspectAmounts(legacy);
        if (amounts.size() > 1) {
            logPreserved("TC4 crystal", "multiple aspects " + amounts);
            return null;
        }
        Holder<IAspect> holder = tag == null ? null : Mappings.holder(registry, tag);
        if (holder != null && amounts.size() == 1
                && !java.util.Objects.equals(Mappings.aspectId(tag), Mappings.aspectId(amounts.get(0).tag()))) {
            logPreserved("TC4 crystal", "conflicting aspects string=" + tag + " list=" + amounts);
            return null;
        }
        if (holder == null) {
            if (amounts.isEmpty()) {
                if (tag != null) logPreserved("TC4 crystal", "unresolved aspect=" + tag + " amount=1");
                return null;
            }
            holder = Mappings.holder(registry, amounts.get(0).tag());
            if (holder == null) {
                logPreserved("TC4 crystal", "unresolved aspects=" + amounts
                        + (tag == null ? "" : " string=" + tag));
                return null;
            }
        }
        return EssentiaCrystalAccess.create(holder, Math.max(1, count));
    }

    /** Thaumaturge phial stack for a TC6 phial legacy stack. */
    static ItemStack tc6Phial(Object legacyStack, Registry<IAspect> registry, int count) {
        List<Tc6.AspectAmount> amounts = tc6AspectAmounts(legacyStack);
        if (amounts.isEmpty()) return null;
        if (amounts.size() > 1) {
            logPreserved("TC6 phial", "multiple aspects " + amounts);
            return null;
        }
        Tc6.AspectAmount first = amounts.get(0);
        Holder<IAspect> holder = holder6(registry, first.tag());
        if (holder == null) {
            logPreserved("TC6 phial", "unresolved aspect=" + first.tag() + " amount=" + first.amount());
            return null;
        }
        ItemStack phial = PhialItem.makeFilled(holder, Math.max(1, first.amount()));
        phial.setCount(Math.max(1, count));
        return phial;
    }

    /** Thaumaturge crystal stack for a TC6 crystal legacy stack. */
    static ItemStack tc6Crystal(Object legacyStack, Registry<IAspect> registry, int count) {
        List<Tc6.AspectAmount> amounts = tc6AspectAmounts(legacyStack);
        if (amounts.isEmpty()) return null;
        if (amounts.size() > 1) {
            logPreserved("TC6 crystal", "multiple aspects " + amounts);
            return null;
        }
        Holder<IAspect> holder = holder6(registry, amounts.get(0).tag());
        if (holder == null) {
            logPreserved("TC6 crystal", "unresolved aspect=" + amounts.get(0).tag()
                    + " amount=" + amounts.get(0).amount());
            return null;
        }
        return EssentiaCrystalAccess.create(holder, Math.max(1, count));
    }

    static Holder<IAspect> holder6(Registry<IAspect> registry, String tag) {
        ResourceLocation id = Mappings6.aspectId6(tag);
        if (id == null || registry == null) return null;
        return registry.getHolder(ResourceKey.create(IAspect.REGISTRY_KEY, id)).orElse(null);
    }

    static boolean isPhial(ResourceLocation id) {
        return id != null && id.toString().equals("thaumaturge:phial");
    }

    static boolean isCrystal(ResourceLocation id) {
        return id != null && id.toString().equals("thaumaturge:essentia_crystal");
    }

    /** Result-JSON components for a TC4 phial/crystal output, or null when aspect-free. */
    static java.util.Map<String, Object> tc4ResultComponents(
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack legacy, ResourceLocation mappedId) {
        String tag = tc4AspectTag(legacy);
        List<Tc4AspectAmount> amounts = tc4AspectAmounts(legacy);
        // Multiple/conflicting aspects cannot be expressed as a single-aspect result;
        // returning null lets the caller fall back to preserving the legacy NBT.
        if (amounts.size() > 1) {
            logPreserved("TC4 result", "multiple aspects " + amounts);
            return null;
        }
        ResourceLocation aspectId = tag == null ? null : Mappings.aspectId(tag);
        int amount = PHIAL_AMOUNT;
        if (aspectId != null && amounts.size() == 1
                && !aspectId.equals(Mappings.aspectId(amounts.get(0).tag()))) {
            logPreserved("TC4 result", "conflicting aspects string=" + tag + " list=" + amounts);
            return null;
        }
        if (aspectId == null) {
            if (amounts.isEmpty()) return null;
            aspectId = Mappings.aspectId(amounts.get(0).tag());
            if (aspectId == null) return null;
            amount = Math.max(1, amounts.get(0).amount());
        }
        if (isPhial(mappedId)) {
            return Json.obj("thaumaturge:aspects",
                    List.of(Json.obj("aspect", aspectId.toString(), "amount", amount)));
        }
        if (isCrystal(mappedId)) {
            return Json.obj("thaumaturge:crystal_aspect",
                    Json.obj("aspect", aspectId.toString(), "amount", 1));
        }
        return null;
    }

    /** Result-JSON components for a TC6 phial/crystal output, or null when aspect-free. */
    static java.util.Map<String, Object> tc6ResultComponents(Object legacyStack, ResourceLocation mappedId) {
        List<Tc6.AspectAmount> amounts = tc6AspectAmounts(legacyStack);
        if (amounts.isEmpty()) return null;
        if (amounts.size() > 1) {
            logPreserved("TC6 result", "multiple aspects " + amounts);
            return null;
        }
        Tc6.AspectAmount first = amounts.get(0);
        ResourceLocation aspectId = Mappings6.aspectId6(first.tag());
        if (aspectId == null) return null;
        if (isPhial(mappedId)) {
            return Json.obj("thaumaturge:aspects",
                    List.of(Json.obj("aspect", aspectId.toString(), "amount", Math.max(1, first.amount()))));
        }
        if (isCrystal(mappedId)) {
            return Json.obj("thaumaturge:crystal_aspect",
                    Json.obj("aspect", aspectId.toString(), "amount", 1));
        }
        return null;
    }

    /**
     * Converts legacy phial/crystal stacks in a player's inventory to their Thaumaturge
     * equivalents with aspects preserved. Returns the number converted.
     */
    static int convertInventory(net.minecraft.server.level.ServerPlayer player) {
        Registry<IAspect> registry = player.level().registryAccess().registry(IAspect.REGISTRY_KEY).orElse(null);
        if (registry == null) return 0;
        int converted = 0;
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (id == null) continue;
            ItemStack replacement = null;
            String path = id.getPath();
            if (id.getNamespace().equals(Mappings.tc4Namespace())
                    && (path.equals("itemessence") || path.startsWith("itemessence_"))) {
                var legacy = Mappings.legacyStack(stack);
                replacement = legacy == null ? null : tc4Phial(legacy, registry, stack.getCount());
                if (replacement == null && (legacy == null || !tc4HasAspectData(legacy))) {
                    // Genuinely empty legacy phial: convert to an empty Thaumaturge phial.
                    // With aspect data present, tc4Phial already logged why; preserve the
                    // legacy stack instead of discarding its essentia.
                    replacement = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("thaumaturge:phial")), stack.getCount());
                }
            } else if (id.getNamespace().equals(Mappings.tc4Namespace())
                    && (path.equals("itemcrystalessence") || path.startsWith("itemcrystalessence_"))) {
                var legacy = Mappings.legacyStack(stack);
                replacement = legacy == null ? null : tc4Crystal(legacy, registry, stack.getCount());
            } else if (Harvester6.model != null && id.toString().equals("thaumcraft:phial")) {
                Object legacy = org.kylepitcock.legacyconnector.api.LegacyItems.toLegacy(
                        stack, org.kylepitcock.legacyconnector.api.LegacyVersion.V1_12_2);
                replacement = legacy == null ? null : tc6Phial(legacy, registry, stack.getCount());
                if (replacement == null && (legacy == null || tc6AspectAmounts(legacy).isEmpty())) {
                    replacement = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("thaumaturge:phial")), stack.getCount());
                }
            } else if (Harvester6.model != null && id.toString().equals("thaumcraft:crystal_essence")) {
                Object legacy = org.kylepitcock.legacyconnector.api.LegacyItems.toLegacy(
                        stack, org.kylepitcock.legacyconnector.api.LegacyVersion.V1_12_2);
                replacement = legacy == null ? null : tc6Crystal(legacy, registry, stack.getCount());
            }
            if (replacement != null && !replacement.isEmpty()) {
                inventory.setItem(i, replacement);
                converted++;
            }
        }
        return converted;
    }
}
