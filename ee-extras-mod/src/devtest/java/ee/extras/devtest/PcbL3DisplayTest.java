package ee.extras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import ee.extras.pcb.PcbCircuitBlock;
import ee.extras.pcb.PcbCircuitBlockEntity;
import ee.extras.pcb.PcbCircuitDevice;
import ee.extras.pcb.PcbCpuDevice;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbTopology;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Проверка дисплея L3: программа из ПЗУ, печать, перенос и прокрутка строк, очистка и курсор. */
public final class PcbL3DisplayTest {
    private static final BlockPos BOARD = new BlockPos(24, -60, 24);
    private static final BlockPos SUPPLY = BOARD.east(4);
    private static final BlockPos LOGIC_POWER = BOARD.north();
    private static final int CPU_MODULE = 17;
    private static final int DISPLAY_MODULE = 101;
    private static final int CLOCK_MODULE = 185;
    private static final int POWER_NODE = 0;
    private static final int GROUND_NODE = 1;
    private static final int CLOCK_OUTPUT_NODE = 2;
    private static final int CPU_P0_NODE = 3;
    private static final int BUS_NODE = 7;
    private static final String DISPLAY_NAME = "display1";
    private static final String LONG_TEXT =
            "12345678901234567890ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    private PcbL3DisplayTest() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("pcbl3display").requires(source -> source.hasPermission(2))
                .then(Commands.literal("build").executes(c -> build(c.getSource())))
                .then(Commands.literal("write").then(Commands.argument("scenario", StringArgumentType.word())
                        .executes(c -> write(c.getSource(), StringArgumentType.getString(c, "scenario")))))
                .then(Commands.literal("expect").then(Commands.argument("scenario", StringArgumentType.word())
                        .executes(c -> expect(c.getSource(), StringArgumentType.getString(c, "scenario")))))
                .then(Commands.literal("report").executes(c -> report(c.getSource()))));
    }

    private static PcbCircuitDevice device(ServerLevel level) {
        return DevicesSavedData.load(level).getDevice(BOARD, PcbCircuitDevice.class);
    }

    private static int build(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        for (BlockPos pos : new BlockPos[]{BOARD, SUPPLY, LOGIC_POWER}) {
            DevTest.place(level, pos, Blocks.AIR.defaultBlockState());
        }
        DevTest.place(level, BOARD, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState()
                .setValue(PcbCircuitBlock.CUSTOM, true).setValue(PcbCircuitBlock.FACING, Direction.UP));
        DevTest.place(level, SUPPLY, CEEBlocks.CREATIVE_BATTERY.getDefaultState());

        int cpuType = indexOfKind(PcbCircuitDevice.Kind.L3_CPU);
        int displayType = indexOfKind(PcbCircuitDevice.Kind.L3_DISPLAY);
        int clockType = indexOfKind(PcbCircuitDevice.Kind.CLOCK);
        CompoundTag topology = PcbTopology.create(3);
        PcbTopology.set(topology, 0, 0, PcbTopology.TERMINAL);
        PcbTopology.set(topology, 0, 15, PcbTopology.TERMINAL);
        putModule(topology, CPU_MODULE, cpuType, "cpu1");
        putModule(topology, DISPLAY_MODULE, displayType, DISPLAY_NAME);
        putModule(topology, CLOCK_MODULE, clockType, null);
        var stack = PcbItems.L3_BOARD.toStack();
        PcbTopology.attach(stack, topology);
        PcbCircuitBlockEntity board = (PcbCircuitBlockEntity) level.getBlockEntity(BOARD);
        check(board != null, "на позиции платы нет блок-сущности");
        PcbModulesTest.call(PcbCircuitBlockEntity.class, board, "setBoard", stack);
        PcbModulesTest.call(PcbCircuitBlockEntity.class, board, "setEeprom", PcbItems.L3_EEPROM_ITEM.toStack());

        // Узлы совпадают с реальной распайкой: у CPU и дисплея общие шина, питание и земля;
        // клок получает 5 В, его разрешение постоянно подключено к питанию.
        List<PcbCircuitDevice.Part> parts = List.of(
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.L3_CPU, BUS_NODE, POWER_NODE, 1e9,
                        GROUND_NODE, CPU_P0_NODE, 24, false, CPU_MODULE, cpuType, -1),
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.L3_DISPLAY, BUS_NODE, POWER_NODE, 1e9,
                        GROUND_NODE, GROUND_NODE, 24, false, DISPLAY_MODULE, displayType, -1),
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.CLOCK, POWER_NODE, GROUND_NODE, 10000,
                        POWER_NODE, CLOCK_OUTPUT_NODE, 2, false, CLOCK_MODULE, clockType, -1));
        List<Object> bus = List.of(
                newBusBinding(CPU_MODULE, "cpu1", 0),
                newBusBinding(DISPLAY_MODULE, DISPLAY_NAME, 1));
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "setCircuit",
                parts, PcbCircuitDevice.Rating.L3, 2, bus);

        DevTest.wire(level, SUPPLY, 1, BOARD, POWER_NODE);
        DevTest.wire(level, SUPPLY, 0, BOARD, GROUND_NODE);
        CreativeBatteryDevice battery = DevicesSavedData.load(level).getDevice(SUPPLY, CreativeBatteryDevice.class);
        check(battery != null, "творческая батарея не зарегистрирована в EE");
        battery.voltage = 5;
        battery.acFrequency = 0;
        DevTest.place(level, LOGIC_POWER, Blocks.REDSTONE_BLOCK.defaultBlockState());
        check(cpu(level).moduleIndex() == CPU_MODULE, "CPU не создан из схемы платы");
        source.sendSuccess(() -> Component.literal("Дисплей L3: плата с CPU, клоком и ПЗУ собрана; "
                + "шина display1, питание 5 В, клок 200 оп/тик"), false);
        return 1;
    }

    private static int write(CommandSourceStack source, String scenario) {
        ServerLevel level = source.getLevel();
        String program = program(scenario);
        boolean written = PcbModulesTest.call(PcbCircuitDevice.class, device(level), "writeEepromProgram", program);
        check(written, "программа сценария " + scenario + " не скомпилировалась или ПЗУ отсутствует");
        PcbCpuDevice cpu = cpu(level);
        check(cpu.hasProgram() && cpu.eepromLoaded(), "CPU не загрузил программу из ПЗУ");
        PcbCircuitBlockEntity board = (PcbCircuitBlockEntity) level.getBlockEntity(BOARD);
        check(board != null, "плата потеряна при записи ПЗУ");
        var eeprom = (net.minecraft.world.item.ItemStack) PcbModulesTest.call(PcbCircuitBlockEntity.class, board, "eeprom");
        check(program.equals(eeprom.get(PcbItems.EEPROM_SOURCE.get())), "исходный текст не сохранился в предмете ПЗУ");
        source.sendSuccess(() -> Component.literal("Дисплей L3: сценарий " + scenario
                + " записан в ПЗУ и запущен; после sleep 2 выполните pcbl3display expect " + scenario), false);
        return 1;
    }

    private static int expect(CommandSourceStack source, String scenario) {
        ServerLevel level = source.getLevel();
        PcbCpuDevice cpu = cpu(level);
        check(!cpu.errored(), "ошибка VM в сценарии " + scenario + ": " + cpu.errorMessage());
        check(cpu.halted(), "программа " + scenario + " не завершилась: pc=" + cpu.pc()
                + ", последний бюджет=" + cpu.lastBudget());
        DisplayState expected = switch (scenario) {
            case "print" -> new DisplayState(
                    new String[]{"AB12345", "   XY", "", ""}, 1, 5);
            case "overflow" -> new DisplayState(
                    new String[]{LONG_TEXT.substring(20, 40), LONG_TEXT.substring(40, 60),
                            LONG_TEXT.substring(60, 80), LONG_TEXT.substring(80)}, 3, 2);
            case "clear" -> new DisplayState(
                    new String[]{"NEW", "", "", ""}, 0, 3);
            case "cursor" -> new DisplayState(
                    new String[]{"RZOT", "", "     XY", ""}, 0, 2);
            default -> throw unknownScenario(scenario);
        };
        DisplayState actual = state(level);
        check(Arrays.equals(actual.lines, expected.lines), "сценарий " + scenario + ": буфер "
                + Arrays.toString(actual.lines) + ", ожидался " + Arrays.toString(expected.lines));
        check(actual.row == expected.row && actual.col == expected.col,
                "сценарий " + scenario + ": курсор " + actual.row + ":" + actual.col
                        + ", ожидался " + expected.row + ":" + expected.col);
        check(actual.lines.length == 4, "буфер содержит " + actual.lines.length + " строк вместо четырёх");
        for (String line : actual.lines) {
            check(line.length() <= 20, "строка длиннее 20 символов: «" + line + "» (" + line.length() + ")");
        }
        source.sendSuccess(() -> Component.literal("Дисплей L3: " + scenario + " подтверждён; строки "
                + Arrays.toString(actual.lines) + ", курсор " + actual.row + ":" + actual.col), false);
        return 1;
    }

    private static int report(CommandSourceStack source) {
        DisplayState state = state(source.getLevel());
        PcbCpuDevice cpu = cpu(source.getLevel());
        String error = cpu.errorMessage();
        source.sendSuccess(() -> Component.literal("Дисплей L3: строки " + Arrays.toString(state.lines)
                + ", курсор " + state.row + ":" + state.col + ", CPU halted=" + cpu.halted()
                + ", pc=" + cpu.pc() + (error == null ? "" : ", ошибка=" + error)), false);
        return 1;
    }

    private static String program(String scenario) {
        return switch (scenario) {
            case "print" -> """
                    display1.clear()
                    display1.print("AB")
                    display1.print(12345)
                    display1.cursor(1, 3)
                    display1.print("XY")
                    halt()
                    """;
            case "overflow" -> """
                    display1.clear()
                    display1.print("%s")
                    halt()
                    """.formatted(LONG_TEXT);
            case "clear" -> """
                    display1.clear()
                    display1.print("OLD")
                    display1.clear()
                    display1.print("NEW")
                    halt()
                    """;
            case "cursor" -> """
                    display1.clear()
                    display1.print("ROOT")
                    display1.cursor(2, 5)
                    display1.print("XY")
                    display1.cursor(0, 1)
                    display1.print("Z")
                    halt()
                    """;
            default -> throw unknownScenario(scenario);
        };
    }

    private static DisplayState state(ServerLevel level) {
        CompoundTag saved = new CompoundTag();
        device(level).write(saved);
        // Устройство хранит буфер каждым якорем: L3Display<якорь> — четыре строки, курсор — массивами по якорю.
        ListTag lines = saved.getList("L3Display" + DISPLAY_MODULE, Tag.TAG_STRING);
        check(lines.size() == 4, "в NBT " + lines.size() + " строк вместо четырёх");
        String[] text = new String[4];
        for (int row = 0; row < text.length; row++) text[row] = lines.getString(row);
        int[] rows = saved.getIntArray("L3DisplayCursorRow"), cols = saved.getIntArray("L3DisplayCursorCol");
        check(DISPLAY_MODULE < rows.length && DISPLAY_MODULE < cols.length, "в NBT устройства нет курсора дисплея " + DISPLAY_MODULE);
        return new DisplayState(text, rows[DISPLAY_MODULE], cols[DISPLAY_MODULE]);
    }

    private static PcbCpuDevice cpu(ServerLevel level) {
        try {
            var field = PcbCircuitDevice.class.getDeclaredField("cpus");
            field.setAccessible(true);
            Object cpu = ((Map<?, ?>) field.get(device(level))).get(CPU_MODULE);
            check(cpu instanceof PcbCpuDevice, "CPU с индексом модуля " + CPU_MODULE + " не найден");
            return (PcbCpuDevice) cpu;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void putModule(CompoundTag topology, int anchor, int type, String busName) {
        PcbTopology.set(topology, 0, anchor, PcbTopology.COMPONENT);
        Class<?> wiring = classFor("ee.extras.pcb.PcbWiring");
        int definition = PcbModulesTest.call(wiring, null, "component", type, 0, 5, 3, false);
        PcbModulesTest.call(PcbTopology.class, null, "setPart", topology, 0, anchor, definition);
        if (busName != null) {
            PcbModulesTest.call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", topology, anchor, busName);
        }
        PcbModulesTest.call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", topology, anchor);
    }

    private static Object newBusBinding(int moduleIndex, String name, int address) {
        try {
            var type = Class.forName("ee.extras.pcb.PcbWiring$BusBinding");
            var constructor = type.getDeclaredConstructor(int.class, String.class, int.class);
            constructor.setAccessible(true);
            return constructor.newInstance(moduleIndex, name, address);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int indexOfKind(PcbCircuitDevice.Kind kind) {
        try {
            var all = classFor("ee.extras.pcb.PcbModules").getDeclaredField("ALL");
            all.setAccessible(true);
            Object[] modules = (Object[]) all.get(null);
            for (int i = 0; i < modules.length; i++) {
                Object moduleKind = modules[i].getClass().getDeclaredMethod("kind").invoke(modules[i]);
                if (moduleKind == kind) return i;
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException("Тип модуля не найден: " + kind);
    }

    private static Class<?> classFor(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static IllegalStateException unknownScenario(String scenario) {
        return new IllegalStateException("Дисплей L3: неизвестный сценарий " + scenario
                + ", ожидается print/overflow/clear/cursor");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("Дисплей L3: " + message);
    }

    private record DisplayState(String[] lines, int row, int col) {}
}
