package ee.extras.pcb;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Серверное меню редактора программы L3 — единственная точка доступа к программе платы.
 * Без инвентаря: меню привязано к позиции платы; действительно, пока плата на месте и игрок
 * не дальше 8 блоков. Пакеты программы принимаются только от открытого меню с тем же
 * идентификатором контейнера и той же платой.
 */
public final class PcbProgramMenu extends AbstractContainerMenu {
    private final BlockPos pos;
    private final Level level;
    private final PcbCircuitBlockEntity openedBoard;

    public PcbProgramMenu(int id, Inventory inventory, BlockPos pos) {
        this(id, pos, PcbItems.PROGRAM_MENU.get(), inventory.player.level());
    }

    /** Меню без игрока: для проверок допуска запросов (контейнер и плата) без игрового мира. */
    PcbProgramMenu(int id, BlockPos pos, MenuType<?> type, Level level) {
        super(type, id);
        this.pos = pos.immutable();
        this.level = level;
        this.openedBoard = boardEntity();
        // Слотов нет: меню только для привязки к плате.
    }

    /** Позиция платы, к которой привязано меню. */
    public BlockPos pos() {
        return pos;
    }

    /** Получить устройство платы (PcbCircuitDevice) или null. */
    public PcbCircuitDevice device() {
        if (!(level instanceof ServerLevel server)) return null;
        if (!(level.getBlockEntity(pos) instanceof PcbCircuitBlockEntity)) return null;
        return DevicesSavedData.load(server).getDevice(pos, PcbCircuitDevice.class);
    }

    /** Получить BlockEntity платы или null. */
    public PcbCircuitBlockEntity boardEntity() {
        return level != null && level.getBlockEntity(pos) instanceof PcbCircuitBlockEntity board ? board : null;
    }

    @Override
    public boolean stillValid(Player player) {
        if (level == null) return false;
        if (level.isClientSide) return true;
        if (!(level instanceof ServerLevel)) return false;
        // Плата должна остаться на месте, игрок — рядом с ней.
        if (player.level() != level || openedBoard == null || openedBoard.isRemoved()
                || boardEntity() != openedBoard) return false;
        return player.distanceToSqr(pos.getX(), pos.getY(), pos.getZ()) <= 64.0;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    /** Открывает меню программы платы, на которой стоит это BlockEntity. */
    public static final class Provider implements MenuProvider {
        private final PcbCircuitBlockEntity board;

        public Provider(PcbCircuitBlockEntity board) {
            this.board = board;
        }

        @Override
        public Component getDisplayName() {
            return Component.literal("Программа L3");
        }

        @Override
        public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
            return new PcbProgramMenu(id, inventory, board.getBlockPos());
        }
    }
}
