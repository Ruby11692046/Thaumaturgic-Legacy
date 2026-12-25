package thaumaturgic_legacy;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * A Primal Arrow, ported from TC4 {@code ItemPrimalArrow} (Thaumcraft 4.2.3.5, verified by bytecode).
 *
 * TC4 meta 0-5: 0 aer (Air), 1 ignis (Fire), 2 aqua (Water), 3 terra (Earth), 4 ordo (Order),
 * 5 perditio (Entropy). The item itself has no behaviour in TC4 either: the effects live in
 * {@link PrimalArrowEntity} (hit) and {@link PrimalArrowHandler} (shooting).
 * Max stack 64, subtypes, no durability — as in TC4.
 */
public class PrimalArrowItem extends ArrowItem {

    /** Primal type, TC4 meta order: 0 aer, 1 ignis, 2 aqua, 3 terra, 4 ordo, 5 perditio. */
    private final int primalType;

    public PrimalArrowItem(int primalType) {
        super(new Properties());
        this.primalType = primalType;
    }

    /** Primal type, TC4 meta order: 0 aer, 1 ignis, 2 aqua, 3 terra, 4 ordo, 5 perditio. */
    public int primalType() {
        return primalType;
    }

    @Override
    public AbstractArrow createArrow(Level level, ItemStack ammo, LivingEntity shooter, ItemStack weapon) {
        return new PrimalArrowEntity(PrimalArrows.primalArrowEntityType(), shooter, level, ammo, weapon, primalType);
    }
}
