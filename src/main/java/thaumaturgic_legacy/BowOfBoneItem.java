package thaumaturgic_legacy;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Bow of Bone, ported from TC4 {@code ItemBowBone} (Thaumcraft 4.2.3.5, verified by bytecode).
 *
 * <ul>
 *   <li>Durability 512 (vanilla bow: 385); enchantability 3 (vanilla bow: 1).</li>
 *   <li>Full draw at 10 ticks of charge (TC4 {@code charge / 10.0F}, vanilla {@code charge / 20.0F});
 *       the faster draw and the velocity/damage bonuses live in {@link PrimalArrowHandler},
 *       which handles the release for every bow so the TC4 math stays in one place.</li>
 *   <li>Auto-release once the bow has been drawn for more than 18 ticks
 *       (TC4 {@code ItemBowBone.onUsingTick}).</li>
 *   <li>Pull-stage icons {@code bonebow_pulling_0/1/2} are emitted by
 *       {@link PrimalArrows#contributePackTc4()} with the vanilla 0.65/0.9 pull predicates
 *       (TC4 switched icons at elapsed 7 and 13 ticks of its 18-tick auto-release window).</li>
 * </ul>
 */
public class BowOfBoneItem extends BowItem {

    /** TC4: charge divisor for the power curve (vanilla bow uses 20). */
    static final int FULL_DRAW_CHARGE = 10;
    /** TC4: auto-release once the draw exceeds this many ticks. */
    static final int AUTO_RELEASE_TICKS = 18;

    public BowOfBoneItem() {
        super(new Item.Properties().durability(512));
    }

    /** TC4 {@code ItemBowBone.getItemEnchantability()} == 3 (vanilla bow == 1, via ProjectileWeaponItem). */
    @Override
    public int getEnchantmentValue() {
        return 3;
    }

    /** TC4 {@code ItemBowBone.onUsingTick}: release once elapsed > 18 ticks (auto-fire at full draw).
     * 1.21.1 {@code stopUsingItem()} does not fire the bow; {@code releaseUsingItem()} does. */
    @Override
    public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int remainingUseDuration) {
        int elapsed = this.getUseDuration(stack, entity) - remainingUseDuration;
        if (elapsed > AUTO_RELEASE_TICKS) {
            entity.releaseUsingItem();
        }
    }
}
