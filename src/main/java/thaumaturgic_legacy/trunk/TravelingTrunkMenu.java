package thaumaturgic_legacy.trunk;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * ContainerTravelingTrunk port: 3 rows (27) normally, 4 rows (36) with the
 * Earth upgrade, plus the stay-toggle button (menu button id 0). Menu type
 * registration follows the Thaumaturge TTMenus shape
 * (IMenuTypeExtension.create) under the thaumaturgic_legacy namespace.
 */
public class TravelingTrunkMenu extends AbstractContainerMenu {

    public static final int BUTTON_TOGGLE_STAY = 0;

    private final TravelingTrunkEntity trunk;
    private final int rows;

    /** Client constructor: entity id arrives via the open-menu buffer. */
    public TravelingTrunkMenu(int containerId, Inventory playerInventory, RegistryFriendlyByteBuf buf) {
        this(containerId, playerInventory, lookupTrunk(playerInventory, buf.readVarInt()));
    }

    public TravelingTrunkMenu(int containerId, Inventory playerInventory, TravelingTrunkEntity trunk) {
        super(TrunkRegistration.TRUNK_MENU.get(), containerId);
        this.trunk = trunk;
        this.rows = trunk != null ? trunk.getRows() : TravelingTrunkEntity.ROWS_BASE;
        if (trunk != null) {
            for (int row = 0; row < this.rows; row++) {
                for (int col = 0; col < 9; col++) {
                    this.addSlot(new Slot(trunk.getInventory(), row * 9 + col,
                            8 + col * 18, 18 + row * 18));
                }
            }
        }
        int playerInvY = 18 + this.rows * 18 + 13;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new Slot(playerInventory, col + row * 9 + 9,
                        8 + col * 18, playerInvY + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            this.addSlot(new Slot(playerInventory, col, 8 + col * 18, playerInvY + 58));
        }
    }

    private static TravelingTrunkEntity lookupTrunk(Inventory playerInventory, int entityId) {
        if (playerInventory.player.level().getEntity(entityId) instanceof TravelingTrunkEntity trunk) {
            return trunk;
        }
        return null;
    }

    public TravelingTrunkEntity getTrunk() {
        return this.trunk;
    }

    public int getRows() {
        return this.rows;
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (id == BUTTON_TOGGLE_STAY && this.trunk != null && !player.level().isClientSide) {
            this.trunk.setStay(!this.trunk.isStay());
            return true;
        }
        return false;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack result = ItemStack.EMPTY;
        Slot slot = this.slots.get(index);
        if (slot != null && slot.hasItem()) {
            ItemStack stack = slot.getItem();
            result = stack.copy();
            int trunkSlots = this.rows * 9;
            if (index < trunkSlots) {
                if (!this.moveItemStackTo(stack, trunkSlots, this.slots.size(), true)) {
                    return ItemStack.EMPTY;
                }
            } else if (!this.moveItemStackTo(stack, 0, trunkSlots, false)) {
                return ItemStack.EMPTY;
            }
            if (stack.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }
        }
        return result;
    }

    @Override
    public boolean stillValid(Player player) {
        return this.trunk != null && this.trunk.isAlive()
                && player.distanceToSqr(this.trunk) <= 64.0;
    }
}
