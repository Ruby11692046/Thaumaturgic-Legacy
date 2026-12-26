package element_suppressor;

import element_suppressor.api.Scope;
import element_suppressor.api.SuppressionRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/** Minecraft-typed convenience facade over {@link SuppressionRegistry}. */
public final class ElementSuppressor {
    private ElementSuppressor() {}

    public static boolean isSuppressed(ResourceLocation id, Scope scope) {
        return id != null && SuppressionRegistry.isSuppressed(id.toString(), scope);
    }

    public static boolean isItemSuppressed(ItemStack stack, Scope scope) {
        if (stack == null || stack.isEmpty()) return false;
        return isSuppressed(BuiltInRegistries.ITEM.getKey(stack.getItem()), scope);
    }

    public static boolean isBlockSuppressed(BlockState state, Scope scope) {
        if (state == null) return false;
        return isSuppressed(BuiltInRegistries.BLOCK.getKey(state.getBlock()), scope);
    }

    public static boolean isMenuSuppressed(MenuType<?> type) {
        if (type == null) return false;
        return isSuppressed(BuiltInRegistries.MENU.getKey(type), Scope.GUI);
    }

    /**
     * Safe variant for a live menu. Menus without a registered type (the
     * player inventory menu, creative item picker, ...) throw
     * UnsupportedOperationException from getType(); those have no menu id a
     * GUI rule could match, so they are treated as type-less (null) and are
     * never suppressed by menu id. Screen-class rules still apply.
     */
    public static boolean isMenuSuppressed(AbstractContainerMenu menu) {
        if (menu == null) return false;
        MenuType<?> type;
        try {
            type = menu.getType();
        } catch (UnsupportedOperationException e) {
            type = null;
        }
        return isMenuSuppressed(type);
    }

    public static ResourceLocation itemId(ItemStack stack) {
        return stack == null || stack.isEmpty()
                ? null : BuiltInRegistries.ITEM.getKey(stack.getItem());
    }
}
