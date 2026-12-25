package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.capability.PlayerResearchAccess;
import com.leclowndu93150.thaumaturge.api.research.IResearchEntry;
import com.leclowndu93150.thaumaturge.api.research.ResearchUnlockConditions;
import com.leclowndu93150.thaumaturge.api.research.UnlockRequirement;
import com.leclowndu93150.thaumaturge.content.research.ResearchManager;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gates TC4 {@code autoUnlock} research behind its prerequisites.
 *
 * <p>TC4 completes every autoUnlock entry unconditionally when a player's
 * data loads (EventHandlerEntity's LoadFromFile loop), and Thaumaturge's
 * {@code applyAutoUnlock} learns every {@code autounlock} entry whose custom
 * unlock conditions pass — with no conditions registered, that is every
 * autounlock entry at login, parents or not. Combined with the bridge's
 * legacy-to-modern research sync, a fresh world therefore started with
 * autounlock entries (and, through recursive granting, their ancestors)
 * already unlocked. The bridge instead treats autoUnlock as "no research
 * puzzle; unlocks automatically once prerequisites are met": generated
 * autounlock entries get a parent-completion unlock condition, and the sync
 * only mirrors a legacy autoUnlock completion once the modern prerequisites
 * are satisfied.
 */
final class AutoUnlockGates {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private static final Map<ResourceLocation, List<ResourceLocation>> GENERATED_PARENTS =
            new LinkedHashMap<>();
    private static final Set<String> AUTO_UNLOCK_KEYS = new HashSet<>();
    private static final Set<ResourceLocation> CONDITIONS_REGISTERED = new HashSet<>();

    /**
     * Native (Thaumaturge-owned) entries with no legacy autoUnlock key to
     * mirror, completed automatically once their trigger entries complete.
     * {@code thaumaturge:base_infusion} is the only such entry: every other
     * {@code base_*} resolves from a TC4 autoUnlock key, but
     * {@code research_map.tsv} has no key resolving to base_infusion, and
     * the entry carries no {@code autounlock} meta, so neither the legacy
     * mirror nor Thaumaturge's {@code applyAutoUnlock} ever completes it.
     * Deliberately separate from {@link #GENERATED_PARENTS}: that map's
     * size is asserted equal to the generated autounlock count, and its
     * entries get unlock conditions registered, which for a native entry
     * would neither trigger completion (applyAutoUnlock only learns
     * AUTOUNLOCK-meta entries) nor add gating beyond the entry's own
     * parent ({@code unlock_infusion@stage0}).
     */
    private static final Map<ResourceLocation, List<ResourceLocation>> NATIVE_AUTO_COMPLETIONS =
            Map.of(ResourceLocation.parse("thaumaturge:base_infusion"),
                    List.of(ResourceLocation.parse("thaumaturge:unlock_infusion")));

    private AutoUnlockGates() {}

    /** Records which harvested TC4 keys (core and addon) are autoUnlock. */
    static void recordKeys(Collection<Tc4.ResearchDto> dtos) {
        for (Tc4.ResearchDto dto : dtos) {
            if (dto.autoUnlock()) AUTO_UNLOCK_KEYS.add(dto.key());
        }
    }

    /** Records a generated autounlock entry and its resolved parents. */
    static void recordGenerated(ResourceLocation id, List<String> rawParents) {
        List<ResourceLocation> parents = rawParents.stream()
                .map(AutoUnlockGates::stripParent)
                .map(ResourceLocation::parse)
                .toList();
        GENERATED_PARENTS.put(id, parents);
    }

    static boolean isAutoUnlockKey(String tc4Key) {
        return AUTO_UNLOCK_KEYS.contains(tc4Key);
    }

    static boolean isGeneratedAutoUnlock(ResourceLocation id) {
        return GENERATED_PARENTS.containsKey(id);
    }

    static Map<ResourceLocation, List<ResourceLocation>> generatedParents() {
        return Map.copyOf(GENERATED_PARENTS);
    }

    /**
     * Registers a parent-completion unlock condition for every generated
     * autounlock entry, so Thaumaturge's login-time {@code applyAutoUnlock}
     * only learns it once its parents are complete. Registration is
     * idempotent across repeated conversions.
     */
    static void registerConditions() {
        int added = 0;
        for (Map.Entry<ResourceLocation, List<ResourceLocation>> e : GENERATED_PARENTS.entrySet()) {
            if (!CONDITIONS_REGISTERED.add(e.getKey())) continue;
            for (ResourceLocation parent : e.getValue()) {
                ResearchUnlockConditions.require(
                        e.getKey(), UnlockRequirement.completed(parent), null);
                added++;
            }
        }
        if (added > 0) {
            LOG.info("Registered {} parent unlock conditions for {} autounlock entries",
                    added, CONDITIONS_REGISTERED.size());
        }
    }

    /**
     * Whether the modern prerequisites for an entry are met: every parent
     * satisfied (stage-qualified parents included) and every registered
     * unlock condition passing.
     */
    static boolean prerequisitesSatisfied(ServerPlayer player, ResourceLocation id) {
        var knowledge = PlayerResearchAccess.of(player);
        IResearchEntry entry = player.registryAccess()
                .lookup(IResearchEntry.REGISTRY_KEY)
                .flatMap(lookup -> lookup.get(net.minecraft.resources.ResourceKey.create(
                        IResearchEntry.REGISTRY_KEY, id)))
                .map(holder -> holder.value())
                .orElse(null);
        if (entry == null) return false;
        // A TC4 autoUnlock key mapped onto a native entry must not complete
        // that entry when the native entry has real stage requirements
        // (obtain/craft/requiredResearch/requiredKnowledge). TC4 completes
        // autoUnlock keys unconditionally at load, so mirroring them would
        // skip the native progression entirely: e.g. THAUMOMETER/
        // THAUMONOMICON -> thaumaturge:first_steps (craft arcane workbench,
        // craft thaumometer, observation knowledge) completed on the first
        // relogin after obtaining the Thaumonomicon, and ResearchManager
        // .complete then also completed its sibling thaumaturge:gotdream
        // with no dream condition met. Info-only native entries (aspects,
        // nodes, research, ore, ...) have no stage requirements and keep
        // mirroring as before. Generated autounlock entries are unaffected
        // in practice (their stages carry no such requirements); if one
        // ever did, gating it is the conservative outcome.
        boolean hasStageRequirements = entry.stages().stream().anyMatch(stage ->
                !stage.obtain().isEmpty()
                        || !stage.craft().isEmpty()
                        || !stage.requiredResearch().isEmpty()
                        || !stage.requiredKnowledge().isEmpty());
        if (hasStageRequirements) return false;
        return ResearchManager.parentsSatisfied(knowledge, entry)
                && ResearchUnlockConditions.passes(player, knowledge, id);
    }

    /**
     * Completes each native auto-completion entry whose triggers are all
     * complete and whose prerequisites (parents + registered unlock
     * conditions) pass. Idempotent: an already-completed entry is skipped
     * before any check, so login-sync re-runs, the per-second tick sweep
     * and a manual unlock all converge on a single completion. A
     * learned-but-not-completed entry is completed as-is, matching how
     * the legacy mirror completes the other {@code base_*} entries
     * without their note-aspect cost. Returns true if any entry was
     * newly completed, so the login sync can iterate to a fixpoint.
     */
    static boolean applyNativeAutoCompletions(ServerPlayer player) {
        var knowledge = PlayerResearchAccess.of(player);
        boolean progressed = false;
        for (Map.Entry<ResourceLocation, List<ResourceLocation>> e
                : NATIVE_AUTO_COMPLETIONS.entrySet()) {
            if (knowledge.hasCompleted(e.getKey())) continue;
            if (!e.getValue().stream().allMatch(knowledge::hasCompleted)) continue;
            if (!prerequisitesSatisfied(player, e.getKey())) continue;
            if (ResearchManager.complete(player, e.getKey())) progressed = true;
        }
        return progressed;
    }

    private static String stripParent(String raw) {
        String parent = raw;
        if (parent.startsWith("~")) parent = parent.substring(1);
        int at = parent.indexOf('@');
        if (at >= 0) parent = parent.substring(0, at);
        return parent;
    }
}
