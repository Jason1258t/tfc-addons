package tfc.destroy.extras.devtest;

import static net.minecraft.core.Direction.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;
import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules.*;

import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE;
import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.DestroyFluids;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import tfc.destroy.extras.centrifuge.Centrifuge;
import tfc.destroy.extras.centrifuge.CentrifugeBlock;
import tfc.destroy.extras.centrifuge.CentrifugeBlockEntity;
import tfc.destroy.extras.column.Column;
import tfc.destroy.extras.column.ColumnLogic;
import tfc.destroy.extras.reactor.ReactorLogic;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.destroy.extras.fluids.ProcessFraction;
import tfc.destroy.extras.separation.MixtureSeparation;
import tfc.destroy.extras.separation.SeparationRecipe;

/** Разделяем одну и ту же смесь двумя маршрутами и сверяем каждый компонент с исходным Destroy. */
final class FractionTest {
    private static final BlockPos ROTOR = new BlockPos(10,-54,40), BATTERY = ROTOR.east(3);
    private static final BlockPos BASE = new BlockPos(21,-55,40), FIRE = BASE.north().below();

    private static void check(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException(detail);
    }

    private static IFluidHandler port(ServerLevel level, BlockPos p, Direction side) {
        return Objects.requireNonNull(level.getCapability(Capabilities.FluidHandler.BLOCK, p, side), p.toString());
    }

    private static FluidStack take(ServerLevel level, int i) {
        Direction side = i % 2 == 1 ? EAST : WEST;
        var outlet = port(level, BASE.north().above(i).relative(side), side);
        var preview = outlet.drain(1000, SIMULATE);
        var stack = outlet.drain(1000, EXECUTE);
        check(!stack.isEmpty() && FluidStack.matches(preview, stack), "tray " + i);
        return stack;
    }

    private static void balance(FluidStack feed, List<FluidStack> outputs) {
        var key = DestroyDataComponents.MIXTURE;
        var initial = LegacyMixture.readNBT(feed.get(key).copy());
        var seen = new HashSet<String>();
        int total = 0;
        for (var output : outputs) {
            var raw = IdentifiedFluids.asMixture(output);
            check(!DestroyFluids.isMixture(output) && DestroyFluids.isMixture(raw)
                && FluidStack.matches(output, IdentifiedFluids.fraction(raw)), "identity " + output);
            total += raw.getAmount();
            var mix = LegacyMixture.readNBT(raw.get(key).copy());
            check(mix.getTemperature() == initial.getTemperature(), "temperature");
            for (var part : ProcessFraction.read(raw).parts()) {
                var species = part.species();
                double before = (double)initial.getConcentrationOf(species) * feed.getAmount();
                double after = (double)mix.getConcentrationOf(species) * raw.getAmount();
                check(seen.add(species.getFullID()) && before > 0 && Math.abs(before-after) < before * 1e-6,
                    species.getFullID() + " " + before + "/" + after);
            }
        }
        check(total == feed.getAmount() && seen.size() == feed.get(key).getList("Contents",10).size(), "material balance");
    }

    private static void controls(ServerLevel level, FluidStack feed) {
        var key = DestroyDataComponents.MIXTURE;
        for (String machine : List.of("centrifuge","column")) {
            for (String error : List.of("unknown","nan","phase","duplicate","results","temp")) {
                var f = feed.copy();
                var tag = f.get(key).copy();
                var list = tag.getList("Contents",10);
                var first = list.getCompound(0);
                switch (error) {
                    case "unknown" -> first.putString("Molecule","destroy:nonexistent_1219");
                    case "nan" -> first.putFloat("Concentration",Float.NaN);
                    case "phase" -> first.putFloat("Gaseous",1.01F);
                    case "duplicate" -> list.add(first.copy());
                    case "results" -> {
                        var results = new ListTag();
                        results.add(new CompoundTag());
                        tag.put("Results",results);
                    }
                    case "temp" -> tag.putFloat("Temperature",Float.POSITIVE_INFINITY);
                }
                f.set(key,tag);
                check(!SeparationRecipe.accepts(level,machine,f),machine + " " + error);
            }
            for (var named : ProcessFraction.values()) {
                if (named.molecule() == null) continue;
                var raw = MixtureFluid.of(250,LegacyMixture.pure(named.molecule()).setTemperature(298.15F));
                var product = IdentifiedFluids.identify(raw);
                check(product.is(named.fluid()) && FluidStack.matches(raw,IdentifiedFluids.asMixture(product)),
                    "analyzer " + named);
            }
            var trace = new LegacyMixture().addMolecule(WATER,30).addMolecule(METHANOL,0.001F)
                .addMolecule(ETHANOL,1).addMolecule(TOLUENE,1).addMolecule(ACETONE,1)
                .addMolecule(BENZENE,1).addMolecule(GLYCEROL,1).setTemperature(315);
            var complex = MixtureFluid.of(251,trace);
            var outputs = SeparationRecipe.find(level,machine,complex).outputs();
            check(outputs.size() == (machine.equals("column") ? 5 : 2), "multi " + outputs);
            balance(complex,outputs);
            var salt = MixtureFluid.of(501, new LegacyMixture().addMolecule(WATER,50)
                .addMolecule(COPPER_II,.2F).addMolecule(CHLORIDE,.4F).addMolecule(ETHANOL,1));
            var cuts = SeparationRecipe.find(level,machine,salt).outputs();
            balance(salt,cuts);
            for (var cut : cuts) {
                var m = LegacyMixture.readNBT(cut.get(key).copy());
                check(m.getConcentrationOf(COPPER_II)*2 == m.getConcentrationOf(CHLORIDE), "ion split");
            }
            check(!SeparationRecipe.accepts(level,machine,MixtureFluid.of(250,LegacyMixture.pure(WATER)))
                && SeparationRecipe.accepts(level,machine,feed.copyWithAmount(1))
                && SeparationRecipe.find(level,machine,feed.copyWithAmount(1)) == null, "tiny/pure");
        }
        for (int n : new int[]{600,1000}) {
            var started = feed.copyWithAmount(n);
            var held = SeparationRecipe.find(level,"column",started);
            var filled = feed.copyWithAmount(1001);
            check(SeparationRecipe.find(level,"column",filled,null,started,held) == held
                && SeparationRecipe.find(level,"column",filled,null,started,null).inputAmount()==n,"top up " + n);
        }
        var fake = new FluidStack(ProcessFraction.ETHANOL.fluid(),1000);
        fake.set(key,feed.get(key).copy());
        check(IdentifiedFluids.asMixture(fake).isEmpty(), "false name");
    }

    static String stage(ServerLevel level, String stage, BlockPos heater) {
        var feed = MixtureSeparation.example();
        if (stage.equals("setup")) {
            controls(level,feed);
            level.setBlockAndUpdate(ROTOR,Centrifuge.BLOCK.get().defaultBlockState().setValue(CentrifugeBlock.FACING,WEST));
            level.setBlockAndUpdate(BATTERY,CEEBlocks.CREATIVE_BATTERY.getDefaultState());
            for (var p : List.of(BATTERY,ROTOR)) {
                var s = level.getBlockState(p);
                ((ElectricalDeviceBlock<?>)s.getBlock()).ensureNodesExist(level,p,s);
            }
            SpinTest.power(level,BATTERY,0);
            for (int i=0;i<2;i++) InfrastructureSavedData.load(level).connect(
                new InWorldNode(i,BATTERY),new InWorldNode(i,ROTOR),CEEWireTypes.COPPER.get());
            for (var b : Column.TOWER.getStructure(level))
                level.setBlockAndUpdate(BASE.offset(b.pos().subtract(Column.CELL)),b.state());
            check(Column.TOWER.createStructure(level,BASE,SOUTH,null),"formation");
            for (var port : List.of(port(level,ROTOR,UP),port(level,BASE,SOUTH)))
                check(port.fill(feed,SIMULATE)==1000 && port.getFluidInTank(0).isEmpty()
                    && port.fill(feed,EXECUTE)==1000,"input");
        }
        var spin = (CentrifugeBlockEntity)level.getBlockEntity(ROTOR);
        var column = (ColumnLogic.State)((IMultiblockBE<?>)level.getBlockEntity(BASE)).getHelper().getState();
        String info = "rotor=" + spin.progress() + " distill=" + column.progress();
        if (List.of("setup","start","pause","save","resume").contains(stage)) {
            check(spin.batches()==0 && column.batches()==0 && column.input().getAmount()==1000
                && spin.port(UP).getFluidInTank(0).getAmount()==1000,info);
            check((stage.equals("setup") || stage.equals("start")) ? spin.progress()==0 && column.progress()==0
                : spin.progress()>0 && column.progress()>0,info);
        }
        switch (stage) {
            case "setup" -> info += " controls=PASS ions=PASS seven=PASS";
            case "start","resume" -> {
                SpinTest.power(level,BATTERY,240);
                level.setBlockAndUpdate(FIRE,AllBlocks.BLAZE_BURNER.getDefaultState()
                    .setValue(BlazeBurnerBlock.HEAT_LEVEL,BlazeBurnerBlock.HeatLevel.SMOULDERING));
                check(BlazeBurnerBlock.tryInsert(level.getBlockState(FIRE),level,FIRE,new ItemStack(Items.COAL),
                    false,false,false).getResult().consumesAction(), "heat");
            }
            case "pause" -> {
                SpinTest.power(level,BATTERY,0);
                level.setBlockAndUpdate(FIRE,Blocks.AIR.defaultBlockState());
            }
            case "check" -> {
                check(spin.batches()==1 && column.batches()==1 && column.input().isEmpty()
                    && spin.port(UP).getFluidInTank(0).isEmpty(),info);
                var water = spin.port(WEST).drain(1000,EXECUTE);
                var light = spin.port(DOWN).drain(1000,EXECUTE);
                check(water.is(ProcessFraction.PROCESS_WATER.fluid()) && water.getAmount()==500
                    && light.is(ProcessFraction.FRACTION.fluid()) && light.getAmount()==500,water+" "+light);
                balance(feed,List.of(water,light));
                var a = take(level,1);
                var b = take(level,2);
                var c = take(level,3);
                check(a.is(ProcessFraction.TOLUENE.fluid()) && a.getAmount()==250 && FluidStack.matches(water,b)
                    && c.is(ProcessFraction.ETHANOL.fluid()) && c.getAmount()==250 && column.output(4).isEmpty()
                    && column.output(5).isEmpty(),a+" "+b+" "+c);
                balance(feed,List.of(a,b,c));
                check(port(level,BASE,SOUTH).fill(light,EXECUTE)==500,"recirculation");
                var hot = (ReactorLogic.State)((IMultiblockBE<?>)level.getBlockEntity(heater)).getHelper().getState();
                check(hot.toggleThermostat() && port(level,heater.west(),WEST).fill(water,EXECUTE)==500,"water to vat");
                info += " dense=500 light=500 bottomUp=250,500,250 balance=PASS";
            }
            case "second" -> {
                var heated = port(level,heater.north(),NORTH).drain(1000,EXECUTE);
                var data = heated.get(DestroyDataComponents.MIXTURE);
                check(heated.is(ProcessFraction.PROCESS_WATER.fluid()) && heated.getAmount()==500
                    && data.getFloat("Temperature")==650 && ProcessFraction.read(heated).parts().getFirst().gas()==1,
                    "named water " + heated);
                check(column.batches()==2 && port(level,BASE,SOUTH).fill(feed,EXECUTE)==1000,"blocked feed");
                info += " heatedWater=500 temp=650";
            }
            case "third" -> {
                // На втором отводе ещё этанол, а новая порция требует отвести воду.
                check(column.blockedTray()==2 && column.batches()==2 && column.input().getAmount()==1000
                    && column.progress()==0, "backpressure " + column.status());
                var a = take(level,1);
                var b = take(level,2);
                check(a.is(ProcessFraction.TOLUENE.fluid())
                    && b.is(ProcessFraction.ETHANOL.fluid()) && a.getAmount()==250 && b.getAmount()==250,info);
                balance(feed,List.of(a,SeparationRecipe.find(level,"centrifuge",feed).outputs().getFirst(),b));
                info += " recirculation=PASS toluene=250 ethanol=250 blocked=2";
            }
            case "fourth" -> {
                check(column.batches()==3 && column.input().isEmpty(),"restart after draining");
                balance(feed,List.of(take(level,1),take(level,2),take(level,3)));
                info += " unblock=PASS";
            }
        }
        return info;
    }
}
