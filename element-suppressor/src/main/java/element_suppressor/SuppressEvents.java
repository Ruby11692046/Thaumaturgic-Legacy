package element_suppressor;

import element_suppressor.api.Scope;
import element_suppressor.api.SuppressionRegistry;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.Unbreakable;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.armortrim.ArmorTrim;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The enforcement core. Each handler maps to one scope; see README for what
 * each scope can and cannot reach. Registration is never modified.
 */
public final class SuppressEvents {
    private static final Logger LOGGER = LoggerFactory.getLogger("ElementSuppressor");

    private SuppressEvents() {}

    // ---- DISPLAY: creative tabs (parent + search) -------------------------
    // Generalizes Thaumaturgic Legacy's onBuildTabContents removal half:
    // suppressed stacks are removed, and a rule replacement (if any) is
    // offered in their place, mirroring Legacy's focus/wand substitution.
    public static void onBuildTabContents(BuildCreativeModeTabContentsEvent event) {
        if (SuppressionRegistry.size() == 0) return;
        List<ItemStack> removals = new ArrayList<>();
        List<ItemStack> replacements = new ArrayList<>();
        // Parent and search entries are separate sets in NeoForge: an entry
        // added SEARCH_TAB_ONLY (or a component variant present only on the
        // search side) never appears in getParentEntries(), so both sets
        // must be scanned or suppressed stacks survive in the search tab.
        collectTabRemovals(event.getParentEntries(), removals, replacements);
        collectTabRemovals(event.getSearchEntries(), removals, replacements);
        for (ItemStack removal : removals) {
            // PARENT_AND_SEARCH_TABS removes the equal entry from both sets;
            // removing an already-removed equal entry is a no-op.
            removeFromTab(event, removal);
        }
        for (ItemStack replacement : replacements) {
            acceptReplacement(event, replacement);
        }
        // Diagnostic: with rules loaded, a tab that should lose entries but
        // logs nothing here means the removal path never saw them (tab built
        // before rules registered, entries added after LOWEST, ...). Only
        // tabs that actually changed are logged, so this stays a handful of
        // lines per tab rebuild.
        if (!removals.isEmpty() || !replacements.isEmpty()) {
            LOGGER.info("ElementSuppressor tab {}: removed {} entr(ies), offered {} replacement(s)",
                    event.getTabKey().location(), removals.size(), replacements.size());
        }
        // Empty-tab spec: a CATEGORY tab whose parent entries were all
        // removed reports shouldDisplay() == false in vanilla
        // (hasAnyItems() on the emptied displayItems), so the tab and its
        // icon disappear with no extra work here. Non-CATEGORY tabs
        // (search / inventory / hotbar) always display by design, a tab's
        // own registry id is not a DISPLAY target, and the icon stack is
        // not a tab entry: if a tab keeps any entry, its icon stays even
        // when the icon item itself is DISPLAY-suppressed. There is no
        // icon setter in the tab API, so that last case is documented
        // behaviour, not something this handler rewrites.
        if (!removals.isEmpty() && event.getParentEntries().isEmpty()) {
            LOGGER.debug("Creative tab {} emptied by DISPLAY rules; "
                    + "a CATEGORY tab now hides itself (shouldDisplay=false)",
                    event.getTabKey().location());
        }
    }

    private static void collectTabRemovals(Iterable<ItemStack> entries,
            List<ItemStack> removals, List<ItemStack> replacements) {
        for (ItemStack stack : entries) {
            ResourceLocation id = ElementSuppressor.itemId(stack);
            if (id == null) continue;
            // A BlockItem stack carries two ids: its item id and its
            // block's id, which differ whenever the block item was
            // registered under another name. A DISPLAY rule naming the
            // block id must still remove the stack (and may name the
            // replacement), so both ids are consulted; an exempt rule on
            // either id wins. See SuppressionRegistry.isSuppressedEither.
            String blockId = blockIdOf(stack);
            if (!SuppressionRegistry.isSuppressedEither(
                    id.toString(), blockId, Scope.DISPLAY)) continue;
            removals.add(stack);
            String replacement = SuppressionRegistry.replacementForEither(
                    id.toString(), blockId, Scope.DISPLAY);
            if (replacement == null) continue;
            ItemStack substitute = stackFor(replacement, 1);
            if (substitute.isEmpty()) continue;
            // A replacement that is itself DISPLAY-suppressed by another
            // rule (by item id or by its block id) must not be offered
            // back into the tab.
            ResourceLocation substituteId = ElementSuppressor.itemId(substitute);
            if (SuppressionRegistry.isSuppressedEither(
                    substituteId == null ? replacement : substituteId.toString(),
                    blockIdOf(substitute), Scope.DISPLAY)) continue;
            // The same suppressed target seen on both the parent and search
            // side (or several targets mapping to one replacement) must not
            // add the substitute twice.
            boolean alreadyQueued = false;
            for (ItemStack queued : replacements) {
                if (ItemStack.isSameItemSameComponents(queued, substitute)) {
                    alreadyQueued = true;
                    break;
                }
            }
            if (!alreadyQueued) replacements.add(substitute);
        }
    }

    /**
     * Offer a replacement stack to the tab, adding it only to the side(s)
     * where an equal entry is not already present. A plain
     * PARENT_AND_SEARCH_TABS accept throws on the parent side when the
     * entry already exists there and then never reaches the search side,
     * leaving the replacement unsearchable; checking presence first and
     * accepting with the missing side's visibility avoids both that and
     * duplicate entries.
     */
    private static void acceptReplacement(BuildCreativeModeTabContentsEvent event,
            ItemStack replacement) {
        boolean inParent = containsSame(event.getParentEntries(), replacement);
        boolean inSearch = containsSame(event.getSearchEntries(), replacement);
        try {
            if (!inParent && !inSearch) {
                acceptIntoTab(event, replacement, "PARENT_AND_SEARCH_TABS");
            } else if (inParent && !inSearch) {
                acceptIntoTab(event, replacement, "SEARCH_TAB_ONLY");
            } else if (!inParent) {
                acceptIntoTab(event, replacement, "PARENT_TAB_ONLY");
            }
            // Present on both sides: nothing to add.
        } catch (IllegalArgumentException ignored) {
            // Entry appeared between the presence check and the accept
            // (same duplicate handling as Legacy); the tab already has it.
        }
    }

    private static boolean containsSame(Iterable<ItemStack> entries, ItemStack stack) {
        for (ItemStack entry : entries) {
            if (ItemStack.isSameItemSameComponents(entry, stack)) return true;
        }
        return false;
    }

    // ---- USE / GUI: interactions ------------------------------------------
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (ElementSuppressor.isItemSuppressed(event.getItemStack(), Scope.USE)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        BlockState state = event.getLevel().getBlockState(event.getPos());
        boolean heldSuppressed = ElementSuppressor.isItemSuppressed(event.getItemStack(), Scope.USE);
        boolean blockSuppressed = ElementSuppressor.isBlockSuppressed(state, Scope.USE)
                || ElementSuppressor.isBlockSuppressed(state, Scope.GUI);
        if (heldSuppressed || blockSuppressed) {
            // Deny both halves: the held item must not act, and the placed
            // block must not open its GUI / run its use logic.
            event.setUseItem(TriState.FALSE);
            event.setUseBlock(TriState.FALSE);
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (ElementSuppressor.isItemSuppressed(event.getItemStack(), Scope.USE)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    public static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (ElementSuppressor.isItemSuppressed(event.getItemStack(), Scope.USE)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    // ---- USE: placing a suppressed block ----------------------------------
    public static void onEntityPlace(BlockEvent.EntityPlaceEvent event) {
        if (ElementSuppressor.isBlockSuppressed(event.getPlacedBlock(), Scope.USE)) {
            event.setCanceled(true);
        }
    }

    // ---- ACQUIRE / CONVERT: pickup ----------------------------------------
    public static void onPickupPre(ItemEntityPickupEvent.Pre event) {
        ItemStack stack = event.getItemEntity().getItem();
        ResourceLocation id = ElementSuppressor.itemId(stack);
        if (id == null) return;
        if (ElementSuppressor.isSuppressed(id, Scope.CONVERT)) {
            String replacement = SuppressionRegistry.replacementFor(id.toString(), Scope.CONVERT);
            if (replacement != null) {
                ItemStack substitute = stackFor(replacement, stack);
                if (!substitute.isEmpty()) {
                    event.getItemEntity().setItem(substitute);
                    return; // converted on the ground; pickup proceeds
                }
            }
            event.setCanPickup(TriState.FALSE);
            return;
        }
        if (ElementSuppressor.isSuppressed(id, Scope.ACQUIRE)) {
            event.setCanPickup(TriState.FALSE);
        }
    }

    // ---- CONVERT (inventory) + GUI (menu close), server side --------------
    // PlayerContainerEvent.Open is not cancellable in NeoForge, so a menu
    // opened by other means is closed on the next ticks instead; the client
    // ScreenEvent.Opening handler stops the screen itself from showing.
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        Player player = event.getEntity();
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        if (player.tickCount % 5 == 0 && player.containerMenu != player.inventoryMenu) {
            // isMenuSuppressed(menu) is getType()-safe: type-less menus
            // (inventory-like) are left alone.
            if (ElementSuppressor.isMenuSuppressed(player.containerMenu)) {
                serverPlayer.closeContainer();
            }
        }
        if (player.tickCount % 20 != 0) return;
        Inventory inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            ResourceLocation id = ElementSuppressor.itemId(stack);
            if (id == null || !ElementSuppressor.isSuppressed(id, Scope.CONVERT)) continue;
            String replacement = SuppressionRegistry.replacementFor(id.toString(), Scope.CONVERT);
            if (replacement == null) {
                inventory.setItem(i, ItemStack.EMPTY);
                LOGGER.debug("Removed suppressed stack {} from {}", id, player.getName().getString());
            } else {
                ItemStack substitute = stackFor(replacement, stack);
                // Components/NBT of the original are not carried over; rules
                // needing data-preserving conversion belong in the owning mod
                // (as Legacy does for foci/essentia), using isSuppressed().
                inventory.setItem(i, substitute);
            }
        }
    }

    // CreativeModeTab.TabVisibility is protected in vanilla and made public by
    // NeoForge's access transformer (META-INF/accesstransformer.cfg in the
    // NeoForge jar), so in a normal dev environment these are direct calls:
    //   event.remove(stack, CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS)
    // This build compiles against the unpatched merged jar, hence reflection.
    private static Object tabVisibility(String name) {
        try {
            Class<?> visibility = Class.forName(
                    "net.minecraft.world.item.CreativeModeTab$TabVisibility");
            return visibility.getField(name).get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("TabVisibility not accessible", e);
        }
    }

    private static void removeFromTab(BuildCreativeModeTabContentsEvent event, ItemStack stack) {
        try {
            event.getClass().getMethod("remove", ItemStack.class,
                    Class.forName("net.minecraft.world.item.CreativeModeTab$TabVisibility"))
                    .invoke(event, stack, tabVisibility("PARENT_AND_SEARCH_TABS"));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("tab removal failed", e);
        }
    }

    private static void acceptIntoTab(BuildCreativeModeTabContentsEvent event, ItemStack stack,
            String visibility) {
        try {
            event.getClass().getMethod("accept", ItemStack.class,
                    Class.forName("net.minecraft.world.item.CreativeModeTab$TabVisibility"))
                    .invoke(event, stack, tabVisibility(visibility));
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof IllegalArgumentException iae) throw iae;
            throw new IllegalStateException("tab accept failed", e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("tab accept failed", e);
        }
    }

    /** Block registry id of a BlockItem stack, or null for plain items. */
    private static String blockIdOf(ItemStack stack) {
        if (stack.getItem() instanceof BlockItem blockItem) {
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(blockItem.getBlock());
            return blockId == null ? null : blockId.toString();
        }
        return null;
    }

    static ItemStack stackFor(String elementId, int count) {
        ResourceLocation id = ResourceLocation.tryParse(elementId);
        if (id == null) return ItemStack.EMPTY;
        Item item = BuiltInRegistries.ITEM.get(id);
        if (item == null || item == Items.AIR) {
            // The id may name a block whose BlockItem is registered under
            // a different item id; resolve through the block registry so a
            // block-id replacement still produces its item form.
            Block block = BuiltInRegistries.BLOCK.get(id);
            item = block == null ? null : block.asItem();
            if (item == null || item == Items.AIR) return ItemStack.EMPTY;
        }
        return new ItemStack(item, Math.max(1, count));
    }

    /**
     * Convert path: build the replacement stack for {@code source}, keeping
     * the count and carrying over generic vanilla components (see
     * {@link #carryOverGenericComponents}). DISPLAY tab substitution uses the
     * plain {@link #stackFor(String, int)} instead: a tab entry is a template,
     * not a player's stack, so nothing is carried there.
     */
    static ItemStack stackFor(String elementId, ItemStack source) {
        ItemStack substitute = stackFor(elementId, source.getCount());
        if (!substitute.isEmpty()) {
            carryOverGenericComponents(source, substitute);
        }
        return substitute;
    }

    /**
     * Carry over the generic vanilla components that keep their meaning on
     * any replacement item, so a convert does not silently strip player
     * investment (D7: damage / enchantments / custom name / repair cost).
     *
     * <p>Allowlist only. Anything not listed here is NOT carried, in
     * particular: CUSTOM_DATA / ENTITY_DATA / BLOCK_ENTITY_DATA /
     * BUCKET_ENTITY_DATA and every mod-registered component type (mod-specific
     * data stays the owning mod's responsibility, via isSuppressed());
     * CONTAINER / BUNDLE_CONTENTS / CHARGED_PROJECTILES (contents);
     * ATTRIBUTE_MODIFIERS / TOOL / FOOD / MAX_DAMAGE / MAX_STACK_SIZE /
     * RARITY / ITEM_NAME (the replacement item's own identity and stats);
     * CUSTOM_MODEL_DATA (the replacement's model predicates differ);
     * PROFILE / MAP_* / BANNER_PATTERNS / BLOCK_STATE and similar
     * identity/content components; CAN_PLACE_ON / CAN_BREAK (adventure-mode
     * restrictions tied to the source item).
     *
     * <p>Enchantments are copied as-is without an applicability check:
     * vanilla stores any enchantment component on any stack, and an
     * enchantment the replacement does not support is simply inert rather
     * than destroyed.
     */
    static void carryOverGenericComponents(ItemStack source, ItemStack target) {
        // Damage only makes sense on a damageable replacement, and must not
        // exceed its max damage (the source may have had a larger pool).
        if (target.isDamageableItem()) {
            int damage = source.getDamageValue();
            if (damage > 0) {
                target.set(DataComponents.DAMAGE,
                        Math.min(damage, target.getMaxDamage()));
            }
        }
        Unbreakable unbreakable = source.get(DataComponents.UNBREAKABLE);
        if (unbreakable != null) {
            target.set(DataComponents.UNBREAKABLE, unbreakable);
        }
        ItemEnchantments enchantments = source.getOrDefault(
                DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (!enchantments.isEmpty()) {
            target.set(DataComponents.ENCHANTMENTS, enchantments);
        }
        ItemEnchantments stored = source.getOrDefault(
                DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (!stored.isEmpty()) {
            target.set(DataComponents.STORED_ENCHANTMENTS, stored);
        }
        Component customName = source.get(DataComponents.CUSTOM_NAME);
        if (customName != null) {
            target.set(DataComponents.CUSTOM_NAME, customName);
        }
        ItemLore lore = source.get(DataComponents.LORE);
        if (lore != null && !lore.lines().isEmpty()) {
            target.set(DataComponents.LORE, lore);
        }
        Integer repairCost = source.get(DataComponents.REPAIR_COST);
        if (repairCost != null && repairCost > 0) {
            target.set(DataComponents.REPAIR_COST, repairCost);
        }
        DyedItemColor dyedColor = source.get(DataComponents.DYED_COLOR);
        if (dyedColor != null) {
            target.set(DataComponents.DYED_COLOR, dyedColor);
        }
        ArmorTrim trim = source.get(DataComponents.TRIM);
        if (trim != null) {
            target.set(DataComponents.TRIM, trim);
        }
        Boolean glintOverride = source.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
        if (glintOverride != null) {
            target.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, glintOverride);
        }
    }
}
