package thaumaturgic_legacy.trunk.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import thaumaturgic_legacy.trunk.TravelingTrunkMenu;

/**
 * GuiTravelingTrunk port. TODO(texture): original guitrunkbase.png is NOT
 * used (third-party asset); background is a plain fill until eldest rules on
 * a texture source. Staying/Following labels are unverified against the
 * original (guest1 U8).
 */
public class TravelingTrunkScreen extends AbstractContainerScreen<TravelingTrunkMenu> {

    private Button stayButton;

    public TravelingTrunkScreen(TravelingTrunkMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = 176;
        this.imageHeight = 18 + menu.getRows() * 18 + 13 + 54 + 4 + 18 + 7;
        this.inventoryLabelY = this.imageHeight - 94;
    }

    @Override
    protected void init() {
        super.init();
        this.stayButton = this.addRenderableWidget(Button.builder(
                        this.stayLabel(), button -> this.onStayButtonPressed())
                .bounds(this.leftPos + this.imageWidth - 68, this.topPos + 4, 64, 14)
                .build());
    }

    private Component stayLabel() {
        boolean stay = this.menu.getTrunk() != null && this.menu.getTrunk().isStay();
        return Component.translatable(stay
                ? "gui.thaumaturgic_legacy.traveling_trunk.staying"
                : "gui.thaumaturgic_legacy.traveling_trunk.following");
    }

    private void onStayButtonPressed() {
        if (this.minecraft != null && this.minecraft.gameMode != null) {
            this.minecraft.gameMode.handleInventoryButtonClick(
                    this.menu.containerId, TravelingTrunkMenu.BUTTON_TOGGLE_STAY);
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (this.stayButton != null) {
            this.stayButton.setMessage(this.stayLabel());
        }
    }

    @Override
    protected void renderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY) {
        // TODO(texture): replace plain fill once a non-original texture exists.
        guiGraphics.fill(this.leftPos, this.topPos,
                this.leftPos + this.imageWidth, this.topPos + this.imageHeight, 0xFFC6C6C6);
        guiGraphics.fill(this.leftPos + 1, this.topPos + 1,
                this.leftPos + this.imageWidth - 1, this.topPos + this.imageHeight - 1, 0xFF8B8B8B);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        this.renderTooltip(guiGraphics, mouseX, mouseY);
    }
}
