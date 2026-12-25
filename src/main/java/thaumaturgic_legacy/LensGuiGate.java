package thaumaturgic_legacy;

import java.lang.reflect.Field;
import java.util.Map;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client-only gate for the Thaumic Gadgets lens-change GUI.
 *
 * TG binds key.tg.lense_gui to F by default and opens GuiChangeLense
 * unconditionally, which hijacks Thaumaturge's CHANGE_FOCUS (also F) radial.
 * Per eldest directive (2026-12-23), the lens GUI stays reachable only in
 * lens context: holding the lens pouch, or wearing gear with a lens fitted.
 * Outside that context the TG key clicks are drained before its handler can
 * open the screen, and if the screen still appears it is closed immediately
 * so the focus radial wins. The TG entry itself is never removed.
 */
public final class LensGuiGate {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");
    private static final String LENSE_GUI_KEY = "key.tg.lense_gui";
    private static final String GUI_CHANGE_LENSE = "com.ancient.thaumicgadgets.gui.GuiChangeLense";
    private static final String LENSE_POUCH = "tg:pouch_lense";
    private static KeyMapping lenseGuiKey;
    private static boolean keyLookupDone;
    private static boolean loggedClose;

    private LensGuiGate() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, LensGuiGate::onClientTick);
    }

    private static void onClientTick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        try {
            if (inLensContext(mc)) return;
            KeyMapping key = lenseGuiKey();
            if (key != null) {
                while (key.consumeClick()) {
                    // drain: outside lens context F belongs to CHANGE_FOCUS
                }
            }
            if (mc.screen != null && GUI_CHANGE_LENSE.equals(innerScreenName(mc))) {
                mc.setScreen(null);
                if (!loggedClose) {
                    loggedClose = true;
                    LOG.info("[lens-gate] closed GuiChangeLense outside lens context"
                            + " (holding pouch / lens fitted required)");
                }
            }
        } catch (Throwable t) {
            LOG.warn("[lens-gate] gate failed: {}", t.toString());
        }
    }

    private static boolean inLensContext(Minecraft mc) {
        if (isLensePouch(mc.player.getMainHandItem()) || isLensePouch(mc.player.getOffhandItem())) {
            return true;
        }
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot.getType() != EquipmentSlot.Type.HUMANOID_ARMOR) continue;
            ItemStack worn = mc.player.getItemBySlot(slot);
            CustomData data = worn.get(DataComponents.CUSTOM_DATA);
            if (data != null && data.copyTag().toString().contains("lense")) return true;
        }
        return false;
    }

    private static boolean isLensePouch(ItemStack stack) {
        return !stack.isEmpty()
                && LENSE_POUCH.equals(String.valueOf(BuiltInRegistries.ITEM.getKey(stack.getItem())));
    }

    private static KeyMapping lenseGuiKey() {
        if (keyLookupDone) return lenseGuiKey;
        keyLookupDone = true;
        try {
            for (Field f : KeyMapping.class.getDeclaredFields()) {
                if (!Map.class.isAssignableFrom(f.getType())) continue;
                f.setAccessible(true);
                Map<?, ?> map = (Map<?, ?>) f.get(null);
                Object v = map.get(LENSE_GUI_KEY);
                if (v instanceof KeyMapping km) {
                    lenseGuiKey = km;
                    LOG.info("[lens-gate] found {} bound to {}", LENSE_GUI_KEY, km.getKey().getName());
                    return lenseGuiKey;
                }
            }
            LOG.info("[lens-gate] {} not found in KeyMapping registry; screen-close fallback only",
                    LENSE_GUI_KEY);
        } catch (Throwable t) {
            LOG.warn("[lens-gate] key lookup failed: {}", t.toString());
        }
        return lenseGuiKey;
    }

    private static String innerScreenName(Minecraft mc) {
        try {
            Object inner = null;
            try {
                inner = mc.screen.getClass().getMethod("legacy").invoke(mc.screen);
            } catch (NoSuchMethodException e) {
                for (Field f : mc.screen.getClass().getDeclaredFields()) {
                    f.setAccessible(true);
                    Object v = f.get(mc.screen);
                    if (v != null && v.getClass().getName().contains("GuiScreen")) {
                        inner = v;
                        break;
                    }
                }
            }
            return inner == null ? mc.screen.getClass().getName() : inner.getClass().getName();
        } catch (Throwable t) {
            return mc.screen.getClass().getName();
        }
    }
}
