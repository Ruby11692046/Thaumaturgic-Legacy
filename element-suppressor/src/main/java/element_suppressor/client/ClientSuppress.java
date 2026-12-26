package element_suppressor.client;

import element_suppressor.ElementSuppressor;
import element_suppressor.api.SuppressionRegistry;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Client-only GUI block. Loaded only when the physical side is the client
 * (see ElementSuppressorMod), so a dedicated server never touches Screen.
 */
public final class ClientSuppress {
    private ClientSuppress() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(ClientSuppress::onScreenOpening);
    }

    static void onScreenOpening(ScreenEvent.Opening event) {
        Screen screen = event.getNewScreen();
        if (screen == null) return;
        if (SuppressionRegistry.isScreenClassSuppressed(screen.getClass().getName())) {
            event.setCanceled(true);
            return;
        }
        if (screen instanceof AbstractContainerScreen<?> containerScreen
                && ElementSuppressor.isMenuSuppressed(containerScreen.getMenu())) {
            event.setCanceled(true);
        }
    }
}
