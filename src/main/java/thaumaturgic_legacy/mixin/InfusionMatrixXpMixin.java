package thaumaturgic_legacy.mixin;

import com.leclowndu93150.thaumaturge.content.infusion.BlockEntityInfusionMatrix;
import com.leclowndu93150.thaumaturge.content.infusion.InfusionCraftJob;
import com.leclowndu93150.thaumaturge.content.infusion.InfusionInput;
import com.leclowndu93150.thaumaturge.content.infusion.InfusionJobRecipe;
import com.leclowndu93150.thaumaturge.content.infusion.MatrixEnvironment;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import thaumaturgic_legacy.VanillaInfusionEnchantmentRecipe;

/**
 * Patch candidate (not integrated): TC4-style XP charging for vanilla
 * infusion enchantment, which Thaumaturge 1.1.1 cannot do itself
 * (InfusionJobRecipe hooks receive no Player; no experience reference in
 * the infusion package).
 *
 * Why a Legacy mixin is feasible (verified against Thaumaturge 1.1.1 jar):
 * - BlockEntityInfusionMatrix.tryStartCraft(ServerLevel, Player) is public
 *   and is the only caller of the package-private static
 *   createCraftJob(recipe, input, env, player, level), which returns null
 *   to abort (tryStartCraft then returns false). Both are stable inject
 *   targets with the recipe and the starting player in scope.
 * - craftCycle(ServerLevel, MatrixEnvironment, int) is the periodic craft
 *   step; cancelling it at HEAD stalls essentia drain / ingredient pull /
 *   finish, mirroring TC4 TileInfusionMatrix (XP is collected 1 level per
 *   cycle from a player within radius 10 before essentia absorption).
 * - Legacy already ships a mixin config (mixins.thaumaturgic_legacy.json,
 *   currently client-only ThaumonomiconBackgroundMixin); this class goes
 *   in the common "mixins" array. No Thaumaturge-side change needed.
 *
 * Flow: createCraftJob RETURN records the XP cost keyed by the job object
 * (exact recipe, no re-matching); tryStartCraft RETURN moves it into the
 * block entity; each craftCycle collects 1 level and stalls the cycle
 * until the cost is paid. Remaining cost is persisted in NBT so a reload
 * cannot make the remainder free.
 */
@Mixin(value = BlockEntityInfusionMatrix.class, remap = false)
public abstract class InfusionMatrixXpMixin {
    @Shadow(remap = false)
    private InfusionCraftJob job;

    @Unique
    private static final Map<InfusionCraftJob, Integer> thaumaturgicLegacy$pendingXp =
            new IdentityHashMap<>();

    @Unique
    private int thaumaturgicLegacy$xpRemaining;

    @Inject(method = "createCraftJob", at = @At("RETURN"), remap = false)
    private static void thaumaturgicLegacy$recordXpCost(
            InfusionJobRecipe recipe, InfusionInput input, MatrixEnvironment env,
            Player player, ServerLevel level,
            CallbackInfoReturnable<InfusionCraftJob> cir) {
        InfusionCraftJob created = cir.getReturnValue();
        if (created != null && recipe instanceof VanillaInfusionEnchantmentRecipe vanilla) {
            int cost = vanilla.xpCost(input.catalyst());
            if (cost > 0) {
                thaumaturgicLegacy$pendingXp.put(created, cost);
            }
        }
    }

    @Inject(method = "tryStartCraft", at = @At("RETURN"), remap = false)
    private void thaumaturgicLegacy$adoptXpCost(
            ServerLevel level, Player player, CallbackInfoReturnable<Boolean> cir) {
        Integer cost = this.job == null ? null : thaumaturgicLegacy$pendingXp.remove(this.job);
        this.thaumaturgicLegacy$xpRemaining =
                Boolean.TRUE.equals(cir.getReturnValue()) && cost != null ? cost : 0;
    }

    @Inject(method = "craftCycle", at = @At("HEAD"), cancellable = true, remap = false)
    private void thaumaturgicLegacy$collectXp(
            ServerLevel level, MatrixEnvironment env, int cycle, CallbackInfo ci) {
        if (this.thaumaturgicLegacy$xpRemaining <= 0 || this.job == null) {
            return;
        }
        // TC4: 1 level per cycle from a player within radius 10; essentia
        // absorption does not proceed until the XP cost is fully paid.
        for (ServerPlayer payer : level.players()) {
            if (payer.distanceToSqr(
                    ((net.minecraft.world.level.block.entity.BlockEntity) (Object) this).getBlockPos().getX() + 0.5, ((net.minecraft.world.level.block.entity.BlockEntity) (Object) this).getBlockPos().getY() + 0.5,
                    ((net.minecraft.world.level.block.entity.BlockEntity) (Object) this).getBlockPos().getZ() + 0.5) > 100.0) {
                continue;
            }
            if (payer.isCreative()) {
                this.thaumaturgicLegacy$xpRemaining--;
                ci.cancel();
                return;
            }
            if (payer.experienceLevel > 0) {
                payer.giveExperienceLevels(-1);
                // TC4 also dealt 0-1 magic damage per level collected.
                payer.hurt(level.damageSources().magic(), level.getRandom().nextInt(2));
                this.thaumaturgicLegacy$xpRemaining--;
                ci.cancel();
                return;
            }
        }
        // Nobody nearby can pay: stall the cycle (no essentia drain, no
        // stability loss) until a payer arrives, as in TC4.
        ci.cancel();
    }

    @Inject(method = "saveAdditional", at = @At("RETURN"), remap = false)
    private void thaumaturgicLegacy$saveXp(
            CompoundTag tag, HolderLookup.Provider registries, CallbackInfo ci) {
        tag.putInt("thaumaturgic_legacy_xp_remaining", this.thaumaturgicLegacy$xpRemaining);
    }

    @Inject(method = "loadAdditional", at = @At("RETURN"), remap = false)
    private void thaumaturgicLegacy$loadXp(
            CompoundTag tag, HolderLookup.Provider registries, CallbackInfo ci) {
        this.thaumaturgicLegacy$xpRemaining =
                tag.getInt("thaumaturgic_legacy_xp_remaining");
    }
}
