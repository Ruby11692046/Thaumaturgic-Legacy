package thaumaturgic_legacy;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;

/**
 * Primal Arrow projectile, ported from TC4 {@code EntityPrimalArrow} (Thaumcraft 4.2.3.5,
 * verified by bytecode). All per-type behaviour in {@code inflictDamage} is reproduced:
 *
 * <table>
 *   <tr><th>Type</th><th>Damage source</th><th>On-hit effect</th></tr>
 *   <tr><td>0 aer (Air)</td><td>{@code air_arrow}: bypasses armour, enchantments and effects</td><td>—</td></tr>
 *   <tr><td>1 ignis (Fire)</td><td>{@code fire_arrow}: fire + projectile</td><td>+5 fire ticks (10 if the arrow itself is burning)</td></tr>
 *   <tr><td>2 aqua (Water)</td><td>plain arrow</td><td>Slowness 200 ticks, amplifier 4</td></tr>
 *   <tr><td>3 terra (Earth)</td><td>plain arrow</td><td>+1 knockback (see {@link #doKnockback})</td></tr>
 *   <tr><td>4 ordo (Order)</td><td>{@code order_arrow}: bypasses armour, enchantments and effects</td><td>Weakness 200 ticks, amplifier 4</td></tr>
 *   <tr><td>5 perditio (Entropy)</td><td>plain arrow</td><td>Wither 100 ticks, amplifier 0</td></tr>
 * </table>
 *
 * Base damage 2.1 (vanilla arrow 2.0); damage is {@code ceil(speed * 2.1)} plus a crit bonus
 * of {@code random.nextInt(damage / 2 + 2)}. Fire ticks are only applied when the target is
 * not an Enderman. The custom damage types are defined by {@link PrimalArrows} as
 * {@code thaumaturgic_legacy:air_arrow} / {@code fire_arrow} / {@code order_arrow}.
 *
 * Deliberate deviations from TC4 (see REPORT.md, Unverified):
 * <ul>
 *   <li>The arrow is discarded after a hit instead of sticking in the target / ground
 *       (TC4 let it stick); it can never be picked up (TC4 {@code onCollideWithPlayer} is empty).</li>
 *   <li>Earth +1 knockback is one extra horizontal shove of {@link #EARTH_EXTRA_KNOCKBACK} in
 *       {@link #doKnockback}; the constant is an approximation of a TC4 knockback level.</li>
 *   <li>Piercing is not supported (TC4 had no piercing either, but the 1.21.1 piercing path
 *       bypasses {@code onHitEntity} for the first targets — the arrow still discards after the
 *       first hit, so a piercing bow does not pierce with primal arrows).</li>
 * </ul>
 */
public class PrimalArrowEntity extends AbstractArrow {

    /** TC4 {@code EntityPrimalArrow} base damage (vanilla arrow: 2.0). */
    static final double BASE_DAMAGE = 2.1;
    /** TC4: water arrow slowness 200 ticks (10 s), amplifier 4. */
    static final int WATER_SLOW_DURATION = 200;
    static final int WATER_SLOW_AMPLIFIER = 4;
    /** TC4: order arrow weakness 200 ticks (10 s), amplifier 4. */
    static final int ORDER_WEAK_DURATION = 200;
    static final int ORDER_WEAK_AMPLIFIER = 4;
    /** TC4: entropy arrow wither 100 ticks (5 s), amplifier 0. */
    static final int ENTROPY_WITHER_DURATION = 100;
    static final int ENTROPY_WITHER_AMPLIFIER = 0;
    /** TC4: fire ticks applied on hit — fire arrow +5; any burning arrow +5 unless water. */
    static final int FIRE_TICKS = 5;
    /** Approximation of TC4 earth arrow's +1 knockback level, as an extra horizontal shove. */
    static final double EARTH_EXTRA_KNOCKBACK = 0.6;

    private static final EntityDataAccessor<Integer> DATA_PRIMAL_TYPE =
            SynchedEntityData.defineId(PrimalArrowEntity.class, EntityDataSerializers.INT);

    public PrimalArrowEntity(EntityType<? extends PrimalArrowEntity> type, Level level) {
        super(type, level);
        this.setBaseDamage(BASE_DAMAGE);
    }

    public PrimalArrowEntity(EntityType<? extends PrimalArrowEntity> type, LivingEntity shooter, Level level,
                             ItemStack pickupItem, ItemStack weapon, int primalType) {
        super(type, shooter, level, pickupItem, weapon);
        this.setBaseDamage(BASE_DAMAGE);
        this.entityData.set(DATA_PRIMAL_TYPE, primalType);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_PRIMAL_TYPE, 0);
    }

    /** Primal type, TC4 meta order: 0 aer, 1 ignis, 2 aqua, 3 terra, 4 ordo, 5 perditio. */
    public int getPrimalType() {
        return this.entityData.get(DATA_PRIMAL_TYPE);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("PrimalType", this.getPrimalType());
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("PrimalType")) {
            this.entityData.set(DATA_PRIMAL_TYPE, tag.getInt("PrimalType"));
        }
    }

    /**
     * TC4 {@code EntityPrimalArrow.inflictDamage}: damage from speed, per-type damage source,
     * potion effects, fire ticks, knockback — then the arrow is removed.
     */
    @Override
    protected void onHitEntity(EntityHitResult result) {
        Entity target = result.getEntity();
        float speed = (float) this.getDeltaMovement().length();
        int damage = Mth.ceil(Mth.clamp(speed * this.getBaseDamage(), 0.0, 2147483647.0));
        if (this.isCritArrow()) {
            damage += this.getRandom().nextInt(damage / 2 + 2);
        }
        int type = this.getPrimalType();
        DamageSource source = this.damageSourceFor(type);
        int fireTicks = 0;
        if (this.isOnFire() && type != PrimalArrows.TYPE_WATER) {
            fireTicks = FIRE_TICKS;
        }
        if (type == PrimalArrows.TYPE_FIRE) {
            fireTicks += FIRE_TICKS;
        }
        if (target.hurt(source, damage)) {
            if (target instanceof LivingEntity living) {
                this.applyAspectEffect(living, type);
                if (fireTicks > 0 && !(target instanceof EnderMan)) {
                    living.igniteForSeconds(fireTicks);
                }
                this.doKnockback(living, source);
            }
        }
        // TC4 let the arrow stick; the bridge discards it instead (see class Javadoc).
        this.discard();
    }

    private void applyAspectEffect(LivingEntity target, int type) {
        if (type == PrimalArrows.TYPE_WATER) {
            target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,
                    WATER_SLOW_DURATION, WATER_SLOW_AMPLIFIER));
        } else if (type == PrimalArrows.TYPE_ORDER) {
            target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS,
                    ORDER_WEAK_DURATION, ORDER_WEAK_AMPLIFIER));
        } else if (type == PrimalArrows.TYPE_ENTROPY) {
            target.addEffect(new MobEffectInstance(MobEffects.WITHER,
                    ENTROPY_WITHER_DURATION, ENTROPY_WITHER_AMPLIFIER));
        }
    }

    private DamageSource damageSourceFor(int type) {
        Level level = this.level();
        Entity shooter = this.getOwner();
        if (type == PrimalArrows.TYPE_AIR) {
            return new DamageSource(this.damageType(level, "air_arrow"), this, shooter);
        }
        if (type == PrimalArrows.TYPE_FIRE) {
            return new DamageSource(this.damageType(level, "fire_arrow"), this, shooter);
        }
        if (type == PrimalArrows.TYPE_ORDER) {
            return new DamageSource(this.damageType(level, "order_arrow"), this, shooter);
        }
        return level.damageSources().arrow(this, shooter);
    }

    private Holder<DamageType> damageType(Level level, String path) {
        ResourceKey<DamageType> key = ResourceKey.create(Registries.DAMAGE_TYPE,
                ResourceLocation.fromNamespaceAndPath(Mappings.NS, path));
        return level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(key);
    }

    /**
     * TC4 earth arrow: +1 knockback over the bow's punch. The vanilla punch from the stored
     * weapon stack is applied by {@code super}; the earth bonus is one extra horizontal shove.
     */
    @Override
    protected void doKnockback(LivingEntity target, DamageSource source) {
        super.doKnockback(target, source);
        if (this.getPrimalType() != PrimalArrows.TYPE_EARTH) {
            return;
        }
        Entity owner = this.getOwner();
        if (owner == null) {
            return;
        }
        double dx = target.getX() - owner.getX();
        double dz = target.getZ() - owner.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len <= 0.001) {
            return;
        }
        target.push(dx / len * EARTH_EXTRA_KNOCKBACK, 0.1, dz / len * EARTH_EXTRA_KNOCKBACK);
        target.hurtMarked = true;
    }

    /**
     * TC4 {@code EntityPrimalArrow.onCollideWithPlayer} is empty: primal arrows can never be
     * picked up, even in creative.
     */
    @Override
    protected ItemStack getDefaultPickupItem() {
        Item item = PrimalArrows.itemForType(this.getPrimalType());
        return item == null ? ItemStack.EMPTY : new ItemStack(item);
    }

    @Override
    public void playerTouch(Player player) {
        // Intentionally empty — primal arrows are not retrievable.
    }
}
