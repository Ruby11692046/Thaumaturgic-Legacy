package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.AspectIndexAccess;
import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.api.capability.PlayerResearchAccess;
import com.leclowndu93150.thaumaturge.api.research.pool.AspectPoolAccess;
import com.leclowndu93150.thaumaturge.content.research.ResearchProgression;
import com.mojang.brigadier.CommandDispatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_7_10.net.minecraft.item.ItemStack;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;
import org.kylepitcock.legacyconnector.v1_7_10.bridge.EntityBridge;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.kylepitcock.legacyconnector.api.LegacyItems;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** {@code /thaumaturgiclegacy check|selftest} — diagnostics for the C-mode bridge. */
final class BridgeCommands {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private BridgeCommands() {}

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("thaumaturgiclegacy")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("check").executes(ctx -> check(ctx.getSource(), false))
                        .then(Commands.literal("verbose").executes(ctx -> check(ctx.getSource(), true))))
                .then(Commands.literal("selftest").executes(ctx -> selftest(ctx.getSource())))
                .then(Commands.literal("grantall").executes(ctx -> grantAll(ctx.getSource())))
                .then(Commands.literal("grantentry")
                        .then(Commands.argument("entry", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                .executes(ctx -> grantEntry(ctx.getSource(),
                                        com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "entry"))))));
    }

    private static void say(CommandSourceStack source, String line) {
        LOG.info("[bridge] {}", line);
        source.sendSuccess(() -> Component.literal("[ThaumaturgicLegacy] " + line), false);
    }

    /** Test utility: grant one research entry (toast/screenshot checks). */
    private static int grantEntry(CommandSourceStack source, String entryId) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            say(source, "grantentry needs a player");
            return 0;
        }
        ResourceLocation id = ResourceLocation.tryParse(entryId);
        if (id == null) {
            say(source, "bad entry id " + entryId);
            return 0;
        }
        com.leclowndu93150.thaumaturge.content.research.ResearchProgression.grant(player, id);
        // grant() does not raise the completion toast (only normal
        // progression sets the POPUP flag); set it so toast title/icon
        // rendering can be verified with this test utility.
        var knowledge = com.leclowndu93150.thaumaturge.api.capability.PlayerResearchAccess.of(player);
        knowledge.addFlag(id, com.leclowndu93150.thaumaturge.api.capability.ResearchFlag.POPUP);
        knowledge.queueSync(player);
        say(source, "granted " + id);
        return 1;
    }

    /** Test utility: grant every research entry to the executing player. */
    private static int grantAll(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            say(source, "grantall needs a player");
            return 0;
        }
        var registry = player.registryAccess().registry(
                com.leclowndu93150.thaumaturge.api.research.IResearchEntry.REGISTRY_KEY).orElse(null);
        if (registry == null) {
            say(source, "research registry unavailable");
            return 0;
        }
        int count = 0;
        for (ResourceLocation id : registry.keySet()) {
            com.leclowndu93150.thaumaturge.content.research.ResearchProgression.grant(player, id);
            count++;
        }
        Tc4Handler.syncResearch(player);
        Tc6Handler.syncResearch(player);
        say(source, "granted " + count + " research entries");
        return 1;
    }

    private static int check(CommandSourceStack source, boolean verbose) {
        checkTc6(source, verbose);
        say(source, "TC4 present: " + Harvester.thaumcraftPresent
                + (Harvester.thaumcraftPresent ? " (namespace " + Mappings.tc4Namespace() + ")" : ""));
        say(source, "generated pack files: " + GeneratedPack.fileCount()
                + " collisions=" + GeneratedPack.collisionCount()
                + " merged=" + GeneratedPack.mergedFileCount()
                + " dataMapConflicts=" + GeneratedPack.dataMapConflictCount());
        if (!Harvester.thaumcraftPresent || Harvester.model == null) return 1;
        say(source, "handler wrapped: " + (Tc4Handler.original() != null));
        say(source, "harvested research: core=" + Harvester.model.coreEntries.size()
                + " addon=" + Harvester.model.entries.size()
                + " stub/virtual=" + Harvester.model.stubEntries.size());
        say(source, "harvested recipes: " + Harvester.model.recipes.size()
                + " vanilla=" + Harvester.model.vanillaRecipes.size());
        Map<String, Integer> byCategory = new java.util.TreeMap<>();
        for (Tc4.ResearchDto dto : Harvester.model.entries) {
            byCategory.merge(Harvester.model.canonicalCategory.getOrDefault(dto.key(), dto.category()), 1, Integer::sum);
        }
        say(source, "addon research by canonical category: " + byCategory);
        say(source, "generated categories (entries): " + generatedCategorySummary());
        // Lang coverage is only meaningful for categories that were generated
        // (absent addons generate no category and must not report MISSING).
        String bridgeLang = GeneratedPack.clientFileText("assets/thaumaturgic_legacy/lang/en_us.json");
        if (bridgeLang != null) {
            for (String path : GeneratedPack.serverFilePaths()) {
                if (!path.startsWith("data/" + Mappings.NS + "/thaumaturge/research_category/")) continue;
                String catPath = path.substring(path.lastIndexOf('/') + 1, path.length() - ".json".length());
                String key = "research_category." + Mappings.NS + "." + catPath;
                say(source, "[lang] " + key + " -> "
                        + (bridgeLang.contains("\"" + key + "\"") ? "present" : "MISSING"));
            }
        }
        if (!verbose) return 1;
        Map<String, String> keyCategory = new java.util.HashMap<>();
        for (Tc4.ResearchDto dto : Harvester.model.entries) keyCategory.put(dto.key(), dto.category());
        for (Tc4.ResearchDto dto : Harvester.model.coreEntries) keyCategory.put(dto.key(), dto.category());
        Map<String, Integer> recipesByCategory = new java.util.TreeMap<>();
        for (Tc4.RecipeDto dto : Harvester.model.recipes) {
            recipesByCategory.merge(keyCategory.getOrDefault(dto.research(), "(none)"), 1, Integer::sum);
        }
        say(source, "harvested recipes by research category: " + recipesByCategory);
        say(source, "core research map: " + Mappings.RESEARCH_MAP.size()
                + " generated ids: " + Mappings.GENERATED_IDS.size());
        for (String sample : List.of("thaumcraft:itemresource_2", "thaumcraft:itemthaumonomicon",
                "thaumcraft:itemwandcap_2")) {
            ResourceLocation id = ResourceLocation.parse(sample);
            var item = BuiltInRegistries.ITEM.getOptional(id);
            say(source, "alias sample " + sample + " registry -> "
                    + item.map(i -> BuiltInRegistries.ITEM.getKey(i).toString()).orElse("ABSENT"));
        }
        int shown = 0;
        var recipes = source.getServer().getRecipeManager().getRecipes();
        say(source, "total recipes: " + recipes.size());
        for (var holder : recipes) {
            ResourceLocation id = holder.id();
            if (id.getNamespace().equals("thaumcraft") && shown < 40) {
                say(source, "recipe id: " + id + " type=" + holder.value().getType());
                shown++;
            }
        }
        for (String sample : List.of("thaumaturge:ingot_thaumium", "thaumcraft:itemresource_2",
                "thaumaturge:iron_ingot", "minecraft:iron_ingot", "thaumaturge:amber")) {
            var item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(sample));
            say(source, "aspects " + sample + " -> " + item.map(i ->
                    AspectIndexAccess.of(i).entries().stream()
                            .map(e -> e.aspect().unwrapKey().map(k -> k.location().getPath()).orElse("?") + ":" + e.amount())
                            .toList().toString()).orElse("ABSENT"));
        }
        for (String sample : List.of("thaumcraft:shaped/itemthaumometer", "thaumcraft:shaped/wandcap",
                "thaumcraft:smelting/itemresource_3_2", "thaumcraft:shaped/itemaxethaumium")) {
            var holder = source.getServer().getRecipeManager().byKey(ResourceLocation.parse(sample));
            say(source, "recipe " + sample + " -> " + holder.map(h -> {
                var result = h.value().getResultItem(source.getServer().registryAccess());
                return BuiltInRegistries.ITEM.getKey(result.getItem()).toString();
            }).orElse("ABSENT"));
        }
        dumpTabs(source);
        return 1;
    }

    /** Generated category id -> entry count, for both bridge namespaces. */
    private static Map<String, Integer> generatedCategorySummary() {
        Map<String, Integer> counts = new java.util.TreeMap<>();
        for (String path : GeneratedPack.serverFilePaths()) {
            if (!path.contains("/thaumaturge/research_entry/")) continue;
            String text = GeneratedPack.serverFileText(path);
            if (text == null) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"category\"\\s*:\\s*\"([^\"]+)\"").matcher(text);
            if (m.find()) counts.merge(m.group(1), 1, Integer::sum);
        }
        Map<String, Integer> generated = new java.util.TreeMap<>();
        for (String path : GeneratedPack.serverFilePaths()) {
            if (!path.contains("/thaumaturge/research_category/")) continue;
            String id = path.substring("data/".length(), path.length() - ".json".length())
                    .replace("/thaumaturge/research_category/", ":");
            generated.put(id, counts.getOrDefault(id, 0));
        }
        return generated;
    }

    private static void checkTc6(CommandSourceStack source, boolean verbose) {
        say(source, "TC6 present: " + Harvester6.thaumcraftPresent
                + (Harvester6.thaumcraftPresent ? " (research surface verified: " + Tc6.surfaceOk() + ")" : ""));
        if (!Harvester6.thaumcraftPresent || Harvester6.model == null) return;
        say(source, "TC6 handler wrapped: " + Tc6Handler.isWrapper(Tc6.internalMethods()));
        say(source, "TC6 harvested: aspects=" + Harvester6.model.aspects().size()
                + " categories=" + Harvester6.model.categories().size()
                + " entries=" + Harvester6.model.entries().size()
                + " recipes=" + Harvester6.model.recipes().size()
                + " vanilla=" + Harvester6.model.vanillaRecipes().size()
                + " smelting=" + Harvester6.model.smelting().size()
                + " objectTags=" + Harvester6.model.objectTags().size()
                + " entityTags=" + Harvester6.model.entityTags().size()
                + " scans=" + Harvester6.model.scans().size());
        Map<String, Integer> byCategory = new java.util.TreeMap<>();
        for (Tc6.Entry6 entry : Harvester6.model.entries()) byCategory.merge(entry.category(), 1, Integer::sum);
        say(source, "TC6 entries by category: " + byCategory);
        if (Harvester6.stats != null) {
            say(source, "TC6 converted: entries=" + Harvester6.stats.entriesConverted()
                    + " coreMapped=" + Harvester6.stats.entriesCoreMapped()
                    + " dropped=" + Harvester6.stats.entriesDropped()
                    + " recipes=" + Harvester6.stats.recipesConverted()
                    + " skipped=" + Harvester6.stats.recipesSkipped()
                    + " vanillaOverrides=" + Harvester6.stats.vanillaOverrides()
                    + " stageVanillaRecipes=" + Harvester6.stats.stageVanillaRecipes()
                    + " stageRecipesOmitted=" + Harvester6.stats.stageRecipeOmissions().size()
                    + " smeltingOverrides=" + Harvester6.stats.smeltingOverrides()
                    + " scannedKeys=" + Harvester6.stats.scannedKeys()
                    + " categories=" + Harvester6.stats.categoriesGenerated()
                    + " aspects=" + Harvester6.stats.aspectsGenerated());
            say(source, "TC6 icon fallbacks: " + Harvester6.stats.iconFallbacks()
                    + " OBJ texture icons: " + Harvester6.stats.objTextureIcons());
            say(source, "TC6 unresolved textures: " + Harvester6.stats.unresolvedTextures());
            if (verbose) {
                for (String line : Harvester6.stats.iconFallbackLog()) say(source, "[icon] " + line);
                for (String line : Harvester6.stats.objTextureIconLog()) say(source, "[obj-icon] " + line);
                for (String line : Harvester6.stats.unresolvedTextureLog()) say(source, "[texture] " + line);
                for (String line : Harvester6.stats.droppedReasons()) say(source, "[dropped] " + line);
                for (String line : Harvester6.stats.stageRecipeOmissions()) say(source, "[stage-recipe-omitted] " + line);
            }
        }
        if (!verbose) return;
        String langText = GeneratedPack.clientFileText("assets/thaumaturge/lang/en_us.json");
        say(source, "thaumaturge en_us lang keys: " + (langText == null ? "missing"
                : (langText.split("research\\.thaumaturgic_legacy6\\.").length - 1) + " tc6 research keys, "
                + (langText.split("research\\.thaumaturgic_legacy\\.").length - 1) + " tc4 research keys"));
        int shown = 0;
        for (var holder : source.getServer().getRecipeManager().getRecipes()) {
            if (holder.id().getNamespace().equals(Mappings6.NS6) && shown < 20) {
                say(source, "TC6 recipe id: " + holder.id() + " type=" + holder.value().getType());
                shown++;
            }
        }
        for (String sample : List.of("thaumcraft:seal_1", "thaumcraft:seal_16", "thaumcraft:thaumonomicon",
                "thaumcraft:ingot", "thaumcraft:ingot_2")) {
            var item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(sample));
            say(source, "TC6 alias sample " + sample + " registry -> "
                    + item.map(i -> BuiltInRegistries.ITEM.getKey(i).toString()).orElse("ABSENT"));
        }
    }

    private static void dumpTabs(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        for (var tab : BuiltInRegistries.CREATIVE_MODE_TAB) {
            ResourceLocation tabId = BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab);
            List<String> ids = new ArrayList<>();
            for (net.minecraft.world.item.ItemStack stack : tab.getDisplayItems()) {
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
                ids.add(id + (stack.getCount() > 1 ? "x" + stack.getCount() : ""));
            }
            LOG.info("[tabdump] {} title={} items({})={}", tabId, tab.getDisplayName().getString(), ids.size(), ids);
            if (tabId != null && (tabId.getNamespace().equals("thaumcraft") || tabId.getNamespace().equals("ttinkerer")
                    || tabId.getNamespace().equals("forbiddenmagic") || tabId.getNamespace().equals("thaumichorizons")
                    || tabId.getNamespace().equals("legacyconnector"))) {
                say(source, "tab " + tabId + " items=" + ids.size());
            }
        }
        if (player != null) say(source, "tab dump done (see log)");
    }

    // ---------------------------------------------------------------- selftest

    private static int checks;
    private static int failures;
    private static int skipped;

    private static void expect(CommandSourceStack source, String name, boolean ok) {
        checks++;
        if (!ok) failures++;
        say(source, (ok ? "PASS " : "FAIL ") + name);
    }

    private static void skip(CommandSourceStack source, String name) {
        skipped++;
        say(source, "SKIP " + name);
    }

    private static int selftest(CommandSourceStack source) {
        checks = 0;
        failures = 0;
        skipped = 0;
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(
                    source.getServer().overworld(),
                    new com.mojang.authlib.GameProfile(
                            java.util.UUID.nameUUIDFromBytes("ThaumaturgicLegacySelftest".getBytes()), "BridgeSelftest"));
            say(source, "selftest using fake player BridgeSelftest");
        }
        Registry<IAspect> aspects = player.registryAccess().registry(IAspect.REGISTRY_KEY).orElse(null);
        var knowledge = PlayerResearchAccess.of(player);
        String username = player.getGameProfile().getName();

        if (!Harvester.thaumcraftPresent) {
            skip(source, "TC4 checks (TC4 absent)");
            selftestTc6(source, player, aspects, knowledge);
            selftestCategories(source);
            int[] r040 = Selftest040.run(source, player, aspects);
            checks += r040[0];
            failures += r040[1];
            skipped += r040[2];
            say(source, "selftest: " + (checks - failures) + "/" + checks + " passed, " + skipped + " skipped"
                    + (failures == 0 ? " — ALL PASS" : " — FAILURES"));
            return failures == 0 ? 1 : 0;
        }
        expect(source, "TC4 present", Harvester.thaumcraftPresent);
        expect(source, "handler wrapped", Tc4Handler.original() != null);
        expect(source, "generated pack non-empty", GeneratedPack.fileCount() > 0);
        expect(source, "core research harvested (>150)", Harvester.model.coreEntries.size() > 150);
        expect(source, "recipes harvested (>100)", Harvester.model.recipes.size() > 100);

        // research resolution + two-way sync
        ResourceLocation thaumonomicon = Mappings.resolveResearch("THAUMONOMICON");
        expect(source, "THAUMONOMICON resolves to Thaumaturge entry",
                thaumonomicon != null && thaumonomicon.getNamespace().equals("thaumaturge"));
        ResearchProgression.grant(player, thaumonomicon);
        expect(source, "Thaumaturge grant visible", knowledge.hasCompleted(thaumonomicon));
        // Fake players are not in the server player list, so the handler's
        // username lookup cannot find them; reconcile explicitly (the login
        // path for real players), then verify through the wrapped handler.
        Tc4Handler.syncResearch(player);
        boolean viaHandler = Boolean.TRUE.equals(LegacyAccess.invoke(
                Tc4.internalMethods(), "isResearchComplete", username, "THAUMONOMICON"));
        expect(source, "wrapped handler reports complete (Thaumaturge->legacy sync)", viaHandler);
        expect(source, "legacy helper agrees after sync", Tc4.isResearchComplete(username, "THAUMONOMICON"));
        Tc4.completeResearch(username, "INFUSION");
        Tc4Handler.syncResearch(player);
        ResourceLocation infusion = Mappings.resolveResearch("INFUSION");
        expect(source, "legacy completion synced to Thaumaturge (legacy->Thaumaturge)",
                infusion != null && knowledge.hasCompleted(infusion));

        // generated addon entry resolution
        if (Mappings.GENERATED_IDS.containsKey("TESTROOT")) {
            expect(source, "TESTROOT resolves to generated entry",
                    Mappings.resolveResearch("TESTROOT").toString().equals("thaumaturgic_legacy:testroot"));
        } else if (!Mappings.GENERATED_IDS.isEmpty()) {
            String key = Mappings.GENERATED_IDS.keySet().iterator().next();
            expect(source, "generated entry resolves (" + key + ")", Mappings.resolveResearch(key) != null);
        } else {
            skip(source, "generated entry resolution");
        }

        // object aspects via wrapped handler
        net.minecraft.world.item.ItemStack thaumium = new net.minecraft.world.item.ItemStack(
                BuiltInRegistries.ITEM.get(ResourceLocation.parse("thaumaturge:ingot_thaumium")));
        ItemStack legacyThaumium = (ItemStack) LegacyItems.toLegacy(thaumium, LegacyVersion.V1_7_10);
        Map<String, Integer> objectAspects = Tc4.objectAspects(legacyThaumium);
        expect(source, "object aspects for thaumium contain metallum", objectAspects.containsKey("metallum"));
        expect(source, "Thaumaturge aspect index non-empty for thaumium",
                !AspectIndexAccess.of(thaumium).entries().isEmpty());

        // wand payment through wrapped handler with NBT write-back
        ItemStack legacyWand = makeLegacyWand(player);
        if (legacyWand == null) {
            skip(source, "wand payment (no thaumcraft:wandcasting)");
        } else {
            EntityPlayer legacyPlayer = (EntityPlayer) EntityBridge.wrap(player);
            Object handler = Tc4.internalMethods();
            Object aerCost = Tc4.aspectList(Map.of("aer", 2));
            boolean paid = Boolean.TRUE.equals(
                    LegacyAccess.invoke(handler, "consumeVisFromWand", legacyWand, legacyPlayer, aerCost, true, false));
            expect(source, "wrapped handler pays wand vis", paid);
            int remaining = Mappings.wandVis(legacyWand).getOrDefault("aer", 0);
            expect(source, "wand vis written back to legacy NBT (<2500)", remaining < 2500 && remaining > 0);
        }

        // scan: seed potentia, scan thaumium -> aspect points
        Holder<IAspect> potentia = Mappings.holder(aspects, "potentia");
        Holder<IAspect> metallum = Mappings.holder(aspects, "metallum");
        if (potentia != null) AspectPoolAccess.grant(player, potentia, 0);
        int before = metallum == null ? 0 : AspectPoolAccess.amount(player, metallum);
        com.leclowndu93150.thaumaturge.api.research.scan.ScanningManager
                .scan(player, com.leclowndu93150.thaumaturge.api.research.scan.ScanTarget.stack(thaumium.copy()));
        int after = metallum == null ? 0 : AspectPoolAccess.amount(player, metallum);
        expect(source, "scan grants metallum points", after > before);

        // converted recipe presence: any thaumaturge arcane recipe from bridge pack
        long arcane = source.getServer().getRecipeManager().getRecipes().stream()
                .filter(h -> h.id().getNamespace().equals(Mappings.NS)).count();
        expect(source, "bridge recipes loaded (" + arcane + ")", arcane > 0);

        selftestTc6(source, player, aspects, knowledge);
        selftestCategories(source);
        int[] r040 = Selftest040.run(source, player, aspects);
        checks += r040[0];
        failures += r040[1];
        skipped += r040[2];

        say(source, "selftest: " + (checks - failures) + "/" + checks + " passed, " + skipped + " skipped"
                + (failures == 0 ? " — ALL PASS" : " — FAILURES"));
        return failures == 0 ? 1 : 0;
    }

    // ------------------------------------------------------------ category checks

    private record CategoryInfo(String id, String name, String icon, String background, String gate) {}

    private record EntryInfo(String id, String category, List<String> parents, boolean hidden,
                             List<String> stage0Required, int column, int row, List<String> icons,
                             boolean autounlock, boolean stage0Theory) {}

    private static List<CategoryInfo> generatedCategories() {
        List<CategoryInfo> out = new ArrayList<>();
        for (String path : GeneratedPack.serverFilePaths()) {
            if (!path.contains("/thaumaturge/research_category/")) continue;
            String id = path.substring("data/".length(), path.length() - ".json".length())
                    .replace("/thaumaturge/research_category/", ":");
            com.google.gson.JsonObject json = parseJson(GeneratedPack.serverFileText(path));
            if (json == null) continue;
            String ns = id.substring(0, id.indexOf(':'));
            String catPath = id.substring(id.indexOf(':') + 1);
            String langText = GeneratedPack.clientFileText("assets/" + ns + "/lang/en_us.json");
            String name = null;
            if (langText != null) {
                com.google.gson.JsonObject lang = parseJson(langText);
                String key = "research_category." + ns + "." + catPath;
                if (lang != null && lang.has(key)) name = lang.get(key).getAsString();
            }
            out.add(new CategoryInfo(id, name,
                    json.has("icon") ? json.get("icon").getAsString() : null,
                    json.has("background") ? json.get("background").getAsString() : null,
                    json.has("required_research") ? json.get("required_research").getAsString() : null));
        }
        return out;
    }

    private static com.google.gson.JsonObject parseJson(String text) {
        if (text == null) return null;
        try {
            return com.google.gson.JsonParser.parseString(text).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    private static List<EntryInfo> generatedEntries() {
        List<EntryInfo> out = new ArrayList<>();
        for (String path : GeneratedPack.serverFilePaths()) {
            if (!path.contains("/thaumaturge/research_entry/")) continue;
            String id = path.substring("data/".length(), path.length() - ".json".length())
                    .replace("/thaumaturge/research_entry/", ":");
            com.google.gson.JsonObject json = parseJson(GeneratedPack.serverFileText(path));
            if (json == null) continue;
            List<String> parents = new ArrayList<>();
            if (json.has("parents")) {
                for (com.google.gson.JsonElement el : json.getAsJsonArray("parents")) parents.add(el.getAsString());
            }
            boolean hidden = false;
            boolean autounlock = false;
            if (json.has("meta")) {
                for (com.google.gson.JsonElement el : json.getAsJsonArray("meta")) {
                    if (el.getAsString().equals("hidden")) hidden = true;
                    if (el.getAsString().equals("autounlock")) autounlock = true;
                }
            }
            List<String> stage0 = new ArrayList<>();
            boolean stage0Theory = false;
            if (json.has("stages") && !json.getAsJsonArray("stages").isEmpty()) {
                com.google.gson.JsonObject first = json.getAsJsonArray("stages").get(0).getAsJsonObject();
                if (first.has("required_research")) {
                    for (com.google.gson.JsonElement el : first.getAsJsonArray("required_research")) {
                        stage0.add(el.getAsString());
                    }
                }
                if (first.has("required_knowledge")) {
                    for (com.google.gson.JsonElement el : first.getAsJsonArray("required_knowledge")) {
                        com.google.gson.JsonObject row = el.getAsJsonObject();
                        if (row.has("type") && row.get("type").getAsString().equals("theory")) {
                            stage0Theory = true;
                        }
                    }
                }
            }
            List<String> icons = new ArrayList<>();
            if (json.has("icons")) {
                for (com.google.gson.JsonElement el : json.getAsJsonArray("icons")) icons.add(el.getAsString());
            }
            out.add(new EntryInfo(id, json.has("category") ? json.get("category").getAsString() : null,
                    parents, hidden, stage0,
                    json.has("column") ? json.get("column").getAsInt() : 0,
                    json.has("row") ? json.get("row").getAsInt() : 0, icons, autounlock, stage0Theory));
        }
        return out;
    }

    /** Native Thaumaturge category name/icon pairs, read from the thaumaturge jar. */
    private static java.util.Set<String> nativeCategoryPairs() {
        java.util.Set<String> pairs = new java.util.HashSet<>();
        try {
            var modFile = net.neoforged.fml.ModList.get().getModFileById("thaumaturge");
            if (modFile == null) return pairs;
            java.nio.file.Path jar = modFile.getFile().getFilePath();
            String langText = null;
            try (var zip = new java.util.zip.ZipInputStream(java.nio.file.Files.newInputStream(jar))) {
                java.util.zip.ZipEntry entry;
                Map<String, String> icons = new java.util.HashMap<>();
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.getName().equals("assets/thaumaturge/lang/en_us.json")) {
                        langText = new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                    } else if (entry.getName().startsWith("data/thaumaturge/thaumaturge/research_category/")
                            && entry.getName().endsWith(".json")) {
                        String cat = entry.getName().substring(entry.getName().lastIndexOf('/') + 1,
                                entry.getName().length() - ".json".length());
                        com.google.gson.JsonObject json = parseJson(
                                new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                        if (json != null && json.has("icon")) icons.put(cat, json.get("icon").getAsString());
                    }
                }
                com.google.gson.JsonObject lang = parseJson(langText);
                for (Map.Entry<String, String> e : icons.entrySet()) {
                    String key = "research_category.thaumaturge." + e.getKey();
                    String name = lang != null && lang.has(key) ? lang.get(key).getAsString() : e.getKey();
                    pairs.add(name + "|" + e.getValue());
                }
            }
        } catch (Exception e) {
            LOG.warn("Could not read native categories for selftest", e);
        }
        return pairs;
    }

    private static void selftestCategories(CommandSourceStack source) {
        List<CategoryInfo> categories = generatedCategories();
        List<EntryInfo> entries = generatedEntries();
        Map<String, Integer> counts = new java.util.HashMap<>();
        for (EntryInfo entry : entries) counts.merge(entry.category(), 1, Integer::sum);

        List<String> empty = new ArrayList<>();
        for (CategoryInfo category : categories) {
            if (counts.getOrDefault(category.id(), 0) == 0) empty.add(category.id());
        }
        expect(source, "every generated category has entries (" + categories.size() + " categories, "
                + empty.size() + " empty)", empty.isEmpty());
        empty.forEach(p -> say(source, "[empty-category] " + p));

        Map<String, String> pairOwners = new java.util.HashMap<>();
        List<String> duplicates = new ArrayList<>();
        for (CategoryInfo category : categories) {
            String pair = category.name() + "|" + category.icon();
            String previous = pairOwners.put(pair, category.id());
            if (previous != null) duplicates.add(previous + " vs " + category.id() + " (" + pair + ")");
        }
        java.util.Set<String> nativePairs = nativeCategoryPairs();
        for (CategoryInfo category : categories) {
            if (nativePairs.contains(category.name() + "|" + category.icon())) {
                duplicates.add(category.id() + " duplicates a native category (" + category.name() + ")");
            }
        }
        expect(source, "no duplicate generated category name/icon pairs (" + duplicates.size() + ")",
                duplicates.isEmpty());
        duplicates.forEach(p -> say(source, "[duplicate-category] " + p));

        List<String> badBackgrounds = new ArrayList<>();
        java.util.Set<String> originals = new java.util.HashSet<>();
        for (CategoryBackgrounds.Generated generated : CategoryBackgrounds.GENERATED) {
            originals.add(generated.id());
            if (generated.width() != generated.sourceWidth()
                    || generated.height() != generated.sourceHeight()) {
                badBackgrounds.add(generated.id() + " dimensions " + generated.width() + "x"
                        + generated.height() + " != source " + generated.sourceWidth() + "x"
                        + generated.sourceHeight());
            }
        }
        for (CategoryInfo category : categories) {
            String bg = category.background();
            if (bg != null && (bg.startsWith(Mappings.NS + ":") || bg.startsWith(Mappings6.NS6 + ":"))
                    && !originals.contains(bg)) {
                badBackgrounds.add(category.id() + " background " + bg
                        + " is not a generated original-image texture");
            }
        }
        expect(source, "generated backgrounds are original-image conversions ("
                + CategoryBackgrounds.GENERATED.size() + " generated, " + badBackgrounds.size()
                + " bad)", badBackgrounds.isEmpty());
        badBackgrounds.forEach(p -> say(source, "[background] " + p));

        boolean mixinConfigPresent = false;
        try (java.io.InputStream in = BridgeCommands.class.getClassLoader()
                .getResourceAsStream("mixins.thaumaturgic_legacy.json")) {
            if (in != null) {
                mixinConfigPresent = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
                        .contains("ThaumonomiconBackgroundMixin");
            }
        } catch (java.io.IOException e) {
            mixinConfigPresent = false;
        }
        expect(source, "single-image background mixin config present in jar", mixinConfigPresent);

        expect(source, "data-map conflicts counted and resolved by rule ("
                + GeneratedPack.dataMapConflictCount() + " conflicts)",
                GeneratedPack.dataMapConflictCount() == GeneratedPack.dataMapConflictKeys().size());

        // Scanned entries: no own category (abolished); every scanned entry
        // lives in thaumaturge:basics as a hidden, parentless hex (the
        // Thaumaturge native scanned pattern), visible once known.
        List<EntryInfo> scanned = entries.stream()
                .filter(e -> e.id().contains(":scanned/")).toList();
        long scannedInBasics = scanned.stream()
                .filter(e -> "thaumaturge:basics".equals(e.category())).count();
        expect(source, "every scanned entry lives in basics (" + scanned.size()
                + " scanned, " + scannedInBasics + " in basics)",
                scannedInBasics == scanned.size());
        long scannedHiddenParentless = scanned.stream()
                .filter(e -> e.hidden() && e.parents().isEmpty()).count();
        expect(source, "every scanned entry is hidden and parentless ("
                + scannedHiddenParentless + "/" + scanned.size() + ")",
                scannedHiddenParentless == scanned.size());
        boolean scannedCategoryExists = categories.stream()
                .anyMatch(c -> c.id().equals(Mappings.NS + ":scanned"));
        java.util.Set<String> expectedScannedKeys = new java.util.HashSet<>();
        if (Harvester.stats != null) expectedScannedKeys.addAll(Harvester.stats.scannedKeyList());
        if (Harvester6.stats != null) expectedScannedKeys.addAll(Harvester6.stats.scannedKeyList());
        int expectedScanned = expectedScannedKeys.size();
        expect(source, "scanned category abolished and every scanned entry generated ("
                + scanned.size() + " generated, " + expectedScanned + " expected)",
                !scannedCategoryExists && scanned.size() == expectedScanned);
        java.util.Set<String> scannedKnown = new java.util.HashSet<>();
        scanned.forEach(e -> scannedKnown.add(e.id()));
        Map<String, EntryInfo> scannedById = new java.util.HashMap<>();
        entries.forEach(e -> scannedById.put(e.id(), e));
        long scannedVisible = scanned.stream()
                .filter(e -> simulateVisible(e, scannedById, scannedKnown, new java.util.HashSet<>()))
                .count();
        expect(source, "scanned entries become visible once scanned (" + scannedVisible
                + "/" + scanned.size() + ")", scannedVisible == scanned.size());

        // Legacy-vs-generated category reconciliation (native-mapped included).
        if (Harvester.stats != null) {
            List<String> mismatches = new ArrayList<>();
            Harvester.stats.legacyByTab().forEach((tab, legacy) -> {
                ResourceLocation resolved = tab.equals("(none)")
                        ? ResourceLocation.fromNamespaceAndPath(Mappings.NS, "uncategorized")
                        : Mappings.coreCategory(tab) != null ? Mappings.coreCategory(tab)
                        : ResourceLocation.fromNamespaceAndPath(Mappings.NS, Mappings.snake(tab));
                int generated = Harvester.stats.generatedByCategory()
                        .getOrDefault(resolved.toString(), 0);
                say(source, "[category-count] TC4 " + tab + " legacy=" + legacy
                        + " generated=" + generated + " -> " + resolved);
                if (generated != legacy) {
                    mismatches.add(tab + ": legacy " + legacy + " != generated " + generated);
                }
            });
            expect(source, "TC4 category counts reconcile (" + mismatches.size() + " mismatches)",
                    mismatches.isEmpty());
            mismatches.forEach(m -> say(source, "[category-mismatch] " + m));
            Integer forbiddenLegacy = Harvester.stats.legacyByTab().get("FORBIDDEN");
            if (forbiddenLegacy != null) {
                int forbiddenGenerated = counts.getOrDefault(
                        Mappings.NS + ":forbidden", 0);
                expect(source, "Forbidden Magic has its own category (" + forbiddenGenerated
                        + "/" + forbiddenLegacy + " entries)",
                        forbiddenGenerated == forbiddenLegacy && forbiddenLegacy > 0);
            }
        }
        if (Harvester6.stats != null) {
            List<String> mismatches = new ArrayList<>();
            Harvester6.stats.legacyByCategory().forEach((category, legacy) -> {
                ResourceLocation resolved = category.equals("(none)")
                        ? ResourceLocation.fromNamespaceAndPath(Mappings6.NS6, "uncategorized")
                        : Mappings6.coreCategory6(category) != null
                        ? Mappings6.coreCategory6(category)
                        : ResourceLocation.fromNamespaceAndPath(Mappings6.NS6, Mappings.snake(category));
                int generated = Harvester6.stats.generatedByCategory()
                        .getOrDefault(resolved.toString(), 0);
                int coreMapped = Harvester6.stats.coreMappedByCategory().getOrDefault(category, 0);
                int dropped = Harvester6.stats.droppedByCategory().getOrDefault(category, 0);
                say(source, "[category-count] TC6 " + category + " legacy=" + legacy
                        + " generated=" + generated + " coreMapped=" + coreMapped
                        + " dropped=" + dropped + " -> " + resolved);
                if (generated + coreMapped + dropped != legacy) {
                    mismatches.add(category + ": legacy " + legacy + " != generated " + generated
                            + " + coreMapped " + coreMapped + " + dropped " + dropped);
                }
            });
            expect(source, "TC6 category counts reconcile (" + mismatches.size() + " mismatches)",
                    mismatches.isEmpty());
            mismatches.forEach(m -> say(source, "[category-mismatch] " + m));

            // OBJ aliases present in the generated client pack.
            List<String> missingAliases = new ArrayList<>();
            for (String alias : Harvester6.stats.objAliases()) {
                String path = "assets/" + alias.replace(':', '/');
                if (!GeneratedPack.clientFilePaths().contains(path)) missingAliases.add(alias);
            }
            expect(source, "OBJ alias files present (" + Harvester6.stats.objAliases().size()
                    + " aliases, " + missingAliases.size() + " missing)", missingAliases.isEmpty());
            missingAliases.forEach(m -> say(source, "[obj-alias] " + m));
            Harvester6.stats.modelFixes().forEach(m -> say(source, "[model-fix] " + m));
        }

        // Every bridge aspect referenced by generated data must be defined:
        // an unbound aspect crashes world creation (RegistryDataLoader).
        java.util.Set<String> definedAspects = new java.util.HashSet<>();
        for (String path : GeneratedPack.serverFilePaths()) {
            if (path.contains("/thaumaturge/aspect/") && path.endsWith(".json")) {
                definedAspects.add(path.substring("data/".length(), path.length() - ".json".length())
                        .replace("/thaumaturge/aspect/", ":"));
            }
        }
        java.util.Set<String> referencedAspects = new java.util.HashSet<>();
        java.util.regex.Pattern aspectRef = java.util.regex.Pattern.compile(
                "\"(" + Mappings.NS + "|" + Mappings6.NS6 + "):([a-z0-9_]+)\"");
        for (String path : GeneratedPack.serverFilePaths()) {
            if (path.contains("/thaumaturge/aspect/")) continue;
            String text = GeneratedPack.serverFileText(path);
            if (text == null) continue;
            java.util.regex.Matcher matcher = aspectRef.matcher(text);
            while (matcher.find()) {
                String ref = matcher.group(1) + ":" + matcher.group(2);
                // Only aspect-position references matter; aspect ids appear
                // as values of "aspect" keys (AspectInstance JSON in recipes,
                // data maps and note_aspects). A blanket data_maps match would
                // also count item ids in the spell_focus tier map.
                int at = matcher.start();
                String before = text.substring(Math.max(0, at - 24), at);
                if (before.contains("\"aspect\"")) {
                    referencedAspects.add(ref);
                }
            }
        }
        List<String> unboundAspects = new ArrayList<>();
        for (String ref : referencedAspects) {
            if (!definedAspects.contains(ref)) unboundAspects.add(ref);
        }
        expect(source, "every referenced bridge aspect is defined (" + referencedAspects.size()
                + " referenced, " + definedAspects.size() + " defined, "
                + unboundAspects.size() + " unbound)", unboundAspects.isEmpty());
        unboundAspects.forEach(a -> say(source, "[unbound-aspect] " + a));

        // Title lang completeness: toasts/search show translated titles.
        java.util.Set<String> titleKeys = new java.util.HashSet<>();
        for (String path : GeneratedPack.serverFilePaths()) {
            if (!path.contains("/research_entry/")) continue;
            String text = GeneratedPack.serverFileText(path);
            if (text == null) continue;
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                    "\"name\"\\s*:\\s*\"(research\\.thaumaturgic_legacy[^\"]+)\"").matcher(text);
            if (matcher.find()) titleKeys.add(matcher.group(1));
        }
        java.util.Set<String> langKeys = new java.util.HashSet<>();
        for (String path : GeneratedPack.clientFilePaths()) {
            if (!path.endsWith("/lang/en_us.json")) continue;
            byte[] bytes = GeneratedPack.clientFileBytes(path);
            if (bytes == null) continue;
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                    "\"([^\"]+)\"\\s*:").matcher(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
            while (matcher.find()) langKeys.add(matcher.group(1));
        }
        List<String> missingTitles = new ArrayList<>();
        for (String key : titleKeys) {
            if (!langKeys.contains(key)) missingTitles.add(key);
        }
        expect(source, "every generated entry title resolves in en_us (" + titleKeys.size()
                + " titles, " + missingTitles.size() + " missing)", missingTitles.isEmpty());
        missingTitles.forEach(k -> say(source, "[missing-title] " + k));

        // Model-less vanilla block items (fire, liquids, portals) render
        // the missing-texture checker as research icons; none may be used.
        java.util.Set<String> modeless = java.util.Set.of("minecraft:fire", "minecraft:lava",
                "minecraft:water", "minecraft:nether_portal", "minecraft:end_portal", "minecraft:frosted_ice");
        List<String> modelessIcons = new ArrayList<>();
        entries.forEach(e -> e.icons().forEach(icon -> {
            if (modeless.contains(icon)) modelessIcons.add(e.id() + " -> " + icon);
        }));
        expect(source, "no generated entry uses a model-less block item icon ("
                + modelessIcons.size() + ")", modelessIcons.isEmpty());
        modelessIcons.forEach(k -> say(source, "[modeless-icon] " + k));
        List<String> missingFallbackIcons = new ArrayList<>();
        entries.forEach(e -> e.icons().forEach(icon -> {
            if (icon.contains("cat_basics")) missingFallbackIcons.add(e.id() + " -> " + icon);
        }));
        expect(source, "no generated entry uses the nonexistent cat_basics fallback icon ("
                + missingFallbackIcons.size() + ")", missingFallbackIcons.isEmpty());
        missingFallbackIcons.forEach(k -> say(source, "[missing-fallback-icon] " + k));

        // TH gateway compat models need TH's texture at the modern path.
        boolean thPresent = net.minecraft.core.registries.BuiltInRegistries.BLOCK.keySet().stream()
                .anyMatch(id -> id.getNamespace().equals("thaumichorizons")
                        && id.getPath().contains("gateway"));
        if (thPresent) {
            expect(source, "TH gateway texture copied to modern atlas path",
                    GeneratedPack.clientFilePaths().contains(
                            "assets/thaumichorizons/textures/block/gateway_left.png"));
        }

        // Generated categories: bounding box centered near origin, and at
        // least one entry visible once all native entries are known.
        java.util.Set<String> nativeKnown = new java.util.HashSet<>();
        entries.forEach(e -> {
            if (e.id().startsWith("thaumaturge:")) nativeKnown.add(e.id());
        });
        Map<String, EntryInfo> byIdAll = new java.util.HashMap<>();
        entries.forEach(e -> byIdAll.put(e.id(), e));
        for (CategoryInfo category : categories) {
            if (category.id().startsWith("thaumaturge:")) continue;
            List<EntryInfo> inCategory = entries.stream()
                    .filter(e -> e.category().equals(category.id())).toList();
            if (inCategory.isEmpty()) continue;
            int minC = Integer.MAX_VALUE, maxC = Integer.MIN_VALUE;
            int minR = Integer.MAX_VALUE, maxR = Integer.MIN_VALUE;
            for (EntryInfo e : inCategory) {
                minC = Math.min(minC, e.column()); maxC = Math.max(maxC, e.column());
                minR = Math.min(minR, e.row()); maxR = Math.max(maxR, e.row());
            }
            int centerC = (minC + maxC) / 2;
            int centerR = (minR + maxR) / 2;
            expect(source, "category " + category.id() + " tree centered (center "
                    + centerC + "," + centerR + ")",
                    Math.abs(centerC) <= 3 && Math.abs(centerR) <= 3);
            long visible = inCategory.stream()
                    .filter(e -> simulateVisible(e, byIdAll, nativeKnown, new java.util.HashSet<>()))
                    .count();
            expect(source, "category " + category.id() + " has entries visible with native "
                    + "research known (" + visible + "/" + inCategory.size() + ")", visible > 0);
        }

        if (Harvester6.thaumcraftPresent) {
            expect(source, "TC6 research surface verified", Tc6.surfaceOk());
        }

        // Fresh-player visibility simulation (replica of ThaumonomiconBrowserScreen.isVisible).
        Map<String, EntryInfo> byId = new java.util.HashMap<>();
        for (EntryInfo entry : entries) byId.put(entry.id(), entry);
        for (java.util.Set<String> known : List.of(
                java.util.Set.<String>of(),
                java.util.Set.of("thaumaturge:first_steps", "thaumaturge:gotthaumonomicon"))) {
            List<String> invisible = new ArrayList<>();
            for (CategoryInfo category : categories) {
                // Scanned entries live in thaumaturge:basics (not a generated
                // category) and are checked separately above.
                if (category.gate() != null && !known.contains(category.gate())) continue;
                boolean anyVisible = false;
                for (EntryInfo entry : entries) {
                    if (category.id().equals(entry.category())
                            && simulateVisible(entry, byId, known, new java.util.HashSet<>())) {
                        anyVisible = true;
                        break;
                    }
                }
                if (!anyVisible) invisible.add(category.id());
            }
            expect(source, "fresh-player visibility: gate-satisfied categories show nodes (known="
                    + known.size() + ", " + invisible.size() + " invisible)", invisible.isEmpty());
            invisible.forEach(p -> say(source, "[invisible-category] " + p));
        }

        // Fresh-login progression audit: a new player must not start with
        // bridge research known or completed. TC4 completes every
        // autoUnlock entry when player data loads; the bridge sync mirrors
        // those completions only once modern prerequisites hold, and
        // Thaumaturge's applyAutoUnlock learns autounlock entries only when
        // their registered parent conditions pass. Non-autounlock entries
        // must additionally cost a theory note, as their TC4 research notes
        // did, instead of completing by being read.
        List<EntryInfo> tc4Entries = entries.stream()
                .filter(e -> e.id().startsWith(Mappings.NS + ":"))
                .filter(e -> !e.id().contains(":scanned/"))
                .toList();
        long autounlockCount = tc4Entries.stream().filter(EntryInfo::autounlock).count();
        long missingTheory = tc4Entries.stream()
                .filter(e -> !e.autounlock() && !e.stage0Theory()).count();
        expect(source, "non-autounlock TC4 entries require a theory note ("
                + missingTheory + " missing)", missingTheory == 0);
        tc4Entries.stream().filter(e -> !e.autounlock() && !e.stage0Theory())
                .limit(10).forEach(e -> say(source, "[missing-theory] " + e.id()));
        expect(source, "autounlock parent gates registered for every generated autounlock entry ("
                + AutoUnlockGates.generatedParents().size() + "/" + autounlockCount + ")",
                AutoUnlockGates.generatedParents().size() == autounlockCount);
        for (java.util.Set<String> base : List.of(
                java.util.Set.<String>of(),
                java.util.Set.of("thaumaturge:first_steps", "thaumaturge:gotthaumonomicon"))) {
            java.util.Set<String> completed = new java.util.HashSet<>(base);
            boolean progressed = true;
            while (progressed) {
                progressed = false;
                for (EntryInfo e : tc4Entries) {
                    if (e.autounlock() && !completed.contains(e.id())
                            && parentsSatisfied(e, completed)) {
                        completed.add(e.id());
                        progressed = true;
                    }
                }
            }
            long completedGenerated = tc4Entries.stream()
                    .filter(e -> completed.contains(e.id())).count();
            long violations = tc4Entries.stream()
                    .filter(e -> completed.contains(e.id()) && !parentsSatisfied(e, completed))
                    .count();
            long canUnlock = tc4Entries.stream()
                    .filter(e -> !completed.contains(e.id()) && parentsSatisfied(e, completed))
                    .count();
            long completableNow = tc4Entries.stream()
                    .filter(e -> !completed.contains(e.id()) && parentsSatisfied(e, completed)
                            && completed.containsAll(e.stage0Required()) && !e.stage0Theory())
                    .count();
            say(source, "[fresh-login] base=" + base.size() + " autounlock=" + autounlockCount
                    + " completedGenerated=" + completedGenerated + " canUnlock=" + canUnlock
                    + " completableNow=" + completableNow);
            expect(source, "fresh-login: no generated entry completed with unsatisfied parents (base="
                    + base.size() + ", " + violations + " violations)", violations == 0);
            expect(source, "fresh-login: no generated entry completable without research (base="
                    + base.size() + ", " + completableNow + " completable)", completableNow == 0);
            if (base.isEmpty()) {
                boolean onlyParentlessAutounlock = tc4Entries.stream()
                        .filter(e -> completed.contains(e.id()))
                        .allMatch(e -> e.autounlock() && e.parents().isEmpty());
                expect(source, "fresh-login: only parentless autounlock entries complete at login ("
                        + completedGenerated + ")", onlyParentlessAutounlock);
            }
        }
    }

    private static boolean parentsSatisfied(EntryInfo entry, java.util.Set<String> completed) {
        for (String raw : entry.parents()) {
            String parentId = raw.startsWith("~") ? raw.substring(1) : raw;
            int at = parentId.lastIndexOf('@');
            if (at > 0) parentId = parentId.substring(0, at);
            if (!completed.contains(parentId)) return false;
        }
        return true;
    }

    private static boolean simulateVisible(EntryInfo entry, Map<String, EntryInfo> byId,
                                           java.util.Set<String> known, java.util.Set<String> inProgress) {
        if (known.contains(entry.id())) return true;
        if (!inProgress.add(entry.id())) return true;
        try {
            if (entry.hidden() && !simulateCanUnlock(entry, byId, known)) return false;
            if (entry.parents().isEmpty() && entry.hidden()) return false;
            for (String raw : entry.parents()) {
                String parentId = raw.startsWith("~") ? raw.substring(1) : raw;
                int at = parentId.lastIndexOf('@');
                if (at > 0) parentId = parentId.substring(0, at);
                EntryInfo parent = byId.get(parentId);
                if (parent != null && !simulateVisible(parent, byId, known, inProgress)) return false;
            }
            return true;
        } finally {
            inProgress.remove(entry.id());
        }
    }

    private static boolean simulateCanUnlock(EntryInfo entry, Map<String, EntryInfo> byId,
                                             java.util.Set<String> known) {
        for (String raw : entry.parents()) {
            String parentId = raw.startsWith("~") ? raw.substring(1) : raw;
            int at = parentId.lastIndexOf('@');
            if (at > 0) parentId = parentId.substring(0, at);
            if (!known.contains(parentId)) return false;
        }
        for (String required : entry.stage0Required()) {
            if (!known.contains(required)) return false;
        }
        return true;
    }

    private static void selftestTc6(CommandSourceStack source, ServerPlayer player,
                                    Registry<IAspect> aspects,
                                    com.leclowndu93150.thaumaturge.api.capability.PlayerResearch knowledge) {
        if (!Harvester6.thaumcraftPresent) {
            skip(source, "TC6 checks (TC6 absent)");
            return;
        }
        expect(source, "TC6 present", true);
        expect(source, "TC6 handler wrapped", Tc6Handler.isWrapper(Tc6.internalMethods()));
        expect(source, "TC6 entries harvested (>0)",
                Harvester6.model != null && !Harvester6.model.entries().isEmpty());

        String generatedKey = null;
        for (String key : Mappings6.GENERATED_IDS6.keySet()) {
            if (!key.startsWith("!")) {
                generatedKey = key;
                break;
            }
        }
        if (generatedKey != null) {
            ResourceLocation id = Mappings6.resolveResearch6(generatedKey);
            expect(source, "TC6 generated entry resolves (" + generatedKey + ")",
                    id != null && id.getNamespace().equals(Mappings6.NS6));
        } else {
            skip(source, "TC6 generated entry resolution");
        }

        // research sync both ways through the wrapped handler
        List<String> coreKeys = new ArrayList<>();
        for (String key : Mappings6.RESEARCH_MAP6.keySet()) {
            if (!key.startsWith("!")) coreKeys.add(key);
            if (coreKeys.size() >= 2) break;
        }
        if (coreKeys.size() >= 2) {
            String modernFirst = coreKeys.get(0);
            ResourceLocation modernId = Mappings6.resolveResearch6(modernFirst);
            ResearchProgression.grant(player, modernId);
            Tc6Handler.syncResearch(player);
            expect(source, "TC6 Thaumaturge->legacy sync (" + modernFirst + ")",
                    Tc6.isResearchComplete(player, modernFirst));
            String legacyFirst = coreKeys.get(1);
            Tc6.completeResearch(player, legacyFirst);
            Tc6Handler.syncResearch(player);
            ResourceLocation legacyId = Mappings6.resolveResearch6(legacyFirst);
            expect(source, "TC6 legacy->Thaumaturge sync (" + legacyFirst + ")",
                    legacyId != null && knowledge.hasCompleted(legacyId));
        } else {
            skip(source, "TC6 research sync");
        }

        // scan grants a scanned key
        String scannedKey = Harvester6.scanKeyByResearchKey.get("!gotthaumonomicon");
        if (scannedKey == null && !Harvester6.scanKeyByResearchKey.isEmpty()) {
            scannedKey = Harvester6.scanKeyByResearchKey.values().iterator().next();
        }
        var book = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("thaumaturge:thaumonomicon"));
        if (scannedKey != null && book.isPresent() && aspects != null) {
            aspects.keySet().forEach(id -> {
                Holder<IAspect> holder = aspects.getHolder(id).orElse(null);
                if (holder != null) AspectPoolAccess.grant(player, holder, 0);
            });
            com.leclowndu93150.thaumaturge.api.research.scan.ScanningManager.scan(player,
                    com.leclowndu93150.thaumaturge.api.research.scan.ScanTarget.stack(
                            new net.minecraft.world.item.ItemStack(book.get())));
            expect(source, "TC6 scan grants scanned key (" + scannedKey + ")",
                    knowledge.hasCompleted(ResourceLocation.parse(scannedKey)));
        } else {
            skip(source, "TC6 scan grants");
        }

        // aspect index for a TC6 addon item
        boolean addonAspects = false;
        String addonSample = null;
        if (Harvester6.model != null) {
            for (ResourceLocation id : Harvester6.model.objectTags().keySet()) {
                String ns = id.getNamespace();
                if (!ns.equals("thaumcraft") && !ns.equals("thaumaturge") && !ns.equals("minecraft")) {
                    var item = BuiltInRegistries.ITEM.getOptional(id);
                    if (item.isPresent() && !AspectIndexAccess.of(new net.minecraft.world.item.ItemStack(item.get()))
                            .entries().isEmpty()) {
                        addonAspects = true;
                        addonSample = id.toString();
                        break;
                    }
                }
            }
        }
        expect(source, "TC6 aspect index non-empty for addon item (" + addonSample + ")", addonAspects);

        long tc6Recipes = source.getServer().getRecipeManager().getRecipes().stream()
                .filter(h -> h.id().getNamespace().equals(Mappings6.NS6)).count();
        expect(source, "TC6 bridge recipes loaded (" + tc6Recipes + ")", tc6Recipes > 0);

        // stage display recipes: every recipe id a generated TC6 stage lists must
        // resolve in the recipe manager (arcane, bridge workbench, or LC _code),
        // and no displayable vanilla stage recipe may be omitted.
        java.util.Set<String> loadedRecipeIds = new java.util.HashSet<>();
        source.getServer().getRecipeManager().getRecipes().forEach(h -> loadedRecipeIds.add(h.id().toString()));
        List<String> missingStageRecipes = new ArrayList<>();
        java.util.regex.Pattern recipesPattern = java.util.regex.Pattern.compile("\"recipes\"\\s*:\\s*\\[([^\\]]*)\\]");
        java.util.regex.Pattern quotedPattern = java.util.regex.Pattern.compile("\"([^\"]+)\"");
        for (String path : GeneratedPack.serverFilePaths()) {
            if (!path.startsWith("data/" + Mappings6.NS6 + "/thaumaturge/research_entry/")) continue;
            String text = GeneratedPack.serverFileText(path);
            if (text == null) continue;
            java.util.regex.Matcher recipesMatcher = recipesPattern.matcher(text);
            while (recipesMatcher.find()) {
                java.util.regex.Matcher quotedMatcher = quotedPattern.matcher(recipesMatcher.group(1));
                while (quotedMatcher.find()) {
                    String recipeId = quotedMatcher.group(1);
                    if (!loadedRecipeIds.contains(recipeId)) missingStageRecipes.add(path + " -> " + recipeId);
                }
            }
        }
        expect(source, "TC6 stage recipes resolve in recipe manager (" + missingStageRecipes.size() + " missing)",
                missingStageRecipes.isEmpty());
        if (!missingStageRecipes.isEmpty()) missingStageRecipes.forEach(p -> say(source, "[stage-recipe-missing] " + p));

        List<String> displayableOmissions = new ArrayList<>();
        if (Harvester6.stats != null && Harvester6.model != null) {
            java.util.Set<String> convertible = new java.util.HashSet<>();
            for (Tc6.VanillaRecipe6 recipe : Harvester6.model.vanillaRecipes()) {
                if (recipe.familyDisplayable()) convertible.add(recipe.id().toLowerCase(java.util.Locale.ROOT));
            }
            java.util.Set<String> conversionSkipped = new java.util.HashSet<>();
            for (String reason : Harvester6.stats.recipeSkipReasons()) {
                int sep = reason.indexOf(": ");
                if (sep > 0) conversionSkipped.add(reason.substring(0, sep).toLowerCase(java.util.Locale.ROOT));
            }
            for (Tc6.Recipe6 recipe : Harvester6.model.recipes()) {
                if (recipe.skipReason() == null
                        && !conversionSkipped.contains(recipe.id().toLowerCase(java.util.Locale.ROOT))) {
                    convertible.add(recipe.id().toLowerCase(java.util.Locale.ROOT));
                }
            }
            for (String omitted : Harvester6.stats.stageRecipeOmissions()) {
                if (convertible.contains(omitted.toLowerCase(java.util.Locale.ROOT))) {
                    displayableOmissions.add(omitted);
                }
            }
        }
        expect(source, "no convertible TC6 stage recipe omitted (" + displayableOmissions.size() + ")",
                displayableOmissions.isEmpty());
        if (!displayableOmissions.isEmpty()) displayableOmissions.forEach(p -> say(source, "[stage-recipe-omitted] " + p));

        // converted arcane recipes must load as Thaumaturge arcane recipes, proving
        // the bridge emission (incl. _code overrides) won over LC's plain translation
        List<String> wrongArcaneType = new ArrayList<>();
        if (Harvester6.stats != null) {
            java.util.Map<String, net.minecraft.world.item.crafting.Recipe<?>> byId = new java.util.HashMap<>();
            source.getServer().getRecipeManager().getRecipes().forEach(h -> byId.put(h.id().toString(), h.value()));
            for (String arcaneId : Harvester6.stats.arcaneRecipeIds()) {
                net.minecraft.world.item.crafting.Recipe<?> loaded = byId.get(arcaneId);
                boolean arcane = loaded instanceof com.leclowndu93150.thaumaturge.content.recipe.workbench.ArcaneShapedCraftingRecipe
                        || loaded instanceof com.leclowndu93150.thaumaturge.content.recipe.workbench.ArcaneShapelessCraftingRecipe;
                if (!arcane) wrongArcaneType.add(arcaneId + " -> " + (loaded == null ? "missing" : loaded.getClass().getName()));
            }
        }
        expect(source, "TC6 arcane recipes load as Thaumaturge arcane recipes (" + wrongArcaneType.size() + " wrong)",
                wrongArcaneType.isEmpty());
        if (!wrongArcaneType.isEmpty()) wrongArcaneType.forEach(p -> say(source, "[arcane-type] " + p));

        // icon/texture regression checks (sister-bridge bug classes)
        List<String> uniformUsers = new ArrayList<>();
        List<String> missingTextures = new ArrayList<>();
        for (String path : GeneratedPack.serverFilePaths()) {
            if (!path.startsWith("data/" + Mappings6.NS6 + "/thaumaturge/research_entry/")) continue;
            String text = GeneratedPack.serverFileText(path);
            if (text == null) continue;
            if (text.contains("\"thaumaturge:thaumonomicon\"")) uniformUsers.add(path);
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("\"([a-z0-9_.-]+:[a-z0-9_./-]+\\.png)\"").matcher(text);
            while (matcher.find()) {
                String texture = matcher.group(1);
                String clientPath = "assets/" + texture.replace(":", "/");
                boolean ok = (Harvester6.stats != null && Harvester6.stats.validatedTextures().contains(texture))
                        || GeneratedPack.clientFilePaths().contains(clientPath);
                if (!ok) missingTextures.add(path + " -> " + texture);
            }
        }
        expect(source, "no TC6 entry uses uniform fallback icon (" + uniformUsers.size() + ")", uniformUsers.isEmpty());
        if (!uniformUsers.isEmpty()) uniformUsers.forEach(p -> say(source, "[uniform] " + p));
        expect(source, "all emitted TC6 textures exist (" + missingTextures.size() + " missing)", missingTextures.isEmpty());
        if (!missingTextures.isEmpty()) missingTextures.forEach(p -> say(source, "[missing-texture] " + p));

        // seal entries resolve to distinct, correct seal icons: TC6 seal icons are
        // seal-item stacks (meta) or seal textures (seal_<tail>.png); generated entries
        // are checked via their JSON icon, core-mapped via their native seal entry.
        Map<String, String> sealIcons = new java.util.HashMap<>();
        boolean sealsOk = true;
        if (Harvester6.model != null) {
            for (Tc6.Entry6 entry : Harvester6.model.entries()) {
                for (Tc6.Icon6 icon : entry.icons()) {
                    String tail = sealTailOf(icon);
                    if (tail == null) continue;
                    String found = null;
                    ResourceLocation generated = Mappings6.GENERATED_IDS6.get(entry.key());
                    if (generated != null) {
                        String text = GeneratedPack.serverFileText(
                                "data/" + Mappings6.NS6 + "/thaumaturge/research_entry/" + generated.getPath() + ".json");
                        found = text == null ? null : firstIcon(text);
                        // Identity, not just distinctness: a tail with a native
                        // Thaumaturge seal item must use that item; an addon
                        // seal must use its own single-frame cropped texture
                        // (raw 16x48 animation strips render stacked).
                        boolean nativeSeal = BuiltInRegistries.ITEM.containsKey(
                                ResourceLocation.fromNamespaceAndPath("thaumaturge", "seal_" + tail));
                        if (nativeSeal) {
                            if (!("thaumaturge:seal_" + tail).equals(found)) sealsOk = false;
                        } else if (found == null || !found.startsWith(Mappings6.NS6 + ":textures/icons/")
                                || !found.contains("seal_" + tail + ".png")
                                || !isSquarePng(found)) {
                            sealsOk = false;
                        }
                    } else {
                        // Core-mapped seal entries land on Thaumaturge's native seal
                        // entries (verb-named: seal_collect, seal_store, ...); each
                        // tail must land on its own distinct native entry.
                        ResourceLocation resolved = Mappings6.resolveResearch6(entry.key());
                        if (resolved != null) {
                            found = resolved.toString();
                        } else {
                            sealsOk = false;
                        }
                    }
                    String previous = sealIcons.put(tail, found);
                    if (previous != null && !previous.equals(found)) sealsOk = false;
                }
            }
        }
        long distinctSeals = sealIcons.values().stream().distinct().count();
        sealIcons.forEach((tail, found) -> say(source, "[seal] " + tail + " -> " + found));
        if (BridgeConfig.tc6Enabled()) {
            expect(source, "seal entries resolve to distinct seal icons (" + sealIcons.size()
                    + " metas, " + distinctSeals + " distinct)",
                    sealsOk && distinctSeals == sealIcons.size() && !sealIcons.isEmpty());
        } else {
            say(source, "[tc6] TC6 support disabled; seal/TC6 checks skipped");
        }
    }

    /** Seal tail (pickup, fill, ...) of a TC6 seal icon, or null when not a seal icon. */
    private static String sealTailOf(Tc6.Icon6 icon) {
        if (icon.legacyStack() != null) {
            String name = Tc6.stackRegistryName(icon.legacyStack());
            if (!"thaumcraft:seal".equals(name)) return null;
            ResourceLocation seal = Tc6.sealItemForMeta(Tc6.stackMeta(icon.legacyStack()));
            return seal == null ? null : seal.getPath().substring("seal_".length());
        }
        String raw = icon.raw() == null ? "" : icon.raw().trim();
        String[] parts = raw.split(";");
        if (parts.length > 0 && parts[0].trim().equals("thaumcraft:seal")) {
            int meta = 0;
            try {
                meta = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : 0;
            } catch (NumberFormatException ignored) {
            }
            ResourceLocation seal = Tc6.sealItemForMeta(meta);
            return seal == null ? null : seal.getPath().substring("seal_".length());
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("seals?/seal_([a-z0-9_]+)\\.png").matcher(raw);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String firstIcon(String entryJson) {
        int iconsAt = entryJson.indexOf("\"icons\"");
        if (iconsAt < 0) return null;
        int open = entryJson.indexOf('"', entryJson.indexOf('[', iconsAt));
        if (open < 0) return null;
        int close = entryJson.indexOf('"', open + 1);
        return close > open ? entryJson.substring(open + 1, close) : null;
    }

    /** True when the generated client texture is a square PNG (single frame). */
    private static boolean isSquarePng(String textureId) {
        byte[] bytes = GeneratedPack.clientFileBytes("assets/" + textureId.replace(':', '/'));
        if (bytes == null || bytes.length < 24) return false;
        int width = ((bytes[16] & 0xFF) << 24) | ((bytes[17] & 0xFF) << 16)
                | ((bytes[18] & 0xFF) << 8) | (bytes[19] & 0xFF);
        int height = ((bytes[20] & 0xFF) << 24) | ((bytes[21] & 0xFF) << 16)
                | ((bytes[22] & 0xFF) << 8) | (bytes[23] & 0xFF);
        return width > 0 && width == height;
    }

    /** Builds a legacy thaumcraft:wandcasting stack (greatwood/gold, 2500cv per primal). */
    private static ItemStack makeLegacyWand(ServerPlayer player) {
        var item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("thaumcraft:wandcasting"));
        if (item.isEmpty()) return null;
        net.minecraft.world.item.ItemStack modern = new net.minecraft.world.item.ItemStack(item.get());
        ItemStack legacy = (ItemStack) LegacyItems.toLegacy(modern, LegacyVersion.V1_7_10);
        if (legacy == null) return null;
        LegacyAccess.invoke(legacy, "setTagInfo", "rod",
                new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagString("greatwood"));
        LegacyAccess.invoke(legacy, "setTagInfo", "cap",
                new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagString("gold"));
        for (String primal : List.of("aer", "terra", "ignis", "aqua", "ordo", "perditio")) {
            LegacyAccess.invoke(legacy, "setTagInfo", primal,
                    new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagInt(2500));
        }
        return legacy;
    }
}
