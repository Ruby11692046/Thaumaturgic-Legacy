package thaumaturgic_legacy.trunk;

import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import thaumaturgic_legacy.ThaumaturgicLegacyMod;

/**
 * Registration under the tree's own namespace (thaumaturgic_legacy), following
 * the Thaumaturge TTEntities/TTMenus shapes verified against the 1.1.1 jar:
 * MobCategory.MISC, sized 0.8x0.8, fireImmune, clientTrackingRange 8,
 * updateInterval 3; menu via IMenuTypeExtension.create.
 */
public final class TrunkRegistration {

    private static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.ENTITY_TYPE, ThaumaturgicLegacyMod.MOD_ID);
    private static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(Registries.ITEM, ThaumaturgicLegacyMod.MOD_ID);
    private static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, ThaumaturgicLegacyMod.MOD_ID);

    public static final Supplier<EntityType<TravelingTrunkEntity>> TRAVELING_TRUNK =
            ENTITIES.register("traveling_trunk", () -> EntityType.Builder
                    .<TravelingTrunkEntity>of(TravelingTrunkEntity::new, MobCategory.MISC)
                    .sized(0.8F, 0.8F)
                    .fireImmune()
                    .clientTrackingRange(8)
                    .updateInterval(3)
                    .build("traveling_trunk"));

    public static final Supplier<Item> TRUNK_SPAWNER =
            ITEMS.register("trunk_spawner",
                    () -> new ItemTrunkSpawner(new Item.Properties().stacksTo(1)));

    public static final Supplier<MenuType<TravelingTrunkMenu>> TRUNK_MENU =
            MENUS.register("traveling_trunk",
                    () -> IMenuTypeExtension.create(TravelingTrunkMenu::new));

    private TrunkRegistration() {}

    public static void register(IEventBus modBus) {
        ENTITIES.register(modBus);
        ITEMS.register(modBus);
        MENUS.register(modBus);
        modBus.addListener(TrunkRegistration::onAttributeCreation);
    }

    private static void onAttributeCreation(EntityAttributeCreationEvent event) {
        event.put(TRAVELING_TRUNK.get(), TravelingTrunkEntity.createAttributes().build());
    }
}
