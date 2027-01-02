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
    private static final int ROW_STEP = 16;
    private static final int INK = 0x33291F;
    private static final int POSITIVE = 0x215838;
    private static final int NEGATIVE = 0x982D21;
    private final FactoriaCoreMenu menu;
    private @Nullable Button refreshButton;
    private @Nullable Button clearZoneButton;
    private @Nullable Button landsButton;
    private @Nullable Button kitchenButton,taxButton,dairyButton;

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
        refreshButton = addRenderableWidget(Button.builder(Component.translatable("frontier.land.refresh"),
                button -> click(FactoriaCoreMenu.ACTION_REFRESH))
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("frontier.gui.button.refresh")))
                .bounds(left + 8, top + 128, 60, 20).build());
        kitchenButton = addRenderableWidget(Button.builder(Component.translatable("frontier.land.kitchen"),
                button -> minecraft.setScreen(new KitchenScreen(this))).bounds(left+70,top+128,48,20).build());
        landsButton = addRenderableWidget(Button.builder(Component.translatable("frontier.land.open"),
                button -> minecraft.setScreen(new LandBookScreen(this))).bounds(left+120,top+128,48,20).build());
        clearZoneButton = addRenderableWidget(Button.builder(Component.translatable("frontier.gui.button.clear_zone"),
                button -> click(FactoriaCoreMenu.ACTION_CLEAR_ZONE))
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("frontier.land.clear_hint")))
                .bounds(left+8,top+154,72,20).build());
        dairyButton = addRenderableWidget(Button.builder(Component.translatable("frontier.land.dairy_open"),
                button -> minecraft.setScreen(new DairyScreen(this))).bounds(left+82,top+154,45,20).build());
        taxButton = addRenderableWidget(Button.builder(Component.translatable("frontier.land.tax_open"),
                button -> minecraft.setScreen(new FarmTaxScreen(this))).bounds(left+129,top+154,39,20).build());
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
        if (landsButton != null) landsButton.active = core != null && menu.accessGranted();
        if (dairyButton != null) dairyButton.active = core != null && menu.accessGranted();
        if (taxButton != null) taxButton.active = core != null && menu.accessGranted();
        if (kitchenButton != null) kitchenButton.active = core != null && menu.accessGranted();
        if (clearZoneButton != null) clearZoneButton.active = core != null && menu.accessGranted() && core.marketZone() != null;
        super.render(graphics, mouseX, mouseY, partialTick);
        int left = (width - IMAGE_WIDTH) / 2;
        int top = (height - IMAGE_HEIGHT) / 2;
        graphics.drawCenteredString(font, title, left + IMAGE_WIDTH / 2, top + 8, 0xFFFFFF);
        int x = left + 10;
        int y = top + 26;
        if (core == null) {
            line(graphics, x, y, NEGATIVE, Component.translatable("frontier.gui.core_missing"));
            return;
        }
        boolean formed = core.isFormed();
        line(graphics, x, y, formed ? POSITIVE : NEGATIVE,
                Component.translatable(formed ? "frontier.gui.state.formed" : "frontier.gui.state.unformed"));
        y += ROW_STEP;
        UUID owner = core.owner();
        if (owner == null) {
            line(graphics, x, y, INK, Component.translatable("frontier.gui.owner.none"));
        } else {
            line(graphics, x, y, INK, Component.translatable("frontier.gui.owner", owner.toString().substring(0, 8)));
        }
        y += ROW_STEP;
        boolean canManage = menu.accessGranted();
        line(graphics, x, y, canManage ? POSITIVE : NEGATIVE,
                Component.translatable(canManage ? "frontier.gui.access.allowed" : "frontier.gui.access.denied"));
        y += ROW_STEP;
        MarketZone zone = core.marketZone();
        if (zone == null) {
            line(graphics, x, y, INK, Component.translatable("frontier.gui.zone.none"));
        } else {
            line(graphics, x, y, INK, Component.translatable("frontier.gui.zone", zone.width(), zone.depth(), zone.y()));
        }
        y += ROW_STEP;
        line(graphics, x, y, INK, Component.translatable("frontier.gui.completed_deals", core.turnover()));
        line(graphics, x, y + ROW_STEP, INK, Component.translatable("frontier.gui.trade_level", MarketRules.tradeLevel(core.turnover())));
    }

    // The default dark shadow merges with dark glyphs on the light paper.
    private void line(GuiGraphics graphics, int x, int y, int color, Component text) {
        graphics.drawString(font, text, x, y, color, false);
    }

    private @Nullable FactoriaCoreBlockEntity clientCore() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level != null && minecraft.level.getBlockEntity(menu.corePos()) instanceof FactoriaCoreBlockEntity core
                ? core : null;
    }
}
