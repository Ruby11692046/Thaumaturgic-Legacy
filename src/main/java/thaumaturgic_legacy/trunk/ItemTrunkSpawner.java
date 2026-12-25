package thaumaturgic_legacy.trunk;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/**
 * ItemTrunkSpawner port: places a TravelingTrunkEntity owned by the placing
 * player, restoring state carried on the stack by bell retrieval (upgrade
 * byte, Order-only inventory, normal-retrieval-only custom name; see
 * TravelingTrunkEntity.onBellLeftClick). Acquisition is gated by the
 * existing research thaumaturge:base_golemancy at the recipe side
 * (TrunkResearch); placement itself does not re-check the gate.
 */
public class ItemTrunkSpawner extends Item {

    public ItemTrunkSpawner(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        if (player == null) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            BlockPos pos = context.getClickedPos().relative(context.getClickedFace());
            TravelingTrunkEntity trunk = TrunkRegistration.TRAVELING_TRUNK.get().create(level);
            if (trunk == null) {
                return InteractionResult.FAIL;
            }
            trunk.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5,
                    player.getYRot(), 0.0F);
            trunk.setOwner(player);
            this.restoreCarriedState(trunk, context.getItemInHand(), level);
            level.addFreshEntity(trunk);
            if (!player.getAbilities().instabuild) {
                context.getItemInHand().shrink(1);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private void restoreCarriedState(TravelingTrunkEntity trunk, ItemStack stack, Level level) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return;
        }
        CompoundTag tag = data.copyTag();
        if (tag.contains("upgrade")) {
            int upgrade = tag.getByte("upgrade");
            if (upgrade >= TravelingTrunkEntity.UPGRADE_AIR
                    && upgrade <= TravelingTrunkEntity.UPGRADE_ENTROPY) {
                trunk.setUpgrade(upgrade); // Earth -> rows 4
            }
        }
        if (tag.contains("inventory", net.minecraft.nbt.Tag.TAG_LIST)) {
            ListTag list = tag.getList("inventory", net.minecraft.nbt.Tag.TAG_COMPOUND);
            trunk.getInventory().fromTag(list, level.registryAccess());
        }
        if (tag.contains("custom_name")) {
            trunk.setCustomName(Component.literal(tag.getString("custom_name")));
        }
    }
}
