package tfc.destroy.extras.reactor;

import blusunrize.immersiveengineering.api.multiblocks.blocks.component.IServerTickableComponent;
import blusunrize.immersiveengineering.api.multiblocks.blocks.env.IInitialMultiblockContext;
import blusunrize.immersiveengineering.api.multiblocks.blocks.env.IMultiblockContext;
import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockLogic;
import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockState;
import blusunrize.immersiveengineering.api.multiblocks.blocks.util.CapabilityPosition;
import blusunrize.immersiveengineering.api.multiblocks.blocks.util.MultiblockOrientation;
import blusunrize.immersiveengineering.api.multiblocks.blocks.util.RelativeBlockFace;
import blusunrize.immersiveengineering.api.multiblocks.blocks.util.ShapeType;
import blusunrize.immersiveengineering.common.fluids.ArrayFluidHandler;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.IItemHandler;
import tfc.destroy.bridge.electric.ProcessPowerDevice;
import tfc.destroy.extras.fluids.ProcessGas;
import tfc.destroy.extras.reactor.ReactorChemistry.Run;

public final class ReactorLogic implements IMultiblockLogic<ReactorLogic.State>, IServerTickableComponent<ReactorLogic.State> {
    private static final TagKey<Item> IRON = TagKey.create(Registries.ITEM, ResourceLocation.parse("c:dusts/iron"));
    public static final int VOLTAGE = 240, CURRENT = 4, TIME = 100;
    private final boolean ultraviolet;
    ReactorLogic(boolean ultraviolet) { this.ultraviolet = ultraviolet; }

    @Override public State createInitialState(IInitialMultiblockContext<State> context) {
        return new State(ultraviolet, context.getMarkDirtyRunnable());
    }
    @Override public Function<BlockPos, VoxelShape> shapeGetter(ShapeType type) { return pos -> Shapes.block(); }

    private static CapabilityPosition port(int x, int y, int z, Direction side) {
        var face = RelativeBlockFace.from(new MultiblockOrientation(Direction.NORTH, false), side);
        return new CapabilityPosition(x, y, z, face);
    }
    @Override public void registerCapabilities(CapabilityRegistrar<State> registrar) {
        registrar.registerAt(Capabilities.FluidHandler.BLOCK, port(0,0,1,Direction.WEST), s -> s.left);
        registrar.registerAt(Capabilities.FluidHandler.BLOCK, port(2,0,1,Direction.EAST), s -> s.right);
        registrar.registerAt(Capabilities.FluidHandler.BLOCK, port(1,0,0,Direction.NORTH), s -> s.out);
        if (!ultraviolet) registrar.registerAt(Capabilities.FluidHandler.BLOCK, port(1,1,1,Direction.UP), s -> s.gasOut);
        registrar.registerAt(Capabilities.ItemHandler.BLOCK, port(1,0,1,Direction.SOUTH), s -> s.automation);
    }
    @Override public void dropExtraItems(State state, Consumer<ItemStack> drop) {
        for (int i=0; i<state.items.getSlots(); i++) {
            var stack = state.items.getStackInSlot(i);
            if (!stack.isEmpty()) drop.accept(stack.copy());
        }
    }
    @Override public ItemInteractionResult click(IMultiblockContext<State> context, BlockPos pos, Player player,
                                                InteractionHand hand, BlockHitResult hit, boolean client) {
        State s = context.getState();
        ItemStack held = player.getItemInHand(hand);
        int slot = pos.equals(new BlockPos(0,1,1)) ? 1 : pos.equals(new BlockPos(2,1,1)) ? 2
            : pos.equals(ReactorMultiblock.CELL) ? 0 : -1;
        if (!held.isEmpty() && (slot < 0 || !s.items.isItemValid(slot, held))) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (!client) {
            if (!ultraviolet && pos.equals(new BlockPos(0,0,1)) && held.isEmpty() && player.isShiftKeyDown()) {
                player.displayClientMessage(State.label(s.toggleThermostat()
                    ? (s.thermostat ? "thermostat" : "reaction") : "drain_first"), true);
                return ItemInteractionResult.SUCCESS;
            }
            if (slot >= 0 && held.isEmpty() && player.isShiftKeyDown()) {
                var old = s.items.extractItem(slot, 64, false);
                if (!old.isEmpty() && !player.addItem(old)) player.drop(old, false);
            } else if (!held.isEmpty()) {
                var leftover = s.items.insertItem(slot, held.copyWithCount(1), false);
                if (leftover.isEmpty() && !player.isCreative()) held.shrink(1);
            }
            player.displayClientMessage(s.message(pos, slot), true);
        }
        return ItemInteractionResult.SUCCESS;
    }
    @Override public void tickServer(IMultiblockContext<State> context) {
        if (!(context.getLevel().getRawLevel() instanceof ServerLevel level)) return;
        State state = context.getState();
        state.tick(level, context.getLevel().toAbsolute(ReactorMultiblock.POWER));
        if (state.mountsChanged) {
            state.mountsChanged = false;
            context.requestMasterBESync();
        }
    }

    public static final class State implements IMultiblockState {
        private final Runnable dirty;
        private final boolean uv;
        private final FluidTank a, b, product, gas;
        private final ArrayFluidHandler left, right, out, gasOut;
        private ProcessPowerDevice device;
        private String status = "empty";
        private int progress, batches;
        private boolean failed;
        private boolean mountsChanged, thermostat;
        public boolean toggleThermostat() {
            if (uv || progress != 0 || !a.isEmpty() || !b.isEmpty() || !product.isEmpty() || !gas.isEmpty()) return false;
            thermostat = !thermostat;
            reset();
            return true;
        }
        private ItemStack thermalDisplay = ItemStack.EMPTY, pressureDisplay = ItemStack.EMPTY;

        public ItemStack thermalDisplay() { return thermalDisplay; }
        public ItemStack pressureDisplay() { return pressureDisplay; }
        private final ItemStackHandler items = new ItemStackHandler(3) {
            @Override public boolean isItemValid(int slot, ItemStack stack) {
                return switch (slot) {
                    case 0 -> !uv && stack.is(IRON);
                    case 1 -> stack.is(Reactors.COOLER.get()) || (!uv && stack.is(Reactors.HEATER.get()));
                    case 2 -> stack.is(Reactors.VACUUM.get()) || stack.is(Reactors.COMPRESSOR.get());
                    default -> false;
                };
            }
            @Override public int getSlotLimit(int slot) { return slot == 0 ? 64 : 1; }
            @Override protected void onContentsChanged(int slot) {
                if (slot != 0) mountsChanged = true;
                if (slot != 0 || (!thermostat && getStackInSlot(0).getCount() < Math.max(1, route().consumed))) reset();
                else dirty.run();
            }
        };
        // Рука и воронка могут пополнять запас, но не унести установленное оборудование.
        private final IItemHandler automation = new IItemHandler() {
            public int getSlots() { return items.getSlots(); }
            public int getSlotLimit(int slot) { return items.getSlotLimit(slot); }
            public boolean isItemValid(int slot, ItemStack stack) { return items.isItemValid(slot, stack); }
            public ItemStack getStackInSlot(int slot) { return items.getStackInSlot(slot).copy(); }
            public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
                return items.insertItem(slot, stack, simulate);
            }
            public ItemStack extractItem(int slot, int amount, boolean simulate) { return ItemStack.EMPTY; }
        };
        private void reset() {
            progress = 0;
            failed = false;
            dirty.run();
        }
        State(boolean uv, Runnable dirty) {
            this.dirty = dirty;
            this.uv = uv;
            a = new FluidTank(1000, this::acceptLeft);
            b = new FluidTank(1000, this::acceptRight);
            product = new FluidTank(2000);
            gas = new FluidTank(1000);
            left = ArrayFluidHandler.fillOnly(a, dirty);
            right = ArrayFluidHandler.fillOnly(b, dirty);
            out = ArrayFluidHandler.drainOnly(product, dirty);
            gasOut = ArrayFluidHandler.drainOnly(gas, dirty);
        }
        private boolean acceptLeft(FluidStack f) {
            if (thermostat) return progress == 0 && canCondition(f);
            if (uv) return ReactorChemistry.standard(f, ProcessGas.HYDROGEN);
            if (ProcessGas.NITROGEN.matches(f)) return b.isEmpty() || ProcessGas.HYDROGEN.matches(b.getFluid());
            return ReactorChemistry.standard(f, ProcessGas.HYDROGEN_CHLORIDE) && (b.isEmpty() || b.getFluid().is(Fluids.WATER));
        }
        private boolean acceptRight(FluidStack f) {
            if (thermostat) return false;
            if (uv) return ReactorChemistry.standard(f, ProcessGas.CHLORINE);
            if (f.is(Fluids.WATER)) return a.isEmpty() || ProcessGas.HYDROGEN_CHLORIDE.matches(a.getFluid());
            return ReactorChemistry.standard(f, ProcessGas.HYDROGEN) && (a.isEmpty() || ProcessGas.NITROGEN.matches(a.getFluid()));
        }
        private boolean canCondition(FluidStack f) {
            f = IdentifiedFluids.asMixture(f);
            if (!f.is(petrolpark.mc.destroy.DestroyFluids.MIXTURE.get().getSource())) return false;
            var data = f.get(petrolpark.mc.destroy.DestroyDataComponents.MIXTURE);
            if (data == null || data.getList("Contents", 10).isEmpty()) return false;
            float initial = data.contains("Temperature", 99) ? data.getFloat("Temperature") : 298;
            if (!Float.isFinite(initial) || initial <= 0) return false;
            var module = items.getStackInSlot(1);
            return (module.is(Reactors.HEATER.get()) && initial < temperature())
                || (module.is(Reactors.COOLER.get()) && initial > temperature());
        }

        private int temperature() {
            var thermal = items.getStackInSlot(1);
            return thermal.is(Reactors.HEATER.get()) ? 650 : thermal.is(Reactors.COOLER.get()) ? (thermostat ? 278 : 293) : 298;
        }
        private int chamber(int volume) {
            var pump = items.getStackInSlot(2);
            return pump.is(Reactors.COMPRESSOR.get()) ? volume / 2 : pump.is(Reactors.VACUUM.get()) ? volume * 2 : volume;
        }
        private Run route() {
            if (uv) return Run.UV;
            return ProcessGas.NITROGEN.matches(a.getFluid()) ? Run.AMMONIA : Run.IRON;
        }
        private String waitFor(Run run) {
            if (failed) return "invalid";
            if (!product.isEmpty() || !gas.isEmpty()) return "blocked";
            if (thermostat) {
                if (items.getStackInSlot(1).isEmpty()) return "module";
                if (a.isEmpty()) return "feed_mix";
                return canCondition(a.getFluid()) ? null : "direction";
            }
            if (a.getFluidAmount() < run.left || b.getFluidAmount() < run.right) return "empty";
            if (!acceptLeft(a.getFluid()) || !acceptRight(b.getFluid())) return "wrong";
            if (uv && !items.getStackInSlot(1).is(Reactors.COOLER.get())) return "cooler";
            if (!uv && items.getStackInSlot(0).getCount() < Math.max(1,run.consumed)) return "iron";
            if (run == Run.IRON && !items.getStackInSlot(1).isEmpty() && temperature() > 373) return "hot";
            return null;
        }
        private void tick(ServerLevel level, BlockPos pos) {
            if (device == null || !device.isValid() || !device.pos.equals(pos))
                device = DevicesSavedData.load(level).getDevice(pos, ProcessPowerDevice.class);
            if (device == null) { status = "power"; return; }
            Run run = route();
            String wait = waitFor(run);
            device.setRating(VOLTAGE, CURRENT);
            device.setActive(wait == null);
            if (wait != null) { status = wait; return; }
            if (!device.hasWorkingPower()) { status = "power"; return; }
            status = "running";
            dirty.run();
            if (++progress < TIME) return;
            if (thermostat) {
                // Теплообмен без химической реакции. Сохраняем состав, метки и все прочие компоненты.
                var result = IdentifiedFluids.asMixture(a.getFluid()).copy();
                var key = petrolpark.mc.destroy.DestroyDataComponents.MIXTURE;
                var data = result.get(key).copy();
                data.putFloat("Temperature", temperature());
                result.set(key, data);
                if (!a.getFluid().is(result.getFluid())) {
                    result = IdentifiedFluids.fraction(result);
                    if (result.isEmpty()) { failed = true; device.setActive(false); progress = 0; return; }
                }
                device.setActive(false);
                progress = 0;
                if (!fits(product, result)) { status = "blocked"; return; }
                a.drain(result.getAmount(), FluidAction.EXECUTE);
                product.fill(result, FluidAction.EXECUTE);
                batches++;
                status = "blocked";
                return;
            }
            var batch = ReactorChemistry.process(run, a.getFluid(), b.getFluid(), items.getStackInSlot(0),
                temperature(), chamber(run.left + run.right));
            device.setActive(false);
            progress = 0;
            if (batch == null || !fits(product, batch.product()) || !fits(gas, batch.gas())) {
                failed = true;
                status = "invalid";
                return;
            }
            a.drain(run.left, FluidAction.EXECUTE);
            b.drain(run.right, FluidAction.EXECUTE);
            if (run.consumed > 0) items.extractItem(0, run.consumed, false);
            product.fill(batch.product(), FluidAction.EXECUTE);
            gas.fill(batch.gas(), FluidAction.EXECUTE);
            batches++;
            status = "blocked";
        }
        private static boolean fits(FluidTank tank, FluidStack f) {
            return f.isEmpty() || tank.fill(f, FluidAction.SIMULATE) == f.getAmount();
        }
        private static Component label(String key) {
            return Component.translatable("reactor.destroy_extras." + key);
        }
        private static Component fluid(String face, FluidTank tank) {
            return Component.translatable("reactor.destroy_extras.ports", label(face), tank.getFluidAmount(),
                tank.isEmpty() ? label("none") : tank.getFluid().getHoverName());
        }
        private Component message(BlockPos pos, int slot) {
            if (slot > 0) {
                var installed = items.getStackInSlot(slot);
                return Component.translatable("reactor.destroy_extras.socket", label(slot == 1 ? "thermal" : "pressure"),
                    installed.isEmpty() ? label("none") : installed.getHoverName());
            }
            if (pos.equals(new BlockPos(0,0,1))) return uv ? fluid("left", a)
                : label(thermostat ? "thermostat" : "reaction").copy().append(" · ").append(fluid("left", a));
            if (pos.equals(new BlockPos(2,0,1))) return fluid("right", b);
            if (pos.equals(new BlockPos(1,0,0))) return fluid("back", product);
            if (!uv && pos.equals(new BlockPos(1,1,1))) return fluid("top", gas);
            return Component.translatable("reactor.destroy_extras.info", label(status), progress, TIME, temperature(),
                chamber(100));
        }
        public String summary() {
            return "status=" + status + " run=" + (thermostat ? "THERMAL" : route()) + " progress=" + progress + " batches=" + batches
                + " a=" + a.getFluidAmount() + " b=" + b.getFluidAmount() + " output=" + product.getFluidAmount()
                + " gas=" + gas.getFluidAmount() + " iron=" + items.getStackInSlot(0).getCount()
                + " temp=" + temperature() + " volumePct=" + chamber(100);
        }
        // Пакет внешнего вида не передаёт сырьё и не затрагивает сохранённую партию.
        @Override public void writeSyncNBT(CompoundTag tag, HolderLookup.Provider reg) {
            tag.put("Thermal", items.getStackInSlot(1).saveOptional(reg));
            tag.put("Pressure", items.getStackInSlot(2).saveOptional(reg));
        }
        @Override public void readSyncNBT(CompoundTag tag, HolderLookup.Provider reg) {
            thermalDisplay = display(tag, "Thermal", 1, reg);
            pressureDisplay = display(tag, "Pressure", 2, reg);
        }
        private ItemStack display(CompoundTag tag, String key, int slot, HolderLookup.Provider reg) {
            ItemStack stack = ItemStack.parseOptional(reg, tag.getCompound(key));
            return items.isItemValid(slot, stack) ? stack : ItemStack.EMPTY;
        }
        @Override public void writeSaveNBT(CompoundTag tag, HolderLookup.Provider reg) {
            tag.putBoolean("Thermostat", thermostat);
            tag.put("A", a.writeToNBT(reg, new CompoundTag()));
            tag.put("B", b.writeToNBT(reg, new CompoundTag()));
            tag.put("Product", product.writeToNBT(reg, new CompoundTag()));
            tag.put("Gas", gas.writeToNBT(reg, new CompoundTag()));
            tag.put("Parts", items.serializeNBT(reg));
            tag.putInt("Progress", progress);
            tag.putInt("Batches", batches);
            tag.putBoolean("Failed", failed);
        }
        @Override public void readSaveNBT(CompoundTag tag, HolderLookup.Provider reg) {
            thermostat = !uv && tag.getBoolean("Thermostat");
            a.readFromNBT(reg, tag.getCompound("A"));
            b.readFromNBT(reg, tag.getCompound("B"));
            product.readFromNBT(reg, tag.getCompound("Product"));
            gas.readFromNBT(reg, tag.getCompound("Gas"));
            items.deserializeNBT(reg, tag.getCompound("Parts"));
            mountsChanged = true;
            progress = Math.clamp(tag.getInt("Progress"),0,TIME-1);
            batches = tag.getInt("Batches");
            failed = tag.getBoolean("Failed");
            device = null;
        }
    }
}
