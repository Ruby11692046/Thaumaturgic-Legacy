package thaumaturgic_legacy;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.ArrowLooseEvent;

/**
 * Shooting hook, ported from TC4 {@code EventHandlerEntity.bowShot} (ArrowLooseEvent) and
 * {@code ItemBowBone.onPlayerStoppedUsing} (Thaumcraft 4.2.3.5, verified by bytecode).
 *
 * <p>TC4 intercepts every bow release when the player carries primal arrows: it cancels the
 * vanilla shot and spawns {@code EntityPrimalArrow} with its own math. This port does the
 * same for primal arrows, and also applies the Bone Bow's faster draw to vanilla arrows,
 * because TC4's {@code ItemBowBone.onPlayerStoppedUsing} used the same 10-tick charge curve
 * for every arrow it fired.</p>
 *
 * <p>TC4 power curve (both bows): {@code f = charge / 10} for the Bone Bow,
 * {@code f = charge / 20} for other bows; {@code f = (f * f + 2 * f) / 3}; {@code f < 0.1}
 * declines the shot; {@code f} clamped to 1. Velocity is {@code f * 2.5} (Bone Bow) or
 * {@code f * 2.0} (other bows). Damage: base 2.1 (primal) / 2.0 (vanilla), +0.5 for the Bone
 * Bow, Power adds {@code level * 0.5 + 0.5}, full-draw non-bone shots are crits. Punch is
 * applied by the 1.21.1 enchantment system from the stored weapon stack (earth +1 is added
 * in {@link PrimalArrowEntity#doKnockback}). Flame ignites the arrow for 100 ticks.
 * Infinity: TC4 gives a 1-in-3 chance to NOT consume the arrow (the primal arrow is consumed
 * otherwise, unlike vanilla's free Infinity shot).</p>
 *
 * <p>No {@code ArrowNockEvent} handler is needed: in 1.21.1 {@code Player.getProjectile}
 * returns any {@code ArrowItem}, so primal arrows alone already satisfy a bow's draw
 * requirement (TC4 needed the hook because 1.7.10 bows only accepted vanilla arrows).</p>
 *
 * <p>Deliberate deviation: TC4's Infinity also let a Bone Bow create vanilla arrows from
 * nothing when the player had none. That bug is NOT reproduced — a Bone Bow with Infinity
 * and no arrows in the inventory fires nothing (see REPORT.md, Unverified).</p>
 */
public final class PrimalArrowHandler {

    private PrimalArrowHandler() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener(PrimalArrowHandler::onArrowLoose);
    }

    private static void onArrowLoose(ArrowLooseEvent event) {
        Player player = event.getEntity();
        Level level = event.getLevel();
        ItemStack bow = event.getBow();
        boolean boneBow = bow.getItem() instanceof BowOfBoneItem;

        // TC4: the arrow type is the meta of the FIRST primal arrow stack in the inventory.
        // Primal arrows win over vanilla arrows even when the vanilla stack is earlier.
        int slot = -1;
        int primalType = -1;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            int type = PrimalArrows.typeOf(stack.getItem());
            if (type >= 0) {
                slot = i;
                primalType = type;
                break;
            }
        }
        // TC4 ItemBowBone.onPlayerStoppedUsing fired vanilla arrows with the same 10-tick
        // curve when no primal arrows were carried, so a Bone Bow also falls back to the
        // first vanilla arrow stack. A vanilla bow with only vanilla arrows is left to vanilla.
        if (slot < 0 && boneBow) {
            for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                ItemStack stack = player.getInventory().getItem(i);
                if (!stack.isEmpty() && stack.getItem() == Items.ARROW) {
                    slot = i;
                    break;
                }
            }
        }

        if (slot < 0) {
            return; // No arrows at all (or vanilla bow with only vanilla arrows): vanilla proceeds.
        }

        int charge = event.getCharge();
        float f = boneBow ? charge / 10.0F : charge / 20.0F;
        f = (f * f + f * 2.0F) / 3.0F;
        if (f < 0.1F) {
            return; // Too weak: TC4 returns without cancelling, so vanilla also declines.
        }
        if (f > 1.0F) {
            f = 1.0F;
        }
        float velocity = boneBow ? 2.5F : 2.0F;

        ItemStack ammo = player.getInventory().getItem(slot);
        AbstractArrow arrow;
        if (primalType >= 0) {
            PrimalArrowEntity primal = new PrimalArrowEntity(PrimalArrows.primalArrowEntityType(),
                    player, level, ammo.copy(), bow, primalType);
            double damage = primal.getBaseDamage();
            if (boneBow) {
                damage += 0.5;
            }
            int power = enchLevel(level, bow, Enchantments.POWER);
            if (power > 0) {
                damage += power * 0.5 + 0.5;
            }
            primal.setBaseDamage(damage);
            if (!boneBow && f == 1.0F) {
                primal.setCritArrow(true);
            }
            arrow = primal;
        } else {
            Arrow vanilla = new Arrow(level, player, ammo.copy(), bow);
            double damage = vanilla.getBaseDamage();
            if (boneBow) {
                damage += 0.5;
            }
            int power = enchLevel(level, bow, Enchantments.POWER);
            if (power > 0) {
                damage += power * 0.5 + 0.5;
            }
            vanilla.setBaseDamage(damage);
            if (f == 1.0F) {
                vanilla.setCritArrow(true);
            }
            arrow = vanilla;
        }
        arrow.shootFromRotation(player, player.getXRot(), player.getYRot(), 0.0F, f * velocity, 1.0F);

        int flame = enchLevel(level, bow, Enchantments.FLAME);
        if (flame > 0) {
            arrow.igniteForSeconds(100);
        }

        // Bow durability (TC4: 1 per shot).
        bow.hurtAndBreak(1, player, player.getUsedItemHand() == InteractionHand.MAIN_HAND
                ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);

        // Sound (TC4 formula: pitch 1 / (rand * 0.4 + 1.2) + f * 0.5).
        level.playSound(player, player, SoundEvents.ARROW_SHOOT, SoundSource.PLAYERS, 1.0F,
                1.0F / (player.getRandom().nextFloat() * 0.4F + 1.2F) + f * 0.5F);

        // Consumption (TC4): Infinity gives a 1-in-3 chance to keep the arrow; creative never consumes.
        boolean keep = false;
        if (enchLevel(level, bow, Enchantments.INFINITY) > 0) {
            keep = player.getRandom().nextFloat() < 0.33F;
        }
        if (!player.getAbilities().instabuild && !keep) {
            ammo.shrink(1);
        }

        if (level instanceof ServerLevel serverLevel) {
            serverLevel.addFreshEntity(arrow);
        }
        // ArrowLooseEvent implements ICancellableEvent; cancel through the interface so the
        // vanilla shot does not also fire.
        ((ICancellableEvent) event).setCanceled(true);
    }

    private static int enchLevel(Level level, ItemStack stack, ResourceKey<Enchantment> key) {
        Registry<Enchantment> registry = level.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        Holder<Enchantment> holder = registry.getHolderOrThrow(key);
        return EnchantmentHelper.getItemEnchantmentLevel(holder, stack);
    }
}
