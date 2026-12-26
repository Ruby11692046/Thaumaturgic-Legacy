package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.research.scan.IScannable;
import com.leclowndu93150.thaumaturge.api.research.scan.ScanTarget;
import com.leclowndu93150.thaumaturge.api.research.scan.ScannedBlock;
import com.leclowndu93150.thaumaturge.api.research.scan.ScanningManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.kylepitcock.legacyconnector.api.LegacyItems;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs TC6 scan definitions behind Thaumaturge's thaumometer. Harvested Scan6 entries
 * (items, entities, blocks, ore-dictionary names) match modern targets directly; custom
 * IScanThings the DTO harvest cannot express are executed reflectively. A successful scan
 * completes the TC6 research key on the legacy side and syncs research both ways, so the
 * generated scanned keys and TC6 scan-trigger parents agree.
 */
final class Tc6ScanBridge implements IScannable {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private static boolean registered;
    private static Map<ResourceLocation, String> itemIndex;
    private static Map<ResourceLocation, String> entityIndex;
    private static Map<ResourceLocation, String> blockIndex;
    private static List<InheritedEntityScan> inheritedEntityScans;

    /** TC6 ScanEntity with inheritedClasses: matches subclass creatures at scan time. */
    private record InheritedEntityScan(Class<?> baseClass, String key) {}

    static synchronized void register() {
        if (registered) return;
        registered = true;
        ScanningManager.register(new Tc6ScanBridge());
        LOG.info("TC6 scan bridge registered");
    }

    private static synchronized void buildIndex() {
        if (itemIndex != null || Harvester6.model == null) return;
        itemIndex = new HashMap<>();
        entityIndex = new HashMap<>();
        blockIndex = new HashMap<>();
        inheritedEntityScans = new ArrayList<>();
        for (Tc6.Scan6 scan : Harvester6.model.scans()) {
            String key = scan.researchKey();
            if (key == null) continue;
            switch (scan.kind()) {
                case "item" -> {
                    ResourceLocation id = Mappings6.modernItemId6(scan.legacyStack());
                    if (id != null) itemIndex.putIfAbsent(id, key);
                    ItemStack raw = LegacyItems.fromLegacy(scan.legacyStack());
                    if (raw != null && !raw.isEmpty()) {
                        itemIndex.putIfAbsent(BuiltInRegistries.ITEM.getKey(raw.getItem()), key);
                    }
                }
                case "entity" -> {
                    String simple = scan.entityClass() == null ? ""
                            : scan.entityClass().substring(scan.entityClass().lastIndexOf('.') + 1);
                    if (simple.startsWith("Entity")) simple = simple.substring("Entity".length());
                    String path = Mappings.snake(simple);
                    for (ResourceLocation id : BuiltInRegistries.ENTITY_TYPE.keySet()) {
                        if (id.getPath().equals(path)) entityIndex.putIfAbsent(id, key);
                    }
                    if (scan.inherited()) registerInheritedEntityScan(path, key);
                }
                case "block" -> {
                    for (String blockId : scan.blockIds()) {
                        ResourceLocation parsed = ResourceLocation.tryParse(blockId.toLowerCase(java.util.Locale.ROOT));
                        if (parsed != null) blockIndex.putIfAbsent(parsed, key);
                    }
                }
                case "oredict" -> {
                    for (String ore : scan.oreNames()) {
                        for (Object stack : Tc6.oreStacks(ore)) {
                            ResourceLocation id = Mappings6.modernItemId6(stack);
                            if (id != null) itemIndex.putIfAbsent(id, key);
                        }
                    }
                }
                default -> { }
            }
        }
    }

    /**
     * Adds a scan-time subclass matcher for an inherited TC6 ScanEntity,
     * mirroring the original {@code entityClass.isAssignableFrom(...)} check
     * against the creature's actual class. A base class shared with entity
     * types of a different path (e.g. one LC wrapper class behind many
     * legacy entities) is refused: class identity alone cannot distinguish
     * those types, and matching it would fire for every wrapped creature.
     * Same-path equivalents (thaumaturge/thaumcraft/original) may share.
     */
    private static void registerInheritedEntityScan(String path, String key) {
        for (var entry : BuiltInRegistries.ENTITY_TYPE.entrySet()) {
            if (!entry.getKey().location().getPath().equals(path)) continue;
            Class<?> baseClass = entry.getValue().getBaseClass();
            if (baseClass == null) continue;
            boolean shared = false;
            for (var other : BuiltInRegistries.ENTITY_TYPE.entrySet()) {
                if (!other.getKey().location().getPath().equals(path)
                        && other.getValue().getBaseClass() == baseClass) {
                    shared = true;
                    break;
                }
            }
            if (shared) {
                LOG.info("TC6 inherited entity scan {} ({}): base class {} is shared with "
                        + "other entity types; scan-time subclass matching skipped",
                        key, path, baseClass.getName());
                continue;
            }
            InheritedEntityScan matcher = new InheritedEntityScan(baseClass, key);
            if (!inheritedEntityScans.contains(matcher)) inheritedEntityScans.add(matcher);
        }
    }

    private String claimKey(Player player, ScanTarget target) {
        if (!(player instanceof ServerPlayer server)) return null;
        buildIndex();
        if (itemIndex == null) return null;
        ItemStack carried = target.carriedStack();
        if (carried != null && !carried.isEmpty()) {
            String key = itemIndex.get(BuiltInRegistries.ITEM.getKey(carried.getItem()));
            if (key != null) return key;
        }
        Entity creature = target.creature();
        if (creature != null) {
            String key = entityIndex.get(BuiltInRegistries.ENTITY_TYPE.getKey(creature.getType()));
            if (key != null) return key;
            for (InheritedEntityScan inherited : inheritedEntityScans) {
                if (inherited.baseClass().isAssignableFrom(creature.getClass())) {
                    return inherited.key();
                }
            }
        }
        if (target instanceof ScannedBlock block) {
            BlockState state = server.level().getBlockState(block.pos());
            String key = blockIndex.get(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
            if (key != null) return key;
        }
        return reflectiveClaim(server, target);
    }

    private Object legacyTarget(ScanTarget target) {
        ItemStack carried = target.carriedStack();
        if (carried != null && !carried.isEmpty()) {
            return LegacyItems.toLegacy(carried, LegacyVersion.V1_12_2);
        } else if (target.creature() != null) {
            return Tc6.legacyEntity(target.creature());
        } else if (target instanceof ScannedBlock block) {
            return Tc6.legacyBlockPos(block.pos());
        }
        return null;
    }

    private String reflectiveClaim(ServerPlayer player, ScanTarget target) {
        Object legacyPlayer = Tc6.legacyPlayer(player);
        if (legacyPlayer == null) return null;
        Object legacyTarget = legacyTarget(target);
        if (legacyTarget == null) return null;
        for (Object thing : Tc6.scanThings()) {
            String key = Tc6.scanThingResearch(thing, legacyPlayer, legacyTarget);
            if (key != null) return key;
        }
        return null;
    }

    @Override
    public boolean matches(Player player, ScanTarget target) {
        return Harvester6.thaumcraftPresent && claimKey(player, target) != null;
    }

    @Override
    public ResourceLocation research(Player player, ScanTarget target) {
        String key = claimKey(player, target);
        if (key == null) return null;
        if (key.startsWith("!")) {
            String scanned = Harvester6.scanKeyByResearchKey.get(key);
            return scanned == null ? null : ResourceLocation.tryParse(scanned);
        }
        return Mappings6.resolveResearch6(key);
    }

    @Override
    public void onScanned(Player player, ScanTarget target) {
        if (!(player instanceof ServerPlayer server)) return;
        // TC6 original (ScanningManager.scanTheThing): every IScanThing claiming
        // the target runs onSuccess, which for ScanGeneric grants OBSERVATION
        // knowledge per category (mirrored to the modern side by Tc6Handler).
        // Run it only for research keys not yet known, so a rescan grants
        // nothing twice; then complete the claimed key(s) and sync.
        Object legacyPlayer = Tc6.legacyPlayer(server);
        Object legacyTarget = legacyPlayer == null ? null : legacyTarget(target);
        java.util.Set<String> completed = new java.util.HashSet<>();
        if (legacyTarget != null) {
            for (Object thing : Tc6.scanThings()) {
                String key = Tc6.scanThingResearch(thing, legacyPlayer, legacyTarget);
                if (key == null || completed.contains(key)) continue;
                if (!Tc6.isResearchKnown(server, key)) {
                    Tc6.scanThingOnSuccess(thing, legacyPlayer, legacyTarget);
                }
                Tc6.completeResearch(server, key);
                completed.add(key);
            }
        }
        if (completed.isEmpty()) {
            String key = claimKey(player, target);
            if (key != null) Tc6.completeResearch(server, key);
        }
        Tc6Handler.syncResearch(server);
    }
}
