package tfc.destroy.extras.air;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import tfc.destroy.bridge.electric.ProcessPowerDevice;
import tfc.destroy.extras.fluids.ProcessGas;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

/** Напорные баки раздельные. Порция воздуха выдаётся только целиком, без сброса лишнего газа. */
public final class AirCollectorEntity extends BlockEntity implements IHaveGoggleInformation {
    public static final int CAPACITY = 4000;
    public static final int CYCLE_TICKS = 100;
    public static final int VOLTAGE = 120;
    public static final int CURRENT = 2;

    public enum Status {
        NO_AIR, NO_POWER, NITROGEN_FULL, OXYGEN_FULL, RUNNING, FAULT;

        Component text() {
            return Component.translatable("air_collector.destroy_extras.status." + name().toLowerCase(Locale.ROOT));
        }
    }

    private final FluidTank nitrogen = new FluidTank(CAPACITY);
    private final FluidTank oxygen = new FluidTank(CAPACITY);
    private final Outlet nitrogenPort = new Outlet(nitrogen);
    private final Outlet oxygenPort = new Outlet(oxygen);
    private FluidStack nextNitrogen = FluidStack.EMPTY;
    private FluidStack nextOxygen = FluidStack.EMPTY;
    private ProcessPowerDevice device;
    private int progress;
    private Status status = Status.NO_POWER;

    public AirCollectorEntity(BlockPos pos, BlockState state) {
        super(AirCollector.ENTITY.get(), pos, state);
    }

    public int progress() { return progress; }
    public Status status() { return status; }
    public ProcessPowerDevice device() { return device; }
    public FluidStack nitrogen() { return nitrogen.getFluid().copy(); }
    public FluidStack oxygen() { return oxygen.getFluid().copy(); }

    public IFluidHandler port(Direction side) {
        Direction front = getBlockState().getValue(AirCollectorBlock.FACING);
        if (side == front.getCounterClockWise()) return nitrogenPort;
        if (side == front.getClockWise()) return oxygenPort;
        return null;
    }

    public void tick() {
        if (!(level instanceof ServerLevel server)) return;
        if (device == null || !device.isValid())
            device = DevicesSavedData.load(server).getDevice(worldPosition, ProcessPowerDevice.class);
        if (server.dimension() != Level.OVERWORLD || !server.isEmptyBlock(worldPosition.above())) {
            pause(Status.NO_AIR);
            return;
        }
        if (nextNitrogen.isEmpty() || nextOxygen.isEmpty()) {
            var air = MixtureFluid.airMixture(293f);
            nextNitrogen = ProcessGas.NITROGEN.fromAir(air);
            nextOxygen = ProcessGas.OXYGEN.fromAir(air);
        }
        if (nextNitrogen.isEmpty() || nextOxygen.isEmpty() || device == null) {
            pause(Status.FAULT);
            return;
        }
        // Пробная заливка проверяет и место, и совместимость компонентов со старой партией.
        if (nitrogen.fill(nextNitrogen, SIMULATE) < nextNitrogen.getAmount()) {
            pause(Status.NITROGEN_FULL);
            return;
        }
        if (oxygen.fill(nextOxygen, SIMULATE) < nextOxygen.getAmount()) {
            pause(Status.OXYGEN_FULL);
            return;
        }
        device.setRating(VOLTAGE, CURRENT);
        device.setActive(true);
        if (!device.hasWorkingPower()) {
            updateStatus(Status.NO_POWER);
            return;
        }
        updateStatus(Status.RUNNING);
        if (++progress < CYCLE_TICKS) {
            if (progress % 10 == 0) sync();
            else setChanged();
            return;
        }
        // Два приватных бака. Между проверкой и выдачей нет вызовов соседних блоков.
        nitrogen.fill(nextNitrogen, EXECUTE);
        oxygen.fill(nextOxygen, EXECUTE);
        nextNitrogen = nextOxygen = FluidStack.EMPTY;
        progress = 0;
        sync();
    }

    private void pause(Status reason) {
        if (device != null) device.setActive(false);
        updateStatus(reason);
    }

    private void updateStatus(Status next) {
        if (status != next) {
            status = next;
            sync();
        }
    }

    private void sync() {
        setChanged();
        if (level instanceof ServerLevel server)
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 2);
    }

    private Component progressText() {
        return Component.translatable("air_collector.destroy_extras.progress", status.text(), progress, CYCLE_TICKS);
    }

    public Component description() {
        return Component.translatable("air_collector.destroy_extras.description", progressText(),
            nitrogen.getFluidAmount(), CAPACITY, oxygen.getFluidAmount(), CAPACITY, VOLTAGE, CURRENT);
    }

    @Override public boolean addToGoggleTooltip(List<Component> tooltip, boolean sneaking) {
        tooltip.add(progressText());
        tooltip.add(Component.translatable("air_collector.destroy_extras.nitrogen", nitrogen.getFluidAmount(), CAPACITY));
        tooltip.add(Component.translatable("air_collector.destroy_extras.oxygen", oxygen.getFluidAmount(), CAPACITY));
        tooltip.add(Component.translatable("air_collector.destroy_extras.power", VOLTAGE, CURRENT));
        return true;
    }

    private final class Outlet implements IFluidHandler {
        private final FluidTank tank;
        Outlet(FluidTank tank) { this.tank = tank; }

        @Override public int getTanks() { return 1; }
        @Override public FluidStack getFluidInTank(int index) {
            return index == 0 ? tank.getFluid().copy() : FluidStack.EMPTY;
        }
        @Override public int getTankCapacity(int index) { return index == 0 ? CAPACITY : 0; }
        @Override public boolean isFluidValid(int index, FluidStack stack) { return false; }
        @Override public int fill(FluidStack resource, FluidAction action) { return 0; }
        @Override public FluidStack drain(FluidStack resource, FluidAction action) {
            if (resource.isEmpty() || !FluidStack.isSameFluidSameComponents(resource, tank.getFluid()))
                return FluidStack.EMPTY;
            return drain(resource.getAmount(), action);
        }
        @Override public FluidStack drain(int amount, FluidAction action) {
            if (amount <= 0 || isRemoved()) return FluidStack.EMPTY;
            FluidStack result = tank.drain(amount, action);
            if (!result.isEmpty() && action.execute()) sync();
            return result;
        }
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override protected void collectImplicitComponents(DataComponentMap.Builder builder) {
        super.collectImplicitComponents(builder);
        if (level == null || nitrogen.isEmpty() && oxygen.isEmpty() && progress == 0) return;
        CompoundTag tag = saveCustomOnly(level.registryAccess());
        BlockEntity.addEntityType(tag, getType());
        builder.set(DataComponents.BLOCK_ENTITY_DATA, CustomData.of(tag));
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("Nitrogen", nitrogen.writeToNBT(registries, new CompoundTag()));
        tag.put("Oxygen", oxygen.writeToNBT(registries, new CompoundTag()));
        tag.putInt("Progress", progress);
        tag.putString("Status", status.name());
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        nitrogen.readFromNBT(registries, tag.getCompound("Nitrogen"));
        oxygen.readFromNBT(registries, tag.getCompound("Oxygen"));
        progress = Math.clamp(tag.getInt("Progress"), 0, CYCLE_TICKS - 1);
        try { status = Status.valueOf(tag.getString("Status")); }
        catch (IllegalArgumentException ex) { status = Status.NO_POWER; }
        nextNitrogen = nextOxygen = FluidStack.EMPTY;
        device = null;
    }
}
