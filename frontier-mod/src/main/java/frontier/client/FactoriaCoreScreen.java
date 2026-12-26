package frontier.client;

import frontier.FactoriaCoreBlockEntity;
import frontier.FactoriaCoreMenu;
import frontier.Frontier;
import frontier.MarketRules;
import frontier.MarketZone;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import org.jetbrains.annotations.Nullable;

/** Экран управления ядром фактории; состояния читаются из синхронизированного ядра, действия подтверждает сервер. */
public class FactoriaCoreScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final ResourceLocation BACKGROUND =
            ResourceLocation.fromNamespaceAndPath(Frontier.MOD_ID, "textures/gui/factoria_core.png");
    private static final int IMAGE_WIDTH = 176;
    private static final int IMAGE_HEIGHT = 190;
    private final FactoriaCoreMenu menu;
    private @Nullable Button refreshButton;
    private @Nullable Button clearZoneButton;

    public FactoriaCoreScreen(FactoriaCoreMenu menu, Inventory inventory, Component title) {
        super(title);
        this.menu = menu;
    }

    @Override
    public FactoriaCoreMenu getMenu() {
        return menu;
    }

    @Override
    protected void init() {
        super.init();
        int left = (width - IMAGE_WIDTH) / 2;
        int top = (height - IMAGE_HEIGHT) / 2;
        refreshButton = addRenderableWidget(Button.builder(Component.translatable("frontier.gui.button.refresh"),
                button -> click(FactoriaCoreMenu.ACTION_REFRESH)).bounds(left + 8, top + 128, 160, 20).build());
        clearZoneButton = addRenderableWidget(Button.builder(Component.translatable("frontier.gui.button.clear_zone"),
                button -> click(FactoriaCoreMenu.ACTION_CLEAR_ZONE)).bounds(left + 8, top + 154, 160, 20).build());
    }

    private void click(int action) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, action);
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void onClose() {
        if (minecraft != null && minecraft.player != null) minecraft.player.closeContainer();
        super.onClose();
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        int left = (width - IMAGE_WIDTH) / 2;
        int top = (height - IMAGE_HEIGHT) / 2;
        graphics.blit(BACKGROUND, left, top, 0, 0, IMAGE_WIDTH, IMAGE_HEIGHT, IMAGE_WIDTH, IMAGE_HEIGHT);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        FactoriaCoreBlockEntity core = clientCore();
        if (refreshButton != null) refreshButton.active = core != null && menu.accessGranted();
        if (clearZoneButton != null) clearZoneButton.active = core != null && menu.accessGranted() && core.marketZone() != null;
        super.render(graphics, mouseX, mouseY, partialTick);
        int left = (width - IMAGE_WIDTH) / 2;
        int top = (height - IMAGE_HEIGHT) / 2;
        graphics.drawCenteredString(font, title, left + IMAGE_WIDTH / 2, top + 8, 0xFFFFFF);
        if (core == null) {
            graphics.drawString(font, Component.translatable("frontier.gui.core_missing"), left + 10, top + 28, 0xB71C1C);
            return;
        }
        int y = top + 24;
        boolean formed = core.isFormed();
        graphics.drawString(font, Component.translatable(formed ? "frontier.gui.state.formed" : "frontier.gui.state.unformed"),
                left + 10, y, formed ? 0x2E7D32 : 0xB71C1C);
        y += 12;
        UUID owner = core.owner();
        if (owner == null) {
            graphics.drawString(font, Component.translatable("frontier.gui.owner.none"), left + 10, y, 0x404040);
        } else {
            graphics.drawString(font, Component.translatable("frontier.gui.owner", owner.toString().substring(0, 8)),
                    left + 10, y, 0x404040);
        }
        y += 12;
        boolean canManage = menu.accessGranted();
        graphics.drawString(font, Component.translatable(canManage ? "frontier.gui.access.allowed" : "frontier.gui.access.denied"),
                left + 10, y, canManage ? 0x2E7D32 : 0xB71C1C);
        y += 12;
        MarketZone zone = core.marketZone();
        if (zone == null) {
            graphics.drawString(font, Component.translatable("frontier.gui.zone.none"), left + 10, y, 0x404040);
        } else {
            graphics.drawString(font, Component.translatable("frontier.gui.zone", zone.width(), zone.depth(), zone.y()),
                    left + 10, y, 0x404040);
        }
        y += 12;
        graphics.drawString(font, Component.translatable("frontier.gui.completed_deals", core.turnover()),
                left + 10, y, 0x404040);
        y += 12;
        graphics.drawString(font, Component.translatable("frontier.gui.trade_level",
                MarketRules.tradeLevel(core.turnover())), left + 10, y, 0x404040);
    }

    private @Nullable FactoriaCoreBlockEntity clientCore() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level != null && minecraft.level.getBlockEntity(menu.corePos()) instanceof FactoriaCoreBlockEntity core
                ? core : null;
    }
}
