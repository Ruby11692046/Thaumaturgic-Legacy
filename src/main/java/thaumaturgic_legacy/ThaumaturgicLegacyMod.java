package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.research.ResearchEvent;
import com.leclowndu93150.thaumaturge.api.research.scan.ScanningManager;
import com.mojang.brigadier.CommandDispatcher;
import java.util.ArrayList;
import java.util.List;
import legacyconnector.v1_7_10.net.minecraft.item.ItemStack;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import org.kylepitcock.legacyconnector.api.LegacyItems;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import thaumaturgic_legacy.trunk.TrunkEvents;
import thaumaturgic_legacy.trunk.TrunkRegistration;

/**
 * Thaumaturgic Legacy: converts the real TC4 + TC4 addons and TC6 + TC6 addons running
 * through Legacy Connector into Thaumaturge form (research, recipes, aspects, scans),
 * functionally neutralizing the duplicate Thaumcraft systems. The bridge jar contains
 * only its own code; TC4 is user-supplied in mods/1.7.10 and TC6 in mods/1.12.2.
 */
@Mod(ThaumaturgicLegacyMod.MOD_ID)
public final class ThaumaturgicLegacyMod {
    public static final String MOD_ID = "thaumaturgic_legacy";

    private static final DeferredRegister<RecipeSerializer<?>> RECIPE_SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, MOD_ID);
    static final Supplier<RecipeSerializer<VanillaInfusionEnchantmentRecipe>>
            VANILLA_INFUSION_ENCHANTMENT = RECIPE_SERIALIZERS.register(
                    "vanilla_infusion_enchantment",
                    () -> VanillaInfusionEnchantmentRecipe.SERIALIZER);

    public ThaumaturgicLegacyMod(IEventBus modBus) {
        RECIPE_SERIALIZERS.register(modBus);
        HarnessJarComponent.register(modBus);
        TrunkRegistration.register(modBus);
        TrunkEvents.register();
        thaumaturgic_legacy6.GirdleRegistration.register(modBus);
        WorldgenGate.apply("construct");
        modBus.addListener(this::onCommonSetup);
        NeoForge.EVENT_BUS.addListener(this::onServerStarting);
        modBus.addListener(this::onAddPackFinders);
        modBus.addListener(this::onBuildTabContents);
        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(this::onPlayerLogin);
        NeoForge.EVENT_BUS.addListener(this::onResearchCompleted);
        ScanningManager.register(new LegacyScanBridge());
        registerDefaultSuppressionRules();
        NeoForge.EVENT_BUS.addListener(this::onPlayerTick);
        // LOWEST so Legacy Connector's ChestLootBridge (default priority)
        // has already added its pool before the duplicate TC4 entries are
        // removed; Thaumaturge treasure loot stays authoritative.
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST,
                LootBridgeDedup::onLootTableLoad);
        FocusEffects.register();
        GolemSealBridge.register();
        if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient()) {
            LensGuiGate.register();
        }
    }

    private void onCommonSetup(net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent event) {
        WorldgenGate.apply("commonSetup");
    }

    private void onServerStarting(net.neoforged.neoforge.event.server.ServerStartingEvent event) {
        WorldgenGate.apply("serverStarting");
    }

    /**
     * Registers the jar-bundled default suppression rules with
     * element-suppressor when that library is present, so suppression is
     * active even without config/element_suppressor.json. The optional
     * dependency (ordering AFTER) makes the suppressor load first, so its
     * config rules are registered before the defaults and win replacement
     * lookups / carve out via exempt. SuppressionDefaults is the only
     * bridge class referencing suppressor types and is only touched behind
     * the isLoaded check, keeping Legacy standalone-startable without it.
     */
    private static void registerDefaultSuppressionRules() {
        var log = org.slf4j.LoggerFactory.getLogger("ThaumaturgicLegacy");
        if (!net.neoforged.fml.ModList.get().isLoaded("element_suppressor")) {
            log.info("element_suppressor not loaded; default suppression rules not registered "
                    + "(duplicate Thaumcraft content will not be suppressed)");
            return;
        }
        if (!BridgeConfig.registerDefaultSuppressionRules()) {
            log.info("registerDefaultSuppressionRules=false in "
                    + "config/thaumaturgic_legacy.properties; default suppression rules "
                    + "not registered (config/element_suppressor.json only)");
            return;
        }
        SuppressionDefaults.register();
    }

    /**
     * Converts legacy focus and essentia-item stacks in player inventories to their
     * Thaumaturge equivalents (bridge foci socketable on Thaumaturge wands; phials and
     * crystals carrying their aspects). Runs once per second per player.
     */
    private void onPlayerTick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) return;
        if (player.tickCount % 20 != 0) return;
        // Mid-session trigger for native auto-completions (base_infusion
        // after unlock_infusion completes in play). ResearchEvent.Completed
        // cannot serve here: ResearchManager.complete posts it as a
        // cancellable veto check before markComplete, so the trigger is
        // not yet complete inside the listener. The sweep is a single
        // hasCompleted check once the entry is done.
        try {
            AutoUnlockGates.applyNativeAutoCompletions(player);
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger("ThaumaturgicLegacy")
                    .warn("Native auto-completion sweep failed: {}", t.toString());
        }
        try {
            EssentiaItems.convertInventory(player);
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger("ThaumaturgicLegacy")
                    .warn("Essentia item inventory conversion failed: {}", t.toString());
        }
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            net.minecraft.world.item.ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;
            try {
                convertFocusSlot(player, inventory, i, stack);
            } catch (Throwable t) {
                org.slf4j.LoggerFactory.getLogger("ThaumaturgicLegacy")
                        .warn("Focus inventory conversion failed for slot {}: {}", i, t.toString());
            }
        }
    }

    private void convertFocusSlot(net.minecraft.server.level.ServerPlayer player,
                                  net.minecraft.world.entity.player.Inventory inventory, int i,
                                  net.minecraft.world.item.ItemStack stack) {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (id == null) return;
            net.minecraft.world.item.ItemStack replacement = null;
            if (Foci.isLegacyFocus(id)) {
                replacement = Foci.mapFocusStack(stack);
            } else if (id.toString().equals("thaumicaugmentation:focus_ancient")) {
                Object legacy = LegacyItems.toLegacy(stack, LegacyVersion.V1_12_2);
                replacement = legacy == null ? null : Foci.convertTc6FocusStack(legacy, stack);
            } else if (id.getNamespace().equals("thaumcraft")
                    && (id.getPath().equals("focus") || id.getPath().startsWith("focus_"))) {
                Object legacy = LegacyItems.toLegacy(stack, LegacyVersion.V1_12_2);
                if (legacy != null) {
                    net.minecraft.world.item.ItemStack mapped = Mappings6.modernStack6(legacy);
                    replacement = mapped.isEmpty() ? null : Foci.convertTc6FocusStack(legacy, mapped);
                }
            }
            if (replacement != null && !replacement.isEmpty()) {
                var spell = com.leclowndu93150.thaumaturge.api.spell.Spells.spellOf(replacement);
                if (spell != null) {
                    var sanitized = Foci.sanitize(spell, player.level().registryAccess());
                    if (sanitized != spell) {
                        com.leclowndu93150.thaumaturge.api.spell.Spells.setSpell(replacement, sanitized);
                    }
                }
            }
            if (replacement != null && !replacement.isEmpty() && replacement.getItem() != stack.getItem()) {
                inventory.setItem(i, replacement);
            }
    }

    private void onAddPackFinders(AddPackFindersEvent event) {
        GeneratedPack.onAddPackFinders(event);
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        BridgeCommands.register(dispatcher);
    }

    /** Grants TC6 entry reward items (Thaumaturge entries have no reward-item field). */
    private void onResearchCompleted(ResearchEvent.Completed event) {
        if (!(event.player() instanceof net.minecraft.server.level.ServerPlayer player)) return;
        List<net.minecraft.world.item.ItemStack> rewards = Harvester6.rewards.get(event.research());
        if (rewards == null) return;
        for (net.minecraft.world.item.ItemStack reward : rewards) {
            if (!player.getInventory().add(reward.copy())) player.drop(reward.copy(), false);
        }
    }

    private void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            // Retry in case TC4's proxy was not reachable at harvest time;
            // idempotent once installed.
            Tc4StateOverride.install();
            Tc4Handler.syncResearch(player);
            Tc6Handler.syncResearch(player);
        }
    }

    /**
     * Neutralizes duplicate Thaumcraft content in creative tabs: core-mapped
     * thaumcraft: items are removed (their Thaumaturge equivalents live in
     * Thaumaturge's own tabs), legacy TC4 wand stacks are replaced with proper
     * Thaumaturge wands carrying cap/rod data, legacy wand cap/rod items are
     * replaced with the mapped part items, and the TC6 thaumonomicon / research
     * table surfaces are hidden so Thaumaturge's book stays the progression surface.
     */
    private void onBuildTabContents(BuildCreativeModeTabContentsEvent event) {
        if (!Harvester.thaumcraftPresent && !Harvester6.thaumcraftPresent) return;
        List<net.minecraft.world.item.ItemStack> replacements = new ArrayList<>();
        List<net.minecraft.world.item.ItemStack> removals = new ArrayList<>();
        // Scan search-only entries too: a SEARCH_TAB_ONLY legacy stack never
        // appears in getParentEntries, so removal/replacement would miss it.
        // The same stack object can sit in both sets; identity-dedupe so its
        // replacement is only accepted once.
        java.util.Set<net.minecraft.world.item.ItemStack> scanned =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        List<net.minecraft.world.item.ItemStack> entries = new ArrayList<>();
        for (net.minecraft.world.item.ItemStack stack : event.getParentEntries()) {
            if (scanned.add(stack)) entries.add(stack);
        }
        for (net.minecraft.world.item.ItemStack stack : event.getSearchEntries()) {
            if (scanned.add(stack)) entries.add(stack);
        }
        for (net.minecraft.world.item.ItemStack stack : entries) {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (id == null) continue;
            if (Foci.isLegacyFocus(id)) {
                net.minecraft.world.item.ItemStack focus = Foci.mapFocusStack(stack);
                if (focus != null) replacements.add(focus);
                removals.add(stack);
                continue;
            }
            if (!Mappings.isThaumcraftDisplayNamespace(id)) continue;
            String path = id.getPath();
            boolean plainThaumcraft = id.getNamespace().equals("thaumcraft");
            // Wand stacks/parts are TC4 content: in TC4+TC6 side-by-side runs
            // TC4 lives under thaumcraft_l1710 and plain thaumcraft is TC6, so
            // gate on TC4's actual namespace (Mappings.tc4Namespace), not the
            // plain name. The thaumonomicon/research_table hiding below stays
            // plain-namespace: those are the TC6 surfaces.
            boolean tc4 = Harvester.thaumcraftPresent
                    && id.getNamespace().equals(Mappings.tc4Namespace());
            if (tc4 && path.equals("wandcasting")) {
                ItemStack legacy = (ItemStack) LegacyItems.toLegacy(stack, LegacyVersion.V1_7_10);
                net.minecraft.world.item.ItemStack wand = Mappings.wandStackFromLegacy(legacy);
                if (!wand.isEmpty()) replacements.add(wand);
                removals.add(stack);
            } else if (tc4 && (path.startsWith("wandcap") || path.startsWith("wandrod"))) {
                net.minecraft.world.item.ItemStack part = wandPartReplacement(path);
                if (part == null) continue; // unmapped part: keep the real TC4 item
                replacements.add(part);
                removals.add(stack);
            } else if (Mappings.isCoreMappedForDisplay(id) || Mappings6.isCoreMapped6(id)
                    || path.equals("trunkspawner")
                    || (plainThaumcraft && (path.equals("thaumonomicon") || path.equals("research_table")))) {
                removals.add(stack);
            }
        }
        for (net.minecraft.world.item.ItemStack removal : removals) {
            event.remove(removal, CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
        }
        for (net.minecraft.world.item.ItemStack replacement : replacements) {
            try {
                event.accept(replacement, CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
            } catch (IllegalArgumentException ignored) {
                // duplicate entry already present
            }
        }
        acceptBridgeItems(event);
    }

    /**
     * Bridge items with no Thaumaturge equivalent tab home: Bow of Bone and the
     * six primal arrows (combat) and the Traveling Trunk spawner
     * (tools_and_utilities, same tab as the thaumostatic girdle). Their legacy
     * entries are removed above (core-mapped bow/arrows, explicit trunkspawner),
     * so accepting the bridge items here keeps exactly one creative entry each.
     * Only items actually registered are accepted (bow/arrows exist only when
     * TC4 is present), and a duplicate already in the tab is ignored.
     */
    private static void acceptBridgeItems(BuildCreativeModeTabContentsEvent event) {
        if (!Harvester.thaumcraftPresent) return;
        ResourceLocation tab = event.getTabKey().location();
        List<String> paths;
        if (tab.equals(ResourceLocation.withDefaultNamespace("combat"))) {
            paths = List.of("bow_of_bone", "primal_arrow_aer", "primal_arrow_ignis",
                    "primal_arrow_aqua", "primal_arrow_terra", "primal_arrow_ordo",
                    "primal_arrow_perditio");
        } else if (tab.equals(ResourceLocation.withDefaultNamespace("tools_and_utilities"))) {
            paths = List.of("trunk_spawner");
        } else {
            return;
        }
        for (String path : paths) {
            BuiltInRegistries.ITEM
                    .getOptional(ResourceLocation.fromNamespaceAndPath(MOD_ID, path))
                    .ifPresent(item -> {
                        try {
                            event.accept(new net.minecraft.world.item.ItemStack(item),
                                    CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
                        } catch (IllegalArgumentException ignored) {
                            // duplicate entry already present
                        }
                    });
        }
    }

    private static net.minecraft.world.item.ItemStack wandPartReplacement(String path) {
        ResourceLocation target = Mappings.CORE_MAP.get("thaumcraft:" + path);
        if (target == null) {
            // unmapped cap/rod meta: leave the real TC4 item visible
            return null;
        }
        var item = BuiltInRegistries.ITEM.getOptional(target);
        return item.map(net.minecraft.world.item.ItemStack::new).orElse(null);
    }
}
