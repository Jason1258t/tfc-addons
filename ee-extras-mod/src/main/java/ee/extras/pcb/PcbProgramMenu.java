package ee.extras.pcb;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Серверное меню редактора программы L3.
 * Без инвентаря — только идентификация платы (BlockPos) и проверка прав:
 * игрок должен быть рядом с блоком платы, блок не должен быть удалён.
 */
public final class PcbProgramMenu extends AbstractContainerMenu {
    private final BlockPos pos;
    private final Level level;
    private final ContainerLevelAccess access;

    public PcbProgramMenu(int id, Inventory inventory, BlockPos pos) {
        super(PcbItems.PROGRAM_MENU.get(), id);
        this.pos = pos;
        this.level = inventory.player.level();
        this.access = ContainerLevelAccess.create(level, pos);
        // Пустой контейнер — слоты не нужны, меню только для привязки к плате.
        Container container = new SimpleContainer(0);
        addDataSlot(new net.minecraft.world.inventory.DataSlot() {
            @Override public int get() { return 0; }
            @Override public void set(int value) {}
        });
    }

    /** Позиция платы, к которой привязано меню. */
    public BlockPos pos() {
        return pos;
    }

    /** Получить устройство платы (PcbCircuitDevice) или null. */
    public PcbCircuitDevice device() {
        if (!(level instanceof ServerLevel server)) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof PcbCircuitBlockEntity board)) return null;
        return com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(server)
                .getDevice(pos, PcbCircuitDevice.class);
    }

    /** Получить BlockEntity платы или null. */
    public PcbCircuitBlockEntity boardEntity() {
        if (!(level instanceof ServerLevel)) return null;
        BlockEntity be = level.getBlockEntity(pos);
        return be instanceof PcbCircuitBlockEntity ? (PcbCircuitBlockEntity) be : null;
    }

    @Override
    public boolean stillValid(Player player) {
        if (level.isClientSide) return true;
        if (!(level instanceof ServerLevel)) return false;
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof PcbCircuitBlock)) return false;
        return player.distanceToSqr(pos.getX(), pos.getY(), pos.getZ()) <= 64.0;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

}
