package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.research.scan.IScannable;
import com.leclowndu93150.thaumaturge.api.research.scan.ScanTarget;
import java.util.HashMap;
import java.util.Map;
import legacyconnector.v1_7_10.net.minecraft.entity.Entity;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_7_10.net.minecraft.item.Item;
import legacyconnector.v1_7_10.net.minecraft.item.ItemStack;
import legacyconnector.v1_7_10.net.minecraft.world.World;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.kylepitcock.legacyconnector.api.LegacyItems;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import org.kylepitcock.legacyconnector.v1_7_10.bridge.EntityBridge;

/**
 * Runs TC4 scan-event handlers (real TC4 + addons) behind Thaumaturge's
 * thaumometer: a handler claiming the target makes it scannable; the scan
 * advances the research whose item/entity trigger matches the reported
 * phenomena (conversion also emits scanned-key requirements for triggers, so
 * both routes agree), and marks the phenomena complete on the legacy side.
 * Handlers are reached reflectively through {@link Tc4}.
 */
final class LegacyScanBridge implements IScannable {

    private static Map<ResourceLocation, String> itemTriggerIndex;
    private static Map<String, String> entityTriggerIndex;

    private static synchronized void buildIndex() {
        if (itemTriggerIndex != null) return;
        itemTriggerIndex = new HashMap<>();
        entityTriggerIndex = new HashMap<>();
        for (Tc4.ResearchDto dto : Harvester.model.coreEntries) index(dto);
        for (Tc4.ResearchDto dto : Harvester.model.entries) index(dto);
    }

    private static void index(Tc4.ResearchDto dto) {
        for (ItemStack trigger : dto.itemTriggers()) {
            net.minecraft.world.item.ItemStack modern = Mappings.modernStack(trigger);
            if (!modern.isEmpty()) {
                itemTriggerIndex.putIfAbsent(BuiltInRegistries.ITEM.getKey(modern.getItem()), dto.key());
            }
        }
        for (String entityName : dto.entityTriggers()) {
            entityTriggerIndex.putIfAbsent(entityName, dto.key());
        }
    }

    private Tc4.ScanResultDto claim(Player player, ScanTarget target) {
        if (!(player instanceof ServerPlayer server)) return null;
        Entity wrapped = EntityBridge.wrap(server);
        if (!(wrapped instanceof EntityPlayer legacyPlayer)) return null;
        World world = legacyPlayer.worldObj;
        ItemStack legacyStack = null;
        net.minecraft.world.item.ItemStack carried = target.carriedStack();
        if (carried != null && !carried.isEmpty()) {
            legacyStack = (ItemStack) LegacyItems.toLegacy(carried, LegacyVersion.V1_7_10);
        }
        for (Object handler : Tc4.scanHandlers()) {
            Tc4.ScanResultDto result = Tc4.scanPhenomena(handler, legacyStack, world, legacyPlayer);
            if (result != null) return result;
        }
        return null;
    }

    @Override
    public boolean matches(Player player, ScanTarget target) {
        return Harvester.thaumcraftPresent && claim(player, target) != null;
    }

    @Override
    public ResourceLocation research(Player player, ScanTarget target) {
        Tc4.ScanResultDto result = claim(player, target);
        if (result == null) return null;
        buildIndex();
        String key = null;
        if (result.entity() instanceof Entity legacyEntity) {
            String name = EntityBridge.legacyName(legacyEntity);
            if (name != null) key = entityTriggerIndex.get(name);
        }
        if (key == null && result.id() > 0) {
            Item item = Item.getItemById(result.id());
            if (item != null) {
                net.minecraft.world.item.ItemStack modern =
                        Mappings.modernStack(new ItemStack(item, 1, result.meta()));
                if (!modern.isEmpty()) key = itemTriggerIndex.get(BuiltInRegistries.ITEM.getKey(modern.getItem()));
            }
        }
        return key == null ? null : Mappings.resolveResearch(key);
    }

    @Override
    public void onScanned(Player player, ScanTarget target) {
        Tc4.ScanResultDto result = claim(player, target);
        if (result != null && result.phenomena() != null) {
            Tc4.completeScannedPhenomena(player.getGameProfile().getName(), result.phenomena());
        }
        if (player instanceof ServerPlayer server) Tc4Handler.syncResearch(server);
    }
}
