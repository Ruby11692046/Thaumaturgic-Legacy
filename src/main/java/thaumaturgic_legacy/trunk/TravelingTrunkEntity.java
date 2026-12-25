package thaumaturgic_legacy.trunk;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Traveling Trunk: TC4 EntityTravelingTrunk faithful port (card
 * 0mxwy19yc6964540x3n3d6s3b475p). Numeric/behaviour spec is quoted from eldest
 * javap-confirmed summaries and reviews on that card (guest1 v3.1 skeleton,
 * artifact 0mxxyfwog6w1m5g1b2l631l3i5k3n; eldest answer
 * 0mxxzk99f646z1u1s0h0r216q5r59, 2026-12-22): guest4 has NOT independently
 * re-verified the TC4 values by javap (official file page 404; see REPORT).
 * No original assets are used; textures are TODO (eldest ruling pending).
 */
public class TravelingTrunkEntity extends PathfinderMob implements MenuProvider {

    // ---- Spec constants (eldest javap-confirmed, quoted) ----
    public static final int BASE_SLOTS = 27;
    public static final int ROWS_BASE = 3;
    public static final int EARTH_SLOTS = 36;
    public static final int ROWS_EARTH = 4;
    public static final int ARRAY_SIZE = 36;
    public static final int STACK_LIMIT = 64;
    public static final double FOLLOW_DISTANCE = 5.0;
    public static final double TELEPORT_DISTANCE = 20.0;
    public static final double TELEPORT_RADIUS = 2.0;
    public static final int UPGRADE_NONE = -1;
    public static final int UPGRADE_AIR = 0;
    public static final int UPGRADE_EARTH = 1;
    public static final int UPGRADE_FIRE = 2;
    public static final int UPGRADE_WATER = 3;
    public static final int UPGRADE_ORDER = 4;
    public static final int UPGRADE_ENTROPY = 5;
    public static final double LID_ROT = 0.15;
    public static final double SHIFT_UPGRADE_DROP_CHANCE = 0.5;
    public static final int HEAL_INTERVAL_NORMAL_TICKS = 50;
    public static final int HEAL_INTERVAL_WATER_TICKS = 1;
    public static final float HEAL_AMOUNT = 1.0F;
    public static final int JUMP_INTERVAL_DIVISOR_AIR = 3;
    public static final double WATER_SPEED_FACTOR = 0.75;
    public static final int ANGER_TICKS = 600;
    public static final int ATTACK_INTERVAL_RAND = 10;

    /** Entropy pull radius: NOT in the quoted spec (eldest javap value pending). */
    static final double ENTROPY_PULL_RADIUS = 4.0;

    private static final EntityDataAccessor<Boolean> DATA_STAY =
            SynchedEntityData.defineId(TravelingTrunkEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> DATA_ROWS =
            SynchedEntityData.defineId(TravelingTrunkEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Optional<UUID>> DATA_OWNER =
            SynchedEntityData.defineId(TravelingTrunkEntity.class, EntityDataSerializers.OPTIONAL_UUID);
    private static final EntityDataAccessor<Integer> DATA_UPGRADE =
            SynchedEntityData.defineId(TravelingTrunkEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> DATA_OPEN =
            SynchedEntityData.defineId(TravelingTrunkEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> DATA_ANGER =
            SynchedEntityData.defineId(TravelingTrunkEntity.class, EntityDataSerializers.INT);

    private final SimpleContainer inventory = new SimpleContainer(ARRAY_SIZE);
    private String ownerName = "";
    private float lidRot;
    private int hopCooldown;
    private int attackCooldown;
    private LivingEntity attackTarget;

    public TravelingTrunkEntity(EntityType<? extends TravelingTrunkEntity> type, Level level) {
        super(type, level);
        this.setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 75.0)
                .add(Attributes.ATTACK_DAMAGE, 4.0)
                .add(Attributes.MOVEMENT_SPEED, 0.3);
    }

    @Override
    protected void registerGoals() {
        // Follow/defence movement is manual (hop), matching the original's
        // updateEntityActionState shape; no vanilla goals.
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_STAY, false);
        builder.define(DATA_ROWS, ROWS_BASE);
        builder.define(DATA_OWNER, Optional.empty());
        builder.define(DATA_UPGRADE, UPGRADE_NONE);
        builder.define(DATA_OPEN, false);
        builder.define(DATA_ANGER, 0);
    }

    // ---- Synced state accessors ----
    public boolean isStay() { return this.entityData.get(DATA_STAY); }
    public void setStay(boolean stay) { this.entityData.set(DATA_STAY, stay); }
    public int getRows() { return this.entityData.get(DATA_ROWS); }
    public Optional<UUID> getOwnerUuid() { return this.entityData.get(DATA_OWNER); }
    public String getOwnerName() { return this.ownerName; }
    public int getUpgrade() { return this.entityData.get(DATA_UPGRADE); }
    public boolean isOpen() { return this.entityData.get(DATA_OPEN); }
    public void setOpen(boolean open) { this.entityData.set(DATA_OPEN, open); }
    public int getAnger() { return this.entityData.get(DATA_ANGER); }
    public float getLidRot() { return this.lidRot; }
    public SimpleContainer getInventory() { return this.inventory; }
    public int getSlotCount() { return this.getRows() * 9; }

    public void setOwner(Player player) {
        this.entityData.set(DATA_OWNER, Optional.of(player.getUUID()));
        this.ownerName = player.getGameProfile().getName();
    }

    public boolean isOwner(Player player) {
        return this.getOwnerUuid().map(uuid -> uuid.equals(player.getUUID())).orElse(false);
    }

    public void setUpgrade(int upgrade) {
        this.entityData.set(DATA_UPGRADE, upgrade);
        this.entityData.set(DATA_ROWS, upgrade == UPGRADE_EARTH ? ROWS_EARTH : ROWS_BASE);
    }

    public Player getOwnerPlayer() {
        if (this.level() instanceof ServerLevel serverLevel) {
            return this.getOwnerUuid().map(serverLevel::getPlayerByUUID).orElse(null);
        }
        return this.getOwnerUuid()
                .map(uuid -> this.level().getPlayerByUUID(uuid)).orElse(null);
    }

    // ---- Damage rules: fall refused, Water refuses all, fire-proof ----
    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (this.getUpgrade() == UPGRADE_WATER) {
            return false;
        }
        if (source.is(DamageTypeTags.IS_FALL) || source.is(DamageTypeTags.IS_FIRE)) {
            return false;
        }
        return super.hurt(source, amount);
    }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return this.getUpgrade() == UPGRADE_WATER
                || source.is(DamageTypeTags.IS_FALL)
                || source.is(DamageTypeTags.IS_FIRE)
                || super.isInvulnerableTo(source);
    }

    // ---- Fire defence (eldest javap: anger set only when !stay, upgrade==2,
    // anger==0, with attack-target setting; attack execution continues while
    // staying, anger/eatDelay decay unconditional) ----
    public void onOwnerAttacked(LivingEntity attacker) {
        if (this.getUpgrade() == UPGRADE_FIRE && !this.isStay() && this.getAnger() == 0
                && attacker != null && attacker != this && !this.isOwnerPlayer(attacker)) {
            this.entityData.set(DATA_ANGER, ANGER_TICKS);
            this.attackTarget = attacker;
            this.setTarget(attacker);
        }
    }

    private boolean isOwnerPlayer(LivingEntity entity) {
        return entity instanceof Player player && this.isOwner(player);
    }

    @Override
    public void tick() {
        super.tick();
        if (this.lidRot > 0.0F) {
            this.lidRot = Math.max(0.0F, this.lidRot - 0.01F);
        }
        if (this.level().isClientSide) {
            return;
        }
        // Natural regen: no stay/owner condition (eldest javap).
        int healInterval = this.getUpgrade() == UPGRADE_WATER
                ? HEAL_INTERVAL_WATER_TICKS : HEAL_INTERVAL_NORMAL_TICKS;
        if (this.tickCount % healInterval == 0 && this.getHealth() < this.getMaxHealth()) {
            this.heal(HEAL_AMOUNT);
        }
        // Anger decay unconditional; attack execution continues while staying.
        if (this.getAnger() > 0) {
            this.entityData.set(DATA_ANGER, this.getAnger() - 1);
            this.tickFireDefence();
        } else if (this.attackTarget != null) {
            this.attackTarget = null;
            this.setTarget(null);
        }
        // Entropy attraction: no stay/owner condition (eldest javap).
        if (this.getUpgrade() == UPGRADE_ENTROPY) {
            this.pullItems();
        }
        // Follow movement: owner-directed only, never while staying.
        Player owner = this.getOwnerPlayer();
        if (owner != null && !this.isStay() && owner.isAlive()) {
            double distSq = this.distanceToSqr(owner);
            if (distSq > TELEPORT_DISTANCE * TELEPORT_DISTANCE) {
                this.tryTeleportNear(owner);
            } else if (distSq > FOLLOW_DISTANCE * FOLLOW_DISTANCE) {
                this.hopToward(owner);
            }
        }
        if (this.hopCooldown > 0) {
            this.hopCooldown--;
        }
        if (this.attackCooldown > 0) {
            this.attackCooldown--;
        }
    }

    private void tickFireDefence() {
        LivingEntity target = this.attackTarget;
        if (target == null || !target.isAlive() || target.level() != this.level()) {
            return;
        }
        if (this.distanceToSqr(target) > 2.25) {
            this.hopToward(target);
            return;
        }
        // Attack interval uses rand(10); damage 4 (ATTACK_DAMAGE attribute).
        if (this.attackCooldown <= 0 && this.random.nextInt(ATTACK_INTERVAL_RAND) == 0) {
            this.doHurtTarget(target);
            this.attackCooldown = ATTACK_INTERVAL_RAND;
        }
    }

    private void hopToward(LivingEntity target) {
        this.getLookControl().setLookAt(target, 30.0F, 30.0F);
        if (!this.onGround() || this.hopCooldown > 0) {
            return;
        }
        Vec3 dir = target.position().subtract(this.position());
        dir = new Vec3(dir.x, 0.0, dir.z);
        if (dir.lengthSqr() < 1.0E-4) {
            return;
        }
        double speed = this.getUpgrade() == UPGRADE_AIR ? 0.55 : 0.42;
        if (this.isInWater()) {
            speed *= WATER_SPEED_FACTOR;
        }
        Vec3 hop = dir.normalize().scale(speed);
        this.setDeltaMovement(hop.x, 0.42, hop.z);
        this.hasImpulse = true;
        // Air: jump interval 1/3.
        this.hopCooldown = this.getUpgrade() == UPGRADE_AIR
                ? 6 / JUMP_INTERVAL_DIVISOR_AIR : 6;
    }

    private void tryTeleportNear(Player owner) {
        for (int attempt = 0; attempt < 10; attempt++) {
            double tx = owner.getX() + (this.random.nextDouble() * 2.0 - 1.0) * TELEPORT_RADIUS;
            double tz = owner.getZ() + (this.random.nextDouble() * 2.0 - 1.0) * TELEPORT_RADIUS;
            BlockPos pos = BlockPos.containing(tx, owner.getY(), tz);
            if (this.level().getBlockState(pos).isAir()
                    && this.level().noCollision(this, this.getBoundingBox()
                            .move(tx - this.getX(), owner.getY() - this.getY(), tz - this.getZ()))) {
                this.teleportTo(tx, owner.getY(), tz);
                this.setDeltaMovement(Vec3.ZERO);
                return;
            }
        }
    }

    private void pullItems() {
        AABB box = this.getBoundingBox().inflate(ENTROPY_PULL_RADIUS);
        for (ItemEntity itemEntity : this.level().getEntitiesOfClass(ItemEntity.class, box)) {
            ItemStack stack = itemEntity.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            ItemStack remainder = this.insertIntoInventory(stack.copy());
            if (remainder.isEmpty()) {
                itemEntity.discard();
            } else if (remainder.getCount() != stack.getCount()) {
                itemEntity.setItem(remainder);
            }
        }
    }

    private ItemStack insertIntoInventory(ItemStack stack) {
        for (int slot = 0; slot < this.getSlotCount() && !stack.isEmpty(); slot++) {
            ItemStack existing = this.inventory.getItem(slot);
            if (existing.isEmpty()) {
                int move = Math.min(stack.getCount(), STACK_LIMIT);
                this.inventory.setItem(slot, stack.copyWithCount(move));
                stack.shrink(move);
            } else if (ItemStack.isSameItemSameComponents(existing, stack)
                    && existing.getCount() < STACK_LIMIT) {
                int move = Math.min(stack.getCount(), STACK_LIMIT - existing.getCount());
                existing.grow(move);
                stack.shrink(move);
            }
        }
        return stack;
    }

    // ---- interact (eldest javap-confirmed shape) ----
    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }
        boolean nonOwner = !this.isOwner(player);
        if (isGolemBell(held)) {
            // Bell right-click never retrieves (left-click does); Water +
            // non-owner is blocked with SUCCESS.
            return this.getUpgrade() == UPGRADE_WATER && nonOwner
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        FoodProperties food = held.get(DataComponents.FOOD);
        if (food != null) {
            return this.eatFood(player, held, food);
        }
        int upgradeMeta = upgradeMetaOf(held);
        if (upgradeMeta != UPGRADE_NONE) {
            return this.attachUpgrade(player, held, upgradeMeta);
        }
        if (this.getUpgrade() == UPGRADE_WATER && nonOwner) {
            return InteractionResult.SUCCESS; // Water: non-owner cannot open
        }
        if (!this.level().isClientSide && player instanceof ServerPlayer serverPlayer) {
            serverPlayer.openMenu(this, buf -> buf.writeVarInt(this.getId()));
        }
        return InteractionResult.sidedSuccess(this.level().isClientSide);
    }

    private InteractionResult eatFood(Player player, ItemStack held, FoodProperties food) {
        if (this.getHealth() >= this.getMaxHealth()) {
            return InteractionResult.PASS;
        }
        if (!this.level().isClientSide) {
            // Heal = hunger-restore amount (original ItemFood.func_150905_g).
            this.heal(food.nutrition());
            this.lidRot = (float) LID_ROT;
            this.playSound(this.getHealth() >= this.getMaxHealth()
                    ? SoundEvents.PLAYER_BURP : SoundEvents.GENERIC_EAT, 1.0F, 1.0F);
            if (!player.getAbilities().instabuild) {
                held.shrink(1);
            }
        }
        return InteractionResult.sidedSuccess(this.level().isClientSide);
    }

    private InteractionResult attachUpgrade(Player player, ItemStack held, int meta) {
        if (this.getUpgrade() != UPGRADE_NONE || meta < UPGRADE_AIR || meta > UPGRADE_ENTROPY) {
            return InteractionResult.PASS;
        }
        if (!this.level().isClientSide) {
            this.setUpgrade(meta); // Earth -> rows 4
            // Original thaumcraft:upgrade sound, resolved in the unified
            // order thaumcraft_l1710 -> thaumcraft -> thaumaturge (shared
            // with GolemSealBridge). ITEM_PICKUP remains only as the
            // fallback when no upgrade sound is registered at all.
            this.playSound(thaumaturgic_legacy.UpgradeSound.resolve()
                    .orElse(SoundEvents.ITEM_PICKUP), 1.0F, 1.0F);
            if (!player.getAbilities().instabuild) {
                held.shrink(1);
            }
        }
        return InteractionResult.sidedSuccess(this.level().isClientSide);
    }

    static boolean isGolemBell(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem())
                .equals(ResourceLocation.fromNamespaceAndPath("thaumaturge", "golem_bell"));
    }

    /**
     * Upgrade meta from a held stack. The TC4 upgrade item reaches 1.21.1 via
     * Legacy Connector conversion (legacy_metas.tsv: itemgolemupgrade metas
     * 0-5); its converted registry id / meta carrier is UNVERIFIED (E2).
     * Accept the legacy id and read meta from damage value, else CUSTOM_DATA.
     */
    static int upgradeMetaOf(ItemStack stack) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!id.getPath().contains("golemupgrade") && !id.getPath().contains("golem_upgrade")) {
            return UPGRADE_NONE;
        }
        int damage = stack.getDamageValue();
        if (damage >= UPGRADE_AIR && damage <= UPGRADE_ENTROPY) {
            return damage;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data != null) {
            CompoundTag tag = data.copyTag();
            for (String key : new String[] {"meta", "damage", "upgrade"}) {
                if (tag.contains(key)) {
                    int meta = tag.getInt(key);
                    if (meta >= UPGRADE_AIR && meta <= UPGRADE_ENTROPY) {
                        return meta;
                    }
                }
            }
        }
        return UPGRADE_NONE;
    }

    // ---- Bell LEFT-click retrieval (eldest javap-confirmed) ----
    public boolean onBellLeftClick(Player player) {
        if (this.level().isClientSide) {
            return false;
        }
        boolean sneaking = player.isShiftKeyDown();
        if (this.getUpgrade() == UPGRADE_WATER && !this.isOwner(player)) {
            return false;
        }
        boolean keepUpgrade = !sneaking;
        boolean keepInventory = !sneaking && this.getUpgrade() == UPGRADE_ORDER;
        boolean keepName = !sneaking; // shift retrieval keeps no custom name
        ItemStack spawner = new ItemStack(TrunkRegistration.TRUNK_SPAWNER.get());
        CompoundTag tag = new CompoundTag();
        if (keepUpgrade && this.getUpgrade() != UPGRADE_NONE) {
            tag.putByte("upgrade", (byte) this.getUpgrade());
        }
        if (keepInventory) {
            tag.put("inventory", this.inventory.createTag(this.registryAccess()));
        }
        if (keepName && this.hasCustomName()) {
            tag.putString("custom_name", this.getCustomName().getString());
        }
        if (!tag.isEmpty()) {
            spawner.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
        this.spawnAtLocation(spawner);
        if (!keepInventory) {
            this.dropContents();
        }
        if (sneaking && this.getUpgrade() != UPGRADE_NONE
                && this.random.nextDouble() < SHIFT_UPGRADE_DROP_CHANCE) {
            this.dropUpgradeItem();
        }
        this.discard();
        return true;
    }

    private void dropContents() {
        for (int slot = 0; slot < this.getSlotCount(); slot++) {
            ItemStack stack = this.inventory.getItem(slot);
            if (!stack.isEmpty()) {
                this.spawnAtLocation(stack);
                this.inventory.setItem(slot, ItemStack.EMPTY);
            }
        }
    }

    private void dropUpgradeItem() {
        // Converted TC4 upgrade item id is UNVERIFIED (see upgradeMetaOf);
        // drop it only if such an item is actually registered.
        Item upgradeItem = BuiltInRegistries.ITEM.get(
                ResourceLocation.fromNamespaceAndPath("thaumcraft", "itemgolemupgrade"));
        if (upgradeItem != null && upgradeItem != net.minecraft.world.item.Items.AIR) {
            ItemStack stack = new ItemStack(upgradeItem);
            stack.setDamageValue(this.getUpgrade());
            this.spawnAtLocation(stack);
        }
    }

    @Override
    protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean recentlyHit) {
        super.dropCustomDeathLoot(level, source, recentlyHit);
        this.dropContents();
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    // ---- MenuProvider ----
    @Override
    public Component getDisplayName() {
        return this.hasCustomName() ? this.getCustomName()
                : Component.translatable("entity.thaumaturgic_legacy.traveling_trunk");
    }

    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new TravelingTrunkMenu(containerId, playerInventory, this);
    }

    // ---- NBT ----
    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putBoolean("stay", this.isStay());
        tag.putInt("upgrade", this.getUpgrade());
        tag.putInt("anger", this.getAnger());
        this.getOwnerUuid().ifPresent(uuid -> tag.putUUID("owner", uuid));
        tag.putString("owner_name", this.ownerName);
        tag.put("inventory", this.inventory.createTag(this.registryAccess()));
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        this.setStay(tag.getBoolean("stay"));
        this.setUpgrade(tag.contains("upgrade") ? tag.getInt("upgrade") : UPGRADE_NONE);
        this.entityData.set(DATA_ANGER, tag.getInt("anger"));
        if (tag.hasUUID("owner")) {
            this.entityData.set(DATA_OWNER, Optional.of(tag.getUUID("owner")));
        }
        this.ownerName = tag.getString("owner_name");
        if (tag.contains("inventory", net.minecraft.nbt.Tag.TAG_LIST)) {
            ListTag list = tag.getList("inventory", net.minecraft.nbt.Tag.TAG_COMPOUND);
            this.inventory.fromTag(list, this.registryAccess());
        }
    }
}
