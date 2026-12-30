package tfc.destroy.extras.devtest;

import static net.minecraft.core.Direction.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;
import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules.*;
import static tfc.destroy.extras.etching.EtchingChemistry.moles;

import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE;
import blusunrize.immersiveengineering.api.multiblocks.blocks.util.MultiblockOrientation;
import tfc.destroy.extras.recipe.MetallurgyRecipe;
import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.fluids.pump.PumpBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import tfc.destroy.extras.air.AirCollector;
import tfc.destroy.extras.air.AirCollectorEntity;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbTopology;
import java.util.List;
import java.util.Objects;
import net.dries007.tfc.common.fluids.TFCFluids;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.DestroyFluids;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.etching.EtchingBathBlockEntity;
import tfc.destroy.extras.etching.EtchingStatus;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.destroy.extras.fluids.ProcessGas;
import tfc.destroy.extras.reactor.ReactorLogic;
import tfc.destroy.extras.reactor.ReactorMultiblock;
import tfc.destroy.extras.reactor.Reactors;
import tfc.destroy.extras.recipe.EtchingRecipe;
import tfc.destroy.extras.recipe.MembraneElectrolysisRecipe;

/** Одноразовая линия L1. Между командами работают обычные серверные тики, пробы служат только для сверки. */
@EventBusSubscriber(modid = DestroyExtrasTest.MOD_ID)
public final class ReactorTest {
    private static final List<String> STAGES = List.of("build", "feed", "gases", "uv", "cool", "iron",
        "analyse", "load", "start", "second", "result");
    private final BlockPos M2, UV, BASIC, H, CL, FE, BATH, WATER_TANK, WASTE, AIR, PROCESSOR;
    private static final ResourceLocation SAVE = ResourceLocation.fromNamespaceAndPath(DestroyExtrasTest.MOD_ID, "pcb");
    private final CommandSourceStack source;
    private final ServerLevel level;
    private final CompoundTag data;

    private ReactorTest(CommandSourceStack source) {
        this.source = source;
        level = source.getLevel();
        data = level.getServer().getCommandStorage().get(SAVE).copy();
        // Старые сохранения стенда без высоты остаются на прежних координатах.
        int y = data.contains("RigY") ? data.getInt("RigY") : data.getInt("Index") == 0 ? -49 : -57;
        M2 = new BlockPos(6, y, 8);
        UV = M2.east(12);
        BASIC = M2.east(24);
        H = M2.south(12);
        CL = H.east(8);
        FE = H.east(16);
        BATH = H.east(24);
        WATER_TANK = H.east(30);
        WASTE = BATH.below(3);
        AIR = H.east(34);
        PROCESSOR = WASTE.north(10);
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("industrypcb").requires(s -> s.hasPermission(2))
            .then(Commands.argument("stage", StringArgumentType.word()).executes(c ->
                new ReactorTest(c.getSource()).run(StringArgumentType.getString(c, "stage")))));
    }

    private int run(String stage) {
        try {
            int index = data.getInt("Index");
            check(level == level.getServer().overworld(), "overworld only");
            if (stage.equals("mounts") || stage.equals("remounts")) {
                check(index == 0, "use a fresh test world");
                mounts(stage.equals("remounts"));
                say("END " + stage + " passed=1");
                return 1;
            } else if (stage.equals("station") || stage.equals("balance")) {
                check(index == STAGES.size(), "incomplete run");
                if (stage.equals("station")) {
                    for (var pos : List.of(PROCESSOR, PROCESSOR.west(2), PROCESSOR.east(2)))
                        check(level.isLoaded(pos) && level.isEmptyBlock(pos), "M13 occupied " + pos);
                    M13Test.install(level, PROCESSOR);
                }
                M13Test.reportBalance(level, PROCESSOR, this::say);
            } else if (stage.equals("gas") || stage.equals("ammonia")) {
                check(index == STAGES.size(), "incomplete run");
                if (stage.equals("gas")) gas(); else ammonia();
                level.getServer().getCommandStorage().set(SAVE, data);
            } else if (List.of("supply", "charge", "recover", "releaseMain", "releaseSide", "checkpoint", "resumed",
                "refill", "reuse", "makeup", "third", "loop", "dose", "fourth").contains(stage)) {
                check(index == STAGES.size(), "incomplete run");
                recycle(stage);
                level.getServer().getCommandStorage().set(SAVE, data);
            } else if (stage.equals("inspect")) {
                check(index == STAGES.size(), "incomplete run");
                inspect();
            } else if (!stage.equals("status")) {
                check(index < STAGES.size() && STAGES.get(index).equals(stage), "stage index=" + index);
                switch (stage) {
                    case "build" -> build();
                    case "feed" -> feed();
                    case "gases" -> gases();
                    case "uv" -> uv();
                    case "cool" -> cool();
                    case "iron" -> iron();
                    case "analyse" -> analyse();
                    case "load" -> load();
                    case "start" -> start();
                    case "second" -> finish(1);
                    case "result" -> finish(2);
                    default -> throw new IllegalArgumentException(stage);
                }
                data.putInt("Index", index + 1);
                data.putLong("Tick", level.getGameTime());
                level.getServer().getCommandStorage().set(SAVE, data);
            }
            status();
            say("END " + stage + " passed=1");
            return 1;
        } catch (Exception | LinkageError error) {
            say("ERROR " + stage + " " + error);
            try { status(); } catch (Exception | LinkageError e) { say("snapshot unavailable: " + e); }
            return 0;
        }
    }

    private void say(String line) { source.sendSystemMessage(Component.literal("PCB " + line)); }

    private static void check(boolean ok, String label) {
        if (!ok) throw new IllegalStateException(label);
    }

    private void build() {
        var old = new BlockPos(4, -60, 3);
        boolean oldLoaded = level.isLoaded(old);
        // Дожидаемся только чанков, запрошенных сценарием через forceload. Не создаём новых билетов.
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 1; z++) {
            if (level.getForcedChunks().contains(net.minecraft.world.level.ChunkPos.asLong(x, z)))
                level.getChunk(x, z);
        }
        say("site y=" + M2.getY() + " oldLoaded=" + oldLoaded
            + " oldState=" + (level.isLoaded(old) ? level.getBlockState(old) : "unloaded"));
        // Включаем место для баков четвёртой партии. Не расчищаем постройки и рельеф.
        for (BlockPos p : BlockPos.betweenClosed(M2.offset(-3, -3, -6), AIR.offset(1, 2, 4))) {
            if (!level.isLoaded(p)) throw new IllegalStateException("unloaded " + p);
            if (!level.isEmptyBlock(p)) throw new IllegalStateException("occupied " + p + " " + level.getBlockState(p));
        }
        data.putInt("RigY", M2.getY());
        check(DestroyExtrasTest.buildIndustrial(level, M2, SOUTH), "M2 formation");
        form(UV, Reactors.UV);
        form(BASIC, Reactors.BASIC);
        for (var p : List.of(H, CL, FE)) level.setBlockAndUpdate(p, DestroyExtras.FLUID_INTERFACE_BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(BATH, DestroyExtras.ETCHING_BATH_BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(AIR, AirCollector.BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(AIR.above(), Blocks.STONE.defaultBlockState());
        for (var p : List.of(WATER_TANK, WASTE)) level.setBlockAndUpdate(p, AllBlocks.FLUID_TANK.getDefaultState());
        for (var p : List.of(m2Power(), UV.north().above(), BASIC.north().above(), H, CL, FE, AIR)) {
            var battery = p.north(3);
            level.setBlockAndUpdate(battery, CEEBlocks.CREATIVE_BATTERY.getDefaultState());
            for (var node : List.of(battery, p)) {
                var state = level.getBlockState(node);
                if (state.getBlock() instanceof ElectricalDeviceBlock<?> block) block.ensureNodesExist(level, node, state);
            }
            for (int i = 0; i < 2; i++) InfrastructureSavedData.load(level).connect(
                new InWorldNode(i, battery), new InWorldNode(i, p), CEEWireTypes.COPPER.get());
        }
    }

    private void form(BlockPos cell, ReactorMultiblock template) {
        for (var part : template.getStructure(level))
            level.setBlockAndUpdate(cell.offset(part.pos().subtract(ReactorMultiblock.CELL)), part.state());
        check(template.createStructure(level, cell, SOUTH, null), "reactor formation " + cell);
    }

    private BlockPos m2Power() { return ElectrolyzerRig.power(M2, SOUTH); }

    private void power(BlockPos pos, int volts) {
        var devices = DevicesSavedData.load(level);
        var battery = Objects.requireNonNull(devices.getDevice(pos.north(3), CreativeBatteryDevice.class), "battery " + pos);
        battery.voltage = volts;
        battery.acFrequency = 0;
        devices.setDirty();
    }

    private void feed() {
        power(m2Power(), 300);
        for (var p : List.of(UV, BASIC)) power(p.north().above(), 240);
        for (var p : List.of(H, CL, FE, AIR)) power(p, 120);
        insert(M2, 0, new ItemStack(DestroyExtras.MEMBRANE_ITEM.get()));
        fill(port(ElectrolyzerRig.input(M2, SOUTH), EAST), new FluidStack(TFCFluids.SALT_WATER.getSource(), 1000));
        say("M2 salt_water=1000 membrane=1 volts=300 reactors=240 analysers=120");
    }

    private void checkM2(int gasAmount) {
        var machine = ElectrolyzerRig.state(level, M2);
        var recipe = (MembraneElectrolysisRecipe) level.getRecipeManager()
            .byKey(DestroyExtras.rl("electrolysis/salt_water")).orElseThrow().value();
        var products = recipe.products();
        check(machine.batches == 1 && machine.input.isEmpty() && machine.mixture.isEmpty()
            && machine.remainingMembraneOperations() == 63, "M2 batch");
        check(products.length == 3 && products[0].getAmount() == 250 && products[1].getAmount() == 250
            && products[2].getAmount() == 500 && FluidStack.matches(machine.catholyte.getFluid(), products[2])
            && FluidStack.matches(machine.cathodeGas.getFluid(), products[0].copyWithAmount(gasAmount))
            && FluidStack.matches(machine.anodeGas.getFluid(), products[1].copyWithAmount(gasAmount)), "M2 mass balance");
    }

    private void gases() {
        var collector = (AirCollectorEntity) level.getBlockEntity(AIR);
        check(collector.status() == AirCollectorEntity.Status.NO_AIR && collector.progress() == 0
            && collector.nitrogen().isEmpty() && collector.oxygen().isEmpty(), "obstructed intake");
        level.removeBlock(AIR.above(), false);
        say("obstructed=1 gas=0 intakeOpened=1");
        checkM2(250);
        for (int x : new int[]{0, 2}) {
            var gas = move(port(ElectrolyzerRig.world(M2, SOUTH, x, 2, 1), UP), port(x == 0 ? H : CL, WEST), 50);
            check(DestroyFluids.isMixture(gas), "M2 raw gas");
            sample(x == 0 ? "H2" : "Cl2", gas);
        }
        checkM2(200);
    }

    private void uv() {
        var left = port(UV.west(), WEST);
        var right = port(UV.east(), EAST);
        check(left.fill(port(CL, EAST).getFluidInTank(0), SIMULATE) == 0
            && right.fill(port(H, EAST).getFluidInTank(0), SIMULATE) == 0
            && left.fill(new FluidStack(ProcessGas.HYDROGEN.fluid(), 50), SIMULATE) == 0
            && amount(left) == 0 && amount(right) == 0, "UV accepted wrong gas or missing composition");
        say("reversedGas=rejected missingComponents=rejected");
        identified(H, "H2", ProcessGas.HYDROGEN.fluid(), port(UV.west(), WEST));
        identified(CL, "Cl2", ProcessGas.CHLORINE.fluid(), port(UV.east(), EAST));
        check(items(UV).getStackInSlot(1).isEmpty(), "UV cooler preinstalled");
    }

    private void cool() {
        check(level.getGameTime() - data.getLong("Tick") >= 20, "UV negative observation too short");
        String before = reactor(UV).summary();
        say("UV without cooler " + before);
        check(before.contains("status=cooler ") && before.contains("progress=0 ")
            && output(UV).drain(1, SIMULATE).isEmpty() && port(UV.west(), WEST).getFluidInTank(0).getAmount() == 50
            && port(UV.east(), EAST).getFluidInTank(0).getAmount() == 50, "UV ran without cooler");
        var cooler = new ItemStack(Reactors.COOLER.get());
        check(!cooler.isEmpty() && !items(UV).insertItem(2, cooler.copy(), true).isEmpty(), "pressure slot accepted cooler");
        insert(UV, 1, cooler);
        check(items(UV).extractItem(1, 1, true).isEmpty(), "hopper took module");
        insert(UV, 2, new ItemStack(Reactors.VACUUM.get()));
    }

    private void iron() {
        var iron = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("destroy_extras:iron_dust")), 2);
        check(!iron.isEmpty() && iron.is(TagKey.create(Registries.ITEM, ResourceLocation.parse("c:dusts/iron"))),
            "destroy_extras:iron_dust absent from c:dusts/iron");
        var acid = move(output(UV), port(BASIC.west(), WEST), 100);
        check(ProcessGas.HYDROGEN_CHLORIDE.named(acid) && ProcessGas.HYDROGEN_CHLORIDE.matches(acid)
            && Math.abs(moles(acid, HYDROCHLORIC_ACID) - 100) < .01, "UV product");
        say("acid=" + describe(acid) + " HCl=" + moles(acid, HYDROCHLORIC_ACID));
        emptyReactor(UV);
        check(port(BASIC.east(), EAST).fill(sample("H2"), SIMULATE) == 0, "HCl paired with hydrogen");
        fill(port(BASIC.east(), EAST), new FluidStack(Fluids.WATER, 400));
        insert(BASIC, 0, iron);
        say("iron=2xdestroy_extras:iron_dust tag=c:dusts/iron water=400");
    }

    private void analyse() {
        var gas = port(BASIC.above(), UP).drain(Integer.MAX_VALUE, SIMULATE);
        check(ProcessGas.HYDROGEN.named(gas) && ProcessGas.HYDROGEN.matches(gas)
            && gas.getAmount() == 27 && Math.abs(moles(gas, HYDROGEN) - 27) <= 0.1, "side gas " + describe(gas));
        sample("Byproduct", gas);
        say("side H2=" + moles(gas, HYDROGEN));
        var liquid = move(output(BASIC), port(FE, WEST), 500);
        check(DestroyFluids.isMixture(liquid) && Math.abs(moles(liquid, IRON_III) - 18) < .01
            && Math.abs(moles(liquid, PROTON) - 46) < .01 && Math.abs(moles(liquid, CHLORIDE) - 100) < .01
            && moles(liquid, HYDROGEN) == 0 && moles(liquid, IRON_II) == 0 && moles(liquid, COPPER_II) == 0, "basic reactor etchant");
        sample("Fe", liquid);
        say("raw " + chemistry(liquid));
        emptyReactor(BASIC);
    }

    private void load() {
        var named = identified(FE, "Fe", IdentifiedFluids.ETCHANT.get(), port(BATH, WEST));
        sample("Etchant", named);
        var recipe = (EtchingRecipe) level.getRecipeManager().byKey(DestroyExtras.rl("etching/l1_board")).orElseThrow().value();
        check(recipe.getProcessingDuration() == 400 && recipe.input().amount() == 250 && recipe.copperMoles() == 3
            && recipe.acceptsFluid(named) && recipe.validItems(new ItemStack(PcbItems.L1_BOARD_BLANK.get()), mask(4))
            && !recipe.validMask(new ItemStack(PcbItems.L1_MASK.get())), "L1 recipe / empty mask");
        check(!ItemStack.matches(mask(4), mask(10)), "duplicate mask");
        // Отдельная помеха в выходном баке, полностью откачивается до начала травления.
        fill(bath().spent, new FluidStack(Fluids.WATER, 3900));
        blanks(0, 4);
        say("recipe=destroy_extras:etching/l1_board ticks=400 emptyMask=rejected blocker=3900");
    }

    private void start() {
        var b = bath();
        check(b.status() == EtchingStatus.BLOCKED_OUTPUT && b.progress == 0 && b.batches == 0
            && FluidStack.matches(b.input.getFluid(), sample("Etchant"))
            && ItemStack.matches(items(BATH).getStackInSlot(0), new ItemStack(PcbItems.L1_BOARD_BLANK.get()))
            && ItemStack.matches(items(BATH).getStackInSlot(1), mask(4)), "blocked output consumed inputs");
        check(move(port(BATH, WEST), port(WATER_TANK, WEST), 3900).is(Fluids.WATER)
            && b.spent.isEmpty() && FluidStack.matches(b.input.getFluid(), sample("Etchant")), "blocker recovery");
        say("blocked=1 consumed=0 recoveredWater=3900");
        var pump = BATH.below(2);
        level.setBlockAndUpdate(BATH.below(), AllBlocks.FLUID_PIPE.getDefaultState());
        level.setBlockAndUpdate(pump, AllBlocks.MECHANICAL_PUMP.getDefaultState().setValue(BlockStateProperties.FACING, DOWN));
        level.setBlockAndUpdate(pump.east(), AllBlocks.COGWHEEL.getDefaultState().setValue(BlockStateProperties.AXIS, Axis.Y));
        level.setBlockAndUpdate(pump.east().above(), AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, DOWN));
        ((CreativeMotorBlockEntity) level.getBlockEntity(pump.east().above())).generatedSpeed.setValue(128);
    }

    private void finish(int n) {
        var b = bath();
        var inventory = items(BATH);
        check(b.batches == n && b.progress == 0 && DestroyExtras.rl("etching/l1_board").equals(b.recipeId())
            && inventory.getStackInSlot(1).isEmpty() && inventory.getStackInSlot(2).isEmpty(), "L1 batch " + n);
        board(0, 4);
        if (n == 2) board(3, 10);
        var fresh = sample("Etchant").copyWithAmount(250);
        var tank = port(WASTE, WEST);
        var pump = (PumpBlockEntity) level.getBlockEntity(BATH.below(2));
        var waste = tank.getFluidInTank(0).copy();
        say("pump=" + pump.getSpeed() + " rpm tank=" + describe(waste) + " internal=" + describe(b.spent.getFluid()));
        check(Math.abs(pump.getSpeed()) == 128 && b.spent.isEmpty() && waste.getAmount() == n * 250, "Create waste transfer");
        if (n == 1) sample("FirstSpent", waste);
        else check(FluidStack.matches(waste, sample("FirstSpent").copyWithAmount(500)), "spent composition drift");
        var spent = waste.copyWithAmount(250);
        say("batch=" + n + " fresh " + chemistry(fresh) + " spent " + chemistry(spent));
        check(spent.getAmount() == 250 && DestroyFluids.isMixture(spent)
            && Math.abs(moles(fresh, IRON_III) - moles(spent, IRON_III) - 6) < .001
            && Math.abs(moles(spent, IRON_II) - moles(fresh, IRON_II) - 6) < .001
            && Math.abs(moles(spent, COPPER_II) - moles(fresh, COPPER_II) - 3) < .001
            && Math.abs(moles(fresh, PROTON) - moles(spent, PROTON)) < .001
            && Math.abs(moles(fresh, WATER) - moles(spent, WATER)) < .001
            && Math.abs(moles(fresh, CHLORIDE) - moles(spent, CHLORIDE)) < .001
            && Math.abs(temperature(fresh) - temperature(spent)) < .001, "spent chemistry");
        check(FluidStack.matches(b.input.getFluid(), n == 1 ? fresh : FluidStack.EMPTY), "bath balance");
        var drain = port(BATH, DOWN);
        check(drain.drain(250, EXECUTE).isEmpty() && drain.drain(fresh, SIMULATE).isEmpty()
            && drain.fill(fresh, SIMULATE) == 250, "waste outlet exposed raw fluid");
        if (n == 1) {
            var collector = (AirCollectorEntity) level.getBlockEntity(AIR);
            var nitrogen = port(AIR, WEST);
            var oxygen = port(AIR, EAST);
            var air = petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid.airMixture(293);
            check(collector.status() == AirCollectorEntity.Status.NITROGEN_FULL && collector.progress() == 0
                && amount(nitrogen) == 3905 && amount(oxygen) == 1095
                && FluidStack.matches(nitrogen.drain(781, SIMULATE), ProcessGas.NITROGEN.fromAir(air))
                && FluidStack.matches(oxygen.drain(219, SIMULATE), ProcessGas.OXYGEN.fromAir(air))
                && Math.abs(moles(collector.nitrogen(), NITROGEN) - 5000 * air.getConcentrationOf(NITROGEN)) < .001
                && Math.abs(moles(collector.oxygen(), OXYGEN) - 5000 * air.getConcentrationOf(OXYGEN)) < .001, "air balance");
            say("air=5000 nitrogen=3905 oxygen=1095 blocked=1");
            blanks(3, 10);
            return;
        }
        checkM2(200);
        emptyReactor(BASIC);
        emptyReactor(UV);
        for (var p : List.of(H, CL, FE)) {
            check(port(p, WEST).getFluidInTank(0).isEmpty() && port(p, EAST).getFluidInTank(0).isEmpty(), "analyser residue " + p);
        }
        check(FluidStack.matches(port(BASIC.above(), UP).drain(Integer.MAX_VALUE, SIMULATE), sample("Byproduct"))
            && FluidStack.matches(port(WATER_TANK, WEST).getFluidInTank(0), new FluidStack(Fluids.WATER, 3900))
            && ItemStack.matches(items(UV).getStackInSlot(1), new ItemStack(Reactors.COOLER.get())), "lost gas, blocker or module");
        say("boards=2 masksUsed=2 recoveredWater=3900 sideH2=27 waste " + chemistry(tank.getFluidInTank(0)));
    }

    private void gas() {
        check(!data.contains("AirFeed"), "gas already tested");
        var collector = (AirCollectorEntity) level.getBlockEntity(AIR);
        var nitrogen = collector.nitrogen();
        check(nitrogen.getAmount() == 3905 && collector.oxygen().getAmount() == 1095, "blocked collector changed");
        var n2 = port(BASIC.west(), WEST);
        var h2 = port(BASIC.east(), EAST);
        var raw = IdentifiedFluids.asMixture(nitrogen);
        var cold = raw.copy();
        var tag = cold.get(DestroyDataComponents.MIXTURE).copy();
        tag.putFloat("Temperature", 1F);
        cold.set(DestroyDataComponents.MIXTURE, tag);
        var contaminated = LegacyMixture.readNBT(raw.get(DestroyDataComponents.MIXTURE).copy()).addMolecule(OXYGEN, .01F);
        var mix = petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid.of(300, contaminated);
        check(!IdentifiedFluids.recognises(cold) && !IdentifiedFluids.recognises(mix)
            && FluidStack.matches(mix, IdentifiedFluids.identify(mix))
            && n2.fill(ProcessGas.convert(mix, ProcessGas.NITROGEN.fluid()), SIMULATE) == 0
            && n2.fill(ProcessGas.convert(sample("Cl2"), ProcessGas.NITROGEN.fluid()), SIMULATE) == 0, "gas identity");
        var actual = move(port(AIR, WEST), n2, 300);
        sample("AirFeed", actual);
        check(h2.fill(new FluidStack(Fluids.WATER, 400), SIMULATE) == 0, "water with nitrogen");
        move(port(ElectrolyzerRig.world(M2, SOUTH, 0, 2, 1), UP), h2, 30);
        insert(BASIC, 0, new ItemStack(BuiltInRegistries.ITEM.get(DestroyExtras.rl("iron_dust"))));
        insert(BASIC, 1, new ItemStack(Reactors.HEATER.get()));
        insert(BASIC, 2, new ItemStack(Reactors.COMPRESSOR.get()));
        check(level.isEmptyBlock(AIR.south(3)), "return tank occupied");
        level.setBlockAndUpdate(AIR.south(3), AllBlocks.FLUID_TANK.getDefaultState());
        var returnTank = port(AIR.south(3), WEST);
        var returned = move(port(BASIC.above(), UP), returnTank, 27);
        check(FluidStack.matches(returned, sample("Byproduct")), "blocked return changed");
        sample("Returned", returned);
        say("cold=rejected contamination=retained falseLabel=rejected recoveredH2=" + describe(returned));
    }

    private void ammonia() {
        var f = output(BASIC).drain(1000, SIMULATE);
        var machine = reactor(BASIC).summary();
        double nh3 = moles(f, AMMONIA);
        say("ammonia=" + nh3 + " N2=" + moles(f, NITROGEN) + " H2=" + moles(f, HYDROGEN));
        check(f.getAmount() == 330 && nh3 > 0 && Math.abs(2*moles(f, NITROGEN) + nh3 - 2*moles(sample("AirFeed"), NITROGEN)) < .001
            && Math.abs(moles(f, HYDROGEN) + 1.5*nh3 - 30) < .001 && machine.contains("batches=2 ")
            && machine.contains("iron=1 temp=650 volumePct=50") && temperature(f) == 650, "ammonia balance");
    }

    /** После штатной загрузки и до дальнейших экспериментов с продуктами. */

    private void recycle(String step) {
        var p = (tfc.destroy.extras.metallurgy.MetallurgicalProcessorBlockEntity) level.getBlockEntity(PROCESSOR);
        var waste = port(WASTE, WEST);
        var feed = port(PROCESSOR, WEST);
        var gas = port(PROCESSOR, NORTH);
        var main = port(PROCESSOR, EAST);
        var side = port(PROCESSOR, SOUTH);
        var water = port(WATER_TANK, WEST);
        var inlet = port(BATH, WEST);
        var expected = sample("FirstSpent").copyWithAmount(250);
        var loop = new EtchantLoop(level, BATH, PROCESSOR);
        var anode = port(ElectrolyzerRig.world(M2, SOUTH, 2, 2, 1), UP);
        switch (step) {
            case "supply" -> {
                M13Test.power(level, PROCESSOR.east(2), 600);
                check(!data.contains("Supply") && amount(anode) == 200 && amount(port(CL, EAST)) == 0
                    && amount(port(CL, WEST)) == 0, "source before analysis");
                var actual = move(anode, port(CL, WEST), 50);
                check(amount(anode) == 150 && FluidStack.matches(actual, sample("Cl2")), "M2 chlorine withdrawal");
                data.putBoolean("Supply", true);
                say("supply M2=200 withdrawn=50 left=150 transfer=port");
            }
            case "charge" -> {
                check(data.getBoolean("Supply") && amount(gas) == 0, "unexpected gas");
                loop.supply();
                var actual = identified(CL, "Cl2", ProcessGas.CHLORINE.fluid(), port(loop.chlorine(), WEST));
                sample("NamedCl2", actual);
                say("charge analyser=0 tank=50 transfer=port");
            }
            case "recover" -> {
                check(amount(waste) == 500 && p.batches == 0, "initial stock");
                check(FluidStack.matches(move(waste, feed, 250), expected), "actual waste");
                check(amount(port(loop.chlorine(), WEST)) == 0 && amount(anode) == 150
                    && FluidStack.matches(gas.getFluidInTank(0), sample("NamedCl2")), "chlorine pump");
                say("chargeDelivered tank=0 gas=50 transfer=pump");
                fill(main, new FluidStack(Fluids.WATER, 8000));
                fill(side, new FluidStack(Fluids.WATER, 8000));
            }
            case "releaseMain", "releaseSide" -> {
                check(p.status() == tfc.destroy.extras.metallurgy.MetallurgyStatus.BLOCKED_OUTPUT
                    && p.progress == 0 && p.batches == 0 && amount(gas) == 50 && amount(waste) == 250
                    && FluidStack.matches(feed.getFluidInTank(0), expected)
                    && amount(main) == (step.equals("releaseMain") ? 8000 : 0) && amount(side) == 8000, "blocked");
                var blocker = (step.equals("releaseMain") ? main : side).drain(8000, EXECUTE);
                check(blocker.getAmount() == 8000 && blocker.is(Fluids.WATER), "blocker");
            }
            case "checkpoint", "resumed" -> {
                check(p.progress > 0 && p.progress < 300 && p.batches == 0 && amount(gas) == 50
                    && amount(main) == 0 && amount(side) == 0 && amount(waste) == 250
                    && FluidStack.matches(feed.getFluidInTank(0), expected)
                    && DestroyExtras.rl("metallurgy/regenerate_etchant_l1").equals(p.recipeId()), "running batch");
                if (step.equals("checkpoint")) {
                    data.putInt("RegProgress", p.progress);
                    data.putLong("RegTick", level.getGameTime());
                } else {
                    int saved = data.getInt("RegProgress");
                    long elapsed = level.getGameTime() - data.getLong("RegTick");
                    check(saved > 0 && elapsed >= 0 && elapsed < saved && p.progress >= saved
                        && p.progress <= saved + elapsed + 1, "lost progress");
                    say("saved=" + saved + " loaded=" + p.progress + " elapsed=" + elapsed);
                }
            }
            case "refill", "reuse" -> {
                int n = step.equals("refill") ? 1 : 2;
                var liquid = main.getFluidInTank(0).copy();
                var residue = side.getFluidInTank(0).copy();
                check(p.batches == n && amount(gas) == 50 - 3*n && amount(feed) == 0 && amount(waste) == 500 - 250*n
                    && amount(main) == 200*n && amount(side) == 50*n && moles(liquid, COPPER_II) == 0
                    && moles(residue, IRON_II) == 0 && moles(residue, IRON_III) == 0
                    && Math.abs(moles(residue, COPPER_II) - 3*n) < .001 && Math.abs(moles(residue, CHLORIDE) - 6*n) < .001
                    && Math.abs(moles(liquid, IRON_III) - 9*n) < .001 && moles(liquid, IRON_II) == 0
                    && Math.abs(moles(liquid, CHLORIDE) - 50*n) < .001 && Math.abs(moles(liquid, PROTON) - 23*n) < .001
                    && Math.abs(moles(residue, WATER) + moles(liquid, WATER) - n*moles(expected, WATER)) < .005, "recovery balance");
                say("return " + chemistry(liquid) + " side " + chemistry(residue));
                if (n == 1) move(waste, feed, 250);
                else {
                    move(main, inlet, 200);
                    blanks(4, 7);
                }
            }
            case "makeup" -> {
                check(bath().batches == 2 && bath().progress == 0 && amount(inlet) == 200 && amount(water) == 3900,
                    "no free top up");
                check(move(water, inlet, 50).is(Fluids.WATER), "water supply");
                var fresh = bath().input.getFluid();
                check(fresh.getAmount() == 250 && Math.abs(moles(fresh, IRON_III) - 9) < .001
                    && Math.abs(moles(fresh, WATER) - moles(main.getFluidInTank(0), WATER)
                    - 50*LegacyMixture.pure(WATER).getConcentrationOf(WATER)) < .005, "top up chemistry");
                say("makeup=50 " + chemistry(fresh));
            }
            case "third" -> {
                board(0, 4);
                board(3, 10);
                board(4, 7);
                var spent = waste.getFluidInTank(0);
                check(bath().batches == 3 && bath().progress == 0 && items(BATH).getStackInSlot(1).isEmpty()
                    && amount(inlet) == 0 && amount(water) == 3850 && amount(waste) == 250
                    && p.batches == 2 && amount(gas) == 44 && amount(main) == 200 && amount(side) == 100
                    && Math.abs(moles(spent, IRON_III)-3) < .001 && Math.abs(moles(spent, IRON_II)-6) < .001
                    && Math.abs(moles(spent, COPPER_II)-3) < .001, "third board");
                say("boards=3 makeup=50 chlorineUsed=6 storedReturn=200 side=100 waste " + chemistry(spent));
            }
            case "loop" -> {
                check(bath().batches == 3 && p.batches == 2 && amount(waste) == 250 && amount(feed) == 0
                    && amount(main) == 200 && amount(side) == 100 && amount(inlet) == 0 && amount(water) == 3850
                    && amount(gas) == 44, "loop stock");
                sample("LoopWaste", waste.getFluidInTank(0));
                loop.assemble();
                // Изолируем предыдущие продукты и отмеряем воду до включения линии.
                sample("Reserve", move(main, port(loop.reserve(), WEST), 200));
                sample("Copper", move(side, port(loop.copper(), WEST), 100));
                check(move(water, port(loop.dose(), WEST), 50).is(Fluids.WATER), "metered water");
                blanks(5, 12);
                say("loop start waste=250 reserve=200 copper=100 water=3800 dose=50 gas=44");
            }
            case "dose" -> {
                var old = sample("LoopWaste");
                var fresh = bath().input.getFluid();
                var copper = port(loop.newCopper(), WEST).getFluidInTank(0);
                say("loop return " + chemistry(fresh) + " side " + chemistry(copper));
                check(p.batches == 3 && bath().batches == 3 && bath().progress == 0 && amount(gas) == 41
                    && amount(feed) == 0 && amount(waste) == 0 && amount(main) == 0 && amount(side) == 0
                    && fresh.getAmount() == 200 && copper.getAmount() == 50 && amount(port(loop.dose(), WEST)) == 50
                    && Math.abs(moles(fresh, IRON_III) - 9) < .001 && moles(fresh, COPPER_II) == 0
                    && moles(fresh, IRON_II) == 0 && moles(copper, IRON_II) == 0 && moles(copper, IRON_III) == 0
                    && Math.abs(moles(copper, COPPER_II) - moles(old, COPPER_II)) < .001
                    && Math.abs(moles(copper, WATER) + moles(fresh, WATER) - moles(old, WATER)) < .005
                    && Math.abs(moles(copper, CHLORIDE) + moles(fresh, CHLORIDE) - moles(old, CHLORIDE) - 6) < .001,
                    "loop M13 balance");
                sample("LoopReturn", fresh);
                loop.connectWater();
            }
            case "fourth" -> {
                loop.verifyDrives();
                board(0, 4);
                board(3, 10);
                board(4, 7);
                board(5, 12);
                var spent = waste.getFluidInTank(0);
                check(bath().batches == 4 && bath().progress == 0 && bath().spent.isEmpty() && amount(inlet) == 0
                    && items(BATH).getStackInSlot(1).isEmpty() && amount(water) == 3800 && amount(port(loop.dose(), WEST)) == 0
                    && amount(anode) == 150 && p.batches == 3 && amount(feed) + amount(main) + amount(side) == 0
                    && FluidStack.matches(gas.getFluidInTank(0), sample("NamedCl2").copyWithAmount(41))
                    && FluidStack.matches(port(loop.reserve(), WEST).getFluidInTank(0), sample("Reserve"))
                    && FluidStack.matches(port(loop.copper(), WEST).getFluidInTank(0), sample("Copper"))
                    && amount(port(loop.newCopper(), WEST)) == 50 && spent.getAmount() == 250
                    && Math.abs(moles(spent, IRON_III) - 3) < .001 && Math.abs(moles(spent, IRON_II) - 6) < .001
                    && Math.abs(moles(spent, COPPER_II) - 3) < .001
                    && Math.abs(moles(spent, WATER) - moles(sample("LoopReturn"), WATER)
                    - 50*LegacyMixture.pure(WATER).getConcentrationOf(WATER)) < .005, "loop fourth balance");
                say("boards=4 reserve=200 copper=100+50 water=3800 dose=0 anode=150 chlorineUsed=9 waste " + chemistry(spent));
            }
            default -> throw new IllegalArgumentException(step);
        }
        say("recycle=" + step + " batches=" + p.batches + " progress=" + p.progress + " gas=" + amount(gas));
    }

    // Отдельный одноразовый мир. По 15 комплектаций для каждого поворота IE.
    private void mounts(boolean loaded) {
        var reg = level.registryAccess();
        int count = 0;
        for (var face : List.of(SOUTH, EAST, NORTH, WEST)) {
            var rotation = new MultiblockOrientation(face.getOpposite(), false);
            for (var template : List.of(Reactors.BASIC, Reactors.UV)) {
                boolean uv = template == Reactors.UV;
                for (String thermal : List.of("none", "heater", "cooler")) {
                    if (uv && thermal.equals("heater")) continue;
                    for (String pressure : List.of("none", "vacuum", "compressor")) {
                        var cell = new BlockPos(3 + 5*(count%8), -56, 3 + 5*(count/8));
                        if (!loaded) {
                            for (var part : template.getStructure(level)) {
                                var pos = cell.offset(rotation.getAbsoluteOffset(part.pos().subtract(ReactorMultiblock.CELL)));
                                check(level.isLoaded(pos) && level.isEmptyBlock(pos), "occupied " + pos);
                                level.setBlockAndUpdate(pos, part.state());
                            }
                            check(template.createStructure(level, cell, face, null), "form " + cell);
                        }
                        var orientation = level.getBlockState(cell).getValue(blusunrize.immersiveengineering.api.IEProperties.FACING_HORIZONTAL);
                        check(orientation == face.getOpposite(), "orientation " + orientation + " front " + face);
                        var handler = level.getCapability(Capabilities.ItemHandler.BLOCK, cell, face);
                        check(handler != null, "controller " + cell);
                        var state = reactor(cell);
                        var blank = new CompoundTag();
                        state.writeSyncNBT(blank, reg);
                        if (!loaded) {
                            check(!handler.insertItem(1, new ItemStack(Reactors.VACUUM.get()), false).isEmpty()
                                && !handler.insertItem(2, new ItemStack(Reactors.COOLER.get()), false).isEmpty()
                                && (!uv || !handler.insertItem(1, new ItemStack(Reactors.HEATER.get()), false).isEmpty()),
                                "foreign module");
                            for (int slot : List.of(1, 2)) {
                                String name = slot == 1 ? thermal : pressure;
                                if (name.equals("none")) continue;
                                var stack = new ItemStack(BuiltInRegistries.ITEM.get(DestroyExtras.rl("reactor_" + name)));
                                check(handler.insertItem(slot, stack.copy(), true).isEmpty()
                                    && handler.getStackInSlot(slot).isEmpty()
                                    && handler.insertItem(slot, stack.copy(), false).isEmpty()
                                    && !handler.insertItem(slot, stack.copy(), false).isEmpty(), "socket " + slot);
                            }
                        }
                        var packet = new CompoundTag();
                        state.writeSyncNBT(packet, reg);
                        check(packet.size() == 2, "unexpected payload");
                        state.readSyncNBT(packet, reg);
                        int visible = 0;
                        for (int slot : List.of(1, 2)) {
                            String expected = slot == 1 ? thermal : pressure;
                            var displayed = slot == 1 ? state.thermalDisplay() : state.pressureDisplay();
                            check(ItemStack.matches(handler.getStackInSlot(slot), displayed)
                                && (expected.equals("none") ? displayed.isEmpty() :
                                    displayed.is(BuiltInRegistries.ITEM.get(DestroyExtras.rl("reactor_" + expected)))),
                                "sync " + cell + " " + slot);
                            if (!displayed.isEmpty()) visible++;
                        }
                        if (!loaded) {
                            state.readSyncNBT(blank, reg);
                            check(state.thermalDisplay().isEmpty() && state.pressureDisplay().isEmpty(), "stale module");
                        }
                        say("mount " + face + " " + (uv ? "uv" : "basic") + " " + thermal + " " + pressure + " "
                            + visible + " " + state.summary().split(" temp=")[1].replace("volumePct=", ""));
                        count++;
                    }
                }
            }
        }
        check(count == 60, "mount count");
    }

    private void inspect() {
        checkM2(200);
        board(0, 4);
        board(3, 10);
        var waste = port(WASTE, WEST).drain(500, SIMULATE);
        check(FluidStack.matches(waste, sample("FirstSpent").copyWithAmount(500))
            && FluidStack.matches(port(BASIC.above(), UP).drain(27, SIMULATE), sample("Byproduct"))
            && bath().spent.isEmpty() && bath().input.isEmpty(), "stored products");
        var recipe = (MetallurgyRecipe) level.getRecipeManager()
            .byKey(DestroyExtras.rl("metallurgy/regenerate_etchant")).orElseThrow().value();
        var feed = recipe.getFluidIngredients().get(0);
        var chlorine = recipe.getFluidIngredients().get(1);
        var control = new LegacyMixture().addMolecule(IRON_II, 6).addMolecule(CHLORIDE, 12).addMolecule(WATER, 20);
        var positive = petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid.of(250, control);
        var spent = waste.copyWithAmount(250);
        say("regeneration spent=" + feed.test(spent) + " control=" + feed.test(positive)
            + " chlorine=" + chlorine.test(sample("Cl2")) + " FeII=" + moles(spent, IRON_II) / 250);
        check(!feed.test(spent) && feed.test(positive) && chlorine.test(sample("Cl2")), "regeneration acceptance");
        check(!IdentifiedFluids.recognises(spent), "spent restored by identification");

        for (var id : List.of("air_collector","reactor_controller","uv_reactor_controller",
                "reactor_vacuum","reactor_compressor","reactor_heater","reactor_cooler"))
            check(level.getRecipeManager().byKey(DestroyExtras.rl(id)).isPresent(), "missing " + id);
        int row = 0;
        for (var template : List.of(Reactors.BASIC, Reactors.UV)) {
            int n = 0;
            for (var face : List.of(SOUTH, EAST, NORTH, WEST)) {
                var cell = new BlockPos(5 + n++ * 10, -56, 30 + row * 8);
                var rotation = new MultiblockOrientation(face.getOpposite(), false);
                var parts = template.getStructure(level);
                check(parts.size() == 12, "part count");
                for (var part : parts) {
                    var pos = cell.offset(rotation.getAbsoluteOffset(part.pos().subtract(ReactorMultiblock.CELL)));
                    check(level.isLoaded(pos) && level.isEmptyBlock(pos), "occupied " + pos);
                    level.setBlockAndUpdate(pos, part.state());
                }
                check(template.createStructure(level, cell, face, null), "rotation " + face);
                var left = ElectrolyzerRig.worldSide(face, WEST);
                var right = left.getOpposite();
                var rear = cell.relative(face.getOpposite());
                check(port(cell.relative(left), left).fill(sample(template == Reactors.UV ? "H2" : "Cl2"), SIMULATE)
                    == (template == Reactors.UV ? 50 : 0), "left " + face);
                check(port(cell.relative(right), right).fill(sample(template == Reactors.UV ? "Cl2" : "H2"), SIMULATE) == 50,
                    "right " + face);
                check(port(rear, face.getOpposite()).fill(sample("Cl2"), SIMULATE) == 0
                    && (level.getCapability(Capabilities.FluidHandler.BLOCK, cell.above(), UP) != null)
                        == (template == Reactors.BASIC), "outputs " + face);
                var terminal = level.getBlockState(rear.above());
                check(terminal.getBlock() instanceof ElectricalDeviceBlock<?> block
                    && block.getNodePositions(level, rear.above(), terminal).size() == 2, "terminals " + face);
                var handler = level.getCapability(Capabilities.ItemHandler.BLOCK, cell, face);
                check(handler != null && handler.insertItem(1, new ItemStack(Reactors.COOLER.get()), false).isEmpty(),
                    "module " + face);
                // IE удаляет сломанную клетку. Её исходный блок и модуль должны выпасть ровно один раз.
                var broken = cell.relative(left);
                check(level.destroyBlock(broken, true) && level.isEmptyBlock(broken), "break " + face);
                var drops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(cell).inflate(3));
                check(drops.size() == 2 && drops.stream().allMatch(e -> e.getItem().getCount() == 1)
                    && drops.stream().anyMatch(e -> e.getItem().is(AllBlocks.FLUID_TANK.asItem()))
                    && drops.stream().anyMatch(e -> e.getItem().is(Reactors.COOLER.get())), "drops " + face + " " + drops);
                drops.forEach(net.minecraft.world.entity.Entity::discard);
                for (var part : parts) {
                    var pos = cell.offset(rotation.getAbsoluteOffset(part.pos().subtract(ReactorMultiblock.CELL)));
                    if (!pos.equals(broken)) check(level.getBlockState(pos).is(part.state().getBlock()),
                        "disassembly " + face + " " + pos + " found " + level.getBlockState(pos));
                }
                say("rotation=" + face + " uv=" + (template == Reactors.UV) + " formed=12 restored=11 tankDrop=1 coolerDrop=1");
            }
            row++;
        }
    }

    private static ItemStack mask(int row) {
        CompoundTag topology = PcbTopology.create(1);
        for (int x = 0; x < 16; x++) PcbTopology.set(topology, 0, 16 * row + x,
            x == 0 || x == 15 ? PcbTopology.TERMINAL : x == 4 || x == 9 ? PcbTopology.COMPONENT : PcbTopology.TRACE);
        String error = PcbTopology.validate(topology);
        check(error == null, "mask row=" + row + " " + error);
        var stack = new ItemStack(PcbItems.L1_MASK.get());
        PcbTopology.attach(stack, topology);
        return stack;
    }

    private void blanks(int slot, int row) {
        insert(BATH, slot, new ItemStack(PcbItems.L1_BOARD_BLANK.get()));
        insert(BATH, 1, mask(row));
        check(items(BATH).extractItem(slot, 1, true).isEmpty() && items(BATH).extractItem(1, 1, true).isEmpty(),
            "unprocessed input extractable");
    }

    private void board(int slot, int row) {
        var inventory = items(BATH);
        var board = inventory.extractItem(slot, 1, true);
        var topology = board.get(PcbItems.PCB_TOPOLOGY.get());
        check(board.is(PcbItems.L1_BOARD.get()) && board.getCount() == 1 && ItemStack.matches(board, inventory.getStackInSlot(slot))
            && topology != null && topology.equals(mask(row).get(PcbItems.PCB_TOPOLOGY.get()))
            && topology.getBoolean("Validated") && PcbTopology.level(topology) == 1 && PcbTopology.validate(topology) == null,
            "board topology slot=" + slot);
        say("slot=" + slot + " id=" + BuiltInRegistries.ITEM.getKey(board.getItem()) + " row=" + row
            + " validated=1 topologyHash=" + topology.hashCode());
    }

    private FluidStack identified(BlockPos analyser, String key, Fluid expected, IFluidHandler destination) {
        var original = sample(key);
        var out = port(analyser, EAST);
        var named = out.getFluidInTank(0).copy();
        check(named.is(expected) && FluidStack.matches(IdentifiedFluids.asMixture(named), original)
            && port(analyser, WEST).getFluidInTank(0).isEmpty(), "identification " + key + " " + describe(named));
        say("identified=" + describe(named) + " componentsPreserved=1");
        return move(out, destination, original.getAmount());
    }

    private void sample(String name, FluidStack fluid) {
        data.put(name, fluid.save(level.registryAccess()));
    }

    private FluidStack sample(String name) {
        var sample = FluidStack.parseOptional(level.registryAccess(), data.getCompound(name));
        check(!sample.isEmpty(), "missing sample " + name);
        return sample;
    }

    private static String describe(FluidStack f) {
        return f.isEmpty() ? "empty" : BuiltInRegistries.FLUID.getKey(f.getFluid()) + "@" + f.getAmount();
    }

    private static float temperature(FluidStack f) {
        return LegacyMixture.readNBT(f.get(DestroyDataComponents.MIXTURE).copy()).getTemperature();
    }

    private static String chemistry(FluidStack f) {
        return describe(f) + " FeIII=" + moles(f, IRON_III) + " FeII=" + moles(f, IRON_II)
            + " CuII=" + moles(f, COPPER_II) + " H+=" + moles(f, PROTON) + " Cl=" + moles(f, CHLORIDE) + " H2O=" + moles(f, WATER)
            + " K=" + temperature(f);
    }

    private IFluidHandler port(BlockPos pos, Direction dir) {
        return Objects.requireNonNull(level.getCapability(Capabilities.FluidHandler.BLOCK, pos, dir), "fluid port " + pos + dir);
    }

    private IItemHandler items(BlockPos pos) {
        return Objects.requireNonNull(level.getCapability(Capabilities.ItemHandler.BLOCK, pos, SOUTH), "item port " + pos);
    }

    private void insert(BlockPos pos, int slot, ItemStack stack) {
        var handler = items(pos);
        check(handler.getStackInSlot(slot).isEmpty() && handler.insertItem(slot, stack.copy(), true).isEmpty()
            && handler.getStackInSlot(slot).isEmpty() && handler.insertItem(slot, stack.copy(), false).isEmpty()
            && ItemStack.matches(stack, handler.getStackInSlot(slot)), "insert " + stack + " at " + pos + "/" + slot);
    }

    private static int amount(IFluidHandler handler) {
        int amount = 0;
        for (int i = 0; i < handler.getTanks(); i++) amount += handler.getFluidInTank(i).getAmount();
        return amount;
    }

    private static void fill(IFluidHandler target, FluidStack fluid) {
        int before = amount(target);
        int n = fluid.getAmount();
        check(target.fill(fluid, SIMULATE) == n && amount(target) == before && target.fill(fluid, EXECUTE) == n
            && amount(target) == before + n, "fill " + describe(fluid));
    }

    private static FluidStack move(IFluidHandler from, IFluidHandler to, int n) {
        int source = amount(from), target = amount(to);
        FluidStack probe = from.drain(n, SIMULATE).copy();
        check(probe.getAmount() == n && amount(from) == source && to.fill(probe, SIMULATE) == n
            && amount(to) == target, "transfer simulation " + describe(probe) + " expected=" + n);
        FluidStack drained = from.drain(n, EXECUTE);
        check(FluidStack.matches(probe, drained) && amount(from) == source - n, "drain " + describe(probe));
        fill(to, drained);
        return drained;
    }

    private IFluidHandler output(BlockPos cell) { return port(cell.north(), NORTH); }

    private void emptyReactor(BlockPos cell) {
        var snapshot = new CompoundTag();
        reactor(cell).writeSaveNBT(snapshot, level.registryAccess());
        check(snapshot.getInt("Batches") == 1 && snapshot.getInt("Progress") == 0
            && amount(port(cell.west(), WEST)) == 0 && amount(port(cell.east(), EAST)) == 0
            && amount(output(cell)) == 0 && items(cell).getStackInSlot(0).isEmpty(), "reactor residue " + cell);
    }

    private ReactorLogic.State reactor(BlockPos cell) {
        return (ReactorLogic.State) ((IMultiblockBE<?>) level.getBlockEntity(cell)).getHelper().getState();
    }

    private EtchingBathBlockEntity bath() { return (EtchingBathBlockEntity) level.getBlockEntity(BATH); }

    private void status() {
        say("tick=" + level.getGameTime() + " stageIndex=" + data.getInt("Index"));
        var m = ElectrolyzerRig.state(level, M2);
        say("M2 batches=" + m.batches + " progress=" + m.progress + " raw=" + m.input.getFluidAmount()
            + " mix=" + m.mixture.getFluidAmount() + " gases=" + m.cathodeGas.getFluidAmount() + "/" + m.anodeGas.getFluidAmount()
            + " catholyte=" + m.catholyte.getFluidAmount() + " membrane=" + m.remainingMembraneOperations());
        say("UV " + reactor(UV).summary());
        say("BASIC " + reactor(BASIC).summary());
        for (var p : List.of(H, CL, FE)) {
            var analyser = (tfc.destroy.extras.fluids.FluidInterfaceBlockEntity) level.getBlockEntity(p);
            say("interface x=" + p.getX() + " " + analyser.status() + " progress=" + analyser.progress()
                + " " + describe(analyser.input()) + " -> " + describe(analyser.output()));
        }
        var collector = (AirCollectorEntity) level.getBlockEntity(AIR);
        say("collector=" + collector.status() + " N2=" + describe(collector.nitrogen()) + " O2=" + describe(collector.oxygen()));
        if (level.getBlockEntity(BATH.below(2)) instanceof PumpBlockEntity pump)
            say("rpm=" + pump.getSpeed() + " pipe=" + level.getBlockState(BATH.below()) + " waste=" + describe(port(WASTE, WEST).getFluidInTank(0)));
        var b = bath();
        say("bath=" + b.status() + " recipe=" + b.recipeId() + " progress=" + b.progress + " batches=" + b.batches
            + " fresh=" + describe(b.input.getFluid()) + " spent=" + describe(b.spent.getFluid())
            + " slots=" + b.items.getStackInSlot(0) + "/" + b.items.getStackInSlot(1) + "/" + b.items.getStackInSlot(3));
    }
}
