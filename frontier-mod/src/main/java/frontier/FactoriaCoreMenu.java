package frontier;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;

/** Меню управления ядром фактории: только действия сервера, без предметных слотов. */
public class FactoriaCoreMenu extends AbstractContainerMenu {
    public static final int ACTION_REFRESH = 0;
    public static final int ACTION_CLEAR_ZONE = 1;
    private final BlockPos corePos;
    private int syncedAccess;
    private net.minecraft.nbt.CompoundTag landPage;
    private long nextMapTick;
    private int requests;
    AdvanceBook.Offer advanceOffer;
    HomeBook.Offer homeOffer;
    KitchenBook.Offer kitchenOffer;
    KitchenOrderBook.Offer purchaseOffer;
    KitchenTarget.Offer targetOffer;
    FarmTax.Offer taxOffer;
    MilkRunBook.Offer milkOffer;
    CheeseBook.Offer cheeseOffer;
    CheeseBook.WheelOffer wheelOffer;
    CellarJob.Offer cellarOffer;
    CheeseServiceBook.Offer serviceOffer;
    CellarReview.Offer lossOffer;
    WarehouseAgreement.Offer warehouseOffer;
    WarehouseSupply.Offer supplyOffer;
    DeliveryBook.Offer deliveryOffer;
    KeeperBook.Offer keeperOffer;
    DairyBook.Offer dairyOffer;
    DairyPenBook.Offer penOffer;
    final java.util.Map<java.util.UUID,DairyPenBook.Stop> penStops=new java.util.HashMap<>();
    StorageNetworks.Offer networkOffer;
    FieldCareBook.Offer careOffer;
    FieldBook.HarvestOffer harvestOffer;
    FieldPlantingBook.Offer plantingOffer;
    FieldDrillBook.Offer drillOffer;
    IrrigationBook.Offer buildOffer;

    public net.minecraft.nbt.CompoundTag landPage() { return landPage; }
    void receiveLandPage(net.minecraft.nbt.CompoundTag page) { landPage=page; }
    boolean allowMapRequest(long tick) {
        if (tick>=nextMapTick) { nextMapTick=tick+20; requests=0; }
        return ++requests<=16;
    }

    public FactoriaCoreMenu(int containerId, Inventory inventory, BlockPos corePos) {
        super(Frontier.FACTORIA_CORE_MENU.get(), containerId);
        this.corePos = corePos.immutable();
        addDataSlot(new DataSlot() {
            @Override
            public int get() {
                if (inventory.player instanceof ServerPlayer serverPlayer
                        && serverPlayer.level() instanceof ServerLevel serverLevel
                        && serverLevel.getBlockEntity(FactoriaCoreMenu.this.corePos) instanceof FactoriaCoreBlockEntity core) {
                    return core.canManage(serverPlayer) ? 1 : 0;
                }
                return syncedAccess;
            }

            @Override
            public void set(int value) {
                syncedAccess = value;
            }
        });
    }

    public static FactoriaCoreMenu fromNetwork(int containerId, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        return new FactoriaCoreMenu(containerId, inventory, buffer.readBlockPos());
    }

    /** Синхронизированный с сервера признак права управления (для корректного экрана у оператора). */
    public boolean accessGranted() {
        return syncedAccess != 0;
    }

    public BlockPos corePos() {
        return corePos;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return player.level().getBlockState(corePos).getBlock() instanceof FactoriaCoreBlock
                && player.level().getBlockEntity(corePos) instanceof FactoriaCoreBlockEntity core
                && (!(player instanceof ServerPlayer) || core.canManage(player))
                && player.canInteractWithBlock(corePos, 8.0);
    }

    @Override
    public boolean clickMenuButton(Player player, int action) {
        if (!(player instanceof ServerPlayer serverPlayer)) return false;
        if (!(serverPlayer.level() instanceof ServerLevel serverLevel) || !stillValid(serverPlayer)) return false;
        if (!(serverLevel.getBlockEntity(corePos) instanceof FactoriaCoreBlockEntity core)) return false;
        if (!core.canManage(serverPlayer)) {
            serverPlayer.displayClientMessage(Component.translatable("frontier.gui.denied"), true);
            return false;
        }
        switch (action) {
            case ACTION_REFRESH -> {
                serverPlayer.displayClientMessage(core.inspectMessage(), true);
                return true;
            }
            case ACTION_CLEAR_ZONE -> {
                if (core.marketZone() == null) {
                    serverPlayer.displayClientMessage(Component.translatable("frontier.planner.no_zone"), true);
                    return false;
                }
                core.setMarketZone(null);
                PlannerService.clearSession(serverPlayer.getUUID());
                serverPlayer.displayClientMessage(Component.translatable("frontier.planner.cleared"), true);
                return true;
            }
            default -> {
                return false;
            }
        }
    }
}
