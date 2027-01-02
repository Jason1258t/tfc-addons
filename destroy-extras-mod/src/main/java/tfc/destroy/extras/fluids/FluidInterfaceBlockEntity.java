package tfc.destroy.extras.fluids;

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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import petrolpark.mc.destroy.DestroyFluids;
import petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules;
import tfc.destroy.bridge.electric.ProcessPowerDevice;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.etching.EtchingChemistry;

/** Один загрузочный цикл: заполнение → запечатанная порция → анализ → полное опорожнение выхода. */
public final class FluidInterfaceBlockEntity extends BlockEntity implements IHaveGoggleInformation {
    public static final int CAPACITY = 1000;
    public static final int MIN_BATCH = 25;
    public static final int QUIET_TICKS = 10;
    public static final int ANALYSIS_TICKS = 20;
    public static final double VOLTAGE = 120;
    public static final double CURRENT = 1;
    public enum Status {
        EMPTY, FILLING, NEED_MORE_FLUID, WAITING_FOR_POWER, ANALYSING, RECOGNISED, UNRECOGNISED, PASSTHROUGH, FAULT;
        public Component text() { return Component.translatable("fluid_interface.destroy_extras.status." + name().toLowerCase(Locale.ROOT), MIN_BATCH); }
    }
    private final FluidTank input = tank();
    private final FluidTank output = tank();
    private final IFluidHandler inputPort = new Port(true);
    private final IFluidHandler outputPort = new Port(false);
    private ProcessPowerDevice device;
    private boolean sealed;
    private int quietTicks;
    private int progress;
    private Status status = Status.EMPTY;

    public FluidInterfaceBlockEntity(BlockPos pos, BlockState state) { super(DestroyExtras.FLUID_INTERFACE_BE.get(), pos, state); }
    private FluidTank tank() {
        return new FluidTank(CAPACITY) { @Override protected void onContentsChanged() { changed(); } };
    }
    public IFluidHandler port(Direction side) {
        Direction facing = getBlockState().getValue(FluidInterfaceBlock.FACING);
        if (side == facing.getCounterClockWise()) return inputPort;
        if (side == facing.getClockWise()) return outputPort;
        return null;
    }
    public FluidStack input() { return input.getFluid().copy(); }
    public FluidStack output() { return output.getFluid().copy(); }
    public Status status() { return status; }
    public int progress() { return progress; }
    public boolean sealed() { return sealed; }
    public ProcessPowerDevice device() { return device; }
    /** Только явный ПКМ: неполный остаток удаляется, готовые порции и выход не затрагиваются. */
    public int discardRemainder() {
        int amount = input.getFluidAmount();
        if (amount <= 0 || amount >= MIN_BATCH || !output.isEmpty()) return 0;
        input.setFluid(FluidStack.EMPTY);
        sealed = false;
        quietTicks = progress = 0;
        status = Status.EMPTY;
        if (device != null) device.setActive(false);
        changed();
        return amount;
    }
    public void seal() {
        if (input.isEmpty() || !output.isEmpty() || sealed) return;
        if (input.getFluidAmount() < MIN_BATCH) { updateStatus(Status.NEED_MORE_FLUID); return; }
        sealed = true;
        status = Status.WAITING_FOR_POWER;
        changed();
    }
    public void tick() {
        if (!(level instanceof ServerLevel server)) return;
        if (device == null || !device.isValid()) device = DevicesSavedData.load(server).getDevice(worldPosition, ProcessPowerDevice.class);
        if (!output.isEmpty()) { if (device != null) device.setActive(false); return; }
        if (input.isEmpty()) { if (device != null) device.setActive(false); return; }
        if (input.getFluidAmount() < MIN_BATCH) {
            if (device != null) device.setActive(false);
            sealed = false;
            progress = quietTicks = 0;
            updateStatus(Status.NEED_MORE_FLUID);
            return;
        }
        if (!sealed) {
            if (input.getFluidAmount() == CAPACITY || ++quietTicks >= QUIET_TICKS) seal();
            else { setChanged(); return; }
        }
        if (device == null) { updateStatus(Status.FAULT); return; }
        device.setRating(VOLTAGE, CURRENT);
        device.setActive(true);
        if (!device.hasWorkingPower()) { updateStatus(Status.WAITING_FOR_POWER); return; }
        updateStatus(Status.ANALYSING);
        progress++;
        setChanged();
        if (progress < ANALYSIS_TICKS) return;
        FluidStack batch = input.getFluid();
        boolean recognised = IdentifiedFluids.recognises(batch);
        FluidStack result = recognised ? IdentifiedFluids.identify(batch) : batch.copy();
        // Выход пуст, объём <= CAPACITY: вся порция переносится за одно серверное действие.
        output.setFluid(result);
        input.setFluid(FluidStack.EMPTY);
        sealed = false;
        progress = quietTicks = 0;
        device.setActive(false);
        status = recognised ? Status.RECOGNISED : DestroyFluids.isMixture(batch) ? Status.UNRECOGNISED : Status.PASSTHROUGH;
        changed();
    }
    private void updateStatus(Status next) {
        if (status != next) { status = next; changed(); }
    }
    private void changed() {
        setChanged();
        if (level != null && !level.isClientSide) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }
    private FluidStack diagnosticFluid() { return output.isEmpty() ? input.getFluid() : output.getFluid(); }
    public Component description() {
        return Component.translatable("fluid_interface.destroy_extras.description", status.text(), input.getFluidAmount(), output.getFluidAmount());
    }
    @Override public boolean addToGoggleTooltip(List<Component> tooltip, boolean sneaking) {
        tooltip.add(status.text());
        tooltip.add(Component.translatable("fluid_interface.destroy_extras.input_amount", input.getFluidAmount(), CAPACITY));
        tooltip.add(Component.translatable("fluid_interface.destroy_extras.output_amount", output.getFluidAmount(), CAPACITY));
        FluidStack stack = diagnosticFluid();
        if (!stack.isEmpty()) {
            tooltip.add(Component.translatable("fluid_interface.destroy_extras.fluid", stack.getHoverName()));
            if (ProcessGas.detect(stack) == null && (stack.is(IdentifiedFluids.ETCHANT.get()) || EtchingChemistry.moles(stack, DestroyMolecules.IRON_III) > 0)) {
                double ferric = EtchingChemistry.moles(stack, DestroyMolecules.IRON_III) / Math.max(1, stack.getAmount());
                tooltip.add(Component.translatable("fluid_interface.destroy_extras.ferric", String.format(Locale.ROOT, "%.4f", ferric), IdentifiedFluids.MINIMUM_FERRIC_CONCENTRATION));
                if (status == Status.UNRECOGNISED) tooltip.add(Component.translatable("fluid_interface.destroy_extras.low_iron"));
                if (stack.is(IdentifiedFluids.ETCHANT.get()) && !EtchingChemistry.canEtch(stack.copyWithAmount(250), 250, 3))
                    tooltip.add(Component.translatable("fluid_interface.destroy_extras.invalid_etchant"));
            }
        }
        tooltip.add(Component.translatable("fluid_interface.destroy_extras.power", (int) VOLTAGE, (int) CURRENT));
        tooltip.add(Component.translatable("fluid_interface.destroy_extras.input_side"));
        tooltip.add(Component.translatable("fluid_interface.destroy_extras.output_side"));
        tooltip.add(Component.translatable("fluid_interface.destroy_extras.start_control", MIN_BATCH));
        tooltip.add(Component.translatable("fluid_interface.destroy_extras.discard_control", MIN_BATCH));
        return true;
    }
    private final class Port implements IFluidHandler {
        private final boolean accepts;
        private Port(boolean accepts) { this.accepts = accepts; }
        private FluidTank tank() { return accepts ? input : output; }
        @Override public int getTanks() { return 1; }
        @Override public FluidStack getFluidInTank(int index) { return index == 0 ? tank().getFluid().copy() : FluidStack.EMPTY; }
        @Override public int getTankCapacity(int index) { return index == 0 ? CAPACITY : 0; }
        @Override public boolean isFluidValid(int index, FluidStack stack) { return index == 0 && accepts; }
        @Override public int fill(FluidStack resource, FluidAction action) {
            if (!accepts || sealed || !output.isEmpty()) return 0;
            int filled = input.fill(resource, action);
            if (filled > 0 && action.execute()) { quietTicks = progress = 0; status = input.getFluidAmount() < MIN_BATCH ? Status.NEED_MORE_FLUID : Status.FILLING; changed(); }
            return filled;
        }
        @Override public FluidStack drain(FluidStack resource, FluidAction action) {
            if (accepts) return FluidStack.EMPTY;
            FluidStack result = output.drain(resource, action);
            drained(result, action);
            return result;
        }
        @Override public FluidStack drain(int amount, FluidAction action) {
            if (accepts) return FluidStack.EMPTY;
            FluidStack result = output.drain(amount, action);
            drained(result, action);
            return result;
        }
        private void drained(FluidStack result, FluidAction action) {
            if (action.execute() && !result.isEmpty() && output.isEmpty()) { status = Status.EMPTY; changed(); }
        }
    }
    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) { return saveCustomOnly(registries); }
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
    @Override protected void collectImplicitComponents(DataComponentMap.Builder builder) {
        super.collectImplicitComponents(builder);
        if (level == null) return;
        CompoundTag data = saveCustomOnly(level.registryAccess());
        BlockEntity.addEntityType(data, getType());
        builder.set(DataComponents.BLOCK_ENTITY_DATA, net.minecraft.world.item.component.CustomData.of(data));
    }
    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("Input", input.writeToNBT(registries, new CompoundTag()));
        tag.put("Output", output.writeToNBT(registries, new CompoundTag()));
        tag.putBoolean("Sealed", sealed);
        tag.putInt("QuietTicks", quietTicks);
        tag.putInt("Progress", progress);
        tag.putString("Status", status.name());
    }
    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        input.readFromNBT(registries, tag.getCompound("Input"));
        output.readFromNBT(registries, tag.getCompound("Output"));
        sealed = tag.getBoolean("Sealed");
        quietTicks = Math.clamp(tag.getInt("QuietTicks"), 0, QUIET_TICKS);
        progress = Math.clamp(tag.getInt("Progress"), 0, ANALYSIS_TICKS - 1);
        try { status = Status.valueOf(tag.getString("Status")); } catch (IllegalArgumentException ex) { status = Status.EMPTY; }
        device = null;
    }
}
