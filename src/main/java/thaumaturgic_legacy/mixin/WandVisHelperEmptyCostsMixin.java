package thaumaturgic_legacy.mixin;

import com.leclowndu93150.thaumaturge.content.wands.WandVisHelper;
import java.util.Map;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A zero-vis spell must be castable in survival.
 *
 * <p>TC4 core foci are complexity 0 / vis 0 by design: the original focus
 * code charges its own {@code getVisCost} in Tc4FocusCaster, so the native
 * spell must cost nothing (session31 measured the native charge landing
 * before scripted entry, on top of the original cost). But Thaumaturge
 * 1.1.1 turns a 0-vis summary into an empty cost map
 * ({@code FocusItems.visSplit} -> {@code WandVisHelper.primalSplit(0, ...)}
 * drops every zero share) and {@code payCosts} returns {@code false} for an
 * empty map. {@code SpellCasting.affordable} short-circuits only for
 * creative ({@code instabuild}), so in survival every TC4 core focus cast
 * was refused as "not enough vis" before the scripted effect ran
 * (session38: sneak-pick in creative reached entry, normal casts in
 * survival never did; channeled Shock died the same way in
 * {@code SpellCasting.cast}).
 *
 * <p>Paying an empty cost map is trivially affordable, so return
 * {@code true} for exactly that case and leave every non-empty payment
 * untouched. This matches the bridge's own convention in Tc4Handler,
 * which already treats empty primal costs as paid. The only other
 * Thaumaturge caller, {@code consumeVisFromHotbar}, already returns
 * {@code true} for a non-positive amount before reaching payCosts.
 */
@Mixin(WandVisHelper.class)
public abstract class WandVisHelperEmptyCostsMixin {
    @Inject(method = "payCosts", at = @At("HEAD"), cancellable = true)
    private static void thaumaturgicLegacy$emptyCostsArePaid(
            ItemStack wand, Player player,
            Map<ResourceKey<?>, Integer> costs, boolean doit, boolean crafting,
            CallbackInfoReturnable<Boolean> cir) {
        if (costs.isEmpty()) {
            cir.setReturnValue(true);
        }
    }
}
