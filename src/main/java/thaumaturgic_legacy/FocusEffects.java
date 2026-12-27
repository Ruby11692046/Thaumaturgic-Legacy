package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.AspectIndexAccess;
import com.leclowndu93150.thaumaturge.api.aspect.AspectInstance;
import com.leclowndu93150.thaumaturge.api.casters.FocusCaster;
import com.leclowndu93150.thaumaturge.api.essentia.EssentiaCrystalAccess;
import com.leclowndu93150.thaumaturge.api.spell.cast.CastContext;
import com.leclowndu93150.thaumaturge.api.spell.cast.SpellTarget;
import com.leclowndu93150.thaumaturge.api.spell.event.ScriptedSpellEvent;
import com.leclowndu93150.thaumaturge.content.spell.item.FocusItems;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Custom legacy focus effects, run through Thaumaturge's scripted-effect event. Each
 * handler is a faithful-core reimplementation of the legacy focus behaviour; deviations
 * are documented in ESSENTIA_INFUSION_FOCI_REPORT.md.
 */
final class FocusEffects {
    private static final Logger LOG = LoggerFactory.getLogger("ThaumaturgicLegacy");
    private static final String DISLOCATION_KEY = "thaumaturgic_legacy_dislocation";
    private static final String CONTAINMENT_KEY = "thaumaturgic_legacy_containment";
    private static final String FLIGHT_KEY = "thaumaturgic_legacy_flight";

    private record TimedPos(ServerLevel level, BlockPos pos, long expiry) {}

    private static final Map<UUID, Long> DEFLECT_UNTIL = new ConcurrentHashMap<>();
    private static final List<TimedPos> LIGHTS = new java.util.concurrent.CopyOnWriteArrayList<>();

    private FocusEffects() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener(FocusEffects::onScripted);
        NeoForge.EVENT_BUS.addListener(FocusEffects::onServerTick);
    }

    private static void onScripted(ScriptedSpellEvent event) {
        String key = event.key();
        if (!key.startsWith("thaumaturgic_legacy:")) return;
        CastContext ctx = event.context();
        if (!(ctx.caster() instanceof ServerPlayer player)) return;
        ServerLevel level = ctx.level();
        SpellTarget target = event.targets().isEmpty() ? null : event.targets().get(0);
        float power = event.power();
        try {
            switch (key.substring("thaumaturgic_legacy:".length())) {
                case "dislocation" -> dislocation(level, player, target);
                case "ender_chest" -> enderChest(player);
                case "crafting" -> crafting(player);
                case "transformation" -> transformation(level, target);
                case "telekinesis" -> telekinesis(level, player, target, power);
                case "smelt" -> smelt(level, player, target);
                case "deflect" -> DEFLECT_UNTIL.put(player.getUUID(), level.getGameTime() + 200);
                case "flight" -> flight(player);
                case "xp_drain" -> xpDrain(level, player, target, power);
                case "recall" -> recall(player);
                case "light" -> light(level, target);
                case "containment" -> containment(level, player, target);
                case "liquefaction" -> liquefaction(level, player, target);
                case "void_shield" -> voidShield(level, player, power);
                case String k when k.startsWith("tc4_focus_") ->
                        Tc4FocusCaster.cast(player, k.substring("tc4_".length()));
                case "unimplemented" -> player.displayClientMessage(Component.translatableWithFallback(
                        "message.thaumaturgic_legacy.focus_unimplemented",
                        "This focus effect is not implemented yet"), true);
                default -> LOG.warn("Unknown scripted focus effect {}", key);
            }
        } catch (Throwable t) {
            LOG.warn("Scripted focus effect {} failed", key, t);
        }
    }

    // ---------------------------------------------------------------- effects

    /** The block actually hit; SpellTarget.blockPos() is the face-adjacent cell, not the hit block. */
    private static BlockPos hitBlock(SpellTarget target) {
        return target.block().map(hit -> hit.getBlockPos()).orElseGet(target::blockPos);
    }

    /** Tells the player a stored dislocation/containment payload was handled, not silently dropped. */
    private static void notifyRestore(ServerPlayer player, String key, String fallback) {
        player.displayClientMessage(Component.translatableWithFallback(key, fallback), true);
    }

    private static void dislocation(ServerLevel level, ServerPlayer player, SpellTarget target) {
        CompoundTag data = player.getPersistentData();
        if (data.contains(DISLOCATION_KEY)) {
            if (target == null || target.block().isEmpty()) return;
            BlockHitResult hit = target.block().get();
            BlockPos place = hit.getBlockPos().relative(hit.getDirection());
            if (!level.getBlockState(place).canBeReplaced()) return;
            CompoundTag stored = data.getCompound(DISLOCATION_KEY);
            BlockState state = BlockState.CODEC.parse(NbtOps.INSTANCE, stored.get("state")).result().orElse(null);
            if (state == null) return;
            level.setBlock(place, state, Block.UPDATE_ALL);
            if (stored.contains("be")) {
                BlockEntity be = BlockEntity.loadStatic(place, state, stored.getCompound("be"), level.registryAccess());
                if (be != null) level.setBlockEntity(be);
            }
            data.remove(DISLOCATION_KEY);
            level.playSound(null, place, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.6f, 1.2f);
            return;
        }
        if (target == null || target.block().isEmpty()) return;
        BlockPos pos = hitBlock(target);
        BlockState state = level.getBlockState(pos);
        if (state.isAir() || state.getDestroySpeed(level, pos) < 0) return;
        CompoundTag stored = new CompoundTag();
        BlockState.CODEC.encodeStart(NbtOps.INSTANCE, state).result()
                .ifPresent(tag -> stored.put("state", tag));
        BlockEntity be = level.getBlockEntity(pos);
        if (be != null) stored.put("be", be.saveWithFullMetadata(level.registryAccess()));
        level.removeBlockEntity(pos);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        data.put(DISLOCATION_KEY, stored);
        level.playSound(null, pos, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.6f, 0.8f);
    }

    /** Gadomancy transformation focus (WIP upstream): randomizes the targeted block. */
    private static void transformation(ServerLevel level, SpellTarget target) {
        if (target == null || target.block().isEmpty()) return;
        BlockPos pos = hitBlock(target);
        BlockState state = level.getBlockState(pos);
        if (state.isAir() || state.getDestroySpeed(level, pos) < 0 || level.getBlockEntity(pos) != null) return;
        Block[] choices = {Blocks.STONE, Blocks.COBBLESTONE, Blocks.DIRT, Blocks.GRAVEL,
                Blocks.SAND, Blocks.OAK_PLANKS, Blocks.GLASS, Blocks.BRICKS};
        Block pick = choices[level.getRandom().nextInt(choices.length)];
        level.setBlock(pos, pick.defaultBlockState(), Block.UPDATE_ALL);
        level.playSound(null, pos, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.5f, 1.4f);
    }

    /** Automagy crafting focus: opens a portable 3x3 crafting grid. */
    private static void crafting(ServerPlayer player) {
        player.openMenu(new SimpleMenuProvider(
                // Portable grid: keep a real level access so recipe lookup
                // runs, but stillValid must not demand a crafting table at
                // the access position — vanilla CraftingMenu.stillValid
                // checks for one, and the player tick would close the menu
                // on the next tick (measured 2026-12-11). ContainerLevelAccess
                // .NULL is not an option: slotsChanged computes the result
                // through access.execute, which NULL never runs.
                (id, inv, p) -> new net.minecraft.world.inventory.CraftingMenu(
                        id, inv, net.minecraft.world.inventory.ContainerLevelAccess.create(p.level(), p.blockPosition())) {
                    @Override
                    public boolean stillValid(net.minecraft.world.entity.player.Player player) {
                        return true;
                    }
                },
                Component.translatable("container.crafting")));
    }

    private static void enderChest(ServerPlayer player) {
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> ChestMenu.threeRows(id, inv, p.getEnderChestInventory()),
                Component.translatable("container.enderchest")));
    }

    private static void telekinesis(ServerLevel level, ServerPlayer player, SpellTarget target, float power) {
        if (target == null) return;
        var entity = target.entity();
        Vec3 toPlayer = player.position().add(0, 1.2, 0).subtract(target.position()).normalize();
        if (entity.isPresent() && entity.get() instanceof LivingEntity living && living != player) {
            Vec3 impulse = player.isShiftKeyDown() ? toPlayer.scale(-1.2) : toPlayer.scale(1.2);
            living.setDeltaMovement(living.getDeltaMovement().add(impulse.x, 0.35, impulse.z));
            living.hurtMarked = true;
            return;
        }
        if (target.block().isEmpty()) return;
        BlockPos pos = hitBlock(target);
        BlockState state = level.getBlockState(pos);
        if (state.isAir() || state.getDestroySpeed(level, pos) < 0 || level.getBlockEntity(pos) != null) return;
        Direction step = Direction.getNearest(toPlayer.x, 0, toPlayer.z);
        BlockPos dest = pos.relative(step);
        if (!level.getBlockState(dest).canBeReplaced()) return;
        level.setBlock(dest, state, Block.UPDATE_ALL);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
    }

    private static void smelt(ServerLevel level, ServerPlayer player, SpellTarget target) {
        if (target == null || target.block().isEmpty()) return;
        BlockPos pos = hitBlock(target);
        BlockState state = level.getBlockState(pos);
        if (state.isAir() || state.getDestroySpeed(level, pos) < 0) return;
        List<ItemStack> drops = Block.getDrops(state, level, pos, level.getBlockEntity(pos), player,
                player.getMainHandItem());
        boolean anySmelted = false;
        java.util.List<ItemStack> out = new java.util.ArrayList<>();
        for (ItemStack drop : drops) {
            var recipe = level.getRecipeManager().getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(drop), level);
            if (recipe.isPresent()) {
                ItemStack result = recipe.get().value().assemble(new SingleRecipeInput(drop), level.registryAccess());
                result.setCount(drop.getCount());
                out.add(result);
                anySmelted = true;
            } else {
                out.add(drop);
            }
        }
        if (!anySmelted) {
            ItemStack blockStack = new ItemStack(state.getBlock());
            var recipe = level.getRecipeManager().getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(blockStack), level);
            if (recipe.isEmpty()) return;
            out.clear();
            out.add(recipe.get().value().assemble(new SingleRecipeInput(blockStack), level.registryAccess()));
        }
        level.removeBlockEntity(pos);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        for (ItemStack stack : out) {
            ItemEntity entity = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack);
            level.addFreshEntity(entity);
        }
        level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.5f, 1.4f);
    }

    private static void flight(ServerPlayer player) {
        CompoundTag data = player.getPersistentData();
        boolean active = data.getBoolean(FLIGHT_KEY);
        if (active) {
            stopFlight(player);
        } else {
            data.putBoolean(FLIGHT_KEY, true);
            player.getAbilities().mayfly = true;
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
        }
    }

    private static void stopFlight(ServerPlayer player) {
        player.getPersistentData().remove(FLIGHT_KEY);
        if (!player.isCreative() && !player.isSpectator()) {
            player.getAbilities().mayfly = false;
            player.getAbilities().flying = false;
            player.onUpdateAbilities();
        }
    }

    private static void xpDrain(ServerLevel level, ServerPlayer player, SpellTarget target, float power) {
        if (target == null || target.entity().isEmpty()) return;
        if (!(target.entity().get() instanceof LivingEntity living) || living == player) return;
        float damage = Math.min(living.getHealth(), 2.0f * Math.max(1.0f, power));
        DamageSource source = level.damageSources().magic();
        if (living.hurt(source, damage)) {
            player.giveExperiencePoints(Math.max(1, Math.round(damage * 2)));
        }
    }

    private static void recall(ServerPlayer player) {
        ServerLevel dest = player.getServer().getLevel(player.getRespawnDimension());
        if (dest == null) dest = player.getServer().overworld();
        BlockPos pos = player.getRespawnPosition();
        if (pos == null) pos = dest.getSharedSpawnPos();
        player.teleportTo(dest, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                player.getRespawnAngle(), 0.0f);
        dest.playSound(null, pos, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.7f, 1.0f);
    }

    private static void light(ServerLevel level, SpellTarget target) {
        if (target == null || target.block().isEmpty()) return;
        BlockHitResult hit = target.block().get();
        BlockPos pos = hit.getBlockPos().relative(hit.getDirection());
        if (!level.getBlockState(pos).canBeReplaced()) return;
        level.setBlock(pos, Blocks.LIGHT.defaultBlockState().setValue(BlockStateProperties.LEVEL, 15),
                Block.UPDATE_ALL);
        LIGHTS.add(new TimedPos(level, pos, level.getGameTime() + 1200));
    }

    private static void containment(ServerLevel level, ServerPlayer player, SpellTarget target) {
        CompoundTag data = player.getPersistentData();
        if (data.contains(CONTAINMENT_KEY)) {
            if (target == null) return;
            CompoundTag stored = data.getCompound(CONTAINMENT_KEY);
            Entity entity = EntityType.loadEntityRecursive(stored, level, e -> e);
            if (entity == null) return;
            Vec3 at = target.position();
            entity.moveTo(at.x, at.y, at.z, player.getYRot(), 0.0f);
            if (!level.addFreshEntity(entity)) {
                // Adding failed (e.g. a live entity with the same UUID already
                // exists): keep the stored payload so the contained entity is
                // not lost; it can be restored once the conflict is gone.
                LOG.warn("Containment restore failed for player {}; payload kept", player.getUUID());
                notifyRestore(player, "message.thaumaturgic_legacy.containment_restore_failed",
                        "The stored entity could not be restored here; it remains contained");
                return;
            }
            data.remove(CONTAINMENT_KEY);
            return;
        }
        if (target == null || target.entity().isEmpty()) return;
        Entity entity = target.entity().get();
        if (entity instanceof Player || entity.getType() == EntityType.ENDER_DRAGON
                || entity.getType() == EntityType.WITHER) return;
        CompoundTag tag = new CompoundTag();
        if (!entity.save(tag)) return;
        data.put(CONTAINMENT_KEY, tag);
        entity.discard();
    }

    private static void liquefaction(ServerLevel level, ServerPlayer player, SpellTarget target) {
        if (target == null || target.block().isEmpty()) return;
        BlockPos pos = hitBlock(target);
        BlockState state = level.getBlockState(pos);
        if (state.isAir() || state.getDestroySpeed(level, pos) < 0) return;
        var aspects = AspectIndexAccess.of(new ItemStack(state.getBlock()));
        if (aspects.entries().isEmpty()) return;
        level.removeBlockEntity(pos);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        for (AspectInstance instance : aspects.entries()) {
            ItemStack crystal = EssentiaCrystalAccess.create(instance.aspect(), Math.min(64, instance.amount()));
            if (!crystal.isEmpty()) {
                level.addFreshEntity(new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, crystal));
            }
        }
    }

    private static void voidShield(ServerLevel level, ServerPlayer player, float power) {
        player.setAbsorptionAmount(Math.max(player.getAbsorptionAmount(), 4.0f * Math.max(1.0f, power)));
        DEFLECT_UNTIL.put(player.getUUID(), level.getGameTime() + 600);
    }

    // ---------------------------------------------------------------- ticks

    private static void onServerTick(ServerTickEvent.Post event) {
        Tc4FocusCaster.applyPending(event.getServer());
        var server = event.getServer();
        long now = server.overworld().getGameTime();
        // light expiry
        LIGHTS.removeIf(timed -> {
            if (now < timed.expiry()) return false;
            if (timed.level().getBlockState(timed.pos()).is(Blocks.LIGHT)) {
                timed.level().setBlock(timed.pos(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
            return true;
        });
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            // projectile deflection
            Long until = DEFLECT_UNTIL.get(player.getUUID());
            if (until != null) {
                if (now > until) {
                    DEFLECT_UNTIL.remove(player.getUUID());
                } else {
                    AABB box = player.getBoundingBox().inflate(3.5);
                    for (Projectile projectile : player.level().getEntitiesOfClass(Projectile.class, box)) {
                        if (projectile.getOwner() == player) continue;
                        Vec3 away = projectile.position().subtract(player.position()).normalize().scale(1.4);
                        projectile.setDeltaMovement(away.x, Math.abs(away.y) + 0.3, away.z);
                        projectile.hurtMarked = true;
                    }
                }
            }
            // flight vis drain
            if (player.getPersistentData().getBoolean(FLIGHT_KEY) && now % 20 == 0
                    && !player.isCreative() && !player.isSpectator()) {
                ItemStack wand = flightWand(player);
                boolean paid = false;
                if (wand != null && wand.getItem() instanceof FocusCaster caster) {
                    paid = caster.drawVis(wand, player, 0.25f, false, false);
                }
                if (!paid) stopFlight(player);
            }
        }
    }

    private static ItemStack flightWand(ServerPlayer player) {
        for (ItemStack stack : List.of(player.getMainHandItem(), player.getOffhandItem())) {
            if (stack.getItem() instanceof FocusCaster caster) {
                ItemStack focus = caster.socketedFocus(stack);
                if (!focus.isEmpty() && FocusItems.isFocus(focus)) return stack;
            }
        }
        return null;
    }
}
