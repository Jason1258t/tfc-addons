package tfc.destroy.extras.devtest;

import static net.minecraft.core.Direction.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;

import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE;
import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock;
import java.util.List;
import java.util.Objects;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import tfc.destroy.extras.column.Column;
import tfc.destroy.extras.column.ColumnLogic;
import tfc.destroy.extras.reactor.ReactorLogic;
import tfc.destroy.extras.reactor.ReactorMultiblock;
import tfc.destroy.extras.reactor.Reactors;
import tfc.destroy.extras.separation.SeparationRecipe;

/** Разовый профиль separation. Ход машин только в обычных серверных тиках. */
@EventBusSubscriber(modid = DestroyExtrasTest.MOD_ID)
public final class SeparationTest {
    private static final BlockPos BASE = new BlockPos(7,-55,8), FIRE = BASE.north().below();
    private static final BlockPos GAS = BASE.south(6);
    private static final BlockPos HOT = BASE.east(10), COLD = HOT.east(9);
    private final ServerLevel level;

    private SeparationTest(ServerLevel level) { this.level = level; }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("industrysep").requires(s -> s.hasPermission(2))
            .then(Commands.argument("stage", StringArgumentType.word()).executes(c -> {
                var stage = StringArgumentType.getString(c, "stage");
                var source = c.getSource();
                var test = new SeparationTest(source.getLevel());
                boolean ok = true;
                for (String part : List.of("tower","spin","cold","heat","fractions")) {
                    if (!List.of("setup","start","pause","save","resume","check").contains(stage)
                        && !(part.equals("fractions") && List.of("second","third","fourth").contains(stage))
                        && !part.equals("tower") && !(part.equals("spin") && !stage.equals("second"))) continue;
                    try {
                        var answer = switch (part) {
                            case "spin" -> List.of("third","fourth","finish").contains(stage)
                                ? SpinTest.overflow(test.level,stage) : SpinTest.stage(test.level, stage);
                            case "fractions" -> FractionTest.stage(test.level, stage, HOT);
                            case "cold" -> ColdTest.stage(test.level, stage);
                            case "heat" -> test.heat(stage);
                            default -> test.tower(stage);
                        };
                        source.sendSuccess(() -> Component.literal("SEP " + stage + " " + part + " " + answer), false);
                    } catch (Exception ex) {
                        ok = false;
                        ex.printStackTrace();
                        source.sendFailure(Component.literal("SEP FAIL " + stage + " " + part + " " + ex));
                    }
                }
                return ok ? 1 : 0;
            })));
    }

    private static void require(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException(detail);
    }
    private IFluidHandler port(BlockPos pos, Direction dir) {
        return Objects.requireNonNull(level.getCapability(Capabilities.FluidHandler.BLOCK, pos, dir), pos + " " + dir);
    }
    private IFluidHandler tray(int i) {
        var side = i%2 == 1 ? EAST : WEST;
        return port(BASE.north().above(i).relative(side),side);
    }
    private FluidStack oil() {
        return new FluidStack(BuiltInRegistries.FLUID.get(ResourceLocation.parse("createdieselgenerators:crude_oil")),400);
    }
    private List<FluidStack> outputs() {
        return SeparationRecipe.find(level,"column",oil(),BASE).outputs();
    }
    private String tower(String stage) {
        if (stage.equals("setup")) {
            for (var b : Column.TOWER.getStructure(level)) {
                var pos = BASE.offset(b.pos().subtract(Column.CELL));
                require(level.isEmptyBlock(pos), "occupied " + pos);
                level.setBlockAndUpdate(pos,b.state());
            }
            require(Column.TOWER.createStructure(level, BASE, SOUTH, null), "formation");
            var list = level.getRecipeManager().getAllRecipesFor(SeparationRecipe.type());
            require(list.size()==10, "recipes " + list);
            var input = port(BASE,SOUTH);
            require(input.fill(oil(),SIMULATE)==400 && input.getFluidInTank(0).isEmpty()
                && input.fill(oil(),EXECUTE)==400 && input.drain(10,SIMULATE).isEmpty(), "feed");
            for (int i=1;i<=5;i++) require(tray(i).fill(oil(),SIMULATE)==0, "backfill " + i);
            var ages = new StringBuilder();
            for (long start : new long[]{1000,1003}) {
                for (long delta : new long[]{1,3,4,125,24000}) {
                    long ticks = tfc.destroy.extras.cold.RefrigeratorBlockEntity.preserved(start,start+delta);
                    ages.append(" ").append(delta-ticks);
                }
            }
            require(level.isEmptyBlock(GAS), "gas tank site");
            level.setBlockAndUpdate(GAS,AllBlocks.FLUID_TANK.getDefaultState());
            return "recipes=10 oil=400 ages" + ages;
        }
        var state = (ColumnLogic.State)((IMultiblockBE<?>)level.getBlockEntity(BASE)).getHelper().getState();
        String info = state.status() + " p=" + state.progress() + " feed=" + state.input().getAmount() + " n=" + state.batches();
        switch (stage) {
            case "start", "resume" -> {
                if (stage.equals("start")) require(state.progress()==0 && state.input().getAmount()==400,info);
                else require(state.progress()>0 && state.progress()<100 && state.input().getAmount()==400,info);
                level.setBlockAndUpdate(FIRE,AllBlocks.BLAZE_BURNER.getDefaultState()
                    .setValue(BlazeBurnerBlock.HEAT_LEVEL,BlazeBurnerBlock.HeatLevel.SMOULDERING));
                var coal = new ItemStack(net.minecraft.world.item.Items.COAL);
                var inserted = BlazeBurnerBlock.tryInsert(level.getBlockState(FIRE),level,FIRE,coal,false,false,false);
                require(inserted.getResult().consumesAction(), "burner rejected fuel");
            }
            case "pause" -> {
                require(state.progress()>0 && state.progress()<100,info);
                level.setBlockAndUpdate(FIRE,Blocks.AIR.defaultBlockState());
            }
            case "save" -> require(state.progress()>0 && state.progress()<100 && state.status().equals("heat"),info);
            case "check","second","third","fourth" -> {
                int n=List.of("check","second","third","fourth").indexOf(stage)+1;
                require(state.batches()==n && state.input().getAmount()==400-n*100,info);
                if (n<4) require(state.blockedTray()==5,info);
                var products=outputs();
                for(int i=1;i<=5;i++) {
                    var f=products.get(i-1);
                    var expect=f.copyWithAmount(f.getAmount()*(i==5?1:n));
                    var got=tray(i).drain(1000,SIMULATE);
                    require(FluidStack.matches(expect,got),info+" tray="+i+" got="+got);
                    info+=" t"+i+"="+got.getAmount();
                }
                var gas = products.get(4);
                var tank = port(GAS,WEST);
                require(tank.fill(gas,SIMULATE)==1000, "external gas tank");
                var drained = tray(5).drain(1000,EXECUTE);
                require(FluidStack.matches(drained,gas) && tank.fill(drained,EXECUTE)==1000
                    && FluidStack.matches(tank.getFluidInTank(0),gas.copyWithAmount(1000*n)), "gas");
                info += " stored=" + tank.getFluidInTank(0).getAmount();
                if(n==4) {
                    var report=SeparationMixer.start(level,tray(2).drain(50,EXECUTE),tray(3).drain(50,EXECUTE));
                    require(report.startsWith("mixReady=PASS"),report);
                    info+=" "+report;
                }
            }
            case "finish" -> {
                String report=SeparationMixer.report(level);
                require(report.startsWith("mixDone=PASS") && state.output(2).getAmount()==46
                    && state.output(3).getAmount()==6 && state.output(5).isEmpty(),report);
                info+=" residue=46,6 "+report;
            }
            default -> throw new IllegalArgumentException(stage);
        }
        return info;
    }

    private void power(BlockPos pos,int volts) {
        var data=DevicesSavedData.load(level);
        var battery=data.getDevice(pos.north(3),CreativeBatteryDevice.class);
        battery.voltage=volts;
        battery.acFrequency=0;
        data.setDirty();
    }
    private String heat(String stage) {
        String result="";
        for(var cell:List.of(HOT,COLD)) {
            var power=cell.north().above();
            int target=cell.equals(HOT)?650:278;
            var input=outputs().get(1).copyWithAmount(450);
            if(stage.equals("setup")) {
                for(var b:Reactors.BASIC.getStructure(level))
                    level.setBlockAndUpdate(cell.offset(b.pos().subtract(ReactorMultiblock.CELL)),b.state());
                require(Reactors.BASIC.createStructure(level,cell,SOUTH,null),"reactor");
                var battery=power.north(3);
                level.setBlockAndUpdate(battery,CEEBlocks.CREATIVE_BATTERY.getDefaultState());
                for(var p:List.of(battery,power)) {
                    var s=level.getBlockState(p);
                    ((ElectricalDeviceBlock<?>)s.getBlock()).ensureNodesExist(level,p,s);
                }
                power(power,0);
                for(int i=0;i<2;i++) InfrastructureSavedData.load(level).connect(
                    new InWorldNode(i,battery),new InWorldNode(i,power),CEEWireTypes.COPPER.get());
            }
            var st=(ReactorLogic.State)((IMultiblockBE<?>)level.getBlockEntity(cell)).getHelper().getState();
            var left=port(cell.west(),WEST);
            var out=port(cell.north(),NORTH);
            if (stage.equals("setup")) {
                var slots=level.getCapability(Capabilities.ItemHandler.BLOCK,cell,SOUTH);
                require(st.toggleThermostat() && left.fill(input,SIMULATE)==0,"missing module");
                var module=new ItemStack((target==650?Reactors.HEATER:Reactors.COOLER).get());
                require(slots.insertItem(1,module,false).isEmpty(), "module rejected");
                result += " " + target + ":";
                for (int initial : new int[]{277,278,279,388,649,650,651}) {
                    var probe = input.copy();
                    var key = DestroyDataComponents.MIXTURE;
                    var tag = probe.get(key).copy();
                    tag.putFloat("Temperature",initial);
                    probe.set(key,tag);
                    result += (left.fill(probe,SIMULATE)==450 ? target : 0) + ",";
                }
                require(left.getFluidInTank(0).isEmpty() && left.fill(input,EXECUTE)==450
                    && !st.toggleThermostat() && port(cell.east(),EAST).fill(input,SIMULATE)==0, "input");
            }
            if(stage.equals("start") || stage.equals("resume")) {
                require(st.summary().contains("run=THERMAL") && left.getFluidInTank(0).getAmount()==450,st.summary());
                if(stage.equals("start")) require(st.summary().contains("progress=0 "),st.summary());
                power(power,240);
            }
            if(stage.equals("pause")) power(power,0);
            if(stage.equals("check")) {
                var got=out.drain(1000,EXECUTE);
                var key=DestroyDataComponents.MIXTURE;
                var expected=input.get(key).copy();
                expected.putFloat("Temperature",target);
                input.set(key,expected);
                require(FluidStack.matches(input,got) && LegacyMixture.readNBT(got.get(key).copy()).getTemperature()==target
                    && st.toggleThermostat(),st.summary()+" got="+got);
                result+=" "+target+"K="+got.getAmount();
            } else if (List.of("pause","save","resume").contains(stage)) {
                require(!st.summary().contains("progress=0 ") && out.getFluidInTank(0).isEmpty(),st.summary());
                result+=" "+target+"K="+st.summary().split("progress=")[1].split(" ")[0];
            }
        }
        return result.isEmpty()?"ok":result;
    }
}
