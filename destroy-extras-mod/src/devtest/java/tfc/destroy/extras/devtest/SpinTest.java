package tfc.destroy.extras.devtest;

import static net.minecraft.core.Direction.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import java.util.List;
import java.util.StringJoiner;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import tfc.destroy.extras.centrifuge.Centrifuge;
import tfc.destroy.extras.centrifuge.CentrifugeBlock;
import tfc.destroy.extras.centrifuge.CentrifugeBlockEntity;
import tfc.destroy.extras.separation.SeparationRecipe;

/** Испытание трёх раздельных цепей EE на одноразовом уровне. Сырьё поступает только через внешние порты. */
final class SpinTest {
    private static final ResourceLocation SAVE = ResourceLocation.fromNamespaceAndPath(DestroyExtrasTest.MOD_ID, "spin");

    private record Case(int x, String id, String input, int dose, String side, int first, String bottom, int second) {}
    private static final List<Case> CASES = List.of(
        new Case(6, "olive", "tfc:olive_oil_water", 250, "minecraft:water", 200, "tfc:olive_oil", 50),
        new Case(16, "canola", "tfc:canola_oil_water", 250, "minecraft:water", 200, "tfc:canola_oil", 50),
        new Case(26, "milk", "minecraft:milk", 1000, "firmalife:cream", 500, "destroy:skimmed_milk", 500));

    static String stage(ServerLevel level, String stage) {
        var storage = level.getServer().getCommandStorage();
        var data = storage.get(SAVE).copy();
        var report = new StringJoiner(" ");
        for (Case c : CASES) {
            var p = new BlockPos(c.x, -54, 29);
            var battery = p.east(3);
            var feed = stack(c.input, c.dose);
            var recipe = SeparationRecipe.find(level, "centrifuge", feed);
            check(recipe != null && recipe.inputAmount() == c.dose && recipe.duration() == 125, c.id + " recipe");
            if (stage.equals("setup")) {
                check(level.isEmptyBlock(p) && level.isEmptyBlock(battery), "occupied " + p);
                level.setBlockAndUpdate(p, Centrifuge.BLOCK.get().defaultBlockState().setValue(CentrifugeBlock.FACING, WEST));
                level.setBlockAndUpdate(battery, CEEBlocks.CREATIVE_BATTERY.getDefaultState());
                for (var node : List.of(battery, p)) {
                    var state = level.getBlockState(node);
                    ((ElectricalDeviceBlock<?>) state.getBlock()).ensureNodesExist(level, node, state);
                }
                power(level, battery, 0);
                for (int i = 0; i < 2; i++) InfrastructureSavedData.load(level).connect(
                    new InWorldNode(i, battery), new InWorldNode(i, p), CEEWireTypes.COPPER.get());
            }
            if (!(level.getBlockEntity(p) instanceof CentrifugeBlockEntity be))
                throw new IllegalStateException("missing centrifuge " + p);
            var top = level.getCapability(Capabilities.FluidHandler.BLOCK, p, UP);
            var side = level.getCapability(Capabilities.FluidHandler.BLOCK, p, WEST);
            var bottom = level.getCapability(Capabilities.FluidHandler.BLOCK, p, DOWN);
            check(top != null && side != null && bottom != null
                && level.getCapability(Capabilities.FluidHandler.BLOCK, p, EAST) == null, c.id + " ports");
            int progress = be.progress();
            String label = c.id + " " + stage + " p=" + progress + " batches=" + be.batches();
            if (stage.equals("setup")) {
                check(top.fill(stack("minecraft:water", 20), SIMULATE) == 0
                    && side.fill(feed, SIMULATE) == 0 && bottom.fill(feed, SIMULATE) == 0
                    && top.fill(feed, SIMULATE) == c.dose && top.getFluidInTank(0).isEmpty()
                    && top.fill(feed, EXECUTE) == c.dose && top.drain(1, SIMULATE).isEmpty(), label + " fill");
            }
            if (!stage.equals("check")) check(be.batches() == 0 && FluidStack.matches(top.getFluidInTank(0), feed)
                && side.getFluidInTank(0).isEmpty() && bottom.getFluidInTank(0).isEmpty(), label + " premature transfer");
            switch (stage) {
                case "setup" -> check(progress == 0, label);
                case "start" -> {
                    check(progress == 0 && !be.running(), label + " unpowered");
                    power(level, battery, 240);
                }
                case "pause" -> {
                    check(progress > 0 && progress < 125 && be.running() && be.device().hasWorkingPower(), label + " no EE");
                    data.putInt(c.id + "_stop", progress);
                    power(level, battery, 0);
                }
                case "save" -> {
                    int stop = data.getInt(c.id + "_stop");
                    check(stop > 0 && progress >= stop && progress <= stop + 5 && !be.running(), label + " stop=" + stop);
                    data.putInt(c.id, progress);
                }
                case "resume" -> {
                    check(progress > 0 && progress == data.getInt(c.id) && !be.running(), label + " saved=" + data.getInt(c.id));
                    power(level, battery, 240);
                }
                case "check" -> {
                    var a = side.getFluidInTank(0);
                    var b = bottom.getFluidInTank(0);
                    check(be.batches() == 1 && progress == 0 && !be.running() && top.getFluidInTank(0).isEmpty()
                        && FluidStack.matches(a, stack(c.side, c.first)) && FluidStack.matches(b, stack(c.bottom, c.second))
                        && FluidStack.matches(a, side.drain(1000, SIMULATE))
                        && FluidStack.matches(b, bottom.drain(1000, SIMULATE)), label + " outputs " + a + "/" + b);
                    if (c.id.equals("milk")) check(top.fill(feed.copy(),EXECUTE)==1000,"second milk feed");
                    report.add(c.id + "=" + recipe.inputAmount() + "," + a.getAmount() + "," + b.getAmount() + "," + recipe.duration());
                }
                default -> throw new IllegalStateException("unknown spin phase " + stage);
            }
            if (!stage.equals("check")) report.add(c.id + "=" + progress);
        }
        if (stage.equals("pause") || stage.equals("save")) storage.set(SAVE, data);
        return report.toString();
    }

    static String overflow(ServerLevel level, String stage) {
        var p = new BlockPos(26,-54,29);
        var be = (CentrifugeBlockEntity)level.getBlockEntity(p);
        var top = be.port(UP);
        var side = be.port(WEST);
        var bottom = be.port(DOWN);
        var feed = stack("minecraft:milk",1000);
        int a = side.getFluidInTank(0).getAmount(), b = bottom.getFluidInTank(0).getAmount();
        int n = top.getFluidInTank(0).getAmount();
        String info = "milk=" + n + "," + a + "," + b + " batches=" + be.batches();
        switch (stage) {
            case "third" -> {
                check(a==1000 && b==1000 && n==0 && be.batches()==2,info);
                check(side.drain(500,EXECUTE).getAmount()==500 && top.fill(feed,EXECUTE)==1000,"third milk");
            }
            case "fourth" -> {
                check(a==500 && b==1000 && n==1000 && be.batches()==2 && be.progress()==0 && !be.running(),info);
                check(bottom.drain(500,EXECUTE).getAmount()==500,"unblock");
            }
            case "finish" -> check(a==1000 && b==1000 && n==0 && be.batches()==3,info);
        }
        return info;
    }

    private static void power(ServerLevel level, BlockPos p, int volts) {
        var devices = DevicesSavedData.load(level);
        var battery = devices.getDevice(p, CreativeBatteryDevice.class);
        check(battery != null, "missing battery " + p);
        battery.voltage = volts;
        battery.acFrequency = 0;
        devices.setDirty();
    }

    private static FluidStack stack(String id, int amount) {
        var fluid = BuiltInRegistries.FLUID.get(ResourceLocation.parse(id));
        check(fluid != null && !fluid.defaultFluidState().isEmpty(), "missing " + id);
        return new FluidStack(fluid, amount);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
