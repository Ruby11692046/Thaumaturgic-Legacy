package thaumaturgic_legacy6;

import com.leclowndu93150.thaumaturge.api.items.IHoverGear;
import com.leclowndu93150.thaumaturge.content.equipment.hover.HoverManager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Direct calls into Thaumaturge 1.1.1's hover API (guest2 integration,
 * eldest decision 2026-12-21). The patch v2 reflection adapter searched
 * candidate class names that do not match the real FQCNs, so isHovering /
 * wornHoverGear always fell back; that path is removed. Signatures were
 * verified with javap against the Thaumaturge 1.1.1 jar:
 * IHoverGear.consumeHoverFuel(ItemStack) and HoverManager.isHovering(Player)
 * / wornHoverGear(Player) are public. HoverManager.FUEL_INTERVAL_TICKS=360.
 */
public final class ThaumaturgeHoverAdapter {

    private ThaumaturgeHoverAdapter() {
    }

    /** Whether Thaumaturge considers the player hovering. */
    public static Boolean isHovering(Player player) {
        return HoverManager.isHovering(player);
    }

    /** The worn hover gear stack per HoverManager (also searches Curios). */
    public static ItemStack wornHoverGear(Player player) {
        ItemStack stack = HoverManager.wornHoverGear(player);
        return stack == null ? ItemStack.EMPTY : stack;
    }

    /**
     * One extra consumeHoverFuel call on the harness stack, which is how
     * the girdle's fuel increase is realised (no amount API).
     *
     * @return true if the call was made
     */
    public static boolean consumeExtraFuel(ItemStack harnessStack) {
        if (harnessStack.isEmpty()
                || !(harnessStack.getItem() instanceof IHoverGear gear)) {
            return false;
        }
        gear.consumeHoverFuel(harnessStack);
        return true;
    }
}
