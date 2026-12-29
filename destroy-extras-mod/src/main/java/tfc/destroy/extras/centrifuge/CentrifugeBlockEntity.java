package tfc.destroy.extras.centrifuge;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import tfc.destroy.bridge.electric.ProcessPowerDevice;
import java.util.EnumMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import tfc.destroy.extras.separation.SeparationRecipe;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

/** Непрерывная подача сверху. Отбор продуктов независимый, разделение всегда одной целой порцией. */
public final class CentrifugeBlockEntity extends BlockEntity implements IHaveGoggleInformation {
    public static final int CAPACITY = 1000;
    public static final int VOLTAGE = 240;
    public static final int CURRENT = 4;
    private ProcessPowerDevice device;
    private boolean running;
    private int angle;
    private long syncedAt;
    private static final String MACHINE = "centrifuge";
    private final FluidTank feed = new FluidTank(CAPACITY);
    private final FluidTank side = new FluidTank(CAPACITY);
    private final FluidTank bottom = new FluidTank(CAPACITY);
    private final EnumMap<Direction, Port> ports = new EnumMap<>(Direction.class);
    private int progress, duration, batches;
    private SeparationRecipe selected;
    private FluidStack portion = FluidStack.EMPTY, first = FluidStack.EMPTY, second = FluidStack.EMPTY;
    private boolean syncPending;

    public CentrifugeBlockEntity(BlockPos pos, BlockState state) {
        super(Centrifuge.ENTITY.get(), pos, state);
        for (Direction face : Direction.values())
            ports.put(face, new Port(face, face == Direction.UP ? feed : face == Direction.DOWN ? bottom : side));
    }

    public int progress() { return progress; }
    public int batches() { return batches; }

    public ProcessPowerDevice device() { return device; }
    public boolean running() { return running; }
    public float angle(float partialTicks) {
        return angle + (running && level != null ? ((level.getGameTime() - syncedAt) % 20 + partialTicks) * 18 : 0);
    }

    public void tick() {
        if (!(level instanceof ServerLevel server) || isRemoved()) return;
        if (device == null || !device.isValid())
            device = DevicesSavedData.load(server).getDevice(worldPosition, ProcessPowerDevice.class);
        boolean wasRunning = running;
        running = false;
        process();
        if (device != null && !running && !requestingPower) device.setActive(false);
        if (syncPending || running != wasRunning) {
            syncPending = false;
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 2);
        }
    }

    private boolean requestingPower;

    private void process() {
        requestingPower = false;
        if (feed.isEmpty() || device == null) return;
        var recipe = SeparationRecipe.find(level, MACHINE, feed.getFluid(), null,
                progress > 0 ? portion : FluidStack.EMPTY, selected);
        if (recipe == null) {
            if (duration != 0 || progress != 0) {
                resetBatch();
                changed();
            }
            return;
        }
        // Даже при прежнем ID /reload может изменить вход или выходы. Сохраняем ход
        // только для той же порции, включая компоненты и длительность.
        if (selected != recipe) {
            var next = feed.getFluid().copyWithAmount(recipe.inputAmount());
            var products = recipe.outputs();
            if (duration != recipe.duration() || !FluidStack.matches(next, portion)
                || !FluidStack.matches(first, products.get(0)) || !FluidStack.matches(second, products.get(1)))
                progress = 0;
            selected = recipe;
            duration = recipe.duration();
            portion = next;
            first = products.get(0);
            second = products.get(1);
            changed();
        }
        if (!fits(side, first) || !fits(bottom, second)) return;
        requestingPower = true;
        device.setRating(VOLTAGE, CURRENT);
        device.setActive(true);
        if (!device.hasWorkingPower()) return;
        running = true;
        angle = (angle + 18) % 360;
        progress++;
        if (progress < duration) {
            setChanged();
            if (level.getGameTime() % 10 == 0) syncPending = true;
            return;
        }

        // Баки приватные, без внешних обработчиков между проверкой и фиксацией.
        feed.drain(recipe.inputAmount(), EXECUTE);
        side.fill(first, EXECUTE);
        bottom.fill(second, EXECUTE);
        resetBatch();
        batches++;
        requestingPower = running = false;
        changed();
    }

    private void resetBatch() {
        duration = progress = 0;
        selected = null;
        portion = first = second = FluidStack.EMPTY;
    }

    private static boolean fits(FluidTank tank, FluidStack stack) {
        return !stack.isEmpty() && tank.fill(stack, SIMULATE) == stack.getAmount();
    }

    private void changed() {
        setChanged();
        syncPending = true;
    }

    public IFluidHandler port(Direction face) {
        if (face == null || isRemoved()) return null;
        if (face.getAxis().isVertical() || face == getBlockState().getValue(CentrifugeBlock.FACING))
            return ports.get(face);
        return null;
    }

    private final class Port implements IFluidHandler {
        private final Direction face;
        private final FluidTank tank;

        private Port(Direction face, FluidTank tank) {
            this.face = face;
            this.tank = tank;
        }

        // Ранее запрошенная capability не должна работать с закрытой стороны после поворота ключом.
        private boolean open() { return port(face) == this; }
        @Override public int getTanks() { return 1; }
        @Override public int getTankCapacity(int index) { return index == 0 && open() ? CAPACITY : 0; }
        @Override public FluidStack getFluidInTank(int index) {
            return index == 0 && open() ? tank.getFluid().copy() : FluidStack.EMPTY;
        }
        @Override public boolean isFluidValid(int index, FluidStack stack) {
            return index == 0 && open() && tank == feed && !stack.isEmpty() && level != null
                && SeparationRecipe.accepts(level, MACHINE, stack);
        }
        @Override public int fill(FluidStack resource, FluidAction action) {
            if (!isFluidValid(0, resource)) return 0;
            int amount = feed.fill(resource, action);
            if (amount > 0 && action.execute()) changed();
            return amount;
        }
        @Override public FluidStack drain(FluidStack resource, FluidAction action) {
            if (resource.isEmpty() || !FluidStack.isSameFluidSameComponents(resource, tank.getFluid()))
                return FluidStack.EMPTY;
            return drain(resource.getAmount(), action);
        }
        @Override public FluidStack drain(int amount, FluidAction action) {
            if (!open() || tank == feed || amount <= 0) return FluidStack.EMPTY;
            FluidStack result = tank.drain(amount, action);
            if (!result.isEmpty() && action.execute()) changed();
            return result;
        }
    }

    public Component description() {
        return Component.translatable("tooltip.destroy_extras.centrifuge.status", feed.getFluidAmount(),
            side.getFluidAmount(), bottom.getFluidAmount(), progress, duration);
    }

    @Override public boolean addToGoggleTooltip(List<Component> tooltip, boolean sneaking) {
        tooltip.add(Component.translatable("tooltip.destroy_extras.centrifuge.drive"));
        tooltip.add(description());
        tooltip.add(Component.translatable("tooltip.destroy_extras.centrifuge.ports"));
        for (FluidTank tank : List.of(feed, side, bottom))
            if (!tank.isEmpty()) tooltip.add(tank.getFluid().getHoverName());
        return true;
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.saveAdditional(tag, reg);
        writeProcess(tag, reg);
    }

    private void writeProcess(CompoundTag tag, HolderLookup.Provider reg) {
        tag.put("Feed", feed.getFluid().saveOptional(reg));
        tag.put("Side", side.getFluid().saveOptional(reg));
        tag.put("Bottom", bottom.getFluid().saveOptional(reg));
        if (progress > 0) {
            tag.put("Portion", portion.saveOptional(reg));
            tag.put("First", first.saveOptional(reg));
            tag.put("Second", second.saveOptional(reg));
        }
        tag.putInt("Progress", progress);
        tag.putInt("Duration", duration);
        tag.putInt("Batches", batches);
        tag.putInt("Angle", angle);
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider reg) {
        var tag = saveCustomOnly(reg);
        tag.putBoolean("Running", running);
        if (level != null) tag.putLong("SyncedAt", level.getGameTime());
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.loadAdditional(tag, reg);
        running = tag.getBoolean("Running");
        angle = Math.floorMod(tag.getInt("Angle"), 360);
        syncedAt = tag.getLong("SyncedAt");
        device = null;
        feed.setFluid(FluidStack.parseOptional(reg, tag.getCompound("Feed")));
        side.setFluid(FluidStack.parseOptional(reg, tag.getCompound("Side")));
        bottom.setFluid(FluidStack.parseOptional(reg, tag.getCompound("Bottom")));
        selected = null;
        portion = FluidStack.parseOptional(reg, tag.getCompound("Portion"));
        first = FluidStack.parseOptional(reg, tag.getCompound("First"));
        second = FluidStack.parseOptional(reg, tag.getCompound("Second"));
        duration = Math.max(0, tag.getInt("Duration"));
        progress = duration == 0 ? 0 : Math.clamp(tag.getInt("Progress"), 0, duration - 1);
        batches = Math.max(0, tag.getInt("Batches"));
    }

    @Override protected void collectImplicitComponents(DataComponentMap.Builder builder) {
        super.collectImplicitComponents(builder);
        if (level == null || feed.isEmpty() && side.isEmpty() && bottom.isEmpty()) return;
        // Переносятся только содержимое и прогресс, подключение к EE остаётся в мире.
        CompoundTag tag = new CompoundTag();
        writeProcess(tag, level.registryAccess());
        BlockEntity.addEntityType(tag, getType());
        builder.set(DataComponents.BLOCK_ENTITY_DATA, CustomData.of(tag));
    }
}
