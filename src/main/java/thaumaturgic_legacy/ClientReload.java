package thaumaturgic_legacy;

/**
 * Client-only helper: the TC6 contribution lands at LOAD_COMPLETE, after the client's
 * initial resource reload, so generated language/texture files would be invisible until
 * a manual F3+T. Reload client resources once, deferred until the title screen or a
 * loaded world is up (reloading during the loading overlay stalls world load).
 * Only loaded when the physical side is the client.
 */
final class ClientReload {
    private static boolean reloadPending;
    private static boolean listenerRegistered;

    private ClientReload() {}

    static void scheduleReload() {
        reloadPending = true;
        if (!listenerRegistered) {
            listenerRegistered = true;
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                    net.neoforged.neoforge.client.event.ClientTickEvent.Post.class, event -> {
                        if (!reloadPending) return;
                        net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
                        if (minecraft == null) return;
                        boolean ready = minecraft.level != null
                                || minecraft.screen instanceof net.minecraft.client.gui.screens.TitleScreen;
                        if (ready) {
                            reloadPending = false;
                            minecraft.reloadResourcePacks();
                        }
                    });
        }
    }
}
