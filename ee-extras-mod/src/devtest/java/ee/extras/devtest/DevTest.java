package ee.extras.devtest;

import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.InteractionHand;
import net.minecraft.server.level.ServerPlayer;
import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryBlock;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.content.gauge.GaugeDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.foundation.scroll_value.VoltageScrollValueBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.mojang.brigadier.CommandDispatcher;
import ee.extras.EeExtras;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * Проверка выпрямителей в настоящей симуляции EE (test-server.sh):
 *   /rectest build  — три творческие батареи переменного тока звездой (фазы 0°/120°/240°) → трёхфазный выпрямитель →
 *                     нагреватель EE и вольтметр; одна батарея (фаза и нейтраль) → однофазный выпрямитель → то же
 *   /rectest power <вольт>  — включить батареи (переменный ток, сдвиги фаз)
 *   /rectest report — показания вольтметров на выходах
 * Провода протягиваются через InfrastructureSavedData.connect — тот же путь, что у катушки провода в руках игрока.
 */
@Mod("ee_extras_devtest")
public class DevTest {
    static final BlockPos THREE = new BlockPos(0, -60, 10);
    static final BlockPos SINGLE = new BlockPos(0, -60, 20);

    public DevTest() {
        NeoForge.EVENT_BUS.addListener(DevTest::commands);
        Power.register();
    }

    /** PetTest собирается только с jar Destroy в libs/, поэтому прямой ссылки на него здесь нет */
    private static void registerPetTest(CommandDispatcher<CommandSourceStack> d) {
        try {
            Class.forName("ee.extras.devtest.PetTest").getDeclaredMethod("register", CommandDispatcher.class).invoke(null, d);
        } catch (ReflectiveOperationException e) {
            // Сборка с Destroy, а devtest без него (стенд): без /pettest, но мир грузится
            System.out.println("EETEST PetTest не собран (нужен DESTROY=1 ./libs.sh), /pettest нет: " + e);
        }
    }

    static void commands(RegisterCommandsEvent e) {
        CommandDispatcher<CommandSourceStack> d = e.getDispatcher();
        SignalTest.register(d);
        Sync.register(d);
        PcbCircuitTest.register(d);
        PcbModulesTest.register(d);
        PcbParametersTest.register(d);
        PcbContactsTest.register(d);
        PcbLatchTest.register(d);
        PcbLogicTest.register(d);
        PcbSequentialTest.register(d);
        PcbInputBranchTest.register(d);
        PcbExtraTest.register(d);
        PcbLifecycleTest.register(d);
        PcbLampsTest.register(d);
        PcbCreateTest.register(d);
        PcbTimersTest.register(d);
        PcbLightsTest.register(d);
        PcbSupplyTest.register(d);
        PcbOnboardTest.register(d);
        PcbStepUpTest.register(d);
        PcbBridgeTest.register(d);
        PcbRegulatorTest.register(d);
        PcbSensorTest.register(d);
        PcbRotationTest.register(d);
        PcbOptoTest.register(d);
        PcbConnectorTest.register(d);
        PcbRamTest.register(d);
        Wire.register(d);
        ElectronicsTest.register(d);
        PersistenceTest.register(d);
        ConverterHvTest.register(d);
        PcbMount.register(d);
        SolarTest.register(d);
        BeltMotorTest.register(d);
        ElectricPressTest.register(d);
        ElectricMachinesTest.register(d);
        MachineControlsTest.register(d);
        MeteringPumpTest.register(d);
        PcbCpuDevtest.register(d);
        PcbDefDevtest.register(d);
        PcbCpuL3Test.register(d);
        PcbL3KnobTest.register(d);
        PcbL3KeyboardTest.register(d);
        PcbL3SensorTest.register(d);
        PcbL3TimerTest.register(d);
        PcbL3DisplayTest.register(d);
        PcbL3StripTest.register(d);
        d.register(Commands.literal("pcbl3names").requires(source -> source.hasPermission(2))
                .then(Commands.literal("build-dup").executes(c -> buildDup(c.getSource()))));
        if (net.neoforged.fml.ModList.get().isLoaded("computercraft")) {
            try { Class.forName("ee.extras.devtest.ComputerCraftTest").getMethod("register", CommandDispatcher.class).invoke(null, d); } catch (ReflectiveOperationException ignored) {}
            try { Class.forName("ee.extras.devtest.PcbCcPortTest").getMethod("register", CommandDispatcher.class).invoke(null, d); } catch (ReflectiveOperationException ignored) {}
        }
        if (net.neoforged.fml.ModList.get().isLoaded("destroy")) registerPetTest(d);
        if (net.neoforged.fml.ModList.get().isLoaded("tfc")) {
            try { Class.forName("ee.extras.devtest.ThermometerTest").getMethod("register", CommandDispatcher.class).invoke(null, d); } catch (ReflectiveOperationException ignored) {}
        }
        d.register(Commands.literal("rectest")
                .then(Commands.literal("paneledges").executes(c -> PanelEdgeTest.build(c.getSource())))
                .then(Commands.literal("paneledgescheck").executes(c -> PanelEdgeTest.check(c.getSource())))
                .then(Commands.literal("cappairs").executes(c -> CapPairsTest.build(c.getSource())))
                .then(Commands.literal("cappairscheck").executes(c -> CapPairsTest.check(c.getSource())))
                .then(Commands.literal("cappairstake").executes(c -> CapPairsTest.take(c.getSource())))
                .then(Commands.literal("cappairstools").executes(c -> CapPairsTest.tools(c.getSource())))
                .then(Commands.literal("capbreakbidi").executes(c -> CapPairsTest.breakBidi(c.getSource())))
                .then(Commands.literal("cancelwire").executes(c -> WireCancelTest.run(c.getSource())))
                .then(Commands.literal("build").executes(c -> build(c.getSource())))
                .then(Commands.literal("power")
                        .then(Commands.argument("volts", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0, 1_000_000))
                                .executes(c -> power(c.getSource(),
                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "volts")))))
                .then(Commands.literal("report").executes(c -> report(c.getSource())))
                .then(Commands.literal("gen")
                        .then(Commands.argument("rpm", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 256))
                                .executes(c -> Generator.build(c.getSource(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "rpm")))))
                .then(Commands.literal("genload").executes(c -> Generator.load(c.getSource())))
                .then(Commands.literal("genshort").then(Commands.argument("heaters", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 64))
                        .executes(c -> Generator.parallel(c.getSource(), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "heaters")))))
                .then(Commands.literal("genshortwire").executes(c -> Generator.shortWire(c.getSource())))
                .then(Commands.literal("ac")
                        .then(Commands.argument("rpm", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 256))
                                .executes(c -> AcTest.build(c.getSource(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "rpm")))))
                .then(Commands.literal("acwatch")
                        .then(Commands.argument("ticks", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 2000))
                                .executes(c -> AcTest.watch(c.getSource(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "ticks")))))
                .then(Commands.literal("acrpm")
                        .then(Commands.argument("rpm", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 256))
                                .executes(c -> AcTest.rpm(c.getSource(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "rpm")))))
                .then(Commands.literal("acshort")
                        .then(Commands.argument("i", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 2))
                                .executes(c -> AcTest.shortOut(c.getSource(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "i")))))
                .then(Commands.literal("acload")
                        .then(Commands.argument("n", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 64))
                                .executes(c -> AcTest.moreLoad(c.getSource(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "n")))))
                .then(Commands.literal("acreport").executes(c -> AcTest.report(c.getSource())))
                .then(Commands.literal("small")
                        .then(Commands.argument("rpm", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 256))
                                .executes(c -> SmallLoad.build(c.getSource(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "rpm")))))
                .then(Commands.literal("smallpar").executes(c -> SmallLoad.parallel(c.getSource())))
                .then(Commands.literal("smallwatch")
                        .then(Commands.argument("ticks", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 2000))
                                .executes(c -> SmallLoad.watch(c.getSource(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "ticks")))))
                .then(Commands.literal("smallreport")
                        .then(Commands.argument("from", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0))
                                .then(Commands.argument("count", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 100))
                                        .executes(c -> SmallLoad.report(c.getSource(),
                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "from"),
                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "count"))))))
                .then(Commands.literal("genreport").executes(c -> Generator.report(c.getSource())))
                .then(Commands.literal("bidi").executes(c -> Extras.bidi(c.getSource())))
                .then(Commands.literal("bidipower")
                        .then(Commands.argument("battery", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0))
                                .then(Commands.argument("out", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0))
                                        .executes(c -> Extras.bidiPower(c.getSource(),
                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "battery"),
                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "out"))))))
                .then(Commands.literal("bidireport").executes(c -> Extras.bidiReport(c.getSource())))
                .then(Commands.literal("bidiside")
                        .then(Commands.argument("dir", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .then(Commands.argument("mode", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .executes(c -> Extras.bidiSide(c.getSource(),
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c, "dir"),
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c, "mode"))))))
                .then(Commands.literal("computerpower")
                        .then(Commands.literal("setup").executes(c -> { try { Class.forName("ee.extras.devtest.ComputerPowerTest").getMethod("setup", CommandSourceStack.class, boolean.class).invoke(null, c.getSource(), false); } catch (ReflectiveOperationException ex) { c.getSource().sendFailure(Component.literal("ComputerPowerTest not available")); } return 1; }))
                        .then(Commands.literal("advanced").executes(c -> { try { Class.forName("ee.extras.devtest.ComputerPowerTest").getMethod("setup", CommandSourceStack.class, boolean.class).invoke(null, c.getSource(), true); } catch (ReflectiveOperationException ex) { c.getSource().sendFailure(Component.literal("ComputerPowerTest not available")); } return 1; }))
                        .then(Commands.literal("script").executes(c -> { try { Class.forName("ee.extras.devtest.ComputerPowerTest").getMethod("installScript", CommandSourceStack.class).invoke(null, c.getSource()); } catch (ReflectiveOperationException ex) { c.getSource().sendFailure(Component.literal("ComputerPowerTest not available")); } return 1; }))
                        .then(Commands.literal("discharge").executes(c -> { try { Class.forName("ee.extras.devtest.ComputerPowerTest").getMethod("discharge", CommandSourceStack.class).invoke(null, c.getSource()); } catch (ReflectiveOperationException ex) { c.getSource().sendFailure(Component.literal("ComputerPowerTest not available")); } return 1; }))
                        .then(Commands.literal("battery").executes(c -> { try { Class.forName("ee.extras.devtest.ComputerPowerTest").getMethod("batteryReport", CommandSourceStack.class).invoke(null, c.getSource()); } catch (ReflectiveOperationException ex) { c.getSource().sendFailure(Component.literal("ComputerPowerTest not available")); } return 1; }))
                        .then(Commands.literal("start").executes(c -> { try { Class.forName("ee.extras.devtest.ComputerPowerTest").getMethod("start", CommandSourceStack.class).invoke(null, c.getSource()); } catch (ReflectiveOperationException ex) { c.getSource().sendFailure(Component.literal("ComputerPowerTest not available")); } return 1; }))
                        .then(Commands.literal("report").executes(c -> { try { Class.forName("ee.extras.devtest.ComputerPowerTest").getMethod("report", CommandSourceStack.class).invoke(null, c.getSource()); } catch (ReflectiveOperationException ex) { c.getSource().sendFailure(Component.literal("ComputerPowerTest not available")); } return 1; }))
                        .then(Commands.argument("volts", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0))
                                .executes(c -> { try { Class.forName("ee.extras.devtest.ComputerPowerTest").getMethod("voltage", CommandSourceStack.class, double.class).invoke(null, c.getSource(), com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "volts")); } catch (ReflectiveOperationException ex) { c.getSource().sendFailure(Component.literal("ComputerPowerTest not available")); } return 1; })))
                .then(Commands.literal("cables").executes(c -> Extras.cables(c.getSource())))
                .then(Commands.literal("cablepower")
                        .then(Commands.argument("volts", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0))
                                .executes(c -> Extras.cablePower(c.getSource(),
                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "volts")))))
                .then(Commands.literal("cablereport").executes(c -> Extras.cableReport(c.getSource())))
                .then(Commands.literal("cablecut").executes(c -> Extras.cableCut(c.getSource())))
                .then(Commands.literal("phase").executes(c -> Extras.phase(c.getSource())))
                .then(Commands.literal("orient").executes(c -> Orient.run(c.getSource())))
                .then(Commands.literal("orientreport").executes(c -> Orient.report(c.getSource())))
                .then(Commands.literal("tap").executes(c -> Extras.tap(c.getSource())))
                .then(Commands.literal("tapphase").executes(c -> Extras.tapPhase(c.getSource())))
                .then(Commands.literal("tapreport").executes(c -> Extras.tapReport(c.getSource())))
                .then(Commands.literal("floods").executes(c -> Flood.build(c.getSource())))
                .then(Commands.literal("floodreport").executes(c -> Flood.report(c.getSource())))
                .then(Commands.literal("floodoff").executes(c -> Flood.redstoneOff(c.getSource())))
                .then(Commands.literal("floodcut").executes(c -> Flood.cut(c.getSource())))
                .then(Commands.literal("floodie").executes(c -> Flood.ieWired(c.getSource())))
                .then(Commands.literal("floodpower").then(Commands.argument("v", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0))
                        .executes(c -> Flood.power(c.getSource(), com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "v")))))
                .then(Commands.literal("lanterns").executes(c -> Lantern.build(c.getSource())))
                .then(Commands.literal("lanternpower").then(Commands.argument("v", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0))
                        .executes(c -> Lantern.power(c.getSource(), com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "v")))))
                .then(Commands.literal("lanternreport").executes(c -> Lantern.report(c.getSource())))
                .then(Commands.literal("lanternie").executes(c -> Lantern.ieWired(c.getSource())))
                .then(Commands.literal("lanterncut").executes(c -> Lantern.cut(c.getSource())))
                .then(Commands.literal("panel").executes(c -> PanelTest.build(c.getSource())))
                .then(Commands.literal("panelsingle").executes(c -> PanelTest.buildSinglePole(c.getSource())))
                .then(Commands.literal("panelsingletoggle").executes(c -> PanelTest.toggleSinglePole(c.getSource())))
                .then(Commands.literal("paneltoggle").executes(c -> PanelTest.toggle(c.getSource())))
                .then(Commands.literal("panelon").executes(c -> PanelTest.report(c.getSource(), true)))
                .then(Commands.literal("paneloff").executes(c -> PanelTest.report(c.getSource(), false)))
                .then(Commands.literal("caps").executes(c -> CapTest.build(c.getSource())))
                .then(Commands.literal("capreport").executes(c -> CapTest.report(c.getSource())))
                .then(Commands.literal("capbreak").executes(c -> CapTest.breakBulb(c.getSource())))
                .then(Commands.literal("captake").executes(c -> CapTest.take(c.getSource())))
                .then(Commands.literal("anchors")
                        .then(Commands.literal("selection").executes(c -> InsulatorAnchorTest.selection(c.getSource())))
                        .then(Commands.literal("chainbuild").executes(c -> InsulatorAnchorTest.chainBuild(c.getSource())))
                        .then(Commands.literal("chaincheck").executes(c -> InsulatorAnchorTest.chainCheck(c.getSource())))
                        .then(Commands.literal("chainrelease").executes(c -> InsulatorAnchorTest.chainRelease(c.getSource())))
                        .then(Commands.literal("chainreleased").executes(c -> InsulatorAnchorTest.chainReleased(c.getSource())))
                        .then(Commands.literal("build").executes(c -> InsulatorAnchorTest.build(c.getSource())))
                        .then(Commands.literal("clamp").executes(c -> InsulatorAnchorTest.clamp(c.getSource())))
                        .then(Commands.literal("check").executes(c -> InsulatorAnchorTest.check(c.getSource(), true)))
                        .then(Commands.literal("free").executes(c -> InsulatorAnchorTest.check(c.getSource(), false)))
                        .then(Commands.literal("power").executes(c -> InsulatorAnchorTest.power(c.getSource())))
                        .then(Commands.literal("voltage").executes(c -> InsulatorAnchorTest.voltage(c.getSource())))
                        .then(Commands.literal("release").executes(c -> InsulatorAnchorTest.release(c.getSource()))))
                .then(Commands.literal("lines").executes(c -> Lines.build(c.getSource())))
                .then(Commands.literal("linespower").executes(c -> Lines.power(c.getSource())))
                .then(Commands.literal("linesreport").executes(c -> Lines.report(c.getSource())))
                .then(Commands.literal("heat").then(Commands.argument("n", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 16))
                        .executes(c -> Power.heat(c.getSource(), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "n")))))
                .then(Commands.literal("heatv").then(Commands.argument("v", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0))
                        .executes(c -> Power.heatVolts(c.getSource(), com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "v")))))
                .then(Commands.literal("island").executes(c -> Power.island(c.getSource())))
                .then(Commands.literal("grid").then(Commands.argument("rpm", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 256))
                        .executes(c -> Power.grid(c.getSource(), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "rpm")))))
                .then(Commands.literal("dc").then(Commands.argument("v", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0))
                        .executes(c -> Power.dc(c.getSource(), com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "v")))))
                .then(Commands.literal("pwatch").then(Commands.argument("t", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 400))
                        .executes(c -> Power.watch(c.getSource(), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "t")))))
                .then(Commands.literal("preport").executes(c -> Power.report(c.getSource())))
                .then(Commands.literal("kgen").then(Commands.argument("rpm", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 256))
                        .then(Commands.argument("heaters", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 32))
                                .executes(c -> Compact.build(c.getSource(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "rpm"),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "heaters"))))))
                .then(Commands.literal("krpm").then(Commands.argument("rpm", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 256))
                        .executes(c -> Compact.rpm(c.getSource(), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "rpm")))))
                .then(Commands.literal("kreport").executes(c -> Compact.report(c.getSource()))));
    }

    static BlockPos battery(BlockPos base, int i) {
        return base.offset(i * 2, 0, 0);
    }

    static BlockPos rectifier(BlockPos base) {
        return base.offset(2, 0, 3);
    }

    static BlockPos heater(BlockPos base) {
        return base.offset(0, 0, 6);
    }

    static BlockPos voltmeter(BlockPos base) {
        return base.offset(4, 0, 6);
    }

    static void place(ServerLevel level, BlockPos pos, BlockState state) {
        level.setBlock(pos, state, Block.UPDATE_ALL);
    }

    static void wire(ServerLevel level, BlockPos a, int na, BlockPos b, int nb) {
        // Узлы контактов EE регистрирует лениво — как при наведении катушки, сначала убеждаемся, что они есть
        for (BlockPos p : new BlockPos[] {a, b}) {
            BlockState st = level.getBlockState(p);
            if (st.getBlock() instanceof ElectricalDeviceBlock<?> eb) eb.ensureNodesExist(level, p, st);
        }
        InfrastructureSavedData.load(level).connect(new InWorldNode(na, a), new InWorldNode(nb, b), CEEWireTypes.COPPER.get());
    }

    static boolean spoolWire(ServerPlayer player, ItemStack spool, BlockPos a, int na, BlockPos b, int nb) {
        var level = player.serverLevel();
        player.setItemInHand(InteractionHand.MAIN_HAND, spool);
        for (BlockHitResult hit : new BlockHitResult[] {nodeHit(level, a, na), nodeHit(level, b, nb)}) {
            spool.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        }
        return InfrastructureSavedData.load(level).isConnected(new InWorldNode(na, a), new InWorldNode(nb, b));
    }

    private static BlockHitResult nodeHit(ServerLevel level, BlockPos pos, int id) {
        var state = level.getBlockState(pos);
        var device = (ElectricalDeviceBlock<?>) state.getBlock();
        return new BlockHitResult(Vec3.atLowerCornerOf(pos).add(device.getNodePosition(level, pos, state, id)),
                Direction.UP, pos, false);
    }

    /** Построить плату L3 с двумя одинаковыми именами на шине → compileAll вернёт BUS_DUPLICATE. */
    static int buildDup(CommandSourceStack src) {
        try {
            var level = src.getLevel();
            var spawn = level.getSharedSpawnPos();
            var board = spawn.offset(0, 1, 0);
            var supply = board.east(4);
            DevTest.place(level, board, Blocks.AIR.defaultBlockState());
            DevTest.place(level, supply, Blocks.AIR.defaultBlockState());
            DevTest.place(level, board, ee.extras.pcb.PcbItems.CIRCUIT_BLOCK.get().defaultBlockState()
                    .setValue(ee.extras.pcb.PcbCircuitBlock.CUSTOM, true));
            DevTest.place(level, supply, com.george_vi.electroenergetics.CEEBlocks.CREATIVE_BATTERY.getDefaultState());

            int l3Knob = typeForKind(ee.extras.pcb.PcbCircuitDevice.Kind.L3_KNOB);
            Class<?> wiring = Class.forName("ee.extras.pcb.PcbWiring");
            int knobDef = (int) callWiring(wiring, null, "component", l3Knob, 0, 5, 0, false);

            CompoundTag tag = ee.extras.pcb.PcbTopology.create(3);
            int a1 = 5 * 16 + 5;
            int a2 = 5 * 16 + 10;
            ee.extras.pcb.PcbTopology.set(tag, 0, a1, ee.extras.pcb.PcbTopology.COMPONENT);
            callWiring(ee.extras.pcb.PcbTopology.class, null, "setPart", tag, 0, a1, knobDef);
            ee.extras.pcb.PcbTopology.set(tag, 0, a2, ee.extras.pcb.PcbTopology.COMPONENT);
            callWiring(ee.extras.pcb.PcbTopology.class, null, "setPart", tag, 0, a2, knobDef);
            for (int anchor : new int[]{a1, a2}) {
                ee.extras.pcb.PcbTopology.set(tag, 0, (int) callWiring(wiring, null, "pinCell", anchor, knobDef, 0), ee.extras.pcb.PcbTopology.BUS);
                ee.extras.pcb.PcbTopology.set(tag, 0, (int) callWiring(wiring, null, "pinCell", anchor, knobDef, 1), ee.extras.pcb.PcbTopology.TERMINAL);
                ee.extras.pcb.PcbTopology.set(tag, 0, (int) callWiring(wiring, null, "pinCell", anchor, knobDef, 2), ee.extras.pcb.PcbTopology.TERMINAL);
            }
            // Два одинаковых имени на одной шине
            callWiring(Class.forName("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, a1, "modul");
            callWiring(Class.forName("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, a2, "modul");
            callWiring(Class.forName("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, a1);
            callWiring(Class.forName("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, a2);

            var stack = ee.extras.pcb.PcbItems.L3_BOARD.toStack();
            ee.extras.pcb.PcbTopology.attach(stack, tag);
            callWiring(ee.extras.pcb.PcbCircuitBlockEntity.class, level.getBlockEntity(board), "setBoard", stack);

            Object compiled;
            Object error = null;
            try {
                compiled = callWiring(wiring, null, "compileAll", tag);
                error = callWiring(compiled.getClass(), compiled, "error");
            } catch (IllegalStateException e) {
                // compileAll бросил исключение при дубликате имён — проверяем сообщение
                String msg = e.getMessage() == null ? "" : e.getMessage();
                Throwable cause = e.getCause();
                while (cause != null) {
                    msg += " | " + (cause.getMessage() == null ? "" : cause.getMessage());
                    cause = cause.getCause();
                }
                if (!msg.contains("повторяется имя модуля")) throw e;
                src.sendSuccess(() -> net.minecraft.network.chat.Component.literal("BUS_DUPLICATE подтверждён на плате с дублями имён"), false);
                return 1;
            }
            if (error == null || !"Шина L3: повторяется имя модуля".equals(error))
                throw new IllegalStateException("ожидалась BUS_DUPLICATE, получено: " + error);
            src.sendSuccess(() -> net.minecraft.network.chat.Component.literal("BUS_DUPLICATE подтверждён на плате с дублями имён"), false);
            return 1;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T callWiring(Class<?> type, Object receiver, String name, Object... args) {
        try {
            Class<?>[] sig = new Class<?>[args.length];
            for (int i = 0; i < args.length; i++) sig[i] = argClass(args[i]);
            var m = type.getDeclaredMethod(name, sig);
            m.setAccessible(true);
            return (T) m.invoke(receiver, args);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static Class<?> argClass(Object a) {
        if (a instanceof Integer) return int.class;
        if (a instanceof Boolean) return boolean.class;
        if (a instanceof Long) return long.class;
        if (a instanceof Double) return double.class;
        return a.getClass();
    }

    private static int typeForKind(ee.extras.pcb.PcbCircuitDevice.Kind kind) {
        try {
            var cls = Class.forName("ee.extras.pcb.PcbModules");
            var all = (Object[]) cls.getDeclaredField("ALL").get(null);
            for (int i = 0; i < all.length; i++)
                if (all[i].getClass().getDeclaredMethod("kind").invoke(all[i]) == kind) return i;
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        throw new IllegalStateException("Тип не найден: " + kind);
    }

    static int build(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        BlockState ac = CEEBlocks.CREATIVE_BATTERY.getDefaultState().setValue(CreativeBatteryBlock.AC, true);
        for (BlockPos base : new BlockPos[] {THREE, SINGLE}) {
            boolean three = base == THREE;
            int phases = three ? 3 : 1;
            for (int i = 0; i < phases; i++) place(level, battery(base, i), ac);
            place(level, rectifier(base), (three ? EeExtras.THREE_PHASE : EeExtras.SINGLE_PHASE).block.get().defaultBlockState());
            place(level, heater(base), CEEBlocks.RESISTIVE_HEATER.getDefaultState());
            place(level, voltmeter(base), CEEBlocks.VOLTMETER.getDefaultState());
        }
        // Трёхфазный: контакт 0 батареи — фаза на вход выпрямителя, контакты 1 — общая нейтраль (звезда, к выпрямителю
        // не идёт); выход: «+» (3) и «−» (4) на нагреватель и вольтметр
        for (int i = 0; i < 3; i++) wire(level, battery(THREE, i), 0, rectifier(THREE), i);
        wire(level, battery(THREE, 0), 1, battery(THREE, 1), 1);
        wire(level, battery(THREE, 1), 1, battery(THREE, 2), 1);
        output(level, THREE, 3, 4);
        // Однофазный: фаза (0) и нейтраль (1) батареи на входы 0 и 1; выход «+» (2), «−» (3)
        wire(level, battery(SINGLE, 0), 0, rectifier(SINGLE), 0);
        wire(level, battery(SINGLE, 0), 1, rectifier(SINGLE), 1);
        output(level, SINGLE, 2, 3);
        src.sendSuccess(() -> Component.literal("собрано"), false);
        return 1;
    }

    static void output(ServerLevel level, BlockPos base, int plus, int minus) {
        wire(level, rectifier(base), plus, heater(base), 0);
        wire(level, rectifier(base), minus, heater(base), 1);
        wire(level, rectifier(base), plus, voltmeter(base), 0);
        wire(level, rectifier(base), minus, voltmeter(base), 1);
    }

    static int power(CommandSourceStack src, double volts) {
        ServerLevel level = src.getLevel();
        DevicesSavedData devices = DevicesSavedData.load(level);
        StringBuilder out = new StringBuilder();
        for (BlockPos base : new BlockPos[] {THREE, SINGLE}) {
            int phases = base == THREE ? 3 : 1;
            for (int i = 0; i < phases; i++) {
                BlockPos pos = battery(base, i);
                CreativeBatteryDevice b = devices.getDevice(pos, CreativeBatteryDevice.class);
                var setting = BlockEntityBehaviour.get(level, pos, ScrollValueBehaviour.TYPE);
                if (b == null || !(setting instanceof VoltageScrollValueBehaviour voltage)) {
                    out.append("нет батареи или её настройки ").append(pos).append("; ");
                    continue;
                }
                // Тик установки EE задаёт частоту по режиму блока. Дожидаемся его перед настройкой схемы.
                if (level.getBlockTicks().hasScheduledTick(pos, CEEBlocks.CREATIVE_BATTERY.get())) {
                    out.append("батарея ещё запускается ").append(pos).append("; ");
                    continue;
                }
                voltage.setValue((int) Math.round(volts * 1000));
                b.voltage = voltage.getVoltage();
                // Частота и фаза нужны испытательной схеме и задаются только в симуляции EE.
                b.acFrequency = 1;
                b.phaseOffset = 120f * i;
            }
        }
        if (!out.isEmpty()) {
            src.sendFailure(Component.literal(out.toString()));
            return 0;
        }
        devices.setDirty();
        src.sendSuccess(() -> Component.literal("батареи включены: " + volts + " В"), false);
        return 1;
    }

    static int report(CommandSourceStack src) {
        DevicesSavedData devices = DevicesSavedData.load(src.getLevel());
        StringBuilder out = new StringBuilder();
        for (BlockPos base : new BlockPos[] {THREE, SINGLE}) {
            GaugeDevice g = devices.getDevice(voltmeter(base), GaugeDevice.class);
            CreativeBatteryDevice b = devices.getDevice(battery(base, 0), CreativeBatteryDevice.class);
            out.append(base == THREE ? "трёхфазный" : "однофазный")
                    .append(": на выходе ")
                    .append(g == null ? "нет вольтметра" : String.format("%.2f В (со знаком %.2f)", g.rmsVoltages.get(), g.rmsVoltages.getSigned()))
                    .append(b == null ? "" : String.format("; батарея %.1f В, частота %.1f", b.voltage, b.acFrequency))
                    .append(" | ");
        }
        String msg = out.toString();
        src.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }
}
