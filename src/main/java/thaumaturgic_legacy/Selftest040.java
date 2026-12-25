package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.AspectList;
import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.leclowndu93150.thaumaturge.api.casters.FocusCaster;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaCapabilities;
import com.leclowndu93150.thaumaturge.api.essentia.IEssentiaStorage;
import com.leclowndu93150.thaumaturge.api.aspect.AspectIndexAccess;
import com.leclowndu93150.thaumaturge.api.research.pool.AspectPoolAccess;
import com.leclowndu93150.thaumaturge.content.research.ResearchProgression;
import com.leclowndu93150.thaumaturge.api.spell.Spell;
import com.leclowndu93150.thaumaturge.api.spell.SpellNode;
import com.leclowndu93150.thaumaturge.api.spell.Spells;
import com.leclowndu93150.thaumaturge.content.crucible.BlockEntityCrucible;
import com.leclowndu93150.thaumaturge.content.essentia.item.ComponentEssentia;
import com.leclowndu93150.thaumaturge.content.essentia.jar.AbstractBlockEntityJar;
import com.leclowndu93150.thaumaturge.content.essentia.tube.BlockEntityTube;
import com.leclowndu93150.thaumaturge.content.infusion.BlockEntityInfusionMatrix;
import com.leclowndu93150.thaumaturge.content.infusion.BlockEntityPedestal;
import com.leclowndu93150.thaumaturge.content.infusion.InfusionRecipe;
import com.leclowndu93150.thaumaturge.content.item.PhialItem;
import com.leclowndu93150.thaumaturge.content.spell.item.FocusItems;
import com.leclowndu93150.thaumaturge.content.wands.ItemWand;
import com.leclowndu93150.thaumaturge.content.wands.WandVisHelper;
import com.leclowndu93150.thaumaturge.content.warding.WardHandler;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import org.kylepitcock.legacyconnector.api.LegacyAccess;
import org.kylepitcock.legacyconnector.api.LegacyItems;
import org.kylepitcock.legacyconnector.api.LegacyVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 0.4.0 selftests: essentia currency (aspect mapping, jar/tube/phial/crucible, legacy
 * jar bridging), infusion crafting at a real Thaumaturge altar, and wand foci
 * (registration, spell validity, socket + cast with vis payment and visible effects).
 * Everything runs against the live server world around the fake player and cleans up
 * the blocks it placed.
 */
final class Selftest040 {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");

    private CommandSourceStack source;
    private ServerPlayer player;
    private ServerLevel level;
    private Registry<IAspect> aspects;
    private int checks;
    private int failures;
    private int skipped;
    private final List<BlockPos> placed = new ArrayList<>();
    private BlockPos base;

    private Selftest040() {}

    /** Returns {checks, failures, skipped}. */
    static int[] run(CommandSourceStack source, ServerPlayer player, Registry<IAspect> aspects) {
        Selftest040 test = new Selftest040();
        test.source = source;
        test.player = player;
        test.level = player.serverLevel();
        test.aspects = aspects;
        test.base = player.blockPosition().offset(0, 0, 0);
        test.level.getChunk(test.base);
        test.registerInPlayerList();
        test.grantAllAspectPoints();
        test.essentiaAspectMapping();
        test.essentiaAddonCoverage();
        Holder<IAspect> bridgeAspect = test.bridgeAspect();
        test.jarCurrency(bridgeAspect);
        test.tubeTransport(bridgeAspect);
        test.phialCurrency(bridgeAspect);
        test.legacyPhialConversion();
        test.crucibleDistill(bridgeAspect);
        test.legacyJarBridge(bridgeAspect);
        test.infusionIngredientsClean();
        test.infusionCraft(Mappings.NS);
        test.infusionCraft(Mappings6.NS6);
        test.fociRegistration();
        test.fociCastFire();
        test.fociCastExcavation();
        test.fociCastHeal();
        test.fociCastDislocation();
        test.fociCastShock();
        test.fociCastFrost();
        test.fociCastEqualTrade();
        test.fociCastWarding();
        test.fociCastPortableHole();
        test.fociCastPechCurse();
        test.fociCastHellbat();
        test.fociCastPrimal();
        test.fociCastShadowbeam();
        test.fociCastDarkMatter();
        test.fociCastVisShard();
        test.fociCastMageMace();
        test.fociCastShockwave();
        test.fociCastTaintSwarm();
        test.fociCastDisintegration();
        test.fociCastBlink();
        test.fociCastTelekinesis();
        test.fociCastSmelt();
        test.fociCastXpDrain();
        test.fociCastContainment();
        test.fociCastLiquefaction();
        test.fociCastLight();
        test.fociCastTransformation();
        test.fociCastDeflect();
        test.fociCastFlight();
        test.fociCastRecall();
        test.fociCastMenus();
        test.tc6PackageConversion();
        test.cleanup();
        test.unregisterFromPlayerList();
        return new int[] {test.checks, test.failures, test.skipped};
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Fake players are not in the PlayerList, so level.getPlayerByUUID misses them and
     * Thaumaturge's block-break queue drops their tasks. Real players are always listed;
     * register the fake player the same way for the duration of the test.
     */
    private static java.lang.reflect.Field findField(Class<?> cls, String name) throws NoSuchFieldException {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                var f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                // walk up
            }
        }
        throw new NoSuchFieldException(name);
    }

    private void registerInPlayerList() {
        try {
            var playerList = player.getServer().getPlayerList();
            if (playerList.getPlayer(player.getUUID()) != null) return;
            @SuppressWarnings("unchecked")
            var map = (java.util.Map<java.util.UUID, ServerPlayer>) findField(playerList.getClass(), "playersByUUID").get(playerList);
            map.put(player.getUUID(), player);
            @SuppressWarnings("unchecked")
            var list = (java.util.List<ServerPlayer>) findField(playerList.getClass(), "players").get(playerList);
            list.add(player);
            @SuppressWarnings("unchecked")
            var levelPlayers = (java.util.List<ServerPlayer>) findField(level.getClass(), "players").get(level);
            if (!levelPlayers.contains(player)) levelPlayers.add(player);
            // Real players are also in the level entity manager, so
            // ServerLevel.getEntity(UUID) resolves them. Owner-resolving
            // entities (e.g. Thaumaturge spell bats) discard themselves when
            // the owner does not resolve, so register the fake player there too.
            if (level.getEntity(player.getUUID()) == null) {
                Object entityManager = findField(level.getClass(), "entityManager").get(level);
                entityManager.getClass()
                        .getMethod("addNewEntityWithoutEvent",
                                net.minecraft.world.level.entity.EntityAccess.class)
                        .invoke(entityManager, player);
            }
            // A registered player is entity-ticked and receives chunk/FX
            // packets; the fake player's Connection has no channel, which
            // NPEs in NeoForge's NetworkRegistry.hasChannel. Real players
            // always have a channel: give the fake one an embedded channel
            // (packets written to it are simply buffered and dropped).
            Object connection = findField(player.connection.getClass(), "connection")
                    .get(player.connection);
            if (findField(connection.getClass(), "channel").get(connection) == null) {
                Object embedded = Class.forName("io.netty.channel.embedded.EmbeddedChannel")
                        .getDeclaredConstructor().newInstance();
                findField(connection.getClass(), "channel").set(connection, embedded);
            }
            LOG.info("selftest040: fake player registered in PlayerList for breaker-queue parity (entity resolves={})",
                    level.getEntity(player.getUUID()) != null);
        } catch (Throwable t) {
            LOG.warn("selftest040: could not register fake player in PlayerList", t);
        }
    }

    private void unregisterFromPlayerList() {
        try {
            var playerList = player.getServer().getPlayerList();
            @SuppressWarnings("unchecked")
            var map = (java.util.Map<java.util.UUID, ServerPlayer>) findField(playerList.getClass(), "playersByUUID").get(playerList);
            if (map.get(player.getUUID()) == player) map.remove(player.getUUID());
            @SuppressWarnings("unchecked")
            var list = (java.util.List<ServerPlayer>) findField(playerList.getClass(), "players").get(playerList);
            list.remove(player);
            @SuppressWarnings("unchecked")
            var levelPlayers = (java.util.List<ServerPlayer>) findField(level.getClass(), "players").get(level);
            levelPlayers.remove(player);
            // remove from the entity manager again (setRemoved fires the level
            // callback that unregisters the entity), then clear the removal
            // flag so the cached fake player stays reusable for the next run
            player.setRemoved(net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            findField(net.minecraft.world.entity.Entity.class, "removalReason").set(player, null);
        } catch (Throwable ignored) {
            // test cleanup only
        }
    }

    private void expect(String name, boolean ok) {
        checks++;
        if (!ok) failures++;
        String line = (ok ? "PASS " : "FAIL ") + name;
        LOG.info("selftest040: {}", line);
        source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(line), false);
    }

    private void skip(String name) {
        skipped++;
        LOG.info("selftest040: SKIP {}", name);
        source.sendSuccess(() -> net.minecraft.network.chat.Component.literal("SKIP " + name), false);
    }

    private void guard(String name, Runnable body) {
        try {
            body.run();
        } catch (Throwable t) {
            LOG.error("selftest040 {} threw", name, t);
            expect(name + " (threw " + t.getClass().getSimpleName() + ": " + t.getMessage() + ")", false);
        }
    }

    private void place(BlockPos pos, Block block) {
        level.setBlock(pos, block.defaultBlockState(), 3);
        placed.add(pos.immutable());
    }

    private void place(BlockPos pos, BlockState state) {
        level.setBlock(pos, state, 3);
        placed.add(pos.immutable());
    }

    private void cleanup() {
        for (BlockPos pos : placed) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        }
        placed.clear();
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
    }

    private IEssentiaStorage storage(BlockPos pos) {
        return EssentiaCapabilities.STORAGE.getCapability(level, pos, level.getBlockState(pos), level.getBlockEntity(pos), Direction.UP);
    }

    private void grantAllAspectPoints() {
        if (aspects == null) return;
        // Repeated passes: compound aspects become grantable once their components are known.
        for (int pass = 0; pass < 4; pass++) {
            aspects.holders().forEach(holder -> {
                try {
                    AspectPoolAccess.grant(player, holder, 1);
                } catch (Throwable ignored) {
                    // pool rules may refuse some grants; research grants below cover gates
                }
            });
        }
    }

    private void grantSpellResearch(Spell spell) {
        grantNodeResearch(spell.root());
    }

    private void grantNodeResearch(SpellNode node) {
        Spells.part(level.registryAccess(), node.part())
                .flatMap(part -> part.research())
                .ifPresent(gate -> ResearchProgression.grant(player, gate.entry()));
        node.children().forEach(this::grantNodeResearch);
    }

    private boolean spellValid(Spell spell) {
        if (spell == null) return false;
        grantSpellResearch(spell);
        var summary = Spells.analyze(spell, null, level.registryAccess(), player);
        summary.problems().stream().filter(p -> p.fatal())
                .forEach(p -> LOG.info("selftest040: fatal spell problem: {}", p));
        return summary.problems().stream().noneMatch(p -> p.fatal());
    }

    private Holder<IAspect> bridgeAspect() {
        if (aspects == null) return null;
        for (String ns : List.of(Mappings.NS, Mappings6.NS6)) {
            var found = aspects.holders()
                    .filter(h -> h.key().location().getNamespace().equals(ns))
                    .findFirst();
            if (found.isPresent()) return found.get();
        }
        return Mappings.holder(aspects, "metallum");
    }

    private void platform(BlockPos origin, int radius) {
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                place(origin.offset(x, -1, z), Blocks.STONE);
            }
        }
    }

    // ------------------------------------------------------------------ essentia

    private void essentiaAspectMapping() {
        guard("essentia aspect mapping", () -> {
            if (Harvester.thaumcraftPresent && Harvester.model != null) {
                int unresolved = 0;
                for (String tag : Harvester.model.aspects.keySet()) {
                    ResourceLocation id = Mappings.aspectId(tag);
                    if (id == null || Mappings.holder(aspects, tag) == null) unresolved++;
                }
                expect("TC4 aspects all resolve to Thaumaturge aspects (unresolved=" + unresolved + ")", unresolved == 0);
            } else {
                skip("TC4 aspect mapping (TC4 absent)");
            }
            if (Harvester6.thaumcraftPresent && Harvester6.model != null) {
                int unresolved = 0;
                for (Tc6.AspectDef def : Harvester6.model.aspects()) {
                    ResourceLocation id = Mappings6.aspectId6(def.tag());
                    if (id == null || EssentiaItems.holder6(aspects, def.tag()) == null) unresolved++;
                }
                expect("TC6 aspects all resolve to Thaumaturge aspects (unresolved=" + unresolved + ")", unresolved == 0);
            } else {
                skip("TC6 aspect mapping (TC6 absent)");
            }
        });
    }

    /**
     * Per-addon aspect coverage: every harvested aspect (grouped by the namespace of
     * its texture, which identifies the registering addon) must resolve to a
     * registered Thaumaturge aspect, and bridge-generated aspects must be registered
     * holders regardless of conversion outcome (the corpus/fames crash class).
     */
    private void essentiaAddonCoverage() {
        guard("essentia addon coverage", () -> {
            if (Harvester.thaumcraftPresent && Harvester.model != null) {
                java.util.Map<String, int[]> byAddon = new java.util.TreeMap<>();
                for (Tc4.AspectDto def : Harvester.model.aspects.values()) {
                    String owner = ownerOf(def.texture());
                    int[] counts = byAddon.computeIfAbsent(owner, k -> new int[2]);
                    counts[0]++;
                    if (Mappings.holder(aspects, def.tag()) == null) counts[1]++;
                }
                byAddon.forEach((owner, counts) -> LOG.info(
                        "selftest040: TC4 aspects from {}: {} total, {} unresolved", owner, counts[0], counts[1]));
                int unresolved = byAddon.values().stream().mapToInt(c -> c[1]).sum();
                expect("TC4 addon aspects resolve per-addon (addons=" + byAddon.keySet() + ")", unresolved == 0);
                for (String tag : List.of("corpus", "fames")) {
                    expect("bridge-generated aspect " + tag + " is registered",
                            Mappings.holder(aspects, tag) != null);
                }
            }
            if (Harvester6.thaumcraftPresent && Harvester6.model != null) {
                java.util.Map<String, int[]> byAddon = new java.util.TreeMap<>();
                for (Tc6.AspectDef def : Harvester6.model.aspects()) {
                    String owner = ownerOf(def.image());
                    int[] counts = byAddon.computeIfAbsent(owner, k -> new int[2]);
                    counts[0]++;
                    if (EssentiaItems.holder6(aspects, def.tag()) == null) counts[1]++;
                }
                byAddon.forEach((owner, counts) -> LOG.info(
                        "selftest040: TC6 aspects from {}: {} total, {} unresolved", owner, counts[0], counts[1]));
                int unresolved = byAddon.values().stream().mapToInt(c -> c[1]).sum();
                expect("TC6 addon aspects resolve per-addon (addons=" + byAddon.keySet() + ")", unresolved == 0);
            }
        });
    }

    private static String ownerOf(String image) {
        if (image == null || image.isBlank()) return "thaumcraft";
        int colon = image.indexOf(':');
        return colon > 0 ? image.substring(0, colon) : "thaumcraft";
    }

    private void jarCurrency(Holder<IAspect> aspect) {
        guard("jar currency", () -> {
            if (aspect == null) {
                skip("jar currency (no aspect registry)");
                return;
            }
            BlockPos jarPos = base.offset(2, 0, 2);
            platform(base.offset(2, 0, 2), 1);
            place(jarPos, block("thaumaturge:jar_normal"));
            IEssentiaStorage storage = storage(jarPos);
            expect("Thaumaturge jar exposes essentia storage", storage != null);
            if (storage == null) return;
            int accepted = storage.insert(aspect, 25, false);
            expect("jar accepts bridge essentia " + aspect.unwrapKey().map(k -> k.location()).orElse(null) + " (accepted=" + accepted + ")", accepted == 25);
            int extracted = storage.extract(aspect, 10, false);
            expect("jar releases bridge essentia (extracted=" + extracted + ")", extracted == 10);
            expect("jar contents track bridge essentia (amount=" + storage.amount(aspect) + ")", storage.amount(aspect) == 15);
        });
    }

    private void tubeTransport(Holder<IAspect> aspect) {
        guard("tube transport", () -> {
            if (aspect == null) {
                skip("tube transport (no aspect registry)");
                return;
            }
            BlockPos origin = base.offset(6, 0, 2);
            platform(origin.offset(2, 0, 0), 3);
            // Thaumaturge jars pull essentia from the conduit above them and release
            // through their top face: jarA -> tube above -> tube -> jarB below.
            BlockPos jarA = origin;
            BlockPos tube1 = origin.offset(0, 1, 0);
            BlockPos tube2 = origin.offset(1, 1, 0);
            BlockPos jarB = origin.offset(1, 0, 0);
            place(jarA, block("thaumaturge:jar_normal"));
            place(tube1, block("thaumaturge:tube"));
            place(tube2, block("thaumaturge:tube"));
            place(jarB, block("thaumaturge:jar_normal"));
            IEssentiaStorage storageA = storage(jarA);
            if (storageA == null) {
                expect("tube transport source jar storage", false);
                return;
            }
            storageA.insert(aspect, 32, false);
            BlockEntity beB = level.getBlockEntity(jarB);
            if (beB instanceof AbstractBlockEntityJar jar) {
                jar.setAspectFilter(aspect.unwrapKey().orElse(null));
            }
            for (int i = 0; i < 600; i++) {
                tickTube(tube1);
                tickTube(tube2);
                tickJar(jarA);
                tickJar(jarB);
                IEssentiaStorage storageB = storage(jarB);
                if (storageB != null && storageB.amount(aspect) > 0) break;
            }
            IEssentiaStorage storageB = storage(jarB);
            int moved = storageB == null ? 0 : storageB.amount(aspect);
            expect("tubes transport bridge essentia jar->jar (moved=" + moved + ")", moved > 0);
        });
    }

    private void tickTube(BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof BlockEntityTube tube) {
            tube.tickServer(level, pos, level.getBlockState(pos));
        }
    }

    private void tickJar(BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof AbstractBlockEntityJar jar) {
            AbstractBlockEntityJar.serverTick(level, pos, level.getBlockState(pos), jar);
        }
    }

    private void phialCurrency(Holder<IAspect> aspect) {
        guard("phial currency", () -> {
            if (aspect == null) {
                skip("phial currency (no aspect registry)");
                return;
            }
            BlockPos jarPos = base.offset(2, 0, 6);
            platform(jarPos, 1);
            place(jarPos, block("thaumaturge:jar_normal"));
            ItemStack phial = PhialItem.makeFilled(aspect, 10);
            player.setItemInHand(InteractionHand.MAIN_HAND, phial);
            var hit = new net.minecraft.world.phys.BlockHitResult(
                    Vec3.atCenterOf(jarPos), Direction.UP, jarPos, false);
            var ctx = new net.minecraft.world.item.context.UseOnContext(player, InteractionHand.MAIN_HAND, hit);
            phial.getItem().useOn(ctx);
            IEssentiaStorage storage = storage(jarPos);
            int amount = storage == null ? 0 : storage.amount(aspect);
            expect("phial empties bridge essentia into jar (jar=" + amount + ")", amount == 10);
            ItemStack held = player.getItemInHand(InteractionHand.MAIN_HAND);
            AspectList remaining = ComponentEssentia.phial(held).getAspects();
            expect("phial is empty after transfer", remaining.isEmpty());
        });
    }

    private void legacyPhialConversion() {
        guard("legacy phial conversion", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("legacy phial conversion (TC4 absent)");
                return;
            }
            Holder<IAspect> meto = Mappings.holder(aspects, "meto");
            var legacyItem = BuiltInRegistries.ITEM.getOptional(
                    ResourceLocation.fromNamespaceAndPath(Mappings.tc4Namespace(), "itemessence"));
            if (meto == null || legacyItem.isEmpty()) {
                skip("legacy phial conversion (meto or legacy phial missing)");
                return;
            }
            ItemStack modern = new ItemStack(legacyItem.get());
            CompoundTag tag = new CompoundTag();
            tag.putString("aspect", "meto");
            modern.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            var legacy = Mappings.legacyStack(modern);
            ItemStack converted = legacy == null ? null : EssentiaItems.tc4Phial(legacy, aspects, 1);
            boolean ok = converted != null
                    && ComponentEssentia.phial(converted).getAspects().amountOf(meto) == EssentiaItems.PHIAL_AMOUNT;
            expect("legacy TC4 phial converts with aspect preserved (meto)", ok);
        });
    }

    private void crucibleDistill(Holder<IAspect> aspect) {
        guard("crucible distillation", () -> {
            if (aspect == null) {
                skip("crucible distillation (no aspect registry)");
                return;
            }
            ItemStack ingredient = null;
            for (var item : BuiltInRegistries.ITEM) {
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
                if (id == null) continue;
                String ns = id.getNamespace();
                if (ns.equals("minecraft") || ns.equals("thaumaturge") || ns.startsWith("thaumaturgic_legacy")) continue;
                ItemStack stack = new ItemStack(item);
                if (AspectIndexAccess.of(stack).amountOf(aspect) > 0) {
                    ingredient = stack;
                    break;
                }
            }
            if (ingredient == null) {
                skip("crucible distillation (no addon item carries " + aspect.unwrapKey().map(k -> k.location()).orElse(null) + ")");
                return;
            }
            BlockPos cruciblePos = base.offset(6, 0, 6);
            place(cruciblePos.below(), Blocks.MAGMA_BLOCK);
            place(cruciblePos, block("thaumaturge:crucible"));
            BlockEntity be = level.getBlockEntity(cruciblePos);
            if (!(be instanceof BlockEntityCrucible crucible)) {
                expect("crucible block entity present", false);
                return;
            }
            crucible.getTank().fill(new FluidStack(Fluids.WATER, 1000), IFluidHandler.FluidAction.EXECUTE);
            for (int i = 0; i < 170; i++) {
                BlockEntityCrucible.staticTick(level, cruciblePos, level.getBlockState(cruciblePos), crucible);
            }
            expect("crucible reaches boiling (heat=" + crucible.getHeat() + ")", crucible.getHeat() > 150);
            crucible.attemptSmelt(ingredient.copy(), player);
            int distilled = crucible.getAspects().amountOf(aspect);
            expect("crucible distills addon item into bridge essentia " + aspect.unwrapKey().map(k -> k.location()).orElse(null)
                    + " (amount=" + distilled + ", item=" + BuiltInRegistries.ITEM.getKey(ingredient.getItem()) + ")",
                    distilled > 0);
        });
    }

    private void legacyJarBridge(Holder<IAspect> aspect) {
        guard("legacy jar bridge", () -> {
            if (aspect == null) {
                skip("legacy jar bridge (no aspect registry)");
                return;
            }
            if (Harvester.thaumcraftPresent) {
                Block legacyJar = findBlockByPath("blockjar");
                if (legacyJar == null) {
                    skip("TC4 legacy jar bridge (blockjar not found)");
                } else {
                    BlockPos pos = base.offset(10, 0, 2);
                    platform(pos, 1);
                    place(pos, legacyJar);
                    IEssentiaStorage storage = storage(pos);
                    expect("TC4 legacy jar exposes Thaumaturge storage", storage != null);
                    if (storage != null) {
                        int accepted = storage.insert(aspect, 5, false);
                        int extracted = storage.extract(aspect, 5, false);
                        expect("TC4 legacy jar round-trips bridge essentia (in=" + accepted + ", out=" + extracted + ")",
                                accepted == 5 && extracted == 5);
                    }
                }
            }
            if (Harvester6.thaumcraftPresent && Harvester6.model != null) {
                Block legacyJar = findBlock("thaumcraft:jar_normal");
                if (legacyJar == null) {
                    skip("TC6 legacy jar bridge (thaumcraft:jar_normal not found)");
                } else {
                    BlockPos pos = base.offset(10, 0, 6);
                    platform(pos, 1);
                    place(pos, legacyJar);
                    IEssentiaStorage storage = storage(pos);
                    expect("TC6 legacy jar exposes Thaumaturge storage", storage != null);
                    if (storage != null) {
                        int accepted = storage.insert(aspect, 5, false);
                        int extracted = storage.extract(aspect, 5, false);
                        expect("TC6 legacy jar round-trips bridge essentia (in=" + accepted + ", out=" + extracted + ")",
                                accepted == 5 && extracted == 5);
                    }
                }
            }
        });
    }

    private Block findBlockByPath(String path) {
        for (var holder : BuiltInRegistries.BLOCK.holders().toList()) {
            if (holder.key().location().getPath().equals(path)) return holder.value();
        }
        return null;
    }

    private Block findBlock(String id) {
        for (var holder : BuiltInRegistries.BLOCK.holders().toList()) {
            if (holder.key().location().toString().equals(id)) return holder.value();
        }
        return null;
    }

    // ------------------------------------------------------------------ infusion

    private void infusionIngredientsClean() {
        guard("infusion ingredients clean", () -> {
            int violations = 0;
            int scanned = 0;
            int patchRecipes = 0;
            int componentRecipes = 0;
            for (var holder : level.getRecipeManager().getRecipes()) {
                if (!(holder.value() instanceof InfusionRecipe recipe)) continue;
                String ns = holder.id().getNamespace();
                if (!ns.equals(Mappings.NS) && !ns.equals(Mappings6.NS6)) continue;
                scanned++;
                var resultPatch = recipe.resultItem().getComponentsPatch();
                if (!resultPatch.isEmpty()) {
                    componentRecipes++;
                    if (resultPatch.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA) != null) patchRecipes++;
                }
                List<ItemStack> stacks = new ArrayList<>();
                stacks.addAll(List.of(recipe.catalyst().getItems()));
                recipe.components().forEach(c -> stacks.addAll(List.of(c.getItems())));
                for (ItemStack stack : stacks) {
                    ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
                    if (id == null) continue;
                    if (Mappings.CORE_MAP.containsKey(id.toString()) || Mappings6.CORE_MAP6.containsKey(id.toString())) {
                        violations++;
                    }
                }
            }
            expect("bridge infusion ingredients resolve to Thaumaturge equivalents (scanned=" + scanned
                    + ", violations=" + violations + ")", scanned > 0 && violations == 0);
            if (Harvester.thaumcraftPresent) {
                expect("NBT-flag infusion outputs converted via catalyst_patch/components (patch=" + patchRecipes
                        + ", components=" + componentRecipes + ")", patchRecipes + componentRecipes > 0);
            }
        });
    }

    private void infusionCraft(String ns) {
        guard("infusion craft " + ns, () -> {
            boolean present = ns.equals(Mappings.NS) ? Harvester.thaumcraftPresent
                    : Harvester6.thaumcraftPresent && Harvester6.model != null;
            if (!present) {
                skip("infusion craft " + ns + " (legacy side absent)");
                return;
            }
            InfusionRecipe recipe = null;
            ResourceLocation recipeId = null;
            int bestScore = Integer.MAX_VALUE;
            int total = 0;
            int rejectedShape = 0;
            int rejectedCatalyst = 0;
            int rejectedComponents = 0;
            for (var holder : level.getRecipeManager().getRecipes()) {
                if (!holder.id().getNamespace().equals(ns)) continue;
                if (!(holder.value() instanceof InfusionRecipe candidate)) continue;
                total++;
                if (candidate.components().size() > 8 || candidate.components().isEmpty()) {
                    rejectedShape++;
                    continue;
                }
                if (candidate.catalyst().getItems().length == 0) {
                    rejectedCatalyst++;
                    continue;
                }
                boolean resolvable = candidate.components().stream().allMatch(c -> c.getItems().length > 0);
                if (!resolvable) {
                    rejectedComponents++;
                    continue;
                }
                int score = candidate.instability() * 1000 + candidate.aspects().totalAmount()
                        + candidate.components().size() * 10;
                if (score < bestScore) {
                    bestScore = score;
                    recipe = candidate;
                    recipeId = holder.id();
                }
            }
            if (recipe == null) {
                expect("infusion recipe selectable in " + ns + " (total=" + total + ", shape=" + rejectedShape
                        + ", catalyst=" + rejectedCatalyst + ", components=" + rejectedComponents + ")", false);
                return;
            }
            LOG.info("selftest040: infusion test recipe {} (instability {}, aspects {}, components {})",
                    recipeId, recipe.instability(), recipe.aspects(), recipe.components().size());
            recipe.researchGate().ifPresent(gate -> ResearchProgression.grant(player, gate.entry()));

            BlockPos origin = base.offset(ns.equals(Mappings.NS) ? 14 : 22, 0, 10);
            platform(origin, 5);
            BlockPos central = origin;
            BlockPos matrixPos = origin.above(2);
            place(central, block("thaumaturge:pedestal_arcane"));
            for (int[] corner : new int[][] {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}}) {
                place(origin.offset(corner[0], 0, corner[1]), block("thaumaturge:pillar_arcane"));
            }
            place(matrixPos, block("thaumaturge:infusion_matrix"));
            BlockPos[] ring = {
                    origin.offset(3, 0, 0), origin.offset(-3, 0, 0), origin.offset(0, 0, 3), origin.offset(0, 0, -3),
                    origin.offset(2, 0, 2), origin.offset(-2, 0, 2), origin.offset(2, 0, -2), origin.offset(-2, 0, -2)};
            List<ItemStack> componentStacks = new ArrayList<>();
            for (var component : recipe.components()) componentStacks.add(component.getItems()[0].copyWithCount(1));
            for (int i = 0; i < componentStacks.size(); i++) {
                place(ring[i], block("thaumaturge:pedestal_arcane"));
                setPedestalItem(ring[i], componentStacks.get(i));
            }
            setPedestalItem(central, recipe.catalyst().getItems()[0].copyWithCount(1));
            BlockPos[] jarSpots = {origin.offset(4, 0, 4), origin.offset(-4, 0, 4), origin.offset(4, 0, -4), origin.offset(-4, 0, -4)};
            int jarIndex = 0;
            for (var entry : recipe.aspects().entries()) {
                BlockPos jarPos = jarSpots[jarIndex++ % jarSpots.length];
                if (level.getBlockEntity(jarPos) == null) place(jarPos, block("thaumaturge:jar_normal"));
                IEssentiaStorage storage = storage(jarPos);
                if (storage != null) storage.insert(entry.aspect(), entry.amount() * 3, false);
            }
            BlockEntity be = level.getBlockEntity(matrixPos);
            if (!(be instanceof BlockEntityInfusionMatrix matrix)) {
                expect("infusion matrix present for " + recipeId, false);
                return;
            }
            matrix.onRightClick(level, player);
            boolean started = matrix.tryStartCraft(level, player);
            expect("infusion starts for " + recipeId, started);
            if (!started) return;
            ItemStack expected = recipe.resultItem();
            boolean done = false;
            for (int i = 0; i < 8000; i++) {
                BlockEntityInfusionMatrix.serverTick(level, matrixPos, level.getBlockState(matrixPos), matrix);
                if (!matrix.isCrafting()) {
                    ItemStack out = pedestalItem(central);
                    if (!out.isEmpty() && out.getItem() == expected.getItem()
                            && !ItemStack.isSameItemSameComponents(out, recipe.catalyst().getItems()[0])) {
                        done = true;
                        break;
                    }
                    if (!out.isEmpty() && out.getItem() == expected.getItem() && i > 50) {
                        done = true;
                        break;
                    }
                }
            }
            ItemStack out = pedestalItem(central);
            expect("infusion produces output for " + recipeId + " (got "
                    + (out.isEmpty() ? "empty" : BuiltInRegistries.ITEM.getKey(out.getItem())) + ")", done);
        });
    }

    private void setPedestalItem(BlockPos pos, ItemStack stack) {
        if (level.getBlockEntity(pos) instanceof BlockEntityPedestal pedestal) {
            pedestal.setItem(stack);
        }
    }

    private ItemStack pedestalItem(BlockPos pos) {
        return level.getBlockEntity(pos) instanceof BlockEntityPedestal pedestal ? pedestal.getItem() : ItemStack.EMPTY;
    }

    // ------------------------------------------------------------------ foci

    private void fociRegistration() {
        guard("foci registration", () -> {
            if (!Harvester.thaumcraftPresent && !Harvester6.thaumcraftPresent) {
                skip("foci registration (no legacy side present)");
                return;
            }
            expect("bridge foci registered (" + Foci.REGISTERED.size() + ")", !Foci.REGISTERED.isEmpty());
            int invalid = 0;
            List<String> invalidNames = new ArrayList<>();
            for (ResourceLocation id : Foci.REGISTERED.keySet()) {
                var item = BuiltInRegistries.ITEM.getOptional(id);
                if (item.isEmpty()) {
                    invalid++;
                    invalidNames.add(id + " (missing item)");
                    continue;
                }
                ItemStack stack = new ItemStack(item.get());
                Spell spell = Spells.spellOf(stack);
                if (!FocusItems.isFocus(stack) || spell == null || !spellValid(spell)) {
                    invalid++;
                    invalidNames.add(id.toString());
                }
            }
            expect("all bridge foci are valid foci with castable spells (invalid=" + invalidNames + ")", invalid == 0);
        });
    }

    private ItemStack makeWand() {
        var wandItem = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("thaumcraft:wandcasting"));
        if (wandItem.isEmpty()) return ItemStack.EMPTY;
        ItemStack modern = new ItemStack(wandItem.get());
        var legacy = (legacyconnector.v1_7_10.net.minecraft.item.ItemStack)
                LegacyItems.toLegacy(modern, LegacyVersion.V1_7_10);
        if (legacy == null) return ItemStack.EMPTY;
        LegacyAccess.invoke(legacy, "setTagInfo", "rod",
                new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagString("greatwood"));
        LegacyAccess.invoke(legacy, "setTagInfo", "cap",
                new legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagString("iron"));
        ItemStack wand = Mappings.wandStackFromLegacy(legacy);
        if (!wand.isEmpty()) WandVisHelper.fill(wand);
        return wand;
    }

    private int totalVis(ItemStack wand) {
        int total = 0;
        for (String primal : List.of("aer", "aqua", "ignis", "terra", "ordo", "perditio")) {
            total += WandVisHelper.getVis(wand,
                    ResourceKey.create(IAspect.REGISTRY_KEY, ResourceLocation.parse("thaumaturge:" + primal)));
        }
        return total;
    }

    /** Sockets the focus, aims the player at the target, casts, and returns vis spent. */
    private int castWithFocus(String focusPath, BlockPos target, int useTicks) {
        return castWithFocusPrepared(focusPath, target, useTicks, wand -> {});
    }

    private int castWithFocusPrepared(String focusPath, BlockPos target, int useTicks,
            java.util.function.Consumer<ItemStack> prepare) {
        ItemStack wand = makeWand();
        if (wand.isEmpty() || !(wand.getItem() instanceof FocusCaster caster)) return -1;
        var focusItem = BuiltInRegistries.ITEM.getOptional(
                ResourceLocation.fromNamespaceAndPath(Mappings.NS, focusPath));
        if (focusItem.isEmpty()) return -1;
        ItemStack focus = new ItemStack(focusItem.get());
        Spell spell = Spells.spellOf(focus);
        if (spell != null) grantSpellResearch(spell);
        caster.socketFocus(wand, focus);
        expect("focus sockets into wand (" + focusPath + ")",
                !caster.socketedFocus(wand).isEmpty());
        prepare.accept(wand);
        player.setItemInHand(InteractionHand.MAIN_HAND, wand);
        tickLevel(30); // clear any cast cooldown from the previous focus test
        // aim a little above center: spell rays originate at the wand hand, below the eyes
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(target).add(0, 0.35, 0));
        Vec3 eye = player.getEyePosition();
        var clip = level.clip(new net.minecraft.world.level.ClipContext(eye,
                eye.add(player.getViewVector(1.0F).scale(8.0)),
                net.minecraft.world.level.ClipContext.Block.OUTLINE,
                net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        LOG.info("selftest040: cast {} eye={} view={} rayhit={} at {}",
                focusPath, eye, player.getViewVector(1.0F), clip.getType(), clip.getBlockPos());
        int before = totalVis(wand);
        var summary = Spells.analyze(spell, Spells.tierOf(focus).orElse(null), level.registryAccess(), player);
        LOG.info("selftest040: cast {} summary valid={} complexity={} vis={} problems={}",
                focusPath, summary.valid(), summary.complexity(), summary.vis(),
                summary.problems().stream().filter(p -> p.fatal()).map(Object::toString).toList());
        ItemWand wandItem = (ItemWand) wand.getItem();
        var useResult = wandItem.use(level, player, InteractionHand.MAIN_HAND);
        LOG.info("selftest040: cast {} use result={} breakersAfterUse={} arenaEntities={}", focusPath, useResult,
                level.getData(com.leclowndu93150.thaumaturge.registry.TTAttachments.BLOCK_WORK_QUEUES).breakers().size(),
                level.getEntities(player, new net.minecraft.world.phys.AABB(target).inflate(4)).stream()
                        .map(e -> e.getType().toString()).toList());
        for (int i = 0; i < useTicks; i++) {
            wandItem.onUseTick(level, player, wand, 72000 - i);
            if (i < 3 || i % 10 == 0) {
                var queues = level.getData(com.leclowndu93150.thaumaturge.registry.TTAttachments.BLOCK_WORK_QUEUES);
                LOG.info("selftest040: cast {} tick {} breakers={} visLeft={}", focusPath, i,
                        queues.breakers().size(), totalVis(wand));
                if (!queues.breakers().isEmpty()) {
                    var task = queues.breakers().get(0);
                    var current = level.getBlockState(task.pos());
                    LOG.info("selftest040: breaker task pos={} delay={} strength={} durability={} stateIdentical={} playerFound={} visSim={}",
                            task.pos(), task.delay(), task.strength(), task.durability(),
                            current == task.source(), level.getPlayerByUUID(task.playerId()) != null,
                            com.leclowndu93150.thaumaturge.content.wands.WandVisHelper.consumeVisFromHotbar(
                                    player, task.visCost(), task.visAspect(), false));
                }
            }
            tickLevel(1); // let spray particles / breaker queues advance while channeling
        }
        wandItem.releaseUsing(wand, level, player, 72000 - useTicks);
        return before - totalVis(wand);
    }

    private BlockPos castArena(Block targetBlock) {
        BlockPos origin = base.offset(30, 40, 20); // sky arena: no terrain can block the ray
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-5, -1, -5), origin.offset(5, 4, 5))) {
            place(pos, Blocks.AIR);
        }
        platform(origin, 4);
        BlockPos playerPos = origin;
        player.setPos(playerPos.getX() + 0.5, playerPos.getY(), playerPos.getZ() + 0.5);
        BlockPos target = origin.offset(0, 1, -2);
        place(target, targetBlock);
        place(target.above(), targetBlock); // two-high target: wand-origin rays pass through it
        return target;
    }

    /** Advances level tick processing (block-break queues, fire spread) inside the test. */
    private void tickLevel(int ticks) {
        for (int i = 0; i < ticks; i++) {
            try {
                level.tick(() -> true);
            } catch (Throwable ignored) {
                // tick side effects are best-effort in the harness
            }
            try {
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                        new net.neoforged.neoforge.event.tick.LevelTickEvent.Post(() -> true, level));
            } catch (Throwable ignored) {
                // same
            }
            try {
                // server-tick handlers (bridge flight drain / projectile
                // deflection / light expiry) listen for ServerTickEvent.Post;
                // a real server tick posts it once per tick, so mirror that
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                        new net.neoforged.neoforge.event.tick.ServerTickEvent.Post(() -> true, player.getServer()));
            } catch (Throwable ignored) {
                // same
            }
        }
    }

    private void fociCastFire() {
        guard("fire focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("fire focus cast (TC4 absent)");
                return;
            }
            BlockPos wall = castArena(Blocks.OAK_PLANKS);
            // a flammable floor: the native ignis affinity places fire on the hit face,
            // and fire only survives on top of a flammable block
            BlockPos target = wall.offset(0, -2, 0);
            for (BlockPos pos : BlockPos.betweenClosed(target.offset(-1, 0, -1), target.offset(1, 0, 1))) {
                place(pos, Blocks.OAK_PLANKS);
            }
            int spent = castWithFocus("focus_fire", target, 80);
            expect("fire focus cast pays vis (spent=" + spent + ")", spent > 0);
            tickLevel(30);
            boolean ignited = !level.getBlockState(target).is(Blocks.OAK_PLANKS);
            for (BlockPos pos : BlockPos.betweenClosed(target.offset(-2, -1, -2), target.offset(2, 2, 2))) {
                if (level.getBlockState(pos).is(Blocks.FIRE) || level.getBlockState(pos).is(Blocks.SOUL_FIRE)) {
                    ignited = true;
                }
            }
            expect("fire focus ignites target area", ignited);
        });
    }

    private void fociCastExcavation() {
        guard("excavation focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("excavation focus cast (TC4 absent)");
                return;
            }
            BlockPos target = castArena(Blocks.STONE);
            int spent = castWithFocus("focus_excavation", target, 40);
            expect("excavation focus cast pays vis (spent=" + spent + ")", spent > 0);
            var queues = level.getData(com.leclowndu93150.thaumaturge.registry.TTAttachments.BLOCK_WORK_QUEUES);
            LOG.info("selftest040: excavation diag gamemode={} mayInteract={} breakers={}",
                    player.gameMode.getGameModeForPlayer(), player.mayInteract(level, target),
                    queues.breakers().size());
            if (!queues.breakers().isEmpty()) {
                var task = queues.breakers().get(0);
                var current = level.getBlockState(task.pos());
                LOG.info("selftest040: breaker task pos={} delay={} strength={} durability={} stateIdentical={} stateEqual={} playerFound={} visSim={} destroySpeed={}",
                        task.pos(), task.delay(), task.strength(), task.durability(),
                        current == task.source(), current.equals(task.source()),
                        level.getPlayerByUUID(task.playerId()) != null,
                        com.leclowndu93150.thaumaturge.content.wands.WandVisHelper.consumeVisFromHotbar(
                                player, task.visCost(), task.visAspect(), false),
                        current.getDestroySpeed(level, task.pos()));
            }
            tickLevel(60); // native break effect queues staggered block breaking on level ticks
            StringBuilder around = new StringBuilder();
            for (BlockPos pos : BlockPos.betweenClosed(target.offset(-1, -1, -1), target.offset(1, 1, 1))) {
                around.append(pos.toShortString()).append('=')
                        .append(BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath())
                        .append(' ');
            }
            LOG.info("selftest040: excavation aftermath: {}", around);
            expect("excavation focus breaks stone",
                    level.getBlockState(target).isAir() || level.getBlockState(target.above()).isAir());
        });
    }

    private void fociCastHeal() {
        guard("heal focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("heal focus cast (TC4 absent)");
                return;
            }
            BlockPos target = castArena(Blocks.STONE);
            player.setHealth(8.0F);
            int spent = castWithFocus("focus_heal", target, 2);
            expect("heal focus cast pays vis (spent=" + spent + ")", spent > 0);
            expect("heal focus restores health (health=" + player.getHealth() + ")", player.getHealth() > 8.0F);
            player.setHealth(player.getMaxHealth());
        });
    }

    private void fociCastDislocation() {
        guard("dislocation focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("dislocation focus cast (TC4 absent)");
                return;
            }
            BlockPos target = castArena(Blocks.COBBLESTONE);
            int spent = castWithFocus("focus_dislocation", target, 2);
            expect("dislocation focus cast pays vis (spent=" + spent + ")", spent > 0);
            LOG.info("selftest040: dislocation diag stored={} targetState={} aboveState={} platformBelow={}",
                    player.getPersistentData().contains("thaumaturgic_legacy_dislocation"),
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target).getBlock()),
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target.above()).getBlock()),
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target.offset(0, -2, 2)).getBlock()));
            expect("dislocation focus stores block",
                    level.getBlockState(target).isAir() || level.getBlockState(target.above()).isAir());
            BlockPos floor = target.offset(2, -1, 0);
            place(floor, Blocks.STONE);
            player.setPos(floor.getX() + 0.5, floor.getY() + 1, floor.getZ() + 2.5);
            castWithFocus("focus_dislocation", floor, 2);
            expect("dislocation focus places stored block",
                    level.getBlockState(floor.above()).is(Blocks.COBBLESTONE));
        });
    }

    private net.minecraft.world.entity.monster.Zombie spawnArenaZombie(BlockPos feet) {
        var zombie = net.minecraft.world.entity.EntityType.ZOMBIE.create(level);
        if (zombie == null) return null;
        zombie.setPos(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
        zombie.setNoAi(true);
        zombie.setPersistenceRequired();
        level.addFreshEntity(zombie);
        return zombie;
    }

    private void fociCastShock() {
        guard("shock focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("shock focus cast (TC4 absent)");
                return;
            }
            BlockPos wall = castArena(Blocks.STONE);
            place(wall, Blocks.AIR);
            place(wall.above(), Blocks.AIR);
            BlockPos feet = wall.below();
            var zombie = spawnArenaZombie(feet);
            expect("shock test zombie spawned", zombie != null);
            if (zombie == null) return;
            Vec3 spawnPos = zombie.position();
            float healthBefore = zombie.getHealth();
            int spent = castWithFocus("focus_shock", feet, 2);
            expect("shock focus cast pays vis (spent=" + spent + ")", spent > 0);
            tickLevel(10);
            double displacement = zombie.position().distanceTo(spawnPos);
            double speed = zombie.getDeltaMovement().length();
            LOG.info("selftest040: shock diag health {} -> {}, displacement={}, speed={}",
                    healthBefore, zombie.getHealth(), displacement, speed);
            expect("shock focus deals lightning damage (health=" + zombie.getHealth() + ")",
                    zombie.getHealth() < healthBefore);
            zombie.discard();
        });
    }

    private void fociCastFrost() {
        guard("frost focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("frost focus cast (TC4 absent)");
                return;
            }
            // water freeze: a shallow pool on the arena floor in front of the player.
            // Aim down at the pool floor the way a player aims at a water surface,
            // and scan immediately: frosted ice melts on a 60-120 tick timer.
            BlockPos wall = castArena(Blocks.STONE);
            place(wall, Blocks.AIR);
            place(wall.above(), Blocks.AIR);
            BlockPos pool = wall.below();
            for (BlockPos pos : BlockPos.betweenClosed(pool.offset(-2, 0, -2), pool.offset(2, 0, 2))) {
                place(pos, Blocks.WATER);
            }
            int spent = castWithFocus("focus_frost", pool.below(), 60);
            expect("frost focus cast pays vis (spent=" + spent + ")", spent > 0);
            boolean froze = false;
            for (BlockPos pos : BlockPos.betweenClosed(pool.offset(-2, -1, -2), pool.offset(2, 1, 2))) {
                if (level.getBlockState(pos).is(Blocks.ICE) || level.getBlockState(pos).is(Blocks.FROSTED_ICE)) {
                    froze = true;
                }
            }
            LOG.info("selftest040: frost water diag froze={} centerState={}", froze,
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(pool).getBlock()));
            expect("frost focus freezes water", froze);
            // entity chill: damage / freeze / slowness on a zombie in the spray
            BlockPos wall2 = castArena(Blocks.STONE);
            place(wall2, Blocks.AIR);
            place(wall2.above(), Blocks.AIR);
            BlockPos feet = wall2.below();
            var zombie = spawnArenaZombie(feet);
            expect("frost test zombie spawned", zombie != null);
            if (zombie == null) return;
            float healthBefore = zombie.getHealth();
            castWithFocus("focus_frost", feet, 60);
            tickLevel(5);
            boolean slowed = zombie.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN);
            int frozen = zombie.getTicksFrozen();
            LOG.info("selftest040: frost entity diag health {} -> {}, slowness={}, frozenTicks={}",
                    healthBefore, zombie.getHealth(), slowed, frozen);
            expect("frost focus chills entity (health=" + zombie.getHealth()
                    + ", slowness=" + slowed + ", frozenTicks=" + frozen + ")",
                    zombie.getHealth() < healthBefore || slowed || frozen > 0);
            zombie.discard();
        });
    }

    private void fociCastEqualTrade() {
        guard("equal trade focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("equal trade focus cast (TC4 absent)");
                return;
            }
            BlockPos target = castArena(Blocks.STONE);
            player.getInventory().add(new ItemStack(net.minecraft.world.item.Items.COBBLESTONE, 4));
            int spent = castWithFocusPrepared("focus_equal_trade", target, 2, wand ->
                    wand.set(com.leclowndu93150.thaumaturge.registry.TTDataComponents.PICKED_BLOCK.get(),
                            Blocks.COBBLESTONE.defaultBlockState()));
            tickLevel(80); // the swap runs through the block-work queue
            LOG.info("selftest040: equal trade diag spent={} targetState={} aboveState={}",
                    spent,
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target).getBlock()),
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target.above()).getBlock()));
            expect("equal trade focus swaps stone for remembered cobblestone",
                    level.getBlockState(target).is(Blocks.COBBLESTONE)
                            || level.getBlockState(target.above()).is(Blocks.COBBLESTONE));
        });
    }

    private void fociCastWarding() {
        guard("warding focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("warding focus cast (TC4 absent)");
                return;
            }
            BlockPos target = castArena(Blocks.STONE);
            int spent = castWithFocus("focus_warding", target, 2);
            expect("warding focus cast pays vis (spent=" + spent + ")", spent > 0);
            boolean warded = WardHandler.isWarded(level, target)
                    || WardHandler.isWarded(level, target.above());
            LOG.info("selftest040: warding diag targetWarded={} aboveWarded={} owner={}",
                    WardHandler.isWarded(level, target), WardHandler.isWarded(level, target.above()),
                    WardHandler.owner(level, target));
            expect("warding focus wards the touched block", warded);
            // TC4 semantics: touching a warded block again removes the ward.
            castWithFocus("focus_warding", target, 2);
            boolean stillWarded = WardHandler.isWarded(level, target)
                    || WardHandler.isWarded(level, target.above());
            LOG.info("selftest040: warding diag after second cast stillWarded={}", stillWarded);
            expect("warding focus unwards on second touch", !stillWarded);
            WardHandler.unward(level, target, player.getUUID());
            WardHandler.unward(level, target.above(), player.getUUID());
        });
    }

    private void fociCastPortableHole() {
        guard("portable hole focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("portable hole focus cast (TC4 absent)");
                return;
            }
            BlockPos target = castArena(Blocks.STONE);
            // a 3x3 wall five blocks deep: the rift needs a full ring to open
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = 0; dz >= -4; dz--) {
                        place(target.offset(dx, dy, dz), Blocks.STONE);
                    }
                }
            }
            int spent = castWithFocus("focus_portable_hole", target, 2);
            expect("portable hole focus cast pays vis (spent=" + spent + ")", spent > 0);
            StringBuilder column = new StringBuilder();
            int opened = 0;
            for (int dz = 0; dz >= -4; dz--) {
                BlockPos pos = target.offset(0, 0, dz);
                var state = level.getBlockState(pos);
                column.append(dz).append('=')
                        .append(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath()).append(' ');
                if (!state.is(Blocks.STONE)) opened++;
            }
            LOG.info("selftest040: portable hole diag opened={} column: {}", opened, column);
            expect("portable hole opens a tunnel through the wall (opened=" + opened + ")",
                    opened >= 2);
            // the hole block entity propagates the tunnel one layer per tick
            // up to the depth setting (16), so the whole 5-deep wall opens
            tickLevel(40);
            int openedLater = 0;
            for (int dz = 0; dz >= -4; dz--) {
                if (!level.getBlockState(target.offset(0, 0, dz)).is(Blocks.STONE)) openedLater++;
            }
            LOG.info("selftest040: portable hole diag openedLater={}", openedLater);
            expect("portable hole tunnel reaches full wall depth (opened=" + openedLater + ")",
                    openedLater == 5);
            // the hole is temporary: the wall must come back
            tickLevel(400);
            boolean restored = level.getBlockState(target).is(Blocks.STONE);
            LOG.info("selftest040: portable hole diag restored={} targetState={}", restored,
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target).getBlock()));
            expect("portable hole restores the wall after its duration", restored);
        });
    }

    private void fociCastPechCurse() {
        guard("pech curse focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("pech curse focus cast (TC4 absent)");
                return;
            }
            BlockPos wall = castArena(Blocks.STONE);
            place(wall, Blocks.AIR);
            place(wall.above(), Blocks.AIR);
            BlockPos feet = wall.below();
            var zombie = spawnArenaZombie(feet);
            expect("pech curse test zombie spawned", zombie != null);
            if (zombie == null) return;
            float healthBefore = zombie.getHealth();
            int spent = castWithFocus("focus_pech_curse", feet, 2);
            expect("pech curse focus cast pays vis (spent=" + spent + ")", spent > 0);
            // native curse effects are short (tens of ticks): sample early
            tickLevel(5);
            var effectsEarly = zombie.getActiveEffects().stream()
                    .map(e -> String.valueOf(BuiltInRegistries.MOB_EFFECT.getKey(e.getEffect().value())))
                    .toList();
            tickLevel(55);
            var effects = zombie.getActiveEffects().stream()
                    .map(e -> String.valueOf(BuiltInRegistries.MOB_EFFECT.getKey(e.getEffect().value())))
                    .toList();
            LOG.info("selftest040: pech curse diag health {} -> {}, effectsEarly={}, effectsLate={}, alive={}",
                    healthBefore, zombie.getHealth(), effectsEarly, effects, zombie.isAlive());
            expect("pech curse harms or curses the target (health=" + zombie.getHealth()
                    + ", effects=" + effectsEarly + ")",
                    !zombie.isAlive() || zombie.getHealth() < healthBefore || !effectsEarly.isEmpty());
            zombie.discard();
        });
    }

    private int countBats(BlockPos center) {
        int bats = 0;
        for (var entity : level.getEntities(player,
                new net.minecraft.world.phys.AABB(center).inflate(20))) {
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            if (key != null && key.getPath().contains("bat")) bats++;
        }
        return bats;
    }

    private void fociCastHellbat() {
        guard("hellbat focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("hellbat focus cast (TC4 absent)");
                return;
            }
            BlockPos wall = castArena(Blocks.STONE);
            place(wall, Blocks.AIR);
            place(wall.above(), Blocks.AIR);
            BlockPos feet = wall.below();
            var zombie = spawnArenaZombie(feet);
            expect("hellbat test zombie spawned", zombie != null);
            if (zombie == null) return;
            float healthBefore = zombie.getHealth();
            int spent = castWithFocus("focus_hellbat", feet, 2);
            expect("hellbat focus cast pays vis (spent=" + spent + ")", spent > 0);
            LOG.info("selftest040: hellbat diag ownerResolves={} batsNow={}",
                    level.getEntity(player.getUUID()) != null, countBats(feet));
            int maxBats = countBats(feet);
            boolean harmed = false;
            for (int i = 0; i < 30; i++) {
                tickLevel(10);
                maxBats = Math.max(maxBats, countBats(feet));
                if (!zombie.isAlive() || zombie.getHealth() < healthBefore
                        || zombie.getRemainingFireTicks() > 0) {
                    harmed = true;
                }
                if (i % 5 == 0) {
                    LOG.info("selftest040: hellbat diag tick={} bats={} health={} fireTicks={}",
                            (i + 1) * 10, countBats(feet), zombie.getHealth(),
                            zombie.getRemainingFireTicks());
                }
                if (harmed && maxBats > 0) break;
            }
            LOG.info("selftest040: hellbat diag maxBats={} health {} -> {}, harmed={}",
                    maxBats, healthBefore, zombie.getHealth(), harmed);
            expect("hellbat focus releases bats (maxBats=" + maxBats + ")", maxBats > 0);
            expect("hellbat bats harm the target (health=" + zombie.getHealth() + ")", harmed);
            for (var entity : level.getEntities(player,
                    new net.minecraft.world.phys.AABB(feet).inflate(24))) {
                var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                if (key != null && key.getPath().contains("bat")) entity.discard();
            }
            zombie.discard();
        });
    }

    private void fociCastPrimal() {
        guard("primal focus cast", () -> {
            if (!Harvester.thaumcraftPresent) {
                skip("primal focus cast (TC4 absent)");
                return;
            }
            BlockPos wall = castArena(Blocks.STONE);
            place(wall, Blocks.AIR);
            place(wall.above(), Blocks.AIR);
            BlockPos feet = wall.below();
            var zombie = spawnArenaZombie(feet);
            expect("primal test zombie spawned", zombie != null);
            if (zombie == null) return;
            float healthBefore = zombie.getHealth();
            player.setHealth(player.getMaxHealth());
            int spent = castWithFocus("focus_primal", feet, 2);
            expect("primal focus cast pays vis (spent=" + spent + ")", spent > 0);
            tickLevel(60);
            LOG.info("selftest040: primal diag health {} -> {}, alive={}, playerHealth={}",
                    healthBefore, zombie.getHealth(), zombie.isAlive(), player.getHealth());
            expect("primal focus damages the target (health=" + zombie.getHealth() + ")",
                    !zombie.isAlive() || zombie.getHealth() < healthBefore);
            player.setHealth(player.getMaxHealth());
            zombie.discard();
        });
    }

    // ------------------------------------------------------------ addon foci

    /** True (after recording a skip) when the bridge focus is not in this corpus. */
    private boolean focusAbsent(String focusPath, String label) {
        var item = BuiltInRegistries.ITEM.getOptional(
                ResourceLocation.fromNamespaceAndPath(Mappings.NS, focusPath));
        if (item.isEmpty()) {
            skip(label + " (focus not in corpus)");
            return true;
        }
        return false;
    }

    /** Fresh arena with the wall opened and a zombie standing at the target. */
    private net.minecraft.world.entity.monster.Zombie freshZombie() {
        BlockPos wall = castArena(Blocks.STONE);
        place(wall, Blocks.AIR);
        place(wall.above(), Blocks.AIR);
        return spawnArenaZombie(wall.below());
    }

    private java.util.List<ItemStack> itemStacksNear(BlockPos center) {
        java.util.List<ItemStack> stacks = new ArrayList<>();
        for (var entity : level.getEntities(player,
                new net.minecraft.world.phys.AABB(center).inflate(4))) {
            if (entity instanceof net.minecraft.world.entity.item.ItemEntity item) {
                stacks.add(item.getItem());
            }
        }
        return stacks;
    }

    private java.util.List<String> effectNames(net.minecraft.world.entity.LivingEntity entity) {
        return entity.getActiveEffects().stream()
                .map(e -> String.valueOf(BuiltInRegistries.MOB_EFFECT.getKey(e.getEffect().value())))
                .toList();
    }

    private void fociCastShadowbeam() {
        guard("shadowbeam focus cast", () -> {
            if (focusAbsent("focus_shadowbeam", "shadowbeam focus cast")) return;
            var zombie = freshZombie();
            expect("shadowbeam test zombie spawned", zombie != null);
            if (zombie == null) return;
            float healthBefore = zombie.getHealth();
            int spent = castWithFocus("focus_shadowbeam", zombie.blockPosition(), 40);
            expect("shadowbeam focus cast pays vis (spent=" + spent + ")", spent > 0);
            tickLevel(20);
            var effects = effectNames(zombie);
            LOG.info("selftest040: shadowbeam diag health {} -> {}, effects={}",
                    healthBefore, zombie.getHealth(), effects);
            expect("shadowbeam harms the target (health=" + zombie.getHealth() + ")",
                    !zombie.isAlive() || zombie.getHealth() < healthBefore || !effects.isEmpty());
            zombie.discard();
        });
    }

    private void fociCastDarkMatter() {
        guard("dark matter focus cast", () -> {
            if (focusAbsent("focus_dark_matter", "dark matter focus cast")) return;
            var zombie = freshZombie();
            expect("dark matter test zombie spawned", zombie != null);
            if (zombie == null) return;
            float healthBefore = zombie.getHealth();
            int spent = castWithFocus("focus_dark_matter", zombie.blockPosition(), 2);
            expect("dark matter focus cast pays vis (spent=" + spent + ")", spent > 0);
            tickLevel(60);
            var effects = effectNames(zombie);
            LOG.info("selftest040: dark matter diag health {} -> {}, effects={}",
                    healthBefore, zombie.getHealth(), effects);
            expect("dark matter harms the target (health=" + zombie.getHealth() + ")",
                    !zombie.isAlive() || zombie.getHealth() < healthBefore || !effects.isEmpty());
            zombie.discard();
        });
    }

    private void fociCastVisShard() {
        guard("vis shard focus cast", () -> {
            if (focusAbsent("focus_vis_shard", "vis shard focus cast")) return;
            var zombie = freshZombie();
            expect("vis shard test zombie spawned", zombie != null);
            if (zombie == null) return;
            float healthBefore = zombie.getHealth();
            int spent = castWithFocus("focus_vis_shard", zombie.blockPosition(), 2);
            expect("vis shard focus cast pays vis (spent=" + spent + ")", spent > 0);
            tickLevel(60);
            LOG.info("selftest040: vis shard diag health {} -> {}",
                    healthBefore, zombie.getHealth());
            expect("vis shard damages the target (health=" + zombie.getHealth() + ")",
                    !zombie.isAlive() || zombie.getHealth() < healthBefore);
            zombie.discard();
        });
    }

    private void fociCastMageMace() {
        guard("mage mace focus cast", () -> {
            if (focusAbsent("focus_mage_mace", "mage mace focus cast")) return;
            var zombie = freshZombie();
            expect("mage mace test zombie spawned", zombie != null);
            if (zombie == null) return;
            float healthBefore = zombie.getHealth();
            Vec3 spawnPos = zombie.position();
            int spent = castWithFocus("focus_mage_mace", zombie.blockPosition(), 2);
            expect("mage mace focus cast pays vis (spent=" + spent + ")", spent > 0);
            tickLevel(20);
            double displacement = zombie.position().distanceTo(spawnPos);
            LOG.info("selftest040: mage mace diag health {} -> {}, displacement={}",
                    healthBefore, zombie.getHealth(), displacement);
            expect("mage mace strikes the target (health=" + zombie.getHealth() + ")",
                    !zombie.isAlive() || zombie.getHealth() < healthBefore || displacement > 0.3);
            zombie.discard();
        });
    }

    private void fociCastShockwave() {
        guard("shockwave focus cast", () -> {
            if (focusAbsent("focus_shockwave", "shockwave focus cast")) return;
            var zombie = freshZombie();
            expect("shockwave test zombie spawned", zombie != null);
            if (zombie == null) return;
            float healthBefore = zombie.getHealth();
            Vec3 spawnPos = zombie.position();
            int spent = castWithFocus("focus_shockwave", zombie.blockPosition(), 2);
            expect("shockwave focus cast pays vis (spent=" + spent + ")", spent > 0);
            double speed = zombie.getDeltaMovement().length();
            tickLevel(20);
            double displacement = zombie.position().distanceTo(spawnPos);
            LOG.info("selftest040: shockwave diag health {} -> {}, speed={}, displacement={}",
                    healthBefore, zombie.getHealth(), speed, displacement);
            expect("shockwave knocks back or harms the target (displacement=" + displacement + ")",
                    !zombie.isAlive() || zombie.getHealth() < healthBefore
                            || displacement > 0.2 || speed > 0.1);
            zombie.discard();
        });
    }

    private void fociCastTaintSwarm() {
        guard("taint swarm focus cast", () -> {
            if (focusAbsent("focus_taint_swarm", "taint swarm focus cast")) return;
            var zombie = freshZombie();
            expect("taint swarm test zombie spawned", zombie != null);
            if (zombie == null) return;
            BlockPos feet = zombie.blockPosition();
            float healthBefore = zombie.getHealth();
            int spent = castWithFocus("focus_taint_swarm", feet, 2);
            expect("taint swarm focus cast pays vis (spent=" + spent + ")", spent > 0);
            int maxBats = countBats(feet);
            boolean harmed = false;
            for (int i = 0; i < 30; i++) {
                tickLevel(10);
                maxBats = Math.max(maxBats, countBats(feet));
                if (!zombie.isAlive() || zombie.getHealth() < healthBefore
                        || !effectNames(zombie).isEmpty()) {
                    harmed = true;
                }
                if (harmed && maxBats > 0) break;
            }
            LOG.info("selftest040: taint swarm diag maxBats={} health {} -> {}, effects={}, harmed={}",
                    maxBats, healthBefore, zombie.getHealth(), effectNames(zombie), harmed);
            expect("taint swarm releases bats (maxBats=" + maxBats + ")", maxBats > 0);
            expect("taint swarm bats harm the target (health=" + zombie.getHealth() + ")", harmed);
            for (var entity : level.getEntities(player,
                    new net.minecraft.world.phys.AABB(feet).inflate(24))) {
                var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                if (key != null && key.getPath().contains("bat")) entity.discard();
            }
            zombie.discard();
        });
    }

    private void fociCastDisintegration() {
        guard("disintegration focus cast", () -> {
            if (focusAbsent("focus_disintegration", "disintegration focus cast")) return;
            BlockPos target = castArena(Blocks.STONE);
            int spent = castWithFocus("focus_disintegration", target, 200);
            expect("disintegration focus cast pays vis (spent=" + spent + ")", spent > 0);
            tickLevel(60);
            LOG.info("selftest040: disintegration diag targetState={} aboveState={}",
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target).getBlock()),
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target.above()).getBlock()));
            expect("disintegration breaks stone",
                    level.getBlockState(target).isAir() || level.getBlockState(target.above()).isAir());
        });
    }

    /**
     * NeoForge's FakePlayerNetHandler.teleport is a no-op (verified in the
     * 21.1.268 bytecode), so a fake player's position never moves and any
     * teleport measurement through it is blind. Swap in a vanilla packet
     * handler over the same connection for the duration of a teleport test:
     * vanilla teleport absMoveTo's the player server-side, exactly as it
     * does for a real client, and the position packet is buffered by the
     * embedded channel the harness already installs.
     */
    private net.minecraft.server.network.ServerGamePacketListenerImpl savedHandler;

    /**
     * A vanilla packet handler that drops custom-payload packets. The
     * harness connection never went through login payload negotiation, so
     * NeoForge's checkPacket throws on modded payloads (spell FX,
     * attachment sync) — packets the measurement does not need. Vanilla
     * packets (position, screen, slots) still flow into the embedded
     * channel, and teleport/menu logic runs exactly as for a real client.
     */
    private net.minecraft.server.network.ServerGamePacketListenerImpl vanillaHandler(
            net.minecraft.server.MinecraftServer server, net.minecraft.network.Connection conn,
            ServerPlayer p, net.minecraft.server.network.CommonListenerCookie cookie) {
        return new net.minecraft.server.network.ServerGamePacketListenerImpl(server, conn, p, cookie) {
            @Override
            public void send(net.minecraft.network.protocol.Packet<?> packet) {
                if (packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket) return;
                super.send(packet);
            }

            @Override
            public void send(net.minecraft.network.protocol.Packet<?> packet,
                    net.minecraft.network.PacketSendListener listener) {
                if (packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket) return;
                super.send(packet, listener);
            }
        };
    }

    private void installRealHandler() {
        if (savedHandler != null) return;
        if (player.connection.getClass() == net.minecraft.server.network.ServerGamePacketListenerImpl.class) return;
        try {
            Object conn = findField(player.connection.getClass(), "connection").get(player.connection);
            savedHandler = player.connection;
            var cookie = new net.minecraft.server.network.CommonListenerCookie(
                    player.getGameProfile(), 0, player.clientInformation(), false);
            player.connection = vanillaHandler(
                    player.getServer(), (net.minecraft.network.Connection) conn, player, cookie);
            LOG.info("selftest040: vanilla packet handler installed for teleport measurement");
        } catch (Throwable t) {
            LOG.warn("selftest040: could not install vanilla packet handler", t);
        }
    }

    private void restoreHandler() {
        if (savedHandler != null) {
            player.connection = savedHandler;
            savedHandler = null;
        }
    }

    /**
     * A plain ServerPlayer (not a FakePlayer) with a vanilla packet handler
     * over an embedded channel. FakePlayer.openMenu returns empty without
     * creating a menu, so menu-opening foci cannot be measured through it;
     * a plain ServerPlayer runs the real openMenu path (menu creation,
     * container assignment, slot sync into the buffered channel).
     */
    private ServerPlayer realPlayerCache;

    private ServerPlayer realPlayer() {
        if (realPlayerCache != null) return realPlayerCache;
        var server = player.getServer();
        var profile = new com.mojang.authlib.GameProfile(
                java.util.UUID.nameUUIDFromBytes(
                        "ThaumaturgicLegacySelftestReal".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                "BridgeSelftestReal");
        var rp = new ServerPlayer(server, level, profile, player.clientInformation());
        var conn = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        try {
            Object embedded = Class.forName("io.netty.channel.embedded.EmbeddedChannel")
                    .getDeclaredConstructor().newInstance();
            findField(conn.getClass(), "channel").set(conn, embedded);
        } catch (Throwable t) {
            LOG.warn("selftest040: could not give real test player an embedded channel", t);
        }
        var cookie = new net.minecraft.server.network.CommonListenerCookie(
                profile, 0, player.clientInformation(), false);
        rp.connection = vanillaHandler(server, conn, rp, cookie);
        realPlayerCache = rp;
        return rp;
    }

    private void fociCastBlink() {
        guard("blink focus cast", () -> {
            if (focusAbsent("focus_blink", "blink focus cast")) return;
            installRealHandler();
            try {
                BlockPos target = castArena(Blocks.STONE);
                Vec3 before = player.position();
                int spent = castWithFocus("focus_blink", target, 2);
                expect("blink focus cast pays vis (spent=" + spent + ")", spent > 0);
                double moved = player.position().distanceTo(before);
                LOG.info("selftest040: blink diag before={} after={} moved={}",
                        before, player.position(), moved);
                // Harness sanity: a direct ServerPlayer teleport must move
                // the caster; if it does not, the blink measurement is blind.
                Vec3 preDirect = player.position();
                player.teleportTo(level, preDirect.x, preDirect.y, preDirect.z - 1.0, player.getYRot(), 0.0f);
                double directMoved = player.position().distanceTo(preDirect);
                LOG.info("selftest040: blink diag directTeleport pos={} directMoved={}",
                        player.position(), directMoved);
                expect("harness direct teleport moves the caster (directMoved=" + directMoved + ")",
                        directMoved > 0.5);
                expect("blink teleports the caster (moved=" + moved + ")", moved > 0.5);
            } finally {
                restoreHandler();
            }
        });
    }

    private void fociCastTelekinesis() {
        guard("telekinesis focus cast", () -> {
            if (focusAbsent("focus_telekinesis", "telekinesis focus cast")) return;
            // entity mode: pull the zombie toward the caster
            var zombie = freshZombie();
            expect("telekinesis test zombie spawned", zombie != null);
            if (zombie == null) return;
            Vec3 spawnPos = zombie.position();
            int spent = castWithFocus("focus_telekinesis", zombie.blockPosition(), 2);
            expect("telekinesis focus cast pays vis (spent=" + spent + ")", spent > 0);
            double speed = zombie.getDeltaMovement().length();
            tickLevel(15);
            double displacement = zombie.position().distanceTo(spawnPos);
            LOG.info("selftest040: telekinesis entity diag speed={} displacement={} pos={}",
                    speed, displacement, zombie.position());
            expect("telekinesis moves the entity (displacement=" + displacement + ")",
                    displacement > 0.2 || speed > 0.3);
            zombie.discard();
            // block mode: shift the touched block one step toward the caster
            BlockPos target = castArena(Blocks.STONE);
            castWithFocus("focus_telekinesis", target, 2);
            BlockPos dest = target.offset(0, 0, 1);
            LOG.info("selftest040: telekinesis block diag targetState={} destState={}",
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target).getBlock()),
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(dest).getBlock()));
            expect("telekinesis shifts the touched block",
                    level.getBlockState(dest).is(Blocks.STONE)
                            && !level.getBlockState(target).is(Blocks.STONE));
        });
    }

    private void fociCastSmelt() {
        guard("smelt focus cast", () -> {
            if (focusAbsent("focus_smelt", "smelt focus cast")) return;
            BlockPos target = castArena(Blocks.IRON_ORE);
            int spent = castWithFocus("focus_smelt", target, 2);
            expect("smelt focus cast pays vis (spent=" + spent + ")", spent > 0);
            tickLevel(5);
            var stacks = itemStacksNear(target);
            boolean ingot = stacks.stream()
                    .anyMatch(s -> s.is(net.minecraft.world.item.Items.IRON_INGOT));
            LOG.info("selftest040: smelt diag targetState={} aboveState={} items={}",
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target).getBlock()),
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target.above()).getBlock()),
                    stacks.stream().map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).getPath()).toList());
            expect("smelt turns iron ore into an iron ingot", ingot);
        });
    }

    private void fociCastXpDrain() {
        guard("xp drain focus cast", () -> {
            if (focusAbsent("focus_xp_drain", "xp drain focus cast")) return;
            var zombie = freshZombie();
            expect("xp drain test zombie spawned", zombie != null);
            if (zombie == null) return;
            float healthBefore = zombie.getHealth();
            int xpBefore = player.totalExperience;
            int spent = castWithFocus("focus_xp_drain", zombie.blockPosition(), 10);
            expect("xp drain focus cast pays vis (spent=" + spent + ")", spent > 0);
            tickLevel(10);
            LOG.info("selftest040: xp drain diag health {} -> {}, xp {} -> {}",
                    healthBefore, zombie.getHealth(), xpBefore, player.totalExperience);
            expect("xp drain damages the target (health=" + zombie.getHealth() + ")",
                    !zombie.isAlive() || zombie.getHealth() < healthBefore);
            expect("xp drain grants experience (xp=" + player.totalExperience + ")",
                    player.totalExperience > xpBefore);
            zombie.discard();
        });
    }

    private void fociCastContainment() {
        guard("containment focus cast", () -> {
            if (focusAbsent("focus_containment", "containment focus cast")) return;
            var zombie = freshZombie();
            expect("containment test zombie spawned", zombie != null);
            if (zombie == null) return;
            BlockPos feet = zombie.blockPosition();
            int spent = castWithFocus("focus_containment", feet, 2);
            expect("containment focus cast pays vis (spent=" + spent + ")", spent > 0);
            boolean stored = player.getPersistentData().contains("thaumaturgic_legacy_containment");
            LOG.info("selftest040: containment diag zombieRemoved={} stored={}",
                    zombie.isRemoved(), stored);
            expect("containment captures the entity", zombie.isRemoved() && stored);
            // Release: aim at the floor block just ahead so the touch ray
            // (range 3) actually hits a block and yields a release target.
            castWithFocus("focus_containment", player.blockPosition().offset(0, -1, -1), 2);
            tickLevel(5);
            var released = level.getEntitiesOfClass(net.minecraft.world.entity.monster.Zombie.class,
                    new net.minecraft.world.phys.AABB(feet).inflate(4));
            LOG.info("selftest040: containment diag releasedZombies={} storedAfter={}",
                    released.size(), player.getPersistentData().contains("thaumaturgic_legacy_containment"));
            expect("containment releases the entity", !released.isEmpty());
            released.forEach(net.minecraft.world.entity.Entity::discard);
        });
    }

    private void fociCastLiquefaction() {
        guard("liquefaction focus cast", () -> {
            if (focusAbsent("focus_liquefaction", "liquefaction focus cast")) return;
            BlockPos target = castArena(Blocks.STONE);
            int spent = castWithFocus("focus_liquefaction", target, 2);
            expect("liquefaction focus cast pays vis (spent=" + spent + ")", spent > 0);
            tickLevel(5);
            var stacks = itemStacksNear(target);
            boolean targetGone = !level.getBlockState(target).is(Blocks.STONE)
                    || !level.getBlockState(target.above()).is(Blocks.STONE);
            LOG.info("selftest040: liquefaction diag targetState={} aboveState={} items={}",
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target).getBlock()),
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target.above()).getBlock()),
                    stacks.stream().map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).getPath()).toList());
            expect("liquefaction melts the block into essentia crystals",
                    targetGone && !stacks.isEmpty());
        });
    }

    private boolean lightNear(BlockPos center) {
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-2, -2, -2), center.offset(2, 2, 2))) {
            if (level.getBlockState(pos).is(Blocks.LIGHT)) return true;
        }
        return false;
    }

    private void fociCastLight() {
        guard("light focus cast", () -> {
            // Lumos: projectile delivery places a temporary light at the hit face
            if (!focusAbsent("focus_lumos", "lumos focus cast")) {
                BlockPos target = castArena(Blocks.STONE);
                int spent = castWithFocus("focus_lumos", target, 2);
                expect("lumos focus cast pays vis (spent=" + spent + ")", spent > 0);
                tickLevel(40);
                LOG.info("selftest040: lumos diag lightNear={}", lightNear(target));
                expect("lumos places a light", lightNear(target));
            }
            // Illumination: touch delivery, same scripted light effect
            if (!focusAbsent("focus_illumination", "illumination focus cast")) {
                BlockPos target = castArena(Blocks.STONE);
                int spent = castWithFocus("focus_illumination", target, 2);
                expect("illumination focus cast pays vis (spent=" + spent + ")", spent > 0);
                tickLevel(5);
                LOG.info("selftest040: illumination diag lightNear={}", lightNear(target));
                expect("illumination places a light", lightNear(target));
            }
        });
    }

    private void fociCastTransformation() {
        guard("transformation focus cast", () -> {
            if (focusAbsent("focus_transformation", "transformation focus cast")) return;
            BlockPos target = castArena(Blocks.STONE);
            boolean changed = false;
            for (int i = 0; i < 4 && !changed; i++) {
                castWithFocus("focus_transformation", target, 2);
                changed = !level.getBlockState(target).is(Blocks.STONE)
                        || !level.getBlockState(target.above()).is(Blocks.STONE);
            }
            LOG.info("selftest040: transformation diag targetState={} aboveState={}",
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target).getBlock()),
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(target.above()).getBlock()));
            expect("transformation randomizes the block", changed);
        });
    }

    private void fociCastDeflect() {
        guard("deflect focus cast", () -> {
            if (focusAbsent("focus_deflect", "deflect focus cast")) return;
            BlockPos target = castArena(Blocks.STONE);
            int spent = castWithFocus("focus_deflect", target, 2);
            expect("deflect focus cast pays vis (spent=" + spent + ")", spent > 0);
            var arrow = net.minecraft.world.entity.EntityType.ARROW.create(level);
            expect("deflect test arrow spawned", arrow != null);
            if (arrow == null) return;
            arrow.setPos(player.getX(), player.getY() + 1.4, player.getZ() - 3.0);
            arrow.setDeltaMovement(0.0, 0.0, 1.0);
            level.addFreshEntity(arrow);
            tickLevel(3);
            LOG.info("selftest040: deflect diag arrowVelocity={} arrowPos={} playerPos={}",
                    arrow.getDeltaMovement(), arrow.position(), player.position());
            expect("deflect turns the projectile away (vz=" + arrow.getDeltaMovement().z + ")",
                    arrow.getDeltaMovement().z < 0.0);
            arrow.discard();
        });
    }

    private void fociCastFlight() {
        guard("flight focus cast", () -> {
            if (focusAbsent("focus_flight", "flight focus cast")) return;
            BlockPos target = castArena(Blocks.STONE);
            int spent = castWithFocus("focus_flight", target, 2);
            expect("flight focus cast pays vis (spent=" + spent + ")", spent > 0);
            LOG.info("selftest040: flight diag mayfly={} flying={}",
                    player.getAbilities().mayfly, player.getAbilities().flying);
            expect("flight enables flight", player.getAbilities().mayfly && player.getAbilities().flying);
            castWithFocus("focus_flight", target, 2);
            LOG.info("selftest040: flight diag after toggle mayfly={} flying={}",
                    player.getAbilities().mayfly, player.getAbilities().flying);
            expect("flight toggles off", !player.getAbilities().mayfly);
        });
    }

    private void fociCastRecall() {
        guard("recall focus cast", () -> {
            if (focusAbsent("focus_recall", "recall focus cast")) return;
            installRealHandler();
            try {
            BlockPos target = castArena(Blocks.STONE);
            Vec3 before = player.position();
            int spent = castWithFocus("focus_recall", target, 2);
            expect("recall focus cast pays vis (spent=" + spent + ")", spent > 0);
            double moved = player.position().distanceTo(before);
            Object awaiting = null;
            try {
                awaiting = findField(player.connection.getClass(), "awaitingPositionFromClient")
                        .get(player.connection);
            } catch (Throwable t) {
                awaiting = "unreadable:" + t;
            }
            LOG.info("selftest040: recall diag before={} after={} moved={} respawnPos={} sharedSpawn={} awaiting={} respawnDim={} destIsLevel={}",
                    before, player.position(), moved, player.getRespawnPosition(),
                    level.getSharedSpawnPos(), awaiting, player.getRespawnDimension(),
                    player.getServer().getLevel(player.getRespawnDimension()) == level);
            // Harness sanity: a direct ServerPlayer teleport to spawn must
            // move the fake player; if it does not, the recall measurement
            // is blind rather than the focus broken.
            player.teleportTo(level, 0.5, -59.5, 0.5, 0.0f, 0.0f);
            LOG.info("selftest040: recall diag directTeleport pos={}", player.position());
            // ServerPlayer teleport sets the position server-side and records
            // awaitingPositionFromClient until the client confirms; either
            // signal proves the recall teleport was issued toward spawn.
            boolean teleported = moved > 10.0
                    || (awaiting instanceof Vec3 awaitingPos && awaitingPos.distanceTo(before) > 10.0);
            expect("recall returns the caster to spawn (moved=" + moved + ")", teleported);
            } finally {
                restoreHandler();
            }
        });
    }

    private void fociCastMenus() {
        guard("menu focus cast", () -> {
            // Menu-opening foci: FakePlayer.openMenu returns empty without
            // creating a menu, so measure through a plain ServerPlayer with
            // a vanilla handler instead (see realPlayer()). That runs the
            // real openMenu path: menu creation, container assignment and
            // slot behavior. How the screen looks and feels on a client
            // stays a real-play check.
            ServerPlayer fake = player;
            boolean swapped = false;
            if (player instanceof net.neoforged.neoforge.common.util.FakePlayer) {
                player = realPlayer();
                registerInPlayerList();
                grantAllAspectPoints();
                swapped = true;
            }
            try {
                if (!focusAbsent("focus_ender_chest", "ender chest focus cast")) {
                    BlockPos target = castArena(Blocks.STONE);
                    int spent = castWithFocus("focus_ender_chest", target, 2);
                    var menu = player.containerMenu;
                    LOG.info("selftest040: ender chest diag menu={}", menu.getClass().getSimpleName());
                    expect("ender chest focus cast pays vis (spent=" + spent + ")", spent > 0);
                    expect("ender chest focus opens the ender chest menu",
                            menu instanceof net.minecraft.world.inventory.ChestMenu);
                    if (menu instanceof net.minecraft.world.inventory.ChestMenu) {
                        menu.getSlot(0).set(new ItemStack(net.minecraft.world.item.Items.DIAMOND));
                        boolean stored = player.getEnderChestInventory().getItem(0)
                                .is(net.minecraft.world.item.Items.DIAMOND);
                        LOG.info("selftest040: ender chest diag slot0 stored={}", stored);
                        expect("ender chest menu writes into the ender chest inventory", stored);
                        menu.getSlot(0).set(ItemStack.EMPTY);
                    }
                    player.closeContainer();
                }
                if (!focusAbsent("focus_crafting", "crafting focus cast")) {
                    BlockPos target = castArena(Blocks.STONE);
                    int spent = castWithFocus("focus_crafting", target, 2);
                    // The player tick closes a menu whose stillValid fails;
                    // tick past the cast so an instantly-closing menu (the
                    // 0.5.2 crafting-table stillValid bug) is caught here.
                    tickLevel(10);
                    var menu = player.containerMenu;
                    LOG.info("selftest040: crafting diag menu={}", menu.getClass().getSimpleName());
                    expect("crafting focus cast pays vis (spent=" + spent + ")", spent > 0);
                    expect("crafting focus opens the crafting menu",
                            menu instanceof net.minecraft.world.inventory.CraftingMenu);
                    if (menu instanceof net.minecraft.world.inventory.CraftingMenu) {
                        menu.getSlot(1).set(new ItemStack(net.minecraft.world.item.Items.OAK_LOG));
                        ItemStack result = menu.getSlot(0).getItem();
                        LOG.info("selftest040: crafting diag result={} x{}",
                                BuiltInRegistries.ITEM.getKey(result.getItem()), result.getCount());
                        expect("crafting menu crafts oak planks from a log",
                                result.is(net.minecraft.world.item.Items.OAK_PLANKS) && result.getCount() == 4);
                        menu.getSlot(1).set(ItemStack.EMPTY);
                    }
                    player.closeContainer();
                }
            } finally {
                if (swapped) {
                    unregisterFromPlayerList();
                    player = fake;
                }
            }
        });
    }

    private void tc6PackageConversion() {
        guard("TC6 package conversion", () -> {
            if (!Harvester6.thaumcraftPresent || Harvester6.model == null) {
                skip("TC6 package conversion (TC6 absent or frozen)");
                return;
            }
            Class<?> packCls = Tc6.cls("thaumcraft.api.casters.FocusPackage");
            Class<?> touchCls = Tc6.cls("thaumcraft.common.items.casters.foci.FocusMediumTouch");
            Class<?> fireCls = Tc6.cls("thaumcraft.common.items.casters.foci.FocusEffectFire");
            if (packCls == null || touchCls == null || fireCls == null) {
                expect("TC6 focus classes resolvable", false);
                return;
            }
            Object pack = LegacyAccess.newInstance(packCls);
            LegacyAccess.invoke(pack, "addNode", LegacyAccess.newInstance(touchCls));
            LegacyAccess.invoke(pack, "addNode", LegacyAccess.newInstance(fireCls));
            Spell spell = Foci.convertPackage(pack);
            expect("TC6 package converts to spell", spell != null);
            spell = Foci.sanitize(spell, level.registryAccess());
            expect("converted TC6 spell is castable", spellValid(spell));
        });
    }
}
