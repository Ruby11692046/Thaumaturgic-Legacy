package element_suppressor.jei;

import element_suppressor.ElementSuppressor;
import element_suppressor.api.Scope;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.neoforge.NeoForgeTypes;
import mezz.jei.api.registration.IRuntimeRegistration;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

/**
 * DISPLAY scope in JEI: removes suppressed items and fluids from the
 * ingredient list at runtime. JEI is optional — this class is only loaded
 * when JEI scans for @JeiPlugin classes.
 *
 * <p>Fixes over the registerRuntime-only, default-stack-only version
 * (guest3 probe E2, card 0my1pdxcn6e6q1j6a6x71613m5f4l):
 * <ul>
 *   <li>Variant stacks: every stack currently in the ingredient list whose
 *       item id is DISPLAY-suppressed is removed, not just one default
 *       stack per item, so subtype/component variants do not survive.</li>
 *   <li>Delayed registration: removal runs in registerRuntime and again in
 *       onRuntimeAvailable, and an ingredient listener removes suppressed
 *       stacks added at runtime afterwards. The listener is guarded by a
 *       re-entrancy flag so our own removals (which notify listeners) do
 *       not recurse.</li>
 *   <li>Fluids: FLUID_STACK ingredients whose fluid registry id is
 *       DISPLAY-suppressed are removed. Rule mapping: a rule target is
 *       matched against the fluid registry id directly (e.g. a rule for
 *       {@code thaumcraft:flux_goo} hides that fluid). Bucket item rules
 *       do not imply their fluid: {@code minecraft:water_bucket} does not
 *       hide {@code minecraft:water}, so generic water/lava stay visible
 *       unless a rule names the fluid id itself.</li>
 * </ul>
 */
@JeiPlugin
public final class ElementSuppressorJeiPlugin implements IModPlugin {
    private IIngredientManager listenerManager;
    private boolean removing;

    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath("element_suppressor", "hide_suppressed");
    }

    @Override
    public void registerRuntime(IRuntimeRegistration registration) {
        IIngredientManager ingredients = registration.getIngredientManager();
        ensureListener(ingredients);
        removeSuppressed(ingredients);
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime runtime) {
        IIngredientManager ingredients = runtime.getIngredientManager();
        ensureListener(ingredients);
        removeSuppressed(ingredients);
    }

    @Override
    public void onRuntimeUnavailable() {
        listenerManager = null;
    }

    private void ensureListener(IIngredientManager ingredients) {
        if (listenerManager == ingredients) {
            return;
        }
        listenerManager = ingredients;
        ingredients.registerIngredientListener(new IIngredientManager.IIngredientListener() {
            @Override
            public <V> void onIngredientsAdded(IIngredientHelper<V> helper,
                    Collection<ITypedIngredient<V>> added) {
                if (removing) {
                    return;
                }
                List<ItemStack> hiddenItems = new ArrayList<>();
                List<FluidStack> hiddenFluids = new ArrayList<>();
                for (ITypedIngredient<V> typed : added) {
                    Object ingredient = typed.getIngredient();
                    if (ingredient instanceof ItemStack stack && isSuppressed(stack)) {
                        hiddenItems.add(stack);
                    } else if (ingredient instanceof FluidStack fluid && isSuppressed(fluid)) {
                        hiddenFluids.add(fluid);
                    }
                }
                remove(ingredients, hiddenItems, hiddenFluids);
            }

            @Override
            public <V> void onIngredientsRemoved(IIngredientHelper<V> helper,
                    Collection<ITypedIngredient<V>> removed) {
                // Nothing to do: removals never need follow-up, and reacting
                // here would risk re-entrancy with our own removals.
            }
        });
    }

    private void removeSuppressed(IIngredientManager ingredients) {
        List<ItemStack> hiddenItems = new ArrayList<>();
        // Every present stack of a suppressed item, variants included.
        for (ItemStack stack : ingredients.getAllItemStacks()) {
            if (isSuppressed(stack)) {
                hiddenItems.add(stack);
            }
        }
        // Default stacks too, preserving the previous behaviour for items
        // whose default stack is not currently in the list.
        for (Item item : BuiltInRegistries.ITEM) {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
            if (id != null && ElementSuppressor.isSuppressed(id, Scope.DISPLAY)) {
                hiddenItems.add(new ItemStack(item));
            }
        }
        List<FluidStack> hiddenFluids = new ArrayList<>();
        for (FluidStack fluid : ingredients.getAllIngredients(NeoForgeTypes.FLUID_STACK)) {
            if (isSuppressed(fluid)) {
                hiddenFluids.add(fluid);
            }
        }
        remove(ingredients, hiddenItems, hiddenFluids);
    }

    private void remove(IIngredientManager ingredients,
            List<ItemStack> hiddenItems, List<FluidStack> hiddenFluids) {
        if (removing || (hiddenItems.isEmpty() && hiddenFluids.isEmpty())) {
            return;
        }
        removing = true;
        try {
            if (!hiddenItems.isEmpty()) {
                ingredients.removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, hiddenItems);
            }
            if (!hiddenFluids.isEmpty()) {
                ingredients.removeIngredientsAtRuntime(NeoForgeTypes.FLUID_STACK, hiddenFluids);
            }
        } finally {
            removing = false;
        }
    }

    private static boolean isSuppressed(ItemStack stack) {
        return ElementSuppressor.isItemSuppressed(stack, Scope.DISPLAY);
    }

    private static boolean isSuppressed(FluidStack fluid) {
        if (fluid == null || fluid.isEmpty()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.FLUID.getKey(fluid.getFluid());
        return id != null && ElementSuppressor.isSuppressed(id, Scope.DISPLAY);
    }
}
