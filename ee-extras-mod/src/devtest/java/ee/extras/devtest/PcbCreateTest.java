package ee.extras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.trains.display.FlapDisplayBlockEntity;
import com.simibubi.create.content.trains.display.FlapDisplayBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import com.simibubi.create.api.behaviour.display.DisplaySource;
import com.simibubi.create.api.registry.CreateRegistries;
import com.simibubi.create.content.redstone.displayLink.DisplayLinkBlock;
import com.simibubi.create.content.redstone.displayLink.DisplayLinkBlockEntity;
import ee.extras.pcb.*;
import net.minecraft.commands.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

/** Настоящая плата, внешние источники и два независимых Display Link с приёмниками Create. */
final class PcbCreateTest {
    static BlockPos BOARD = new BlockPos(240, -60, 240);
    static BlockPos SUPPLY = BOARD.east(5);
    static BlockPos DIGITAL = BOARD.east(8);
    static BlockPos ANALOG_TARGET = BOARD.north(5);
    static BlockPos STATE_TARGET = BOARD.south(5);
    static BlockPos SECOND_TARGET = BOARD.north(8);
    static BlockPos FLAP_TARGET = BOARD.west(7);

    static CompoundTag namedTopology() {
        CompoundTag t = PcbTopology.create(3);
        int[] anchors = {37, 117, 197};
        String[] names = {"master", "first", "second"};
        for (int i = 0; i < anchors.length; i++) {
            int a = anchors[i];
            PcbTopology.set(t, 0, a, PcbTopology.COMPONENT);
            PcbModulesTest.call(PcbTopology.class, null, "setPart", t, 0, a, a == 37 ? 54314 : 54313);
            try {
                PcbModulesTest.call(Class.forName("ee.extras.pcb.PcbModuleBusNames"), null, "put", t, a, names[i]);
            } catch (ClassNotFoundException e) {
                throw new RuntimeException(e);
            }
        }
        for (int cell : new int[]{22, 25, 73, 104, 101, 68}) {
            PcbTopology.set(t, 0, cell, PcbTopology.TRACE);
        }
        for (int y = 1; y <= 12; y++) {
            PcbTopology.set(t, 0, 16 * y + 3, PcbTopology.BUS);
        }
        for (int cell : new int[]{20, 116, 196}) {
            PcbTopology.set(t, 0, cell, PcbTopology.BUS);
        }
        for (int cell : new int[]{102, 120, 150, 182, 200, 230, 136, 216}) {
            PcbTopology.set(t, 0, cell, PcbTopology.VIA);
        }
        for (int x : new int[]{6, 10}) {
            for (int y = 1; y <= 14; y++) {
                PcbTopology.set(t, 1, 16 * y + x, PcbTopology.TRACE);
            }
        }
        for (int cell : new int[]{119, 120, 136, 137, 200, 201, 216, 217}) {
            PcbTopology.set(t, 1, cell, PcbTopology.TRACE);
        }
        PcbTopology.set(t, 0, 6, PcbTopology.TERMINAL);
        PcbTopology.set(t, 1, 6, PcbTopology.VIA);
        PcbTopology.set(t, 0, 10, PcbTopology.TERMINAL);
        PcbTopology.set(t, 1, 10, PcbTopology.VIA);
        PcbModulesTest.call(PcbTopology.class, null, "setEdgeCut", t, 0, 120, 3, true);
        PcbModulesTest.call(PcbTopology.class, null, "setEdgeCut", t, 1, 120, 3, true);
        return PcbTopology.normalize(t, 3);
    }

    static void origin(BlockPos origin) {
        BOARD = origin; SUPPLY = BOARD.east(5); DIGITAL = BOARD.east(8);
        ANALOG_TARGET = BOARD.north(5); STATE_TARGET = BOARD.south(5); SECOND_TARGET = BOARD.north(8);
        FLAP_TARGET = BOARD.west(7);
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root = Commands.literal("pcbcreate").requires(source -> source.hasPermission(2));
        root.then(Commands.literal("build").executes(context -> build(context.getSource())));
        root.then(Commands.literal("named").executes(context -> createNamed(context.getSource())));
        root.then(Commands.literal("supply").then(Commands.argument("volts", DoubleArgumentType.doubleArg(0, 7))
                .executes(context -> { power(context.getSource().getLevel(), SUPPLY,
                        DoubleArgumentType.getDouble(context, "volts")); return 1; })));
        for (boolean reverse : new boolean[]{false, true}) {
            root.then(Commands.literal(reverse ? "reverse" : "normal").executes(context -> {
                var level = context.getSource().getLevel();
                var infrastructure = com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData.load(level);
                for (int battery = 0; battery < 2; battery++) for (int terminal = 0; terminal < 2; terminal++) {
                    infrastructure.removeConnection(new com.george_vi.electroenergetics.foundation.nodes.InWorldNodeConnection(
                            new com.george_vi.electroenergetics.foundation.nodes.InWorldNode(battery, SUPPLY),
                            new com.george_vi.electroenergetics.foundation.nodes.InWorldNode(terminal, BOARD)));
                }
                var player = net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(level);
                for (int terminal = 0; terminal < 2; terminal++) {
                    PcbExtraTest.check(DevTest.spoolWire(player, ee.extras.EeExtras.THIN_SINGLE_SPOOL.toStack(),
                            SUPPLY, terminal, BOARD, reverse ? terminal : 1 - terminal), "физическая полярность питания");
                }
                return 1;
            }));
        }
        root.then(Commands.literal("ac").executes(context -> {
            var battery = DevicesSavedData.load(context.getSource().getLevel()).getDevice(SUPPLY, CreativeBatteryDevice.class);
            battery.voltage = 5;
            battery.acFrequency = 50;
            return 1;
        }));
        root.then(Commands.literal("digital").then(Commands.argument("volts", DoubleArgumentType.doubleArg(-7, 7))
                .executes(context -> { power(context.getSource().getLevel(), DIGITAL,
                        DoubleArgumentType.getDouble(context, "volts")); return 1; })));
        root.then(Commands.literal("check").then(Commands.argument("volts", DoubleArgumentType.doubleArg(-7, 7))
                .executes(context -> check(context.getSource(), DoubleArgumentType.getDouble(context, "volts")))));
        root.then(Commands.literal("displays").executes(context -> displays(context.getSource())));
        root.then(Commands.literal("proof").then(Commands.argument("phase", com.mojang.brigadier.arguments.StringArgumentType.word())
                .executes(context -> {
                    var level = context.getSource().getLevel();
                    var phase = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "phase");
                    var host = new ee.extras.pcb.PcbCpuDevice.HostApiImpl(new ee.extras.pcb.PcbCpuDevice(37, BOARD, level, device(level)));
                    String actual = null;
                    switch (phase) {
                        case "physical", "cold" -> {
                            actual = text(level, ANALOG_TARGET) + "/" + text(level, SECOND_TARGET);
                            PcbExtraTest.check(actual.contains("5.00/0.00"), "physical readback " + actual);
                            PcbExtraTest.check(host.readReg("first", "value", -1) == 0 && host.readReg("second", "value", -1) == 0, "cold registers zero");
                        }
                        case "write" -> {
                            host.writeReg("first", "value", -1, 12);
                            host.writeText("second", "AB");
                            actual = text(level, ANALOG_TARGET) + "/" + text(level, SECOND_TARGET);
                        }
                        case "shown" -> {
                            actual = text(level, ANALOG_TARGET) + "/" + text(level, SECOND_TARGET);
                            PcbExtraTest.check(actual.contains("12.00/AB"), "shown " + actual);
                            PcbExtraTest.check(host.readReg("first", "value", -1) == 12 && host.readReg("second", "value", -1) == 0, "shown reads");
                        }
                        case "zero" -> {
                            host.writeReg("first", "value", -1, 0);
                            actual = text(level, ANALOG_TARGET) + "/" + text(level, SECOND_TARGET);
                        }
                        case "cleared" -> {
                            actual = text(level, ANALOG_TARGET) + "/" + text(level, SECOND_TARGET);
                            PcbExtraTest.check(actual.contains("0.00/AB"), "cleared " + actual);
                        }
                        case "off" -> {
                            actual = text(level, ANALOG_TARGET) + "/" + text(level, SECOND_TARGET);
                            PcbExtraTest.check(!actual.contains("12.00") && !actual.contains("AB"), "off " + actual);
                            boolean rejected = false;
                            try { host.writeReg("first", "value", -1, 5); } catch (IllegalStateException e) { rejected = true; }
                            PcbExtraTest.check(rejected, "off rejects value write");
                        }
                        default -> throw new IllegalArgumentException("unknown phase " + phase);
                    }
                    System.out.println("CREATE PROOF OK " + phase + " " + actual);
                    return 1;
                })));
        root.then(Commands.literal("state").then(Commands.argument("value", com.mojang.brigadier.arguments.BoolArgumentType.bool())
                .executes(context -> state(context.getSource(), com.mojang.brigadier.arguments.BoolArgumentType.getBool(context, "value")))));
        root.then(Commands.literal("blank").executes(context -> blank(context.getSource())));
        dispatcher.register(root);
    }

    static int createNamed(CommandSourceStack source) {
        var level = source.getLevel();
        DevTest.place(level, BOARD, Blocks.AIR.defaultBlockState());
        var topology = namedTopology();
        DevTest.place(level, BOARD, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
        var board = PcbItems.L3_BOARD.toStack();
        PcbTopology.attach(board, topology);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(level);
        ((PcbCircuitBlock) level.getBlockState(BOARD).getBlock()).setPlacedBy(level, BOARD, level.getBlockState(BOARD), player, board);
        DevTest.place(level, SUPPLY, CEEBlocks.CREATIVE_BATTERY.getDefaultState());
        PcbExtraTest.check(DevTest.spoolWire(player, ee.extras.EeExtras.THIN_SINGLE_SPOOL.toStack(),
                SUPPLY, 0, BOARD, 1), "земля внешнего источника");
        PcbExtraTest.check(DevTest.spoolWire(player, ee.extras.EeExtras.THIN_SINGLE_SPOOL.toStack(),
                SUPPLY, 1, BOARD, 0), "положительный провод");
        power(level, SUPPLY, 5);
        link(level, BOARD.north(), Direction.NORTH, ANALOG_TARGET, false);
        link(level, BOARD.south(), Direction.SOUTH, STATE_TARGET, true);
        link(level, BOARD.above(), Direction.UP, SECOND_TARGET, false);
        ((DisplayLinkBlockEntity) level.getBlockEntity(BOARD.above())).getSourceConfig().putInt("Adapter", 1);
        source.sendSuccess(() -> net.minecraft.network.chat.Component.literal("CREATE NAMED OK"), false);
        return 1;
    }

    static int build(CommandSourceStack source) {
        var level = source.getLevel();
        DevTest.place(level, BOARD, Blocks.AIR.defaultBlockState());
        var routing = new PcbDemoRouting(5);
        routing.part(51, 36, new int[]{0, 1, 2}, 10000, 0);
        routing.part(57, 36, new int[]{0, 1, 4}, 10000, 0);
        routing.part(117, 40, new int[]{2, 3, 0, 1}, 0, 0);
        routing.part(123, 40, new int[]{4, 1, 0, 1}, 0, 0);
        for (int pin = 0; pin < 4; pin++) routing.terminal(PcbDemoRouting.terminalCell(pin), pin);
        var topology = routing.build();
        DevTest.place(level, BOARD, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
        var board = PcbItems.L2_BOARD.toStack();
        PcbTopology.attach(board, topology);
        PcbModulesTest.call(PcbCircuitBlockEntity.class, level.getBlockEntity(BOARD), "setBoard", board);
        var compiled = PcbModulesTest.<java.util.List<PcbCircuitDevice.Part>>call(PcbBridgeTest.wiring(), null, "compile", topology);
        PcbExtraTest.check(compiled != null && compiled.size() == 4, "компиляция ручки и адаптера Create");
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "setCircuit", compiled, PcbCircuitDevice.Rating.L2, 4);
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "adjustComponent", 0, 50);
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "adjustComponent", 1, 25);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(level);
        for (BlockPos battery : new BlockPos[]{SUPPLY, DIGITAL}) {
            DevTest.place(level, battery, CEEBlocks.CREATIVE_BATTERY.getDefaultState());
            PcbExtraTest.check(DevTest.spoolWire(player, ee.extras.EeExtras.THIN_SINGLE_SPOOL.toStack(),
                    battery, 0, BOARD, 1), "земля внешнего источника");
            PcbExtraTest.check(DevTest.spoolWire(player, ee.extras.EeExtras.THIN_SINGLE_SPOOL.toStack(),
                    battery, 1, BOARD, battery.equals(SUPPLY) ? 0 : 3), "положительный провод");
            power(level, battery, 5);
        }
        link(level, BOARD.north(), Direction.NORTH, ANALOG_TARGET, false);
        link(level, BOARD.south(), Direction.SOUTH, STATE_TARGET, true);
        link(level, BOARD.above(), Direction.UP, SECOND_TARGET, false);
        ((DisplayLinkBlockEntity) level.getBlockEntity(BOARD.above())).getSourceConfig().putInt("Adapter", 1);
        DevTest.place(level, BOARD.west(), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("createdeco:green_brass_lamp"))
                .defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, Direction.WEST));
        DevTest.place(level, FLAP_TARGET, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:display_board"))
                .defaultBlockState().setValue(FlapDisplayBlock.HORIZONTAL_FACING, Direction.NORTH));
        DevTest.place(level, FLAP_TARGET.east(), AllBlocks.COGWHEEL.getDefaultState()
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
        DevTest.place(level, FLAP_TARGET.east().south(), AllBlocks.CREATIVE_MOTOR.getDefaultState()
                .setValue(BlockStateProperties.FACING, Direction.NORTH));
        ((CreativeMotorBlockEntity) level.getBlockEntity(FLAP_TARGET.east().south())).generatedSpeed.setValue(64);
        linkTo(level, BOARD.east(), Direction.EAST, FLAP_TARGET, false);
        source.sendSuccess(() -> Component.literal("Адаптер Create: ручка, питание, два физических Display Link и два табло Nixie"), false);
        return 1;
    }

    private static void link(ServerLevel level, BlockPos position, Direction facing, BlockPos target, boolean digital) {
        for (int x = 0; x < 3; x++) {
            DevTest.place(level, target.east(x).below(), Blocks.STONE.defaultBlockState());
            DevTest.place(level, target.east(x), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:nixie_tube")).defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        }
        linkTo(level, position, facing, target, digital);
    }

    private static void linkTo(ServerLevel level, BlockPos position, Direction facing, BlockPos target, boolean digital) {
        DevTest.place(level, position, AllBlocks.DISPLAY_LINK.getDefaultState().setValue(DisplayLinkBlock.FACING, facing));
        var link = (DisplayLinkBlockEntity) level.getBlockEntity(position);
        var registry = level.registryAccess().registryOrThrow(CreateRegistries.DISPLAY_SOURCE);
        link.activeSource = registry.get(ResourceLocation.fromNamespaceAndPath("ee_extras",
                digital ? "pcb_create_state" : "pcb_create_voltage"));
        PcbExtraTest.check(link.activeSource != null && DisplaySource.getAll(level, BOARD).contains(link.activeSource),
                "источник зарегистрирован на плате");
        link.target(target);
        link.setChanged();
    }

    static PcbCircuitDevice device(ServerLevel level) {
        return DevicesSavedData.load(level).getDevice(BOARD, PcbCircuitDevice.class);
    }

    static void power(ServerLevel level, BlockPos position, double volts) {
        var battery = DevicesSavedData.load(level).getDevice(position, CreativeBatteryDevice.class);
        battery.voltage = volts;
        battery.acFrequency = 0;
        var entity = (com.simibubi.create.foundation.blockEntity.SmartBlockEntity) level.getBlockEntity(position);
        entity.getBehaviour(com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour.TYPE)
                .setValue((int) Math.round(volts * 1000));
    }

    static int check(CommandSourceStack source, double expected) {
        var data = new CompoundTag();
        device(source.getLevel()).write(data);
        var adapter = data.getCompound("CreateInterfaces").getCompound("2");
        double actual = adapter.getDouble("Analog");
        PcbExtraTest.check(!data.getBoolean("Burnt") && Math.abs(actual - expected) < .001,
                "аналоговый вход адаптера " + actual + " вместо " + expected);
        double supply = adapter.getDouble("Supply"), digital = adapter.getDouble("Digital");
        double expectedWatts = supply * supply / 10000 + actual * actual / 1e9 + digital * digital / 1e9;
        PcbExtraTest.check(Math.abs(adapter.getDouble("Watts") - expectedWatts) < 1e-8,
                "независимая мощность питания и обоих входов");
        source.sendSuccess(() -> Component.literal("Create: питание=" + adapter.getDouble("Supply")
                + " А=" + actual + " Л=" + adapter.getDouble("Digital")
                + " работает=" + adapter.getBoolean("Powered") + " выход=" + adapter.getBoolean("High")
                + " мощность=" + adapter.getDouble("Watts")), false);
        return 1;
    }

    private static String text(ServerLevel level, BlockPos position) {
        return level.getBlockEntity(position).saveWithFullMetadata(level.registryAccess()).getString("CustomText");
    }

    static int displays(CommandSourceStack source) {
        var level = source.getLevel();
        String analog = text(level, ANALOG_TARGET), digital = text(level, STATE_TARGET);
        PcbExtraTest.check(analog.contains("2.50") && digital.contains("1"), "обе Nixie получили данные: " + analog + "/" + digital);
        String second = text(level, SECOND_TARGET);
        PcbExtraTest.check(second.contains("3.75"), "второй адаптер независимо выбран: " + second);
        PcbExtraTest.check(PcbModulesTest.call(PcbCircuitDevice.class, device(level), "createInterface", -1) == null
                && PcbModulesTest.call(PcbCircuitDevice.class, device(level), "createInterface", 2) == null,
                "неверный номер не подменяется первым адаптером");
        PcbExtraTest.check(flapText(level).contains("2.50"), "механическое табло получило напряжение");
        source.sendSuccess(() -> Component.literal("Два физических приёмника Create: " + analog + " / " + digital), false);
        return 1;
    }

    static int state(CommandSourceStack source, boolean expected) {
        var level = source.getLevel();
        var lamp = level.getBlockState(BOARD.west());
        PcbExtraTest.check(lamp.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT) == expected,
                "физическая лампа Create Deco: " + lamp);
        PcbExtraTest.check(level.getBlockState(BOARD).getValue(PcbCircuitBlock.OUTPUT) == (expected ? 15 : 0),
                "ориентированный выход адаптера");
        source.sendSuccess(() -> Component.literal("Лампа Create Deco: " + expected), false);
        return 1;
    }

    private static String flapText(ServerLevel level) {
        var display = (FlapDisplayBlockEntity) level.getBlockEntity(FLAP_TARGET);
        PcbExtraTest.check(display != null && display.getController() != null
                && display.getController().isSpeedRequirementFulfilled(),
                "механическое табло вращается от настоящего двигателя");
        return display.getController().getLines().getFirst().getSections().stream()
                .map(section -> section.getText().getString()).collect(java.util.stream.Collectors.joining());
    }

    static int blank(CommandSourceStack source) {
        var level = source.getLevel();
        for (var position : new BlockPos[]{ANALOG_TARGET, STATE_TARGET, SECOND_TARGET}) {
            var component = Component.Serializer.fromJson(text(level, position), level.registryAccess());
            PcbExtraTest.check(component != null && component.getString().isEmpty(), "очистка Nixie " + position);
        }
        PcbExtraTest.check(flapText(level).isEmpty(), "механическое табло очищено без питания платы");
        PcbExtraTest.check(level.getBlockState(BOARD).getValue(PcbCircuitBlock.OUTPUT) == 0, "выход лампы выключен");
        source.sendSuccess(() -> Component.literal("Оба табло и выход лампы очищены при отключении"), false);
        return 1;
    }
}
