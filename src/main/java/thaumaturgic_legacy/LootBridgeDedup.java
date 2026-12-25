package thaumaturgic_legacy;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.entries.LootPoolEntryContainer;
import net.neoforged.neoforge.event.LootTableLoadEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Removes the duplicate TC4 chest loot that Legacy Connector's
 * ChestLootBridge1710 injects into vanilla structure tables.
 *
 * <p>Thaumaturge already adds its converted TC4 chest loot to these tables
 * through the {@code treasure_common/uncommon/rare} global loot modifiers
 * (plus {@code library_knowledge} for the stronghold library), so the
 * bridge pool would put the same TC4 loot in twice: once converted
 * ({@code thaumaturge:*}) and once as legacy items that only convert after
 * reaching a player inventory. Thaumaturge's side is authoritative, so the
 * bridge entries are dropped here.
 *
 * <p>Removal is entry-level, not pool-level: only direct {@link LootItem}
 * entries whose item lives in TC4's actual modern namespace
 * ({@link Mappings#tc4Namespace()}) are removed. Entries from other mods
 * sharing the bridge pool (TC4 addons register under their own namespaces)
 * and all vanilla entries stay untouched. This adds no loot definition of
 * our own; it only deduplicates.
 *
 * <p>Scope is the seven tables the treasure modifiers cover, plus
 * {@code minecraft:chests/village/village_weaponsmith}: Thaumaturge's
 * {@code village_smith_quicksilver} modifier adds {@code treasure_smith}
 * (quicksilver) there, the judged equivalent of TC4's villageBlacksmith
 * registration, so the bridge entry would double it the same way.
 */
final class LootBridgeDedup {
    private static final Logger LOG = LoggerFactory.getLogger("thaumaturgic_legacy");

    /** Vanilla tables covered by Thaumaturge's treasure_* loot modifiers. */
    private static final Set<ResourceLocation> TREASURE_TABLES = Set.of(
            ResourceLocation.withDefaultNamespace("chests/simple_dungeon"),
            ResourceLocation.withDefaultNamespace("chests/jungle_temple"),
            ResourceLocation.withDefaultNamespace("chests/desert_pyramid"),
            ResourceLocation.withDefaultNamespace("chests/abandoned_mineshaft"),
            ResourceLocation.withDefaultNamespace("chests/stronghold_corridor"),
            ResourceLocation.withDefaultNamespace("chests/stronghold_crossing"),
            ResourceLocation.withDefaultNamespace("chests/stronghold_library"),
            ResourceLocation.withDefaultNamespace("chests/village/village_weaponsmith"));

    private static final Field TABLE_POOLS = field(LootTable.class, "pools");
    private static final Field POOL_ENTRIES = field(LootPool.class, "entries");
    private static final Field ITEM_HOLDER = field(LootItem.class, "item");

    private LootBridgeDedup() {
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("loot dedup field missing: " + owner.getName() + "." + name, e);
        }
    }

    /**
     * Registered at {@code EventPriority.LOWEST} so the bridge (default
     * priority) has already added its pool when this runs.
     */
    static void onLootTableLoad(LootTableLoadEvent event) {
        if (!Harvester.thaumcraftPresent) return;
        if (!TREASURE_TABLES.contains(event.getName())) return;
        String tc4Namespace = Mappings.tc4Namespace();
        int removed = 0;
        try {
            @SuppressWarnings("unchecked")
            List<LootPool> pools = (List<LootPool>) TABLE_POOLS.get(event.getTable());
            for (LootPool pool : pools) {
                @SuppressWarnings("unchecked")
                List<LootPoolEntryContainer> entries =
                        (List<LootPoolEntryContainer>) POOL_ENTRIES.get(pool);
                // Codec-built pools hold immutable entry lists, so replace
                // the list instead of mutating it in place.
                List<LootPoolEntryContainer> kept = new java.util.ArrayList<>(entries.size());
                for (LootPoolEntryContainer entry : entries) {
                    if (!isTc4Item(entry, tc4Namespace)) kept.add(entry);
                }
                if (kept.size() != entries.size()) {
                    POOL_ENTRIES.set(pool, kept);
                    removed += entries.size() - kept.size();
                }
            }
        } catch (IllegalAccessException | RuntimeException e) {
            LOG.error("loot dedup failed for {}; bridge loot left in place", event.getName(), e);
            return;
        }
        if (removed > 0) {
            LOG.info("Removed {} duplicate TC4 bridge loot entries from {} "
                    + "(Thaumaturge treasure loot stays authoritative)",
                    removed, event.getName());
        }
    }

    private static boolean isTc4Item(LootPoolEntryContainer entry, String tc4Namespace) {
        if (!(entry instanceof LootItem)) return false;
        try {
            @SuppressWarnings("unchecked")
            Holder<Item> holder = (Holder<Item>) ITEM_HOLDER.get(entry);
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(holder.value());
            return id != null && id.getNamespace().equals(tc4Namespace);
        } catch (IllegalAccessException e) {
            return false;
        }
    }
}
