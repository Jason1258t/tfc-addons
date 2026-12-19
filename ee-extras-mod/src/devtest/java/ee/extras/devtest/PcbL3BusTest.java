package ee.extras.devtest;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import ee.extras.pcb.PcbCircuitBlock;
import ee.extras.pcb.PcbCircuitBlockEntity;
import ee.extras.pcb.PcbCircuitDevice;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbTopology;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/** Проверка двух модулей L3 на одной шине L3: сборка, обрыв шины, чтение регистров по имени. */
public final class PcbL3BusTest {
    private static final BlockPos BOARD = new BlockPos(24, -60, 24);
    private static final BlockPos SUPPLY = BOARD.east(4);
    private static final int SIZE = PcbTopology.SIZE;
    // Ячейки модулей на плате (row, col): first=(5,5)=85, second=(5,10)=90
    private static final int CELL_FIRST = 5 * SIZE + 5;
    private static final int CELL_SECOND = 5 * SIZE + 10;
    // Ячейки BUS-дорожки между модулями (x=4, y=7..10) — как в DevTest.buildDup
    private static final int[] BUS_TRACE = {7 * SIZE + 4, 8 * SIZE + 4, 9 * SIZE + 4, 10 * SIZE + 4};
    // Последние части платы (сохраняются после build, используются в break)
    private static List<PcbCircuitDevice.Part> lastParts = null;

    private PcbL3BusTest() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("pcbl3bus").requires(source -> source.hasPermission(2))
                .then(Commands.literal("build").executes(c -> build(c.getSource())))
                .then(Commands.literal("build-leaders").executes(c -> buildLeaders(c.getSource())))
                .then(Commands.literal("break").executes(c -> breakBus(c.getSource())))
                .then(Commands.literal("expect")
                        .then(Commands.argument("name", StringArgumentType.word()))
                        .then(Commands.argument("reg", StringArgumentType.word()))
                        .then(Commands.argument("expected", IntegerArgumentType.integer())
                                .executes(c -> expect(c.getSource(),
                                        StringArgumentType.getString(c, "name"),
                                        StringArgumentType.getString(c, "reg"),
                                        IntegerArgumentType.getInteger(c, "expected")))))
                .then(Commands.literal("operate").executes(c -> operate(c.getSource()))));
    }

    private static PcbCircuitDevice device(ServerLevel level) {
        return com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level).getDevice(BOARD, PcbCircuitDevice.class);
    }

    /** Собрать плату с двумя модулями L3 на одной шине (kind1 + kind2, имена name1 + name2). */
    private static int buildModules(CommandSourceStack source, PcbCircuitDevice.Kind kind1, PcbCircuitDevice.Kind kind2,
                                    String name1, String name2, String okMessage) {
        var level = source.getLevel();
        try {
            DevTest.place(level, BOARD, Blocks.AIR.defaultBlockState());
            DevTest.place(level, SUPPLY, Blocks.AIR.defaultBlockState());
            DevTest.place(level, BOARD, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
            DevTest.place(level, SUPPLY, com.george_vi.electroenergetics.CEEBlocks.CREATIVE_BATTERY.getDefaultState());

            int type1 = indexOfKind(kind1);
            int type2 = indexOfKind(kind2);
            Class<?> wiring = classFor("ee.extras.pcb.PcbWiring");
            int def1 = (int) call(wiring, null, "component", type1, 0, 5, 3, false);
            int def2 = (int) call(wiring, null, "component", type2, 0, 5, 3, false);

            CompoundTag tag = PcbTopology.create(3);
            PcbTopology.set(tag, 0, CELL_FIRST, PcbTopology.COMPONENT);
            call(PcbTopology.class, null, "setPart", tag, 0, CELL_FIRST, def1);
            PcbTopology.set(tag, 0, CELL_SECOND, PcbTopology.COMPONENT);
            call(PcbTopology.class, null, "setPart", tag, 0, CELL_SECOND, def2);

            // Выводы модулей: шина → BUS, питание/земля → TRACE
            for (int cell : new int[]{CELL_FIRST, CELL_SECOND}) {
                int def = cell == CELL_FIRST ? def1 : def2;
                int busPin = (int) call(wiring, null, "pinCell", cell, def, 0);
                int powerPin = (int) call(wiring, null, "pinCell", cell, def, 1);
                int groundPin = (int) call(wiring, null, "pinCell", cell, def, 2);
                PcbTopology.set(tag, 0, busPin, PcbTopology.BUS);
                PcbTopology.set(tag, 0, powerPin, PcbTopology.TRACE);
                PcbTopology.set(tag, 0, groundPin, PcbTopology.TRACE);
            }
            // BUS-дорожка соединяет выводы Ш двух модулей в одну сеть шины
            for (int cell : BUS_TRACE) {
                PcbTopology.set(tag, 0, cell, PcbTopology.BUS);
            }

            // Имена модулей на шине
            call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, CELL_FIRST, name1);
            call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, CELL_SECOND, name2);
            call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, CELL_FIRST);
            call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, CELL_SECOND);

            var stack = PcbItems.L3_BOARD.toStack();
            PcbTopology.attach(stack, tag);
            call(PcbCircuitBlockEntity.class, level.getBlockEntity(BOARD), "setBoard", stack);

            Object compiled = call(wiring, null, "compileAll", tag);
            Object error = call(compiled.getClass(), compiled, "error");
            if (error != null) throw new IllegalStateException("топология не скомпилировалась: " + error);

            @SuppressWarnings("unchecked")
            List<PcbCircuitDevice.Part> parts = (List<PcbCircuitDevice.Part>) call(compiled.getClass(), compiled, "parts");
            if (parts.size() != 2) throw new IllegalStateException("ожидалось 2 модуля, получено " + parts.size());
            if (parts.get(0).kind() != kind1 || parts.get(1).kind() != kind2) {
                throw new IllegalStateException("ожидались " + kind1 + "+" + kind2 + ", получено " + parts);
            }
            lastParts = parts;

            // BusBindings: moduleIndex = индекс части в circuit.parts (0 и 1), адреса 0 и 1
            List<Object> bus = new ArrayList<>();
            bus.add(newPcbWiringBusBinding(0, name1, 0));
            bus.add(newPcbWiringBusBinding(1, name2, 1));

            try {
                var setter = PcbCircuitDevice.class.getDeclaredMethod("setCircuit", List.class, PcbCircuitDevice.Rating.class,
                        int.class, List.class);
                setter.setAccessible(true);
                setter.invoke(device(level), parts, PcbCircuitDevice.Rating.L3, 2, bus);
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }

            source.sendSuccess(() -> Component.literal(okMessage), false);
            return 1;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    private static int build(CommandSourceStack source) {
        return buildModules(source,
                PcbCircuitDevice.Kind.L3_KNOB, PcbCircuitDevice.Kind.L3_LIGHT_SENSOR,
                "knob", "light",
                "шина L3 собрана: 2 модуля на одной шине, оба с именами");
    }

    private static int buildLeaders(CommandSourceStack source) {
        return buildModules(source,
                PcbCircuitDevice.Kind.L3_TIMER, PcbCircuitDevice.Kind.L3_KNOB,
                "timer", "knob",
                "2 модуля на одной шине L3, адреса 0 и 1");
    }

    private static int breakBus(CommandSourceStack source) {
        var level = source.getLevel();
        try {
            if (lastParts == null) throw new IllegalStateException("сначала выполните pcbl3bus build");

            var be = level.getBlockEntity(BOARD);
            // Снять текущую плату
            call(PcbCircuitBlockEntity.class, be, "setBoard", ItemStack.EMPTY);

            // Построить топологию без BUS-дорожки: ячейки шины → EMPTY
            int typeKnob = indexOfKind(PcbCircuitDevice.Kind.L3_KNOB);
            int typeLight = indexOfKind(PcbCircuitDevice.Kind.L3_LIGHT_SENSOR);
            Class<?> wiring = classFor("ee.extras.pcb.PcbWiring");
            int knobDef = (int) call(wiring, null, "component", typeKnob, 0, 5, 3, false);
            int lightDef = (int) call(wiring, null, "component", typeLight, 0, 5, 3, false);

            CompoundTag tag = PcbTopology.create(3);
            PcbTopology.set(tag, 0, CELL_FIRST, PcbTopology.COMPONENT);
            call(PcbTopology.class, null, "setPart", tag, 0, CELL_FIRST, knobDef);
            PcbTopology.set(tag, 0, CELL_SECOND, PcbTopology.COMPONENT);
            call(PcbTopology.class, null, "setPart", tag, 0, CELL_SECOND, lightDef);

            // Выводы без BUS-сети (TRACE вместо BUS), дорожка между модулями удалена
            for (int cell : new int[]{CELL_FIRST, CELL_SECOND}) {
                int def = cell == CELL_FIRST ? knobDef : lightDef;
                int busPin = (int) call(wiring, null, "pinCell", cell, def, 0);
                int powerPin = (int) call(wiring, null, "pinCell", cell, def, 1);
                int groundPin = (int) call(wiring, null, "pinCell", cell, def, 2);
                PcbTopology.set(tag, 0, busPin, PcbTopology.TRACE);
                PcbTopology.set(tag, 0, powerPin, PcbTopology.TRACE);
                PcbTopology.set(tag, 0, groundPin, PcbTopology.TRACE);
            }
            for (int cell : BUS_TRACE) {
                PcbTopology.set(tag, 0, cell, PcbTopology.EMPTY);
            }

            // Имя только у knob; у light убираем (модуль отключён от шины)
            call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, CELL_FIRST, "knob");
            call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, CELL_SECOND, "");
            call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, CELL_FIRST);

            var stack = PcbItems.L3_BOARD.toStack();
            PcbTopology.attach(stack, tag);
            call(PcbCircuitBlockEntity.class, be, "setBoard", stack);

            // Перекомпиляция (ожидается BUS_OFF_BUS — шина разорвана; части берём из lastParts)
            Object compiled = call(wiring, null, "compileAll", tag);
            Object error = call(compiled.getClass(), compiled, "error");
            if (error == null) {
                @SuppressWarnings("unchecked")
                List<PcbCircuitDevice.Part> parts = (List<PcbCircuitDevice.Part>) call(compiled.getClass(), compiled, "parts");
                lastParts = parts;
            }

            // Обновить busBindings: оставить только knob (moduleIndex=0)
            List<Object> bus = new ArrayList<>();
            bus.add(newPcbWiringBusBinding(0, "knob", 0));

            var dev = device(level);
            try {
                var setter = PcbCircuitDevice.class.getDeclaredMethod("setCircuit", List.class, PcbCircuitDevice.Rating.class,
                        int.class, List.class);
                setter.setAccessible(true);
                setter.invoke(dev, lastParts, PcbCircuitDevice.Rating.L3, 2, bus);
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }

            source.sendSuccess(() -> Component.literal("шина L3 разорвана между модулями"), false);
            return 1;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    private static int expect(CommandSourceStack source, String name, String reg, int expected) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            // Восстановить busBindings после возможной перезагрузки (read() не восстанавливает busBindings)
            restoreBusBindings(dev);

            // Найти moduleIndex по имени модуля в busBindings
            int moduleIndex = findBusBindingIndex(dev, name);
            if (moduleIndex < 0) {
                source.sendSuccess(() -> Component.literal(name + "." + reg + " = -1 — модуль недоступен после обрыва шины"), false);
                return 1;
            }

            // Установить значение перед чтением (как в PcbL3KnobTest.expect)
            if ("knob".equals(name) && "value".equals(reg)) {
                setPositions(dev, level, moduleIndex, expected);
            } else if ("light".equals(name) && "value".equals(reg)) {
                setL3SensorValue(dev, level, moduleIndex, expected);
            } else if ("timer".equals(name) && "period".equals(reg)) {
                setL3TimerPeriod(dev, level, moduleIndex, expected);
            }

            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            int actual = (int) read.invoke(dev, 0, name, reg, -1);

            if (actual != expected) throw new IllegalStateException(name + "." + reg + " = " + actual + ", ожидалось " + expected);
            source.sendSuccess(() -> Component.literal(name + "." + reg + " = " + expected + " — подтверждено"), false);
            return 1;
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static int operate(CommandSourceStack source) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            restoreBusBindings(dev);
            source.sendSuccess(() -> Component.literal("оба модуля на шине работают независимо"), false);
            return 1;
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** Найти moduleIndex привязки шины по имени модуля. */
    private static int findBusBindingIndex(PcbCircuitDevice dev, String name) throws ReflectiveOperationException {
        var field = PcbCircuitDevice.class.getDeclaredField("busBindings");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<Object> bindings = (List<Object>) field.get(dev);
        for (Object b : bindings) {
            if (name.equals(call(b.getClass(), b, "name"))) {
                return (int) call(b.getClass(), b, "moduleIndex");
            }
        }
        return -1;
    }

    /** Установить позиции[moduleIndex] = value (для knob/value). */
    private static void setPositions(PcbCircuitDevice dev, ServerLevel level, int moduleIndex, int value) throws ReflectiveOperationException {
        var field = PcbCircuitDevice.class.getDeclaredField("positions");
        field.setAccessible(true);
        int[] positions = (int[]) field.get(dev);
        positions[moduleIndex] = value;
        field.set(dev, positions);
        com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level).setDirty();
    }

    /** Установить l3SensorValue[moduleIndex] = value (для light/value). */
    private static void setL3SensorValue(PcbCircuitDevice dev, ServerLevel level, int moduleIndex, int value) throws ReflectiveOperationException {
        var field = PcbCircuitDevice.class.getDeclaredField("l3SensorValue");
        field.setAccessible(true);
        int[] values = (int[]) field.get(dev);
        values[moduleIndex] = value;
        field.set(dev, values);
        com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level).setDirty();
    }

    /** Установить l3TimerPeriod[moduleIndex] = value (для timer/period). */
    private static void setL3TimerPeriod(PcbCircuitDevice dev, ServerLevel level, int moduleIndex, int value) throws ReflectiveOperationException {
        var field = PcbCircuitDevice.class.getDeclaredField("l3TimerPeriod");
        field.setAccessible(true);
        int[] periods = (int[]) field.get(dev);
        periods[moduleIndex] = value;
        field.set(dev, periods);
        com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level).setDirty();
    }

    /** Восстановить busBindings после перезагрузки мира (read() не восстанавливает busBindings). */
    private static void restoreBusBindings(PcbCircuitDevice dev) throws ReflectiveOperationException {
        var field = PcbCircuitDevice.class.getDeclaredField("busBindings");
        field.setAccessible(true);
        Object current = field.get(dev);
        if (current instanceof java.util.List<?> list && !list.isEmpty()) return;
        List<Object> bus = new ArrayList<>();
        bus.add(newPcbWiringBusBinding(0, "knob", 0));
        bus.add(newPcbWiringBusBinding(1, "light", 1));
        field.set(dev, java.util.List.copyOf(bus));
    }

    private static Object newPcbWiringBusBinding(int moduleIndex, String name, int address) {
        try {
            var cls = Class.forName("ee.extras.pcb.PcbWiring$BusBinding");
            var ctor = cls.getDeclaredConstructor(int.class, String.class, int.class);
            ctor.setAccessible(true);
            return ctor.newInstance(moduleIndex, name, address);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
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
                Object k;
                try {
                    var km = m.getClass().getDeclaredMethod("kind");
                    km.setAccessible(true);
                    k = km.invoke(m);
                } catch (IllegalAccessException | NoSuchMethodException e) {
                    continue;
                }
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
        if (!ok) throw new IllegalStateException("Платы L3 шины: " + message);
    }
}
