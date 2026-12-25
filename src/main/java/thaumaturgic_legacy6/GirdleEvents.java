package thaumaturgic_legacy6;

import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/** NeoForge event handlers for the Thaumostatic Girdle. */
public final class GirdleEvents {

    private GirdleEvents() {
    }

    /**
     * On logout, restore the baseline flyingSpeed and drop boost state
     * so no baseline/counter survives into the next session (the boosted
     * flyingSpeed would otherwise persist in player data while the
     * in-memory baseline is gone after a restart). Fall protection needs
     * no event: TC4 decays fallDistance in the worn tick itself.
     */
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        ThaumostaticGirdleItem.stopBoost(event.getEntity());
    }
}
