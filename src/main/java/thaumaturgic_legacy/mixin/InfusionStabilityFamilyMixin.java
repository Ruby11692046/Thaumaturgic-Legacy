package thaumaturgic_legacy.mixin;

import com.leclowndu93150.thaumaturge.content.decor.BlockCandle;
import com.leclowndu93150.thaumaturge.content.infusion.InfusionStabilitySurvey;
import com.leclowndu93150.thaumaturge.content.world.crystal.BlockCrystal;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * TC4 treated every stabiliser alike for symmetry: in
 * {@code TileInfusionMatrix.getSurroundings} a point-symmetric stabiliser
 * cancelled the penalty regardless of kind, candle colour, or crystal
 * aspect (no identity/metadata comparison at all).
 *
 * <p>Thaumaturge 1.1.1 instead scores a pair by exact identity
 * ({@code InfusionStabilitySurvey.profile} uses
 * {@code normalise(countsAs(...))}, and {@code normalise} only folds skull
 * kinds), so a white/black candle pair or an aer/ignis crystal pair is
 * penalised (-0.1) instead of stabilising (+0.1).
 *
 * <p>This mixin folds only within each family, matching the TC4-verified
 * scope agreed on card 0my321uyb594l5h436t452h6v4v6u: every
 * {@link BlockCandle} colour counts as {@code thaumaturge:candle_white} and
 * every {@link BlockCrystal} aspect counts as
 * {@code thaumaturge:crystal_aer}. Because the diminishing-return counter
 * in {@code scorePair} is keyed by the same normalised identity, the
 * 0.75^(n-1) decay is then shared across the family as well.
 *
 * <p>Deliberately unchanged: cross-kind pairs (candle x crystal, candle x
 * skull) still mismatch, and candle holders keep their penalty. A holder's
 * {@code countsAs} already returns the held candle block, so a brass holder
 * opposite a plain candle still reaches the {@code penalisesPairWith}
 * branch (and a thaumium holder still mismatches on pair value), while two
 * same-material holders holding different colours now pair up, as their
 * held candles are the same family. An empty holder is not a
 * {@link BlockCandle}, so it is not folded.
 */
@Mixin(value = InfusionStabilitySurvey.class, remap = false)
public abstract class InfusionStabilityFamilyMixin {
    @Unique
    private static final ResourceLocation thaumaturgicLegacy$CANDLE_FAMILY =
            ResourceLocation.fromNamespaceAndPath("thaumaturge", "candle_white");

    @Unique
    private static final ResourceLocation thaumaturgicLegacy$CRYSTAL_FAMILY =
            ResourceLocation.fromNamespaceAndPath("thaumaturge", "crystal_aer");

    @Inject(method = "normalise", at = @At("RETURN"), cancellable = true, remap = false)
    private static void thaumaturgicLegacy$foldFamilies(
            Block block, CallbackInfoReturnable<Block> cir) {
        Block identity = cir.getReturnValue();
        ResourceLocation family = null;
        if (identity instanceof BlockCandle) {
            family = thaumaturgicLegacy$CANDLE_FAMILY;
        } else if (identity instanceof BlockCrystal) {
            family = thaumaturgicLegacy$CRYSTAL_FAMILY;
        }
        if (family != null) {
            Block representative = BuiltInRegistries.BLOCK.get(family);
            if (representative != Blocks.AIR) {
                cir.setReturnValue(representative);
            }
        }
    }
}
