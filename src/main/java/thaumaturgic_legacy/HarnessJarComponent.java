package thaumaturgic_legacy;

import java.util.function.Supplier;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Replacement storage for the fuel jar held by Thaumaturge's Thaumostatic
 * Harness.
 *
 * Thaumaturge 1.1.1 stores the jar in its own
 * {@code thaumaturge:harness_jar} component typed
 * {@code DataComponentType<ItemStack>}. ItemStack overrides neither equals
 * nor hashCode, so NeoForge's {@code CommonHooks.validateComponent} rejects
 * that value whenever {@code SharedConstants.IS_RUNNING_IN_IDE} is true
 * (dev/IDE launches): inserting a jar crashes the client in
 * {@code ThaumostaticHarnessItem.setJar}. In normal launches the validation
 * does not run, but component equality/diff-sync still degrade to identity.
 *
 * This component holds the same single jar as an
 * {@link ItemContainerContents} (the same value type Thaumaturge itself uses
 * for {@code POUCH_CONTENTS}, and vanilla uses for {@code CONTAINER}), which
 * implements equals/hashCode and passes validation in every launch mode.
 * {@code ThaumostaticHarnessJarMixin} reroutes getJar/setJar to it and
 * migrates any pre-existing {@code thaumaturge:harness_jar} value on read.
 * This restores the harness's intended behaviour; it adds no Legacy-specific
 * gameplay element.
 */
public final class HarnessJarComponent {
    private static final DeferredRegister<DataComponentType<?>> COMPONENTS =
            DeferredRegister.create(Registries.DATA_COMPONENT_TYPE, ThaumaturgicLegacyMod.MOD_ID);

    public static final Supplier<DataComponentType<ItemContainerContents>> HARNESS_JAR_CONTENTS =
            COMPONENTS.register("harness_jar_contents",
                    () -> DataComponentType.<ItemContainerContents>builder()
                            .persistent(ItemContainerContents.CODEC)
                            .networkSynchronized(ItemContainerContents.STREAM_CODEC)
                            .cacheEncoding()
                            .build());

    private HarnessJarComponent() {
    }

    public static void register(IEventBus modBus) {
        COMPONENTS.register(modBus);
    }
}
