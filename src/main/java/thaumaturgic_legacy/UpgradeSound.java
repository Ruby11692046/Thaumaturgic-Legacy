package thaumaturgic_legacy;

import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;

/**
 * Resolves the golem upgrade sound across the namespaces it may be
 * registered under (Legacy Connector TC4, native TC4, Thaumaturge).
 *
 * <p>Note: this source was reconstructed from the bytecode of the
 * 2026-12-25 rebundle jar (the original .java was not in the
 * integration tree); semantics and constants match the class file.
 */
public final class UpgradeSound {
    private static final String[] NAMESPACES = {"thaumcraft_l1710", "thaumcraft", "thaumaturge"};

    private UpgradeSound() {
    }

    public static Optional<SoundEvent> resolve() {
        for (String namespace : NAMESPACES) {
            Optional<SoundEvent> sound = BuiltInRegistries.SOUND_EVENT.getOptional(
                    ResourceLocation.fromNamespaceAndPath(namespace, "upgrade"));
            if (sound.isPresent()) {
                return sound;
            }
        }
        return Optional.empty();
    }
}
