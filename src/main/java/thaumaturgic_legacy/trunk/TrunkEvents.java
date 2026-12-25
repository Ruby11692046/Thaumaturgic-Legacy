package thaumaturgic_legacy.trunk;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;

/**
 * Game-bus hooks: golem-bell LEFT-click retrieval (original
 * ItemGolemBell.onLeftClickEntity) and Fire-upgrade owner defence trigger.
 */
public final class TrunkEvents {

    private TrunkEvents() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(TrunkEvents::onAttackEntity);
        NeoForge.EVENT_BUS.addListener(TrunkEvents::onLivingDamage);
    }

    private static void onAttackEntity(AttackEntityEvent event) {
        Player player = event.getEntity();
        if (player.level().isClientSide
                || !(event.getTarget() instanceof TravelingTrunkEntity trunk)) {
            return;
        }
        if (TravelingTrunkEntity.isGolemBell(player.getMainHandItem())) {
            // Bell left-click retrieves instead of damaging; Water + non-owner
            // is blocked inside onBellLeftClick and still cancels the attack.
            trunk.onBellLeftClick(player);
            event.setCanceled(true);
        }
    }

    private static void onLivingDamage(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer owner)
                || !(event.getSource().getEntity() instanceof LivingEntity attacker)) {
            return;
        }
        if (owner.level() instanceof ServerLevel serverLevel) {
            for (TravelingTrunkEntity trunk : serverLevel.getEntitiesOfClass(
                    TravelingTrunkEntity.class, owner.getBoundingBox().inflate(64.0))) {
                if (trunk.isOwner(owner)) {
                    trunk.onOwnerAttacked(attacker);
                }
            }
        }
    }
}
