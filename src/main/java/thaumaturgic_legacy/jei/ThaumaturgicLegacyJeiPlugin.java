package thaumaturgic_legacy.jei;

import java.util.ArrayList;
import java.util.List;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.registration.IRuntimeRegistration;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import thaumaturgic_legacy.Mappings;

/**
 * Hides core-mapped TC4/TC6 items (thaumcraft:*) from JEI: their Thaumaturge
 * equivalents are the progression surface. JEI is optional — this class is
 * only loaded when JEI scans for @JeiPlugin classes.
 */
@JeiPlugin
public final class ThaumaturgicLegacyJeiPlugin implements IModPlugin {
    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath("thaumaturgic_legacy", "hide_mapped_tc4");
    }

    @Override
    public void registerRuntime(IRuntimeRegistration registration) {
        IIngredientManager ingredients = registration.getIngredientManager();
        List<ItemStack> hidden = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
            if (id == null) continue;
            if (thaumaturgic_legacy.Foci.isLegacyFocus(id)) {
                hidden.add(new ItemStack(item));
                continue;
            }
            if (!Mappings.isThaumcraftDisplayNamespace(id)) continue;
            boolean plainThaumcraft = id.getNamespace().equals("thaumcraft");
            if ((plainThaumcraft && (id.getPath().equals("wandcasting") || id.getPath().equals("thaumonomicon")
                    || id.getPath().equals("research_table")))
                    || Mappings.isCoreMappedForDisplay(id) || thaumaturgic_legacy.Mappings6.isCoreMapped6(id)) {
                hidden.add(new ItemStack(item));
            }
        }
        if (!hidden.isEmpty()) {
            ingredients.removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, hidden);
        }
    }
}
