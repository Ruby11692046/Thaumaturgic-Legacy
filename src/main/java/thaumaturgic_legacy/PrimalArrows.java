package thaumaturgic_legacy;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Primal Arrows (6 types) + Bow of Bone, ported from TC4 (Thaumcraft 4.2.3.5, verified by bytecode).
 *
 * <p>Registration follows the {@link Foci#registerTc4()} pattern: bridge items are registered
 * under {@code thaumaturgic_legacy} when the TC4 legacy items are present, and the converted
 * arcane recipes reach them through {@code core_map.tsv} (see the core_map diff), so no
 * recipe or research code changes are needed — both researches already resolve to
 * {@code thaumaturge:base_artifice} via {@code research_map.tsv}.</p>
 *
 * <p>Pack contribution follows {@link Foci#contributePackTc4()}: item models that reuse the
 * TC4 textures served by the loader under the modern singular path, lang from the harvested
 * TC4 lang with hardcoded fallbacks, the three custom damage types for the TC4 sources, and
 * damage-type tag entries ({@code "replace": false} so the vanilla tag values are kept).</p>
 */
public final class PrimalArrows {

    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    /** Primal types, TC4 meta order (ItemPrimalArrow 0-5): aer, ignis, aqua, terra, ordo, perditio. */
    static final int TYPE_AIR = 0;
    static final int TYPE_FIRE = 1;
    static final int TYPE_WATER = 2;
    static final int TYPE_EARTH = 3;
    static final int TYPE_ORDER = 4;
    static final int TYPE_ENTROPY = 5;

    private static final String[] ASPECTS = {"aer", "ignis", "aqua", "terra", "ordo", "perditio"};
    private static final String[] TEXTURE_NAMES = {"air", "fire", "water", "earth", "order", "entropy"};
    private static final String[] FALLBACK_NAMES = {
            "Air Arrow", "Fire Arrow", "Water Arrow", "Earth Arrow", "Order Arrow", "Entropy Arrow"};

    private static final Map<Integer, Item> PRIMAL_ITEMS = new LinkedHashMap<>();
    private static EntityType<PrimalArrowEntity> ENTITY_TYPE;

    private PrimalArrows() {}

    /** Returns the primal type (0-5) of an item, or -1 when it is not a bridge primal arrow. */
    static int typeOf(Item item) {
        for (Map.Entry<Integer, Item> e : PRIMAL_ITEMS.entrySet()) {
            if (e.getValue() == item) {
                return e.getKey();
            }
        }
        return -1;
    }

    static Item itemForType(int type) {
        return PRIMAL_ITEMS.get(type);
    }

    public static EntityType<PrimalArrowEntity> primalArrowEntityType() {
        return ENTITY_TYPE;
    }

    /** Registers the Bow of Bone, the six primal arrows and the primal arrow entity (TC4 present only). */
    static void registerTc4() {
        if (BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath(Mappings.tc4Namespace(), "primalarrow")).isEmpty()
                || BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath(Mappings.tc4Namespace(), "itembowbone")).isEmpty()) {
            LOG.info("Primal arrows: TC4 ItemPrimalArrow/ItemBowBone not found; skipping bridge registration");
            return;
        }
        ResourceLocation bowId = ResourceLocation.fromNamespaceAndPath(Mappings.NS, "bow_of_bone");
        Registry.register(BuiltInRegistries.ITEM, bowId, new BowOfBoneItem());
        for (int type = 0; type < 6; type++) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Mappings.NS, "primal_arrow_" + ASPECTS[type]);
            Item item = Registry.register(BuiltInRegistries.ITEM, id, new PrimalArrowItem(type));
            PRIMAL_ITEMS.put(type, item);
        }
        ENTITY_TYPE = registerEntityType(ResourceLocation.fromNamespaceAndPath(Mappings.NS, "primal_arrow"),
                EntityType.Builder.<PrimalArrowEntity>of(PrimalArrowEntity::new, MobCategory.MISC)
                        .sized(0.5F, 0.5F));
        PrimalArrowHandler.register();
        LOG.info("Primal arrows: registered bow_of_bone + 6 primal arrows + primal_arrow entity");
    }

    /**
     * {@code Registry.register} returns the registry's value type ({@code EntityType<?>} for
     * {@code BuiltInRegistries.ENTITY_TYPE}), so the built type is recovered with an unchecked
     * cast — the builder already guarantees the type, and this is the same shape vanilla's
     * own {@code EntityType.register} helper uses internally.
     */
    @SuppressWarnings("unchecked")
    private static <T extends net.minecraft.world.entity.Entity> EntityType<T> registerEntityType(
            ResourceLocation id, EntityType.Builder<T> builder) {
        return (EntityType<T>) Registry.register(BuiltInRegistries.ENTITY_TYPE, id, builder.build(id.getPath()));
    }

    /** Contributes models, lang, damage types and damage-type tags for the TC4 bow and arrows. */
    static void contributePackTc4() {
        if (PRIMAL_ITEMS.isEmpty()) return;
        Map<String, byte[]> server = new LinkedHashMap<>();
        Map<String, byte[]> client = new LinkedHashMap<>();

        // Custom damage types for the TC4 sources (air/order bypass armour, enchantments and
        // effects; fire is fire + projectile). The plain-arrow types reuse minecraft:arrow.
        server.put("data/" + Mappings.NS + "/damage_type/air_arrow.json",
                Json.write(Json.obj("message_id", "air_arrow",
                        "exhaustion", 0.1, "scaling", "when_caused_by_living_non_player")).getBytes(StandardCharsets.UTF_8));
        server.put("data/" + Mappings.NS + "/damage_type/order_arrow.json",
                Json.write(Json.obj("message_id", "order_arrow",
                        "exhaustion", 0.1, "scaling", "when_caused_by_living_non_player")).getBytes(StandardCharsets.UTF_8));
        server.put("data/" + Mappings.NS + "/damage_type/fire_arrow.json",
                Json.write(Json.obj("message_id", "fire_arrow",
                        "exhaustion", 0.1, "scaling", "when_caused_by_living_non_player")).getBytes(StandardCharsets.UTF_8));
        // Tag entries with "replace": false, so the vanilla tag values are kept and ours are added.
        server.put("data/minecraft/tags/damage_type/bypasses_armor.json",
                Json.write(Json.obj("replace", false, "values",
                        List.of(Mappings.NS + ":air_arrow", Mappings.NS + ":order_arrow"))).getBytes(StandardCharsets.UTF_8));
        server.put("data/minecraft/tags/damage_type/bypasses_enchantments.json",
                Json.write(Json.obj("replace", false, "values",
                        List.of(Mappings.NS + ":air_arrow", Mappings.NS + ":order_arrow"))).getBytes(StandardCharsets.UTF_8));
        server.put("data/minecraft/tags/damage_type/bypasses_effects.json",
                Json.write(Json.obj("replace", false, "values",
                        List.of(Mappings.NS + ":air_arrow", Mappings.NS + ":order_arrow"))).getBytes(StandardCharsets.UTF_8));
        server.put("data/minecraft/tags/damage_type/is_fire.json",
                Json.write(Json.obj("replace", false, "values",
                        List.of(Mappings.NS + ":fire_arrow"))).getBytes(StandardCharsets.UTF_8));
        server.put("data/minecraft/tags/damage_type/is_projectile.json",
                Json.write(Json.obj("replace", false, "values",
                        List.of(Mappings.NS + ":fire_arrow"))).getBytes(StandardCharsets.UTF_8));

        // BowItem only accepts ItemTags.ARROWS as projectile; without this tag
        // Player.getProjectile returns empty and the bow never fires.
        java.util.List<String> arrowIds = new java.util.ArrayList<>();
        for (int type = 0; type < 6; type++) {
            arrowIds.add(Mappings.NS + ":primal_arrow_" + ASPECTS[type]);
        }
        server.put("data/minecraft/tags/item/arrows.json",
                Json.write(Json.obj("replace", false, "values", arrowIds)).getBytes(StandardCharsets.UTF_8));

        // Item models: TC4 textures served under the modern singular path (thaumcraft:item/...).
        Map<String, Object> bowModel = new LinkedHashMap<>();
        bowModel.put("parent", "item/generated");
        bowModel.put("textures", Json.obj("layer0", "thaumcraft:items/bonebow"));
        Map<String, Object> override0 = new LinkedHashMap<>();
        override0.put("predicate", Json.obj("pulling", 1));
        override0.put("model", Mappings.NS + ":item/bonebow_pulling_0");
        Map<String, Object> override1 = new LinkedHashMap<>();
        override1.put("predicate", Json.obj("pulling", 1, "pull", 0.65));
        override1.put("model", Mappings.NS + ":item/bonebow_pulling_1");
        Map<String, Object> override2 = new LinkedHashMap<>();
        override2.put("predicate", Json.obj("pulling", 1, "pull", 0.9));
        override2.put("model", Mappings.NS + ":item/bonebow_pulling_2");
        bowModel.put("overrides", List.of(override0, override1, override2));
        client.put("assets/" + Mappings.NS + "/models/item/bow_of_bone.json",
                Json.write(bowModel).getBytes(StandardCharsets.UTF_8));
        for (int stage = 0; stage < 3; stage++) {
            Map<String, Object> pullModel = new LinkedHashMap<>();
            pullModel.put("parent", "item/generated");
            pullModel.put("textures", Json.obj("layer0", "thaumcraft:items/bonebow_pulling_" + stage));
            client.put("assets/" + Mappings.NS + "/models/item/bonebow_pulling_" + stage + ".json",
                    Json.write(pullModel).getBytes(StandardCharsets.UTF_8));
        }
        for (int type = 0; type < 6; type++) {
            Map<String, Object> arrowModel = new LinkedHashMap<>();
            arrowModel.put("parent", "item/generated");
            arrowModel.put("textures", Json.obj("layer0", "thaumcraft:items/el_arrow_" + TEXTURE_NAMES[type]));
            client.put("assets/" + Mappings.NS + "/models/item/primal_arrow_" + ASPECTS[type] + ".json",
                    Json.write(arrowModel).getBytes(StandardCharsets.UTF_8));
        }

        // Lang from the harvested TC4 lang, with the TC4 en_US text as fallback.
        Map<String, Object> lang = new LinkedHashMap<>();
        lang.put("item." + Mappings.NS + ".bow_of_bone",
                langName("item.ItemBowBone.name", "Bow of Bone"));
        for (int type = 0; type < 6; type++) {
            lang.put("item." + Mappings.NS + ".primal_arrow_" + ASPECTS[type],
                    langName("item.ItemPrimalArrow." + type + ".name", FALLBACK_NAMES[type]));
        }
        lang.put("entity." + Mappings.NS + ".primal_arrow", "Primal Arrow");
        client.put("assets/" + Mappings.NS + "/lang/en_us.json",
                Json.write(lang).getBytes(StandardCharsets.UTF_8));

        GeneratedPack.contribute("primal-arrows-tc4", server, client);
    }

    private static String langName(String key, String fallback) {
        String value = LangHarvest.get("en_us", key);
        return value != null && !value.isBlank() ? value : fallback;
    }
}
