package thaumaturgic_legacy.mixin;

import com.leclowndu93150.thaumaturge.api.spell.part.SpellPart;
import com.leclowndu93150.thaumaturge.client.screen.casters.focal.PartPalette;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the bridge-internal {@code legacy_*} delivery parts out of the
 * focal manipulator's part palette.
 *
 * <p>Thaumaturge 1.1.1 has no palette-only exclusion flag: {@code hidden}
 * makes SpellAnalyzer raise a fatal hidden_part problem at cast time
 * (session34), a research gate hides it only until unlocked and then blocks
 * TC4 focus casts with part_locked, and changing its kind leaks through
 * palette search. So the part stays registered and castable (TC4 focus
 * spells reference it), and only the palette surface is filtered here:
 * {@code refresh()} TAIL, exact part-key match, one entry. Cast/analyzer
 * paths are untouched. Known residual (accepted for the 0.5.8 candidate,
 * eldest review 0my0sf9q30a245x2v3w3q276f421x): a command or modified
 * client can still inscribe a free-built spell containing a legacy_* part;
 * that is outside normal play, like /give of a suppressed item.
 */
@Mixin(PartPalette.class)
public abstract class PartPaletteLegacySelfMixin {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");
    private static final ResourceLocation NATIVE_SELF =
            ResourceLocation.fromNamespaceAndPath("thaumaturge", "self");

    @Shadow
    private List<ResourceKey<SpellPart>> entries;

    @Inject(method = "refresh", at = @At("TAIL"))
    private void thaumaturgicLegacy$hideLegacySelfTc4(CallbackInfo ci) {
        // refresh() assigns Stream.toList() (immutable), so replace the field.
        List<ResourceKey<SpellPart>> filtered = new ArrayList<>(entries.size());
        List<ResourceLocation> removed = new ArrayList<>();
        boolean nativeSelfPresent = false;
        for (ResourceKey<SpellPart> key : entries) {
            // Every bridge delivery copy (legacy_self, legacy_touch,
            // legacy_beam, ..., legacy_self_tc4) is an internal stand-in
            // for a native delivery without its research gate, so legacy
            // foci stay castable on legacy research alone (see Foci).
            // None of them is a player-facing part: session38 showed
            // legacy_self (complexity 1, the addon foci's self copy)
            // beside native Self with a raw lang key even though
            // legacy_self_tc4 itself was already excluded. Dissolving
            // the copies into the native parts instead would put the
            // native research gate (part_locked) on every addon focus.
            ResourceLocation id = key.location();
            if (id.getNamespace().startsWith("thaumaturgic_legacy")
                    && id.getPath().startsWith("legacy_")) {
                removed.add(id);
                continue;
            }
            if (key.location().equals(NATIVE_SELF)) {
                nativeSelfPresent = true;
            }
            filtered.add(key);
        }
        if (!removed.isEmpty()) {
            entries = filtered;
        }
        LOG.info(
                "PartPalette refresh: legacy_* excluded {} (entries {} -> {}), native thaumaturge:self {}",
                removed,
                filtered.size() + removed.size(),
                filtered.size(),
                nativeSelfPresent ? "present" : "absent");
    }
}
