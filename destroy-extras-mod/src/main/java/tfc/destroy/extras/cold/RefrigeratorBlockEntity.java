package tfc.destroy.extras.cold;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import java.util.Arrays;
import net.dries007.tfc.common.component.food.FoodCapability;
import net.dries007.tfc.util.calendar.Calendars;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import tfc.destroy.bridge.electric.ProcessPowerDevice;

/** Сохраняет обычные стаки TFC. Холод действует только между двумя рабочими тиками EE. */
public final class RefrigeratorBlockEntity extends BlockEntity implements MenuProvider {
    public static final int VOLTAGE = 120, CURRENT = 1;
    private static final int SLOTS = 9;
    private final SimpleContainer shelves = new SimpleContainer(SLOTS) {
        @Override public boolean canPlaceItem(int slot, ItemStack stack) {
            var food = FoodCapability.get(stack);
            return food != null && food.getCreationDate() >= 0 && !food.isRotten();
        }
        @Override public boolean stillValid(Player player) {
            return Container.stillValidBlockEntity(RefrigeratorBlockEntity.this, player);
        }
        @Override public void setChanged() {
            super.setChanged();
            RefrigeratorBlockEntity.this.setChanged();
        }
        @Override public void setItem(int slot, ItemStack stack) {
            observed[slot] = null;
            super.setItem(slot, stack);
        }
    };
    private final IItemHandler port = new InvWrapper(shelves);
    private final ItemStack[] observed = new ItemStack[SLOTS];
    private long lastTime, lastGameTick;
    private boolean cooling;
    private ProcessPowerDevice device;

    public RefrigeratorBlockEntity(BlockPos pos, BlockState state) {
        super(Refrigerator.ENTITY.get(), pos, state);
    }

    public IItemHandler port(Direction side) { return port; }
    public boolean cooling() { return cooling; }
    public ProcessPowerDevice device() { return device; }

    @Override public Component getDisplayName() { return getBlockState().getBlock().getName(); }

    @Override public ChestMenu createMenu(int id, Inventory inventory, Player player) {
        return new ChestMenu(MenuType.GENERIC_9x1, id, inventory, shelves, 1) {
            @Override protected Slot addSlot(Slot slot) {
                if (slot.container != shelves) return super.addSlot(slot);
                return super.addSlot(new Slot(shelves, slot.getContainerSlot(), slot.x, slot.y) {
                    @Override public boolean mayPlace(ItemStack stack) {
                        return shelves.canPlaceItem(getContainerSlot(), stack);
                    }
                });
            }
        };
    }

    /** Сколько тиков возраста нужно компенсировать за непрерывный интервал работы. */
    public static long preserved(long previous, long now) {
        return now > previous ? (now - previous) - (now / 4 - previous / 4) : 0;
    }

    public void tick() {
        if (!(level instanceof ServerLevel server)) return;
        if (device == null || !device.isValid())
            device = DevicesSavedData.load(server).getDevice(worldPosition, ProcessPowerDevice.class);
        boolean loaded = !shelves.isEmpty();
        if (device != null) {
            device.setRating(VOLTAGE, CURRENT);
            device.setActive(loaded);
        }
        boolean running = loaded && device != null && device.hasWorkingPower();
        if (running) {
            long now = Calendars.SERVER.getTicks();
            long tick = server.getGameTime();
            // При выгрузке, остановке питания или переводе часов задним числом льготы нет.
            long saved = cooling && lastGameTick + 1 == tick && now > lastTime
                ? preserved(lastTime, now) : 0;
            boolean changed = false;
            for (int i = 0; i < SLOTS; i++) {
                ItemStack stack = shelves.getItem(i);
                if (stack == observed[i] && !stack.isEmpty() && saved > 0) {
                    var food = FoodCapability.get(stack);
                    if (food != null) {
                        long date = food.getCreationDate();
                        // Флаги порчи и вечной свежести отрицательны. Не сдвигаем округлённую дату из будущего.
                        if (date >= 0 && date <= lastTime && !food.isRotten()) {
                            FoodCapability.setCreationDate(stack, date + saved);
                            changed = true;
                        }
                    }
                }
                observed[i] = stack;
            }
            if (changed) server.blockEntityChanged(worldPosition);
            lastTime = now;
            lastGameTick = tick;
        }
        cooling = running;
        BlockState state = getBlockState();
        if (state.getValue(BlockStateProperties.LIT) != running)
            server.setBlock(worldPosition, state.setValue(BlockStateProperties.LIT, running), 2);
    }

    void dropContents() {
        if (level != null) Containers.dropContents(level, worldPosition, shelves);
        shelves.clearContent();
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.saveAdditional(tag, reg);
        ContainerHelper.saveAllItems(tag, shelves.getItems(), reg);
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.loadAdditional(tag, reg);
        shelves.getItems().clear();
        ContainerHelper.loadAllItems(tag, shelves.getItems(), reg);
        Arrays.fill(observed, null);
        cooling = false;
    }
}
