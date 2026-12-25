package thaumaturgic_legacy.mixin;

import com.leclowndu93150.thaumaturge.content.equipment.hover.ThaumostaticHarnessItem;
import com.leclowndu93150.thaumaturge.registry.TTDataComponents;
import java.util.List;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import thaumaturgic_legacy.HarnessJarComponent;

/**
 * Reroutes Thaumostatic Harness jar storage from Thaumaturge's
 * {@code DataComponentType<ItemStack>} component (rejected by NeoForge's
 * validateComponent in dev/IDE launches, identity-equality in normal ones)
 * to the ItemContainerContents-typed
 * {@code thaumaturgic_legacy:harness_jar_contents} component.
 *
 * Verified against Thaumaturge 1.1.1: getJar/setJar are the only readers /
 * writers of the old component (menu, hover fuel, consume and tooltip all go
 * through them), getJar returns a copy and setJar stores a copy, so
 * copyOne()/fromItems(copy) preserve the original semantics exactly.
 *
 * Migration: a harness saved before this fix carries the old component.
 * getJar prefers the new component; if only the old one is present it is
 * rewritten into the new component and removed, so existing saves keep
 * their fuel jar. setJar always removes the old component.
 */
@Mixin(value = ThaumostaticHarnessItem.class, remap = false)
public abstract class ThaumostaticHarnessJarMixin {

    @Inject(method = "getJar", at = @At("HEAD"), cancellable = true, remap = false)
    private static void thaumaturgicLegacy$getJar(
            ItemStack stack, CallbackInfoReturnable<ItemStack> cir) {
        ItemContainerContents contents =
                stack.get(HarnessJarComponent.HARNESS_JAR_CONTENTS.get());
        if (contents != null) {
            cir.setReturnValue(contents.copyOne());
            return;
        }
        ItemStack legacy = stack.get(TTDataComponents.HARNESS_JAR.get());
        if (legacy == null || legacy.isEmpty()) {
            cir.setReturnValue(ItemStack.EMPTY);
            return;
        }
        // Migrate a pre-fix save: rewrite into the new component, drop the old.
        stack.set(HarnessJarComponent.HARNESS_JAR_CONTENTS.get(),
                ItemContainerContents.fromItems(List.of(legacy.copy())));
        stack.remove(TTDataComponents.HARNESS_JAR.get());
        cir.setReturnValue(legacy.copy());
    }

    @Inject(method = "setJar", at = @At("HEAD"), cancellable = true, remap = false)
    private static void thaumaturgicLegacy$setJar(
            ItemStack stack, ItemStack jar, CallbackInfo ci) {
        stack.remove(TTDataComponents.HARNESS_JAR.get());
        if (jar.isEmpty()) {
            stack.remove(HarnessJarComponent.HARNESS_JAR_CONTENTS.get());
        } else {
            stack.set(HarnessJarComponent.HARNESS_JAR_CONTENTS.get(),
                    ItemContainerContents.fromItems(List.of(jar.copy())));
        }
        ci.cancel();
    }
}
