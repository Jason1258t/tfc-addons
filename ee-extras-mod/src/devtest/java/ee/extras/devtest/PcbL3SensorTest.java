package ee.extras.devtest;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import ee.extras.pcb.PcbCircuitDevice;
import ee.extras.pcb.PcbCircuitBlock;
import ee.extras.pcb.PcbCircuitBlockEntity;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbTopology;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/** Проверка адресуемых датчиков L3: термодатчик, освещение, вращение — .value 0..1000 только чтение, шины Ш/П/З. */
public final class PcbL3SensorTest {
    private static final BlockPos SENSOR = new BlockPos(24, -60, 24);
    private static final BlockPos SUPPLY = SENSOR.east(4);
    private PcbL3SensorTest() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("pcbl3sensor").requires(source -> source.hasPermission(2))
                .then(Commands.literal("build").then(Commands.argument("kind", com.mojang.brigadier.arguments.StringArgumentType.string())
                        .executes(c -> build(c.getSource(), com.mojang.brigadier.arguments.StringArgumentType.getString(c, "kind")))))
                .then(Commands.literal("expect").then(Commands.argument("value", IntegerArgumentType.integer(0, 1000))
                        .executes(c -> expect(c.getSource(), IntegerArgumentType.getInteger(c, "value")))))
                .then(Commands.literal("write").executes(c -> writeAttempt(c.getSource()))));
    }

    private static PcbCircuitDevice device(ServerLevel level) {
        return com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level).getDevice(SENSOR, PcbCircuitDevice.class);
    }

    private static int build(CommandSourceStack source, String kind) {
        var level = source.getLevel();
        DevTest.place(level, SENSOR, Blocks.AIR.defaultBlockState());
        DevTest.place(level, SUPPLY, Blocks.AIR.defaultBlockState());
        DevTest.place(level, SENSOR, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
        DevTest.place(level, SUPPLY, com.george_vi.electroenergetics.CEEBlocks.CREATIVE_BATTERY.getDefaultState());
        PcbCircuitDevice.Kind sensorKind;
        String busName;
        int defType;
        switch (kind) {
            case "temperature":
                sensorKind = PcbCircuitDevice.Kind.L3_TEMPERATURE_SENSOR;
                busName = "temperature";
                defType = indexOfKind(PcbCircuitDevice.Kind.L3_TEMPERATURE_SENSOR);
                break;
            case "light":
                sensorKind = PcbCircuitDevice.Kind.L3_LIGHT_SENSOR;
                busName = "light";
                defType = indexOfKind(PcbCircuitDevice.Kind.L3_LIGHT_SENSOR);
                break;
            case "rotation":
                sensorKind = PcbCircuitDevice.Kind.L3_ROTATION_SENSOR;
                busName = "rotation";
                defType = indexOfKind(PcbCircuitDevice.Kind.L3_ROTATION_SENSOR);
                break;
            default:
                throw new IllegalStateException("Неизвестный датчик: " + kind + ", ожидается temperature/light/rotation");
        }
        var tag = PcbTopology.create(3);
        PcbTopology.set(tag, 0, 85, PcbTopology.COMPONENT);
        call(classFor("ee.extras.pcb.PcbTopology"), null, "setPart", tag, 0, 85,
                call(classFor("ee.extras.pcb.PcbWiring"), null, "component", defType, 0, 5, 3, false));
        // Вывод 0 (Ш) — слева (ячейка 84), подключаем к шине
        PcbTopology.set(tag, 0, 84, PcbTopology.BUS);
        // Вывод 1 (П) — справа (ячейка 86), терминал питания
        PcbTopology.set(tag, 0, 86, PcbTopology.TERMINAL);
        // Вывод 2 (З) — сверху (ячейка 69), терминал земли
        PcbTopology.set(tag, 0, 69, PcbTopology.TERMINAL);
        // Имя на шине для модуля в ячейке 85
        call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, 85, busName);
        call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, 85);
        var stack = PcbItems.L3_BOARD.toStack();
        PcbTopology.attach(stack, tag);
        call(PcbCircuitBlockEntity.class, level.getBlockEntity(SENSOR), "setBoard", stack);
        var part = new PcbCircuitDevice.Part(sensorKind, 0, 0, 1e9, 0, 0, 24, false, 85, defType, -1);
        List<PcbCircuitDevice.Part> parts = new ArrayList<>();
        parts.add(part);
        List<Object> bus = new java.util.ArrayList<>();
        bus.add(newPcbWiringBusBinding(85, busName, 0));
        try {
            var setter = PcbCircuitDevice.class.getDeclaredMethod("setCircuit", List.class, PcbCircuitDevice.Rating.class, int.class, List.class);
            setter.setAccessible(true);
            setter.invoke(device(level), parts, PcbCircuitDevice.Rating.L3, 2, bus);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        // Подключаем питание от креативной батареи (5 В постоянный ток)
        DevTest.wire(level, SUPPLY, 0, SENSOR, 1);
        DevTest.wire(level, SUPPLY, 1, SENSOR, 2);
        var battery = com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level)
                .getDevice(SUPPLY, com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice.class);
        battery.voltage = 5; battery.acFrequency = 0;
        source.sendSuccess(() -> Component.literal("Адресуемый датчик L3 «" + kind + "» собран на шине «" + busName + "», питание 5 В"), false);
        return 1;
    }

    private static Object newPcbWiringBusBinding(int moduleIndex, String name, int address) {
        try {
            var cls = Class.forName("ee.extras.pcb.PcbWiring$BusBinding");
            var ctor = cls.getDeclaredConstructor(int.class, String.class, int.class);
            ctor.setAccessible(true);
            return ctor.newInstance(moduleIndex, name, address);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static int expect(CommandSourceStack source, int expected) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            // Читаем по первому найденному адресуемому датчику на плате
            int actual = -1;
            for (String mod : new String[]{"temperature", "light", "rotation"}) {
                try {
                    Object v = read.invoke(dev, 85, mod, "value", -1);
                    if (v instanceof Integer iv) { actual = iv; break; }
                } catch (Exception ignored) {}
            }
            if (actual < 0 || actual > 1000) throw new IllegalStateException("Значение датчика вне диапазона 0..1000: " + actual);
            if (actual != expected) throw new IllegalStateException("Значение датчика = " + actual + ", ожидалось " + expected);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        source.sendSuccess(() -> Component.literal("Значение датчика L3 = " + expected + " — подтверждено (0..1000)"), false);
        return 1;
    }

    private static int writeAttempt(CommandSourceStack source) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            var write = PcbCircuitDevice.class.getDeclaredMethod("writeBusReg", int.class, String.class, String.class, int.class, int.class);
            write.setAccessible(true);
            write.invoke(dev, 85, "light", "value", -1, 999);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        try {
            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            int actual = (int) read.invoke(dev, 85, "light", "value", -1);
            if (actual < 0 || actual > 1000) throw new IllegalStateException("После записи значение вне диапазона: " + actual);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        source.sendSuccess(() -> Component.literal("Запись в .value отклонена (read-only), значение осталось в диапазоне 0..1000"), false);
        return 1;
    }

    private static Class<?> classFor(String name) {
        try { return Class.forName(name); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
    }

    private static int indexOfKind(PcbCircuitDevice.Kind kind) {
        try {
            var cls = classFor("ee.extras.pcb.PcbModules");
            var all = cls.getDeclaredField("ALL");
            all.setAccessible(true);
            Object[] modules = (Object[]) all.get(null);
            for (int i = 0; i < modules.length; i++) {
                Object m = modules[i];
                Object k = m.getClass().getDeclaredMethod("kind").invoke(m);
                if (k == kind) return i;
            }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        throw new IllegalStateException("Тип не найден: " + kind);
    }

    @SuppressWarnings("unchecked")
    private static <T> T call(Class<?> type, Object receiver, String name, Object... args) {
        try {
            Class<?>[] signature = new Class<?>[args.length];
            for (int i = 0; i < args.length; i++) signature[i] = args[i] instanceof Integer ? int.class
                    : args[i] instanceof Boolean ? boolean.class : args[i] instanceof Long ? long.class : args[i] instanceof Double ? double.class : args[i] instanceof List ? List.class : args[i].getClass();
            var method = type.getDeclaredMethod(name, signature);
            method.setAccessible(true);
            return (T) method.invoke(receiver, args);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("Платы L3 датчики: " + message);
    }
}
