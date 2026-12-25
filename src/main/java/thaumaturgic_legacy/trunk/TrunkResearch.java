package thaumaturgic_legacy.trunk;

import com.leclowndu93150.thaumaturge.api.recipe.ResearchGate;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;

/**
 * Research gate: NO dedicated traveling_trunk entry (eldest review v2
 * ruling, card 0mxwy19yc6964540x3n3d6s3b475p). Acquisition connects directly
 * to the existing thaumaturge:base_golemancy entry. The spawner recipe
 * (data/thaumaturgic_legacy/recipe/traveling_trunk.json, arcane workbench)
 * carries "research": {"entry": "thaumaturge:base_golemancy"}, the same
 * shape as Thaumaturge's own gated recipes (verified in the 1.1.1 jar).
 * Recipe contents are a proposal (original TC4 recipe unverified).
 */
public final class TrunkResearch {

    public static final ResourceLocation GATE_ENTRY =
            ResourceLocation.fromNamespaceAndPath("thaumaturge", "base_golemancy");
    public static final String GATE_RESEARCH_KEY = "thaumaturge:base_golemancy";

    private TrunkResearch() {}

    /** True when the player passes the base_golemancy research gate. */
    public static boolean hasGateResearch(Player player) {
        return ResearchGate.passes(player,
                new ResearchGate(GATE_ENTRY, Optional.empty(), false));
    }
}
