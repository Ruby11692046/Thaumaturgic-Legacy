package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.spell.CastStyle;
import com.leclowndu93150.thaumaturge.api.spell.Spell;
import com.leclowndu93150.thaumaturge.api.spell.SpellNode;
import com.leclowndu93150.thaumaturge.api.spell.Spells;
import com.leclowndu93150.thaumaturge.api.spell.part.SpellPart;
import com.leclowndu93150.thaumaturge.content.spell.item.FocusItem;
import com.leclowndu93150.thaumaturge.registry.TTDataComponents;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.kylepitcock.legacyconnector.api.LegacyItems;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wand foci: legacy TC4 focus items (core + addon) become bridge focus items carrying a
 * Thaumaturge {@link Spell} composed from bridge spell parts, so they socket into
 * Thaumaturge wands, pay vis through the native caster path and cast through the native
 * spell engine. Custom legacy effects run through Thaumaturge's scripted-effect event
 * (see {@link FocusEffects}). TC6 blank foci keep mapping onto Thaumaturge's blank foci,
 * with their stored spell packages converted to spells; TA's ancient focus becomes a
 * bridge focus carrying its converted package.
 *
 * <p>Bridge spell parts mirror the native behaviours but gate on the converted legacy
 * research entries, so a player who researched the legacy focus can cast it without also
 * needing Thaumaturge's native focus-part research.
 */
public final class Foci {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    /** One legacy focus definition: spell composition over bridge parts. */
    private record FocusDef(String legacyClass, String bridgePath, String delivery, String effect,
                            Map<String, Integer> deliverySettings, Map<String, Integer> effectSettings,
                            boolean channeled, String aspect, String fallbackResearch) {}

    private static final Map<String, FocusDef> DEFS = new LinkedHashMap<>();

    /**
     * Focus bridge path -> real legacy layer0 texture (plural items/), for
     * foci whose icon-derived name loses the underscore (the legacy item
     * never calls setTextureName, so LC's placeholder icon name is the
     * unlocalized-name tail, e.g. focusAnimation -> item/focusanimation,
     * while the jar texture is textures/items/focus_animation.png).
     * Thaumic Horizons' compound focus reuses the containment icon in the
     * original registerIcons, so it maps to focus_containment (there is no
     * focus_compound.png in the TH jar).
     */
    private static final Map<String, String> CORE_FOCUS_MODEL_TEXTURES = Map.ofEntries(
            Map.entry("focus_fire", "thaumcraft:items/focus_fire"),
            Map.entry("focus_shock", "thaumcraft:items/focus_shock"),
            Map.entry("focus_frost", "thaumcraft:items/focus_frost"),
            Map.entry("focus_excavation", "thaumcraft:items/focus_excavation"),
            Map.entry("focus_equal_trade", "thaumcraft:items/focus_trade"),
            Map.entry("focus_warding", "thaumcraft:items/focus_warding"),
            Map.entry("focus_portable_hole", "thaumcraft:items/focus_portablehole"),
            Map.entry("focus_pech_curse", "thaumcraft:items/focus_pech"),
            Map.entry("focus_hellbat", "thaumcraft:items/focus_hellbat"),
            Map.entry("focus_primal", "thaumcraft:items/focus_primal"),
            Map.entry("focus_animation", "thaumichorizons:items/focus_animation"),
            Map.entry("focus_compound", "thaumichorizons:items/focus_containment"),
            Map.entry("focus_containment", "thaumichorizons:items/focus_containment"),
            Map.entry("focus_disintegration", "thaumichorizons:items/focus_disintegration"),
            Map.entry("focus_illumination", "thaumichorizons:items/focus_illumination"),
            Map.entry("focus_liquefaction", "thaumichorizons:items/focus_liquefaction"));

    private static void def(String legacyClass, String path, String delivery, String effect,
                            Map<String, Integer> dSet, Map<String, Integer> eSet,
                            boolean channeled, String aspect, String research) {
        DEFS.put(legacyClass, new FocusDef(legacyClass, path, delivery, effect, dSet, eSet,
                channeled, aspect, research));
    }

    static {
        // TC4 core foci: original-code delegation (Tc4FocusCaster). Delivery is
        // self_tc4 (a complexity-0 self delivery, see DELIVERIES) because the
        // original focus code does its own targeting and charges its own
        // getVisCost; any native spell complexity would be charged by
        // Thaumaturge before the scripted effect runs, double-charging vis
        // (measured session31: native -41/-40/-13/-26 centivis landed before
        // scripted entry, on top of the original cost). The scripted effect
        // key carries the bridge path. Channeled matches the original
        // hold-to-cast foci (Fire/Frost/Excavation/Shock).
        def("ItemFocusFire", "focus_fire", "self_tc4", "scripted:tc4_focus_fire", Map.of(), Map.of(), true, "ignis", "FOCUSFIRE");
        def("ItemFocusShock", "focus_shock", "self_tc4", "scripted:tc4_focus_shock", Map.of(), Map.of(), true, "aer", "FOCUSSHOCK");
        def("ItemFocusFrost", "focus_frost", "self_tc4", "scripted:tc4_focus_frost", Map.of(), Map.of(), true, "gelum", "FOCUSFROST");
        def("ItemFocusExcavation", "focus_excavation", "self_tc4", "scripted:tc4_focus_excavation", Map.of(), Map.of(), true, "perditio", "FOCUSEXCAVATION");
        def("ItemFocusTrade", "focus_equal_trade", "self_tc4", "scripted:tc4_focus_equal_trade", Map.of(), Map.of(), false, "permutatio", "FOCUSTRADE");
        def("ItemFocusWarding", "focus_warding", "self_tc4", "scripted:tc4_focus_warding", Map.of(), Map.of(), false, "ordo", "FOCUSWARDING");
        def("ItemFocusPortableHole", "focus_portable_hole", "self_tc4", "scripted:tc4_focus_portable_hole", Map.of(), Map.of(), false, "alienis", "FOCUSPORTABLEHOLE");
        def("ItemFocusPech", "focus_pech_curse", "self_tc4", "scripted:tc4_focus_pech_curse", Map.of(), Map.of(), false, "mortuus", "FOCUSPECH");
        def("ItemFocusHellbat", "focus_hellbat", "self_tc4", "scripted:tc4_focus_hellbat", Map.of(), Map.of(), false, "bestia", "FOCUSHELLBAT");
        def("ItemFocusPrimal", "focus_primal", "self_tc4", "scripted:tc4_focus_primal", Map.of(), Map.of(), false, "praecantatio", "FOCUSPRIMAL");
        // Thaumic Tinkerer
        def("ItemFocusDislocation", "focus_dislocation", "touch", "scripted:dislocation", Map.of(), Map.of(), false, "permutatio", null);
        def("ItemFocusEnderChest", "focus_ender_chest", "self", "scripted:ender_chest", Map.of(), Map.of(), false, "alienis", null);
        def("ItemFocusTelekinesis", "focus_telekinesis", "beam", "scripted:telekinesis", Map.of(), Map.of(), false, "motus", null);
        def("ItemFocusSmelt", "focus_smelt", "touch", "scripted:smelt", Map.of(), Map.of(), false, "ignis", null);
        def("ItemFocusHeal", "focus_heal", "self", "heal", Map.of(), Map.of("power", 3), false, "victus", null);
        def("ItemFocusDeflect", "focus_deflect", "self", "scripted:deflect", Map.of(), Map.of(), false, "praemunio", null);
        def("ItemFocusFlight", "focus_flight", "self", "scripted:flight", Map.of(), Map.of(), false, "volatus", null);
        def("ItemFocusShadowbeam", "focus_shadowbeam", "beam", "flux", Map.of(), Map.of("power", 3), true, "vitium", null);
        def("ItemFocusXPDrain", "focus_xp_drain", "beam", "scripted:xp_drain", Map.of(), Map.of(), false, "cognitio", null);
        def("ItemFocusRecall", "focus_recall", "self", "scripted:recall", Map.of(), Map.of(), false, "alienis", null);
        // Forbidden Magic
        // Blink teleports the caster to the ray landing: it needs a ray
        // delivery. With self delivery the target is the caster's own
        // position and the blink is a no-op (measured 2026-12-11).
        def("ItemFocusBlink", "focus_blink", "blinkray", "blink", Map.of(), Map.of(), false, "alienis", null);
        // Tainted Magic
        def("ItemFocusDarkMatter", "focus_dark_matter", "projectile", "flux", Map.of(), Map.of("power", 3), false, "vitium", null);
        def("ItemFocusLumos", "focus_lumos", "projectile", "scripted:light", Map.of(), Map.of(), false, "lux", null);
        def("ItemFocusMageMace", "focus_mage_mace", "touch", "earth", Map.of(), Map.of("power", 3), false, "terra", null);
        def("ItemFocusShockwave", "focus_shockwave", "aura", "air", Map.of(), Map.of("power", 3), false, "aer", null);
        def("ItemFocusTaintSwarm", "focus_taint_swarm", "spellbat", "flux", Map.of(), Map.of("power", 2), false, "vitium", null);
        def("ItemFocusVisShard", "focus_vis_shard", "projectile", "air", Map.of(), Map.of("power", 2), false, "potentia", null);
        // Thaumic Horizons
        def("ItemFocusAnimation", "focus_animation", "touch", "scripted:unimplemented", Map.of(), Map.of(), false, "motus", null);
        def("ItemFocusCompound", "focus_compound", "self", "scripted:unimplemented", Map.of(), Map.of(), false, "praecantatio", null);
        def("ItemFocusContainment", "focus_containment", "touch", "scripted:containment", Map.of(), Map.of(), false, "vinculum", null);
        def("ItemFocusDisintegration", "focus_disintegration", "beam", "break", Map.of(), Map.of("power", 5), true, "perditio", null);
        def("ItemFocusIllumination", "focus_illumination", "touch", "scripted:light", Map.of(), Map.of(), false, "lux", null);
        def("ItemFocusLiquefaction", "focus_liquefaction", "touch", "scripted:liquefaction", Map.of(), Map.of(), false, "alkimia", null);
        // Automagy
        def("ItemFocusCrafting", "focus_crafting", "self", "scripted:crafting", Map.of(), Map.of(), false, "fabrico", "FOCUSCRAFTING");
        // Gadomancy (WIP focus: randomizes the targeted block)
        def("ItemTransformationFocus", "focus_transformation", "touch", "scripted:transformation", Map.of(), Map.of(), false, "permutatio", null);
    }

    /** Delivery part templates: behaviour JSON + settings copied from the native parts. */
    private record DeliveryDef(String behaviourJson, List<Object> settings, int complexity, float power, String aspect) {}

    private static final Map<String, DeliveryDef> DELIVERIES = Map.of(
            "touch", new DeliveryDef("{\"type\":\"thaumaturge:ray\",\"linger\":1,\"range\":3.0,\"reach\":true,\"visual\":\"flash\",\"width\":0.0}",
                    List.of(), 2, 1.0f, "aversio"),
            "bolt", new DeliveryDef("{\"type\":\"thaumaturge:ray\",\"linger\":1}",
                    List.of(), 5, 1.0f, "potentia"),
            "blinkray", new DeliveryDef("{\"type\":\"thaumaturge:ray\",\"linger\":1,\"range\":8.0,\"visual\":\"flash\",\"width\":0.0}",
                    List.of(), 5, 1.0f, "alienis"),
            "beam", new DeliveryDef("{\"type\":\"thaumaturge:ray\",\"visual\":\"beam\",\"width\":0.0}",
                    List.of(setting("range", 12, 8, 24, 1.0)), 6, 1.0f, "lux"),
            "spray", new DeliveryDef("{\"type\":\"thaumaturge:spray\"}",
                    List.of(setting("range", 4, 3, 6, 1.0)), 5, 0.6f, "aer"),
            "projectile", new DeliveryDef("{\"type\":\"thaumaturge:projectile\",\"speed\":0.33}",
                    List.of(setting("speed", 2, 1, 5, 0.5)), 4, 1.0f, "motus"),
            "aura", new DeliveryDef("{\"type\":\"thaumaturge:aura\"}",
                    List.of(setting("radius", 3, 2, 6, 1.5)), 5, 0.7f, "auram"),
            "self", new DeliveryDef("{\"type\":\"thaumaturge:self\"}",
                    List.of(), 1, 1.0f, "humanus"),
            // Complexity 0: TC4 core foci charge the original getVisCost in
            // Tc4FocusCaster, so the native spell must cost nothing (see the
            // core defs above). NOT hidden: Thaumaturge's SpellAnalyzer
            // raises a fatal hidden_part problem ("%s cannot be inscribed")
            // for any hidden part other than ORIGIN (session34), so hiding
            // it to avoid duplicating the native self delivery in the
            // palette makes every TC4 core focus uncastable. It therefore
            // shows in the palette as a second self delivery unless hidden
            // there (PartPaletteLegacySelfMixin); its lang name is plain
            // "Self" like the native part (see contributeParts).
            "self_tc4", new DeliveryDef("{\"type\":\"thaumaturge:self\"}",
                    List.of(), 0, 1.0f, "humanus"),
            "spellbat", new DeliveryDef("{\"type\":\"thaumaturge:spellbat\"}",
                    List.of(setting("target", 0, 0, 1, 1.0)), 8, 1.0f, "bestia"));

    /** Native-effect templates: behaviour JSON + settings copied from the native parts. */
    private record EffectDef(String behaviourJson, List<Object> settings, int complexity) {}

    private static final Map<String, EffectDef> EFFECTS = Map.ofEntries(
            Map.entry("fire", new EffectDef("{\"type\":\"thaumaturge:aspect_strike\",\"default_duration\":1.0}",
                    List.of(setting("power", 1, 1, 5, 2.0), setting("duration", 1, 0, 5, 1.0)), 2)),
            Map.entry("frost", new EffectDef("{\"type\":\"thaumaturge:aspect_strike\"}",
                    List.of(setting("power", 1, 1, 5, 2.0), setting("duration", 2, 2, 10, 1.0)), 2)),
            Map.entry("air", new EffectDef("{\"type\":\"thaumaturge:aspect_strike\"}",
                    List.of(setting("power", 1, 1, 5, 2.0)), 2)),
            Map.entry("earth", new EffectDef("{\"type\":\"thaumaturge:aspect_strike\"}",
                    List.of(setting("power", 1, 1, 5, 2.0)), 3)),
            Map.entry("flux", new EffectDef("{\"type\":\"thaumaturge:aspect_strike\"}",
                    List.of(setting("power", 1, 1, 5, 2.0)), 3)),
            Map.entry("curse", new EffectDef("{\"type\":\"thaumaturge:aspect_strike\"}",
                    List.of(setting("power", 1, 1, 5, 2.0), setting("duration", 3, 1, 10, 1.0)), 4)),
            Map.entry("heal", new EffectDef("{\"type\":\"thaumaturge:aspect_strike\"}",
                    List.of(setting("power", 1, 1, 5, 2.0)), 3)),
            Map.entry("break", new EffectDef("{\"type\":\"thaumaturge:break\"}",
                    List.of(setting("power", 1, 1, 5, 2.0)), 3)),
            Map.entry("exchange", new EffectDef("{\"type\":\"thaumaturge:exchange\"}", List.of(), 5)),
            Map.entry("ward", new EffectDef("{\"type\":\"thaumaturge:ward\"}", List.of(), 4)),
            Map.entry("rift", new EffectDef("{\"type\":\"thaumaturge:rift\"}",
                    List.of(setting("depth", 8, 8, 32, 1.0), setting("duration", 4, 2, 10, 1.0)), 3)),
            Map.entry("primal", new EffectDef("{\"type\":\"thaumaturge:primal\"}",
                    List.of(setting("power", 1, 1, 5, 2.0)), 20)),
            Map.entry("hellbat", new EffectDef("{\"type\":\"thaumaturge:hellbat\"}",
                    List.of(setting("bats", 1, 1, 3, 2.0)), 8)),
            Map.entry("blink", new EffectDef("{\"type\":\"thaumaturge:blink\"}", List.of(), 7)),
            Map.entry("water", new EffectDef("{\"type\":\"thaumaturge:aspect_strike\"}",
                    List.of(setting("power", 1, 1, 5, 2.0), setting("duration", 2, 0, 10, 1.0)), 3)));

    private static Object setting(String key, int def, int min, int max, double complexity) {
        return Json.obj("key", key, "default", def, "min", min, "max", max, "complexity", complexity);
    }

    /** Legacy modern item id -> bridge focus item id. */
    static final Map<ResourceLocation, ResourceLocation> FOCUS_MAP = new HashMap<>();
    /** Bridge focus item id -> definition. */
    static final Map<ResourceLocation, FocusDef> REGISTERED = new LinkedHashMap<>();
    /** Legacy modern item id -> research key of the recipe producing it. */
    private static final Map<ResourceLocation, String> RESEARCH_BY_ITEM = new HashMap<>();
    /** Legacy modern item id -> legacy texture id (validated), for models/icons. */
    private static final Map<ResourceLocation, String> TEXTURE_BY_ITEM = new HashMap<>();
    /** Legacy modern item id -> legacy lang key for the item name. */
    private static final Map<ResourceLocation, String> LANG_BY_ITEM = new HashMap<>();

    private Foci() {}

    // ---------------------------------------------------------------- registration

    /** Registers bridge focus items for every discovered TC4-side legacy focus item. */
    static void registerTc4() {
        buildResearchMap();
        int registered = 0;
        // Snapshot first: registering bridge focus items mutates the item registry.
        List<Map.Entry<ResourceKey<Item>, Item>> snapshot = new ArrayList<>(BuiltInRegistries.ITEM.entrySet());
        for (Map.Entry<ResourceKey<Item>, Item> entry : snapshot) {
            ResourceLocation id = entry.getKey().location();
            String legacyClass;
            try {
                legacyClass = legacyFocusClass(entry.getValue(), id);
            } catch (Throwable t) {
                LOG.warn("Focus discovery failed for {}: {}", id, t.toString());
                continue;
            }
            if (legacyClass == null) continue;
            FocusDef def = DEFS.get(legacyClass);
            if (def == null) {
                def = new FocusDef(legacyClass, "focus_" + Mappings.snake(legacyClass.replace("ItemFocus", "")),
                        "bolt", "air", Map.of(), Map.of("power", 2), false, "potentia", null);
                LOG.warn("Unmapped legacy focus class {} ({}); registered with a generic bolt/air spell",
                        legacyClass, id);
            }
            ResourceLocation bridgeId = ResourceLocation.fromNamespaceAndPath(Mappings.NS, def.bridgePath());
            if (!REGISTERED.containsKey(bridgeId)) {
                registerFocusItem(bridgeId, def, spellFor(Mappings.NS, def));
                REGISTERED.put(bridgeId, def);
                registered++;
            }
            FOCUS_MAP.put(id, bridgeId);
            TEXTURE_BY_ITEM.put(id, legacyTexture(entry.getValue(), id));
            LANG_BY_ITEM.put(id, legacyLangKey(entry.getValue()));
        }
        LOG.info("Wand foci: {} bridge focus items registered for {} legacy focus items",
                registered, FOCUS_MAP.size());
    }

    /** Registers the TC6-side bridge focus (TA ancient focus) when present. */
    static void registerTc6() {
        ResourceLocation ancient = ResourceLocation.parse("thaumicaugmentation:focus_ancient");
        var item = BuiltInRegistries.ITEM.getOptional(ancient);
        if (item.isEmpty()) return;
        FocusDef def = new FocusDef("ItemFocusAncient", "focus_ancient", "projectile", "primal",
                Map.of(), Map.of("power", 3), false, "praecantatio", null);
        ResourceLocation bridgeId = ResourceLocation.fromNamespaceAndPath(Mappings6.NS6, def.bridgePath());
        Spell spell = ancientSpell(item.get());
        registerFocusItem(bridgeId, def, spell != null ? spell : spellFor(Mappings6.NS6, def));
        REGISTERED.put(bridgeId, def);
        FOCUS_MAP.put(ancient, bridgeId);
        TEXTURE_BY_ITEM.put(ancient, "thaumicaugmentation:textures/item/focus_ancient.png");
        LANG_BY_ITEM.put(ancient, "item.thaumicaugmentation.focus_ancient.name");
        LOG.info("Wand foci: TA ancient focus registered as {}", bridgeId);
    }

    private static void registerFocusItem(ResourceLocation id, FocusDef def, Spell spell) {
        Item.Properties properties = new Item.Properties().stacksTo(1);
        if (spell != null) properties = properties.component(TTDataComponents.SPELL.get(), spell);
        Registry.register(BuiltInRegistries.ITEM, id, new FocusItem(properties));
    }

    /** Legacy focus class simple name for an item, or null when it is not a TC4 wand focus. */
    private static String legacyFocusClass(Item item, ResourceLocation id) {
        if (id.getPath().contains("pouch") || id.getPath().contains("crystal")) return null;
        try {
            Object legacy = LegacyItems.toLegacy(new ItemStack(item), LegacyVersion.V1_7_10);
            if (legacy == null) return null;
            Object legacyItem = LegacyAccess.invoke(legacy, "getItem");
            if (legacyItem == null) return null;
            if (!LegacyAccess.isInstance(legacyItem, "thaumcraft.api.wands.ItemFocusBasic")) return null;
            return legacyItem.getClass().getSimpleName();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String legacyLangKey(Item item) {
        try {
            Object legacy = LegacyItems.toLegacy(new ItemStack(item), LegacyVersion.V1_7_10);
            Object legacyItem = legacy == null ? null : LegacyAccess.invoke(legacy, "getItem");
            Object name = legacyItem == null ? null : LegacyAccess.invoke(legacyItem, "getUnlocalizedName");
            if (name instanceof String s && !s.isBlank()) return s + ".name";
        } catch (Throwable ignored) {
            // fall through to the modern description id
        }
        return item.getDescriptionId();
    }

    private static String legacyTexture(Item item, ResourceLocation id) {
        String ns = id.getNamespace().equals(Mappings.tc4Namespace()) ? "thaumcraft" : id.getNamespace();
        String candidate = null;
        try {
            Object legacy = LegacyItems.toLegacy(new ItemStack(item), LegacyVersion.V1_7_10);
            Object legacyItem = legacy == null ? null : LegacyAccess.invoke(legacy, "getItem");
            Object icon = legacyItem == null ? null : LegacyAccess.invoke(legacyItem, "getIconString");
            if (icon instanceof String s && !s.isBlank()) {
                String path = s.contains(":") ? s.substring(s.indexOf(':') + 1) : s;
                // LC synthesizes placeholder icon names like MISSING_ICON_ITEM_4483_focusDislocation;
                // the trailing segment is the original icon name (LC serves textures lowercased).
                if (path.startsWith("MISSING_ICON")) {
                    String tail = path.substring(path.lastIndexOf('_') + 1);
                    if (!tail.equals("null") && !tail.isBlank()) path = tail;
                    else path = null;
                }
                if (path != null) {
                    String file = path.toLowerCase(java.util.Locale.ROOT);
                    // getIconString yields camelCase names (focusShock) but the
                    // original TC4 files are snake_case (focus_shock.png; verified
                    // against Thaumcraft-1.7.10-4.2.3.5.jar assets). Lowercasing
                    // alone produced focusshock -> missing texture for every core
                    // focus (measured 2026-12-22). Point at the original files.
                    if (ns.equals("thaumcraft")) {
                        file = switch (file) {
                            case "focusfire" -> "focus_fire";
                            case "focusshock" -> "focus_shock";
                            case "focusfrost" -> "focus_frost";
                            case "focusexcavation" -> "focus_excavation";
                            case "focustrade" -> "focus_trade";
                            case "focuswarding" -> "focus_warding";
                            case "focusportablehole" -> "focus_portablehole";
                            case "focuspech" -> "focus_pech";
                            case "focushellbat" -> "focus_hellbat";
                            case "focusprimal" -> "focus_primal";
                            case "focusreversal" -> "focus_reversal";
                            default -> file;
                        };
                    }
                    candidate = ns + ":textures/items/" + file + ".png";
                }
            }
        } catch (Throwable ignored) {
            // fall through to the id-derived candidate
        }
        if (candidate == null) candidate = ns + ":textures/items/" + id.getPath() + ".png";
        // An invalid resource location in a spell part crashes registry loading; never emit one.
        return ResourceLocation.tryParse(candidate) != null ? candidate : "thaumaturge:textures/foci/sprite.png";
    }

    private static void buildResearchMap() {
        if (Harvester.model == null) return;
        for (Tc4.RecipeDto recipe : Harvester.model.recipes) {
            legacyconnector.v1_7_10.net.minecraft.item.ItemStack output = recipeOutput(recipe);
            if (output == null || recipe.research() == null) continue;
            ResourceLocation id = Mappings.modernItemId(output);
            if (id != null) RESEARCH_BY_ITEM.putIfAbsent(id, recipe.research());
        }
    }

    private static legacyconnector.v1_7_10.net.minecraft.item.ItemStack recipeOutput(Tc4.RecipeDto recipe) {
        if (recipe instanceof Tc4.ShapedDto shaped) return shaped.output();
        if (recipe instanceof Tc4.ShapelessDto shapeless) return shapeless.output();
        if (recipe instanceof Tc4.CrucibleDto crucible) return crucible.output();
        if (recipe instanceof Tc4.InfusionDto infusion
                && infusion.output() instanceof legacyconnector.v1_7_10.net.minecraft.item.ItemStack stack) {
            return stack;
        }
        return null;
    }

    // ---------------------------------------------------------------- spells

    private static ResourceKey<SpellPart> partKey(String ns, String path) {
        return ResourceKey.create(SpellPart.REGISTRY_KEY, ResourceLocation.fromNamespaceAndPath(ns, path));
    }

    static Spell spellFor(String ns, FocusDef def) {
        SpellNode delivery = SpellNode.of(partKey(ns, "legacy_" + def.delivery()));
        for (Map.Entry<String, Integer> e : def.deliverySettings().entrySet()) {
            delivery = delivery.withSetting(e.getKey(), e.getValue());
        }
        SpellNode effect = SpellNode.of(partKey(ns, def.bridgePath()));
        for (Map.Entry<String, Integer> e : def.effectSettings().entrySet()) {
            effect = effect.withSetting(e.getKey(), e.getValue());
        }
        SpellNode root = SpellNode.of(Spell.ORIGIN).withChildren(List.of(delivery.withChildren(List.of(effect))));
        return new Spell(def.channeled() ? CastStyle.CHANNELED : CastStyle.INSTANT, root);
    }

    /** Spell decoded from the TA ancient focus's own default package, or null. */
    private static Spell ancientSpell(Item item) {
        try {
            Object legacy = LegacyItems.toLegacy(new ItemStack(item), LegacyVersion.V1_12_2);
            if (legacy == null) return null;
            Class<?> itemFocus = Tc6.cls("thaumcraft.common.items.casters.ItemFocus");
            Object pack = LegacyAccess.invokeStatic(itemFocus, "getPackage", legacy);
            return pack == null ? null : convertPackage(pack);
        } catch (Throwable t) {
            LOG.warn("Could not decode TA ancient focus package: {}", t.toString());
            return null;
        }
    }

    /**
     * Converts a TC6 FocusPackage (reflective) into a Thaumaturge Spell, mirroring
     * Thaumaturge's legacy package conversion: split nodes become branches, projectile
     * options become bounce/homing modifiers, break/exchange fortune/silk become modifiers.
     * Part keys migrate thaumcraft: -> thaumaturge:; TA part keys stay in their namespace
     * (bridge parts are generated for them).
     */
    static Spell convertPackage(Object pack) {
        List<SpellNode> children = convertNodes(packageNodes(pack));
        if (children.isEmpty()) return null;
        SpellNode root = SpellNode.of(Spell.ORIGIN).withChildren(children);
        if (root.depth() > SpellNode.MAX_DEPTH) return null;
        return new Spell(CastStyle.INSTANT, root);
    }

    private static List<Object> packageNodes(Object pack) {
        Object nodes = LegacyAccess.getField(pack, "nodes");
        if (nodes instanceof List<?> list) return new ArrayList<>(list);
        return List.of();
    }

    private static List<SpellNode> convertNodes(List<Object> nodes) {
        List<SpellNode> tail = List.of();
        for (int i = nodes.size() - 1; i >= 0; i--) {
            tail = convertNode(nodes.get(i), tail);
        }
        return tail;
    }

    private static List<SpellNode> convertNode(Object node, List<SpellNode> tail) {
        if (node == null) return tail;
        String className = node.getClass().getName();
        if (LegacyAccess.isInstance(node, "thaumcraft.api.casters.FocusPackage")) {
            List<SpellNode> merged = new ArrayList<>(convertNodes(packageNodes(node)));
            merged.addAll(tail);
            return merged;
        }
        if (className.contains("Split")) {
            List<SpellNode> branches = new ArrayList<>();
            Object packages = LegacyAccess.invoke(node, "getPackages");
            if (packages instanceof List<?> list) {
                for (Object branch : list) branches.addAll(convertNodes(packageNodes(branch)));
            }
            branches.addAll(tail);
            return List.of(SpellNode.of(partKey("thaumaturge", "branch")).withChildren(branches));
        }
        Object keyObj = LegacyAccess.invoke(node, "getKey");
        if (!(keyObj instanceof String key) || key.isBlank()) return tail;
        ResourceLocation partId = migratePartId(key);
        if (partId.getPath().equals("root")) return tail;
        Map<String, Integer> settings = new HashMap<>();
        Object settingList = LegacyAccess.invoke(node, "getSettingList");
        if (settingList instanceof java.util.Collection<?> names) {
            for (Object name : names) {
                if (name instanceof String s) {
                    Object value = LegacyAccess.invoke(node, "getSettingValue", s);
                    if (value instanceof Number n) settings.put(s, n.intValue());
                }
            }
        }
        List<SpellNode> modifiers = new ArrayList<>();
        if (partId.getPath().equals("projectile")) {
            int option = settings.getOrDefault("option", 0);
            settings.remove("option");
            if (option == 1) modifiers.add(SpellNode.of(partKey("thaumaturge", "bounce")));
            else if (option == 2) modifiers.add(SpellNode.of(partKey("thaumaturge", "homing")));
        } else if (partId.getPath().equals("break") || partId.getPath().equals("exchange")) {
            int fortune = settings.getOrDefault("fortune", 0);
            boolean silk = settings.getOrDefault("silk", 0) > 0;
            settings.remove("fortune");
            settings.remove("silk");
            if (silk) modifiers.add(SpellNode.of(partKey("thaumaturge", "silk_touch")));
            if (fortune > 0) modifiers.add(SpellNode.of(partKey("thaumaturge", "fortune")).withSetting("level", fortune));
        }
        SpellNode converted = new SpellNode(
                ResourceKey.create(SpellPart.REGISTRY_KEY, partId), Optional.empty(), settings, tail);
        for (int i = modifiers.size() - 1; i >= 0; i--) {
            converted = modifiers.get(i).withChildren(List.of(converted));
        }
        return List.of(converted);
    }

    /**
     * Replaces spell parts that do not exist in the loaded spell-part registry (e.g.
     * parts from TC6 addons the bridge does not mirror) with the native air effect, so a
     * converted package stays castable instead of failing analysis. Returns the
     * sanitized spell (or the original when nothing changed).
     */
    static Spell sanitize(Spell spell, net.minecraft.core.HolderLookup.Provider registries) {
        if (spell == null || registries == null) return spell;
        SpellNode root = sanitizeNode(spell.root(), registries);
        return root == spell.root() ? spell : new Spell(spell.style(), root);
    }

    private static SpellNode sanitizeNode(SpellNode node, net.minecraft.core.HolderLookup.Provider registries) {
        List<SpellNode> children = new ArrayList<>();
        boolean changed = false;
        for (SpellNode child : node.children()) {
            SpellNode sanitized = sanitizeNode(child, registries);
            children.add(sanitized);
            changed |= sanitized != child;
        }
        ResourceKey<SpellPart> part = node.part();
        if (!part.equals(Spell.ORIGIN) && Spells.part(registries, part).isEmpty()) {
            LOG.warn("Converted TC6 spell part {} is not registered; substituting thaumaturge:air", part.location());
            part = partKey("thaumaturge", "air");
            changed = true;
        }
        return changed ? new SpellNode(part, node.aspect(), node.settings(), children) : node;
    }

    private static ResourceLocation migratePartId(String key) {
        String normalized = key.toLowerCase(Locale.ROOT).trim();
        if (!normalized.contains(":")) normalized = "thaumcraft:" + normalized;
        ResourceLocation id = ResourceLocation.tryParse(normalized);
        if (id == null) return ResourceLocation.parse("thaumaturge:touch");
        if (id.getNamespace().equals("thaumcraft")) {
            return ResourceLocation.fromNamespaceAndPath("thaumaturge", id.getPath());
        }
        return id;
    }

    // ---------------------------------------------------------------- stack mapping

    public static boolean isLegacyFocus(ResourceLocation id) {
        return id != null && FOCUS_MAP.containsKey(id);
    }

    /**
     * Bridge focus stack for a modern stack of a legacy focus item, or null.
     *
     * <p>Thaumaturge has no focus-upgrade component (its focus state is the
     * SPELL component, which TC4 core foci do not read: they delegate to the
     * original code in Tc4FocusCaster). The legacy focus tag — focal-manipulator
     * upgrades included — therefore rides on the bridge stack verbatim in the
     * vanilla CUSTOM_DATA component (the same place LegacyConnector keeps the
     * legacy tag), and Tc4FocusCaster hands it back to the original focus code
     * at cast time. Custom name and enchantments are copied the same way.
     * SPELL and other components are deliberately not copied, so the bridge
     * focus keeps its registered default spell.
     */
    static ItemStack mapFocusStack(ItemStack modern) {
        if (modern == null || modern.isEmpty()) return null;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(modern.getItem());
        ResourceLocation bridgeId = id == null ? null : FOCUS_MAP.get(id);
        if (bridgeId == null) return null;
        var item = BuiltInRegistries.ITEM.getOptional(bridgeId);
        if (item.isEmpty()) return null;
        ItemStack out = new ItemStack(item.get(), modern.getCount());
        var customData = modern.get(DataComponents.CUSTOM_DATA);
        if (customData != null) out.set(DataComponents.CUSTOM_DATA, customData);
        var customName = modern.get(DataComponents.CUSTOM_NAME);
        if (customName != null) out.set(DataComponents.CUSTOM_NAME, customName);
        var enchantments = modern.get(DataComponents.ENCHANTMENTS);
        if (enchantments != null && !enchantments.isEmpty()) {
            out.set(DataComponents.ENCHANTMENTS, enchantments);
        }
        return out;
    }

    /**
     * Converts a TC6 blank-focus legacy stack: core-mapped Thaumaturge focus carrying the
     * converted spell package. Returns null when the stack is not a TC6 focus.
     */
    static ItemStack convertTc6FocusStack(Object legacyStack, ItemStack modern) {
        if (Harvester6.model == null) return null; // TC6 support frozen: conversion did not run
        ItemStack legacyModern = LegacyItems.fromLegacy(legacyStack);
        ResourceLocation id = legacyModern == null || legacyModern.isEmpty() ? null
                : BuiltInRegistries.ITEM.getKey(legacyModern.getItem());
        if (id == null) return null;
        ResourceLocation bridgeId = FOCUS_MAP.get(id);
        boolean blankFocus = id.getNamespace().equals("thaumcraft")
                && (id.getPath().equals("focus") || id.getPath().startsWith("focus_"));
        if (bridgeId == null && !blankFocus) return null;
        ResourceLocation target = bridgeId != null ? bridgeId : Mappings6.CORE_MAP6.get(id.toString());
        if (target == null) return null;
        var item = BuiltInRegistries.ITEM.getOptional(target);
        if (item.isEmpty()) return null;
        ItemStack out = new ItemStack(item.get(), modern.getCount());
        try {
            Class<?> itemFocus = Tc6.cls("thaumcraft.common.items.casters.ItemFocus");
            Object pack = LegacyAccess.invokeStatic(itemFocus, "getPackage", legacyStack);
            Spell spell = pack == null ? null : convertPackage(pack);
            if (spell != null) Spells.setSpell(out, spell);
        } catch (Throwable t) {
            LOG.warn("Could not convert TC6 focus package for {}: {}", id, t.toString());
        }
        return out;
    }

    // ---------------------------------------------------------------- generated pack

    /** Contributes spell parts, focus data-map entries, models and lang for TC4 foci. */
    static void contributePackTc4() {
        Map<String, byte[]> server = new LinkedHashMap<>();
        Map<String, byte[]> client = new LinkedHashMap<>();
        contributeParts(server, client, Mappings.NS, false);
        GeneratedPack.contribute("foci-tc4", server, client);
    }

    /** Contributes TC6-side parts (TA part mirrors + ancient focus parts). */
    static void contributePackTc6() {
        if (Harvester6.model != null) {
            for (Tc6.Recipe6 recipe : Harvester6.model.recipes()) {
                if (recipe.output() == null || recipe.output().legacyStack() == null || recipe.research() == null) continue;
                ResourceLocation id = Mappings6.modernItemId6(recipe.output().legacyStack());
                if (id != null) RESEARCH_BY_ITEM.putIfAbsent(id, recipe.research());
            }
        }
        Map<String, byte[]> server = new LinkedHashMap<>();
        Map<String, byte[]> client = new LinkedHashMap<>();
        contributeParts(server, client, Mappings6.NS6, true);
        contributeTaParts(server, client);
        GeneratedPack.contribute("foci-tc6", server, client);
    }

    private static void contributeParts(Map<String, byte[]> server, Map<String, byte[]> client,
                                        String ns, boolean tc6) {
        Map<String, Object> tierValues = new LinkedHashMap<>();
        Map<String, Map<String, String>> lang = new HashMap<>();
        java.util.Set<String> deliveriesUsed = new java.util.HashSet<>();
        for (Map.Entry<ResourceLocation, FocusDef> e : REGISTERED.entrySet()) {
            ResourceLocation bridgeId = e.getKey();
            if (!bridgeId.getNamespace().equals(ns)) continue;
            FocusDef def = e.getValue();
            deliveriesUsed.add(def.delivery());
            // effect part
            ResourceLocation legacyId = legacyIdFor(bridgeId);
            String texture = legacyId == null ? null : TEXTURE_BY_ITEM.get(legacyId);
            String icon = texture != null ? texture : "thaumaturge:textures/foci/sprite.png";
            // Explicit-map foci: the icon-derived texture name is wrong in
            // the same way as the model layer0 (underscore lost), so derive
            // the spell-part icon from the real texture name too.
            String explicitTexture = CORE_FOCUS_MODEL_TEXTURES.get(def.bridgePath());
            if (explicitTexture != null) {
                icon = explicitTexture.replace(":items/", ":textures/items/") + ".png";
            }
            Map<String, Object> part = new LinkedHashMap<>();
            if (def.effect().startsWith("scripted:")) {
                String key = def.effect().substring("scripted:".length());
                part.put("behavior", Json.obj("type", "thaumaturge:scripted_effect",
                        "key", "thaumaturgic_legacy:" + key));
                if (key.startsWith("tc4_focus_")) {
                    // Original-delegation foci: Tc4FocusCaster charges the
                    // original getVisCost, so native complexity is 0 and
                    // there is no power setting (it did nothing for the
                    // original code, and raising it in the focal manipulator
                    // would reintroduce a native charge). Other scripted
                    // foci are bridge implementations whose only vis cost is
                    // the native charge, so they keep complexity 5.
                    part.put("complexity", 0);
                } else {
                    part.put("complexity", 5);
                    part.put("settings", List.of(setting("power", 1, 1, 5, 2.0)));
                }
            } else {
                EffectDef effect = EFFECTS.get(def.effect());
                part.put("behavior", rawJson(effect.behaviourJson()));
                part.put("complexity", effect.complexity());
                if (!effect.settings().isEmpty()) part.put("settings", effect.settings());
            }
            part.put("icon", icon);
            part.put("aspect", "thaumaturge:" + def.aspect());
            if (def.bridgePath().equals("focus_shock")) {
                // def.aspect stays aer: it records the original vis-cost
                // aspect (charged by the original getVisCost in
                // Tc4FocusCaster), so future readers of def.aspect keep
                // that meaning. Only the generated part's aspect is
                // overridden to potentia here: SpellLook.effectFx prefers
                // the aspect affinity fx over part fx and playCastSounds
                // plays part + affinity sounds, so a part aspect of aer
                // made the cast look/sound like wind (aer affinity
                // gust/wind, user report 2026-12-25) even with explicit
                // fx/sound. potentia affinity is spark/zap (the bolt
                // part's values; original ItemFocusShock plays
                // thaumcraft:shock with a lightning bolt). Fixed
                // non-selectable aspect, so no affinity complexity/vis/
                // research is added native-side. fx/sound stay as
                // fallback. The bolt line itself is spawned bridge-side
                // in Tc4FocusCaster, because the original client FX
                // (PacketFXZap -> FXLightningBolt) does not reach the
                // modern client through LegacyConnector.
                part.put("aspect", "thaumaturge:potentia");
                part.put("fx", "thaumaturge:spark");
                part.put("sound", "thaumaturge:zap");
            }
            String research = researchGate(legacyId, def, tc6);
            if (research != null) part.put("research", Json.obj("entry", research));
            put(server, "data/" + ns + "/thaumaturge/spell_part/" + def.bridgePath() + ".json", part);
            // tier entry
            tierValues.put(bridgeId.toString(), Json.obj(
                    "complexity", 100, "depth", 16, "branches", 4, "repeats", 4));
            // model: generated item model on the legacy texture
            String modelTexture = texture == null ? "thaumaturge:item/focus_1"
                    : texture.replace(":textures/", ":").substring(0, texture.replace(":textures/", ":").length() - ".png".length());
            // Legacy Connector serves most legacy item textures under the
            // modern singular path (Converter6.modernizeModelJson does the
            // same rewrite for TC6 models). The TC4 core and Thaumic Horizons foci in
            // CORE_FOCUS_MODEL_TEXTURES are the measured exception (0.5.6 E2, card 0mxpin3ij0b5x014v2y4w6i2j5t3i):
            // their real textures keep the plural items/ directory and
            // underscores (e.g. items/focus_fire.png), while the icon-derived
            // name is singular and underscore-free (item/focusfire), so map
            // those layer0 values explicitly to the real texture names.
            modelTexture = modelTexture.replace(":items/", ":item/")
                    .replace(":blocks/", ":block/");
            if (explicitTexture != null) modelTexture = explicitTexture;
            put(client, "assets/" + ns + "/models/item/" + def.bridgePath() + ".json",
                    Json.obj("parent", "minecraft:item/generated",
                            "textures", Json.obj("layer0", modelTexture)));
            // lang
            String langKey = legacyId == null ? null : LANG_BY_ITEM.get(legacyId);
            for (String locale : List.of("en_us", "ja_jp")) {
                String name = langKey == null ? null
                        : (tc6 ? LangHarvest.get6(locale, langKey) : LangHarvest.get(locale, langKey));
                if (name == null && locale.equals("en_us")) {
                    String tail = def.bridgePath().replace("focus_", "").replace('_', ' ');
                    name = Character.toUpperCase(tail.charAt(0)) + tail.substring(1);
                }
                if (name != null) {
                    // Spell-part name = the original focus item name. The
                    // wand/focus tooltip lists part names, so an invented
                    // label ("Wand Focus: shock", en-only) read as stray
                    // text in the description (user report 2026-12-25).
                    lang.computeIfAbsent(locale, k -> new HashMap<>())
                            .put("item." + ns + "." + def.bridgePath(), name);
                    lang.computeIfAbsent(locale, k -> new HashMap<>())
                            .put("spell." + ns + "." + def.bridgePath() + ".name", name);
                }
            }
            // No original description text exists for these parts, so
            // desc is empty rather than invented; a missing desc key
            // would render as the raw lang key in the palette tooltip
            // (PartPalette always adds partDescription). Whether the
            // empty desc shows as a blank line is a bundle-E2 check.
            lang.computeIfAbsent("en_us", k -> new HashMap<>())
                    .put("spell." + ns + "." + def.bridgePath() + ".desc", "");
        }
        for (String delivery : deliveriesUsed) {
            DeliveryDef d = DELIVERIES.get(delivery);
            Map<String, Object> part = new LinkedHashMap<>();
            part.put("behavior", rawJson(d.behaviourJson()));
            part.put("icon", "thaumaturge:textures/foci/"
                    + (delivery.equals("aura") ? "sprite"
                            : delivery.equals("self_tc4") ? "self" : delivery) + ".png");
            // No "hidden" flag on self_tc4: see DELIVERIES comment
            // (SpellAnalyzer hidden_part is fatal at cast time).
            // Delivery part name/desc = exact copies of the native
            // Thaumaturge part this legacy_* copy stands in for
            // (thaumaturge 1.1.1 en_us; ja_jp has no spell.* keys, so
            // native parts fall back to en there too). Previously only
            // self_tc4 had a name, invented as "Self (TC4 focus)" / ja
            // equivalent, and every other legacy delivery showed its
            // raw lang key in the tooltip/palette (user report
            // 2026-12-25); a missing desc would likewise render raw.
            String[] nativeText = switch (delivery) {
                case "touch" -> new String[] {"Touch",
                        "Lays the spell on whatever your hand can reach."};
                case "bolt" -> new String[] {"Bolt",
                        "An instant crackling ray that strikes the first thing within 16 blocks."};
                case "blinkray" -> new String[] {"Blink",
                        "Steps you through the aether to wherever the spell lands."};
                case "beam" -> new String[] {"Beam",
                        "A steady beam of light. Pairs well with channeling."};
                case "spray" -> new String[] {"Spray",
                        "Sprays the spell over a cone in front of you."};
                case "projectile" -> new String[] {"Projectile",
                        "Gathers the spell into a slow orb that flies under gravity."};
                case "aura" -> new String[] {"Aura",
                        "Washes the spell over everything around you, sparing yourself."};
                case "self", "self_tc4" -> new String[] {"Self",
                        "Turns the spell upon yourself."};
                case "spellbat" -> new String[] {"Summon Spellbat",
                        "Conjures a bat that hunts down creatures and carries the spell to them."};
                default -> null;
            };
            if (nativeText != null) {
                lang.computeIfAbsent("en_us", k -> new HashMap<>())
                        .put("spell." + ns + ".legacy_" + delivery + ".name", nativeText[0]);
                lang.computeIfAbsent("en_us", k -> new HashMap<>())
                        .put("spell." + ns + ".legacy_" + delivery + ".desc", nativeText[1]);
            }
            part.put("aspect", "thaumaturge:" + d.aspect());
            part.put("complexity", d.complexity());
            if (d.power() != 1.0f) part.put("power", d.power());
            if (!d.settings().isEmpty()) part.put("settings", d.settings());
            put(server, "data/" + ns + "/thaumaturge/spell_part/legacy_" + delivery + ".json", part);
        }
        if (!tierValues.isEmpty()) {
            // The generated pack sits above thaumaturge's own data, so this file
            // shadows thaumaturge's spell_focus.json server-side. Re-state the
            // native focus tiers (thaumaturge 1.1.1 values) alongside the bridge
            // entries, otherwise native focus_1/2/3 lose their tier server-side.
            tierValues.putIfAbsent("thaumaturge:focus_1", Json.obj(
                    "complexity", 20, "depth", 6, "repeats", 1));
            tierValues.putIfAbsent("thaumaturge:focus_2", Json.obj(
                    "branches", 2, "complexity", 40, "depth", 10, "repeats", 2));
            tierValues.putIfAbsent("thaumaturge:focus_3", Json.obj(
                    "branches", 4, "complexity", 75, "depth", 14, "repeats", 4));
            put(server, "data/thaumaturge/data_maps/item/spell_focus.json", Json.obj("values", tierValues));
        }
        for (Map.Entry<String, Map<String, String>> e : lang.entrySet()) {
            Map<String, Object> json = new LinkedHashMap<>(e.getValue());
            put(client, "assets/" + ns + "/lang/" + e.getKey() + ".json", json);
        }
    }

    /** TA spell parts referenced by converted TC6 packages, mirrored as bridge parts. */
    private static void contributeTaParts(Map<String, byte[]> server, Map<String, byte[]> client) {
        // Mirror parts need spell.* lang like every other generated part:
        // without it the palette/tooltip shows the raw lang key
        // (spell.thaumicaugmentation.light.name etc.) and a raw desc key.
        // Names/descriptions are not invented: TA effects reuse the
        // original focus.thaumicaugmentation.* name/text harvested from
        // the legacy jar (en/ja; void_shield is the original "shield"),
        // bolt/touch copy the native Thaumaturge delivery text they
        // mirror, and containment (no original focus text; the isorropia
        // research calls it the Containment Effect) gets name only with
        // an empty desc, as in contributeParts.
        Map<String, Map<String, String>> lang = new LinkedHashMap<>();
        boolean isorropiaPresent = BuiltInRegistries.ITEM.keySet().stream()
                .anyMatch(id -> id.getNamespace().equals("isorropia"));
        if (isorropiaPresent) {
            put(server, "data/isorropia/thaumaturge/spell_part/containment.json", Json.obj(
                    "behavior", Json.obj("type", "thaumaturge:scripted_effect", "key", "thaumaturgic_legacy:containment"),
                    "icon", "thaumaturge:textures/foci/sprite.png",
                    "aspect", "thaumaturge:vinculum", "complexity", 6,
                    "settings", List.of(setting("power", 1, 1, 5, 2.0))));
            taPartLang(lang, "isorropia", "containment", "Containment", "", null, null);
        }
        if (BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("thaumicaugmentation:focus_ancient")).isEmpty()
                && BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("thaumicaugmentation:ancient_stone")).isEmpty()) {
            // TA absent: still harmless to emit, but keep the pack lean.
            boolean taPresent = BuiltInRegistries.ITEM.keySet().stream()
                    .anyMatch(id -> id.getNamespace().equals("thaumicaugmentation"));
            if (!taPresent) {
                flushTaLang(client, lang);
                return;
            }
        }
        put(server, "data/thaumicaugmentation/thaumaturge/spell_part/light.json", Json.obj(
                "behavior", Json.obj("type", "thaumaturge:scripted_effect", "key", "thaumaturgic_legacy:light"),
                "icon", "thaumaturge:textures/foci/sprite.png",
                "aspect", "thaumaturge:lux", "complexity", 3,
                "settings", List.of(setting("power", 1, 1, 5, 1.0))));
        put(server, "data/thaumicaugmentation/thaumaturge/spell_part/water.json", Json.obj(
                "behavior", rawJson(EFFECTS.get("water").behaviourJson()),
                "icon", "thaumaturge:textures/foci/sprite.png",
                "aspect", "thaumaturge:aqua", "complexity", 3,
                "settings", EFFECTS.get("water").settings()));
        put(server, "data/thaumicaugmentation/thaumaturge/spell_part/void_shield.json", Json.obj(
                "behavior", Json.obj("type", "thaumaturge:scripted_effect", "key", "thaumaturgic_legacy:void_shield"),
                "icon", "thaumaturge:textures/foci/sprite.png",
                "aspect", "thaumaturge:praemunio", "complexity", 6,
                "settings", List.of(setting("power", 1, 1, 5, 2.0))));
        put(server, "data/thaumicaugmentation/thaumaturge/spell_part/ward.json", Json.obj(
                "behavior", rawJson(EFFECTS.get("ward").behaviourJson()),
                "icon", "thaumaturge:textures/foci/sprite.png",
                "aspect", "thaumaturge:ordo", "complexity", 4));
        put(server, "data/thaumicaugmentation/thaumaturge/spell_part/bolt.json", Json.obj(
                "behavior", rawJson(DELIVERIES.get("bolt").behaviourJson()),
                "icon", "thaumaturge:textures/foci/bolt.png",
                "aspect", "thaumaturge:potentia", "complexity", 5));
        put(server, "data/thaumicaugmentation/thaumaturge/spell_part/touch.json", Json.obj(
                "behavior", rawJson(DELIVERIES.get("touch").behaviourJson()),
                "icon", "thaumaturge:textures/foci/touch.png",
                "aspect", "thaumaturge:aversio", "complexity", 2));
        taPartLang(lang, "thaumicaugmentation", "light", "Light", "",
                "focus.thaumicaugmentation.light.name", "focus.thaumicaugmentation.light.text");
        taPartLang(lang, "thaumicaugmentation", "water", "Water", "",
                "focus.thaumicaugmentation.water.name", "focus.thaumicaugmentation.water.text");
        taPartLang(lang, "thaumicaugmentation", "void_shield", "Void Shield", "",
                "focus.thaumicaugmentation.shield.name", "focus.thaumicaugmentation.shield.text");
        taPartLang(lang, "thaumicaugmentation", "ward", "Ward", "",
                "focus.thaumicaugmentation.ward.name", "focus.thaumicaugmentation.ward.text");
        taPartLang(lang, "thaumicaugmentation", "bolt", "Bolt",
                "An instant crackling ray that strikes the first thing within 16 blocks.", null, null);
        taPartLang(lang, "thaumicaugmentation", "touch", "Touch",
                "Lays the spell on whatever your hand can reach.", null, null);
        flushTaLang(client, lang);
    }

    /**
     * Adds spell.&lt;ns&gt;.&lt;part&gt;.name/.desc for a mirror part. Harvested
     * original text wins per locale (direct locale lookup, no en fallback
     * duplication into ja); the en fallbacks cover a missing harvest.
     */
    private static void taPartLang(Map<String, Map<String, String>> lang, String ns, String part,
                                   String enName, String enDesc,
                                   String harvestNameKey, String harvestDescKey) {
        for (String locale : List.of("en_us", "ja_jp")) {
            Map<String, String> harvested = LangHarvest.LANG6.getOrDefault(locale, Map.of());
            String name = harvestNameKey == null ? null : harvested.get(harvestNameKey);
            String desc = harvestDescKey == null ? null : harvested.get(harvestDescKey);
            if (locale.equals("en_us")) {
                if (name == null) name = enName;
                if (desc == null) desc = enDesc;
            }
            if (name == null && desc == null) continue;
            Map<String, String> entries = lang.computeIfAbsent(ns + "/" + locale, k -> new LinkedHashMap<>());
            if (name != null) entries.put("spell." + ns + "." + part + ".name", name);
            if (desc != null) entries.put("spell." + ns + "." + part + ".desc", desc);
        }
    }

    private static void flushTaLang(Map<String, byte[]> client, Map<String, Map<String, String>> lang) {
        for (Map.Entry<String, Map<String, String>> e : lang.entrySet()) {
            // Lang files merge per key over the original mod's own lang,
            // so emitting only spell.* keys shadows nothing else.
            int slash = e.getKey().indexOf('/');
            put(client, "assets/" + e.getKey().substring(0, slash) + "/lang/"
                    + e.getKey().substring(slash + 1) + ".json",
                    new LinkedHashMap<>(e.getValue()));
        }
    }

    static ResourceLocation legacyIdFor(ResourceLocation bridgeId) {
        for (Map.Entry<ResourceLocation, ResourceLocation> e : FOCUS_MAP.entrySet()) {
            if (e.getValue().equals(bridgeId)) return e.getKey();
        }
        return null;
    }

    private static String researchGate(ResourceLocation legacyId, FocusDef def, boolean tc6) {
        String key = legacyId == null ? null : RESEARCH_BY_ITEM.get(legacyId);
        if (key == null) key = def.fallbackResearch();
        if (key == null) return null;
        ResourceLocation resolved = tc6 ? Mappings6.resolveResearch6(key) : Mappings.resolveResearch(key);
        return resolved == null ? null : resolved.toString();
    }

    private static Object rawJson(String json) {
        return new RawJson(json);
    }

    /** Marker: Json.write emits the raw JSON text verbatim. */
    record RawJson(String text) {}

    private static void put(Map<String, byte[]> files, String path, Object json) {
        files.put(path, Json.write(json).getBytes(StandardCharsets.UTF_8));
    }

    static int registeredCount() {
        return REGISTERED.size();
    }
}
