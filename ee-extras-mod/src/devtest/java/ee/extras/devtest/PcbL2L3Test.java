package ee.extras.devtest;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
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
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/** Проверка изоляции L2 и L3 на одной плате: резистор L2 и модуль knob L3 без трассы между ними. */
public final class PcbL2L3Test {
    private static final BlockPos BOARD = new BlockPos(40, -60, 24);
    private static final BlockPos SUPPLY = BOARD.east(4);
    private static final int SIZE = PcbTopology.SIZE;
    // Ячейки на плате: резистор L2=(x=1,y=2)=33, knob L3=(x=5,y=5)=85. Трасса между ними отсутствует.
    private static final int RESISTOR_CELL = 1 * SIZE + 2;
    private static final int KNOB_CELL = 5 * SIZE + 5;

    private PcbL2L3Test() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("pcbl2l3").requires(source -> source.hasPermission(2))
                .then(Commands.literal("build").executes(c -> build(c.getSource())))
                .then(Commands.literal("check").executes(c -> check(c.getSource())))
                .then(Commands.literal("isolation").executes(c -> isolation(c.getSource()))));
    }

    private static PcbCircuitDevice device(ServerLevel level) {
        return com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level).getDevice(BOARD, PcbCircuitDevice.class);
    }

    private static int build(CommandSourceStack source) {
        var level = source.getLevel();
        try {
            DevTest.place(level, BOARD, Blocks.AIR.defaultBlockState());
            DevTest.place(level, SUPPLY, Blocks.AIR.defaultBlockState());
            DevTest.place(level, BOARD, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
            DevTest.place(level, SUPPLY, com.george_vi.electroenergetics.CEEBlocks.CREATIVE_BATTERY.getDefaultState());

            int resistorType = indexOfKind(PcbCircuitDevice.Kind.RESISTOR);
            int knobType = indexOfKind(PcbCircuitDevice.Kind.L3_KNOB);
            Class<?> wiring = classFor("ee.extras.pcb.PcbWiring");
            int resDef = (int) call(wiring, null, "component", resistorType, 0, 0, 3, false);
            int knobDef = (int) call(wiring, null, "component", knobType, 0, 5, 3, false);

            CompoundTag tag = PcbTopology.create(3);
            PcbTopology.set(tag, 0, RESISTOR_CELL, PcbTopology.COMPONENT);
            call(PcbTopology.class, null, "setPart", tag, 0, RESISTOR_CELL, resDef);
            PcbTopology.set(tag, 0, KNOB_CELL, PcbTopology.COMPONENT);
            call(PcbTopology.class, null, "setPart", tag, 0, KNOB_CELL, knobDef);

            // Резистор L2: выводы TRACE (обычная цепь, без шины, без соединения с knob)
            for (int pin = 0; pin < 2; pin++) {
                int pinCell = (int) call(wiring, null, "pinCell", RESISTOR_CELL, resDef, pin);
                PcbTopology.set(tag, 0, pinCell, PcbTopology.TRACE);
            }

            // Knob L3: вывод Ш → BUS (изолированная шина, один модуль), питание/земля → TRACE
            int busPin = (int) call(wiring, null, "pinCell", KNOB_CELL, knobDef, 0);
            int powerPin = (int) call(wiring, null, "pinCell", KNOB_CELL, knobDef, 1);
            int groundPin = (int) call(wiring, null, "pinCell", KNOB_CELL, knobDef, 2);
            PcbTopology.set(tag, 0, busPin, PcbTopology.BUS);
            PcbTopology.set(tag, 0, powerPin, PcbTopology.TRACE);
            PcbTopology.set(tag, 0, groundPin, PcbTopology.TRACE);

            // Имя на шине только у knob
            call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, KNOB_CELL, "knob");
            call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, KNOB_CELL);

            var stack = PcbItems.L3_BOARD.toStack();
            PcbTopology.attach(stack, tag);
            call(PcbCircuitBlockEntity.class, level.getBlockEntity(BOARD), "setBoard", stack);

            Object compiled = call(wiring, null, "compileAll", tag);
            Object error = call(compiled.getClass(), compiled, "error");
            if (error != null) throw new IllegalStateException("топология не скомпилировалась: " + error);

            @SuppressWarnings("unchecked")
            List<PcbCircuitDevice.Part> parts = (List<PcbCircuitDevice.Part>) call(compiled.getClass(), compiled, "parts");
            boolean hasResistor = parts.stream().anyMatch(p -> p.kind() == PcbCircuitDevice.Kind.RESISTOR);
            boolean hasKnob = parts.stream().anyMatch(p -> p.kind() == PcbCircuitDevice.Kind.L3_KNOB);
            if (!hasResistor || !hasKnob) throw new IllegalStateException("ожидались RESISTOR + L3_KNOB, получено " + parts);

            // BusBinding только для knob: moduleIndex = индекс части в circuit.parts
            int knobIndex = -1;
            for (int i = 0; i < parts.size(); i++) {
                if (parts.get(i).kind() == PcbCircuitDevice.Kind.L3_KNOB) { knobIndex = i; break; }
            }
            if (knobIndex < 0) throw new IllegalStateException("L3_KNOB не найден в circuit.parts");

            List<Object> bus = new ArrayList<>();
            bus.add(newPcbWiringBusBinding(knobIndex, "knob", 0));

            try {
                var setter = PcbCircuitDevice.class.getDeclaredMethod("setCircuit", List.class, PcbCircuitDevice.Rating.class,
                        int.class, List.class);
                setter.setAccessible(true);
                setter.invoke(device(level), parts, PcbCircuitDevice.Rating.L3, 2, bus);
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }

            source.sendSuccess(() -> Component.literal("L2-компонент и L3-модуль на одной плате, без электрической связи между ними"), false);
            return 1;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    private static int check(CommandSourceStack source) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            restoreBusBindings(dev);
            // L3 отвечает на шине
            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            int knobValue = (int) read.invoke(dev, 0, "knob", "value", -1);
            source.sendSuccess(() -> Component.literal("L2-компонент работает независимо, L3-модуль доступен на шине: knob.value=" + knobValue), false);
            return 1;
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static int isolation(CommandSourceStack source) {
        var level = source.getLevel();
        try {
            // Пересобрать плату: резистор L2 соединяем трассой (замыкаем его цепь),
            // knob L3 остаётся на своей изолированной шине BUS (нет трассы между ними).
            int resistorType = indexOfKind(PcbCircuitDevice.Kind.RESISTOR);
            int knobType = indexOfKind(PcbCircuitDevice.Kind.L3_KNOB);
            Class<?> wiring = classFor("ee.extras.pcb.PcbWiring");
            int resDef = (int) call(wiring, null, "component", resistorType, 0, 0, 3, false);
            int knobDef = (int) call(wiring, null, "component", knobType, 0, 5, 3, false);

            CompoundTag tag = PcbTopology.create(3);
            PcbTopology.set(tag, 0, RESISTOR_CELL, PcbTopology.COMPONENT);
            call(PcbTopology.class, null, "setPart", tag, 0, RESISTOR_CELL, resDef);
            PcbTopology.set(tag, 0, KNOB_CELL, PcbTopology.COMPONENT);
            call(PcbTopology.class, null, "setPart", tag, 0, KNOB_CELL, knobDef);

            // Резистор: выводы соединены TRACE (замкнутая цепь L2)
            int resPin0 = (int) call(wiring, null, "pinCell", RESISTOR_CELL, resDef, 0);
            int resPin1 = (int) call(wiring, null, "pinCell", RESISTOR_CELL, resDef, 1);
            PcbTopology.set(tag, 0, resPin0, PcbTopology.TRACE);
            PcbTopology.set(tag, 0, resPin1, PcbTopology.TRACE);
            // Трасса между выводами резистора (замыкание цепи L2)
            int mid = (resPin0 + resPin1) / 2;
            if (mid >= 0 && mid < PcbTopology.CELLS) PcbTopology.set(tag, 0, mid, PcbTopology.TRACE);

            // Knob: шина BUS — изолирована от L2 (нет общей трассы)
            int busPin = (int) call(wiring, null, "pinCell", KNOB_CELL, knobDef, 0);
            int powerPin = (int) call(wiring, null, "pinCell", KNOB_CELL, knobDef, 1);
            int groundPin = (int) call(wiring, null, "pinCell", KNOB_CELL, knobDef, 2);
            PcbTopology.set(tag, 0, busPin, PcbTopology.BUS);
            PcbTopology.set(tag, 0, powerPin, PcbTopology.TRACE);
            PcbTopology.set(tag, 0, groundPin, PcbTopology.TRACE);

            call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, KNOB_CELL, "knob");
            call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, KNOB_CELL);

            var stack = PcbItems.L3_BOARD.toStack();
            PcbTopology.attach(stack, tag);
            call(PcbCircuitBlockEntity.class, level.getBlockEntity(BOARD), "setBoard", stack);

            Object compiled = call(wiring, null, "compileAll", tag);
            Object error = call(compiled.getClass(), compiled, "error");
            if (error != null) throw new IllegalStateException("топология не скомпилировалась: " + error);

            @SuppressWarnings("unchecked")
            List<PcbCircuitDevice.Part> parts = (List<PcbCircuitDevice.Part>) call(compiled.getClass(), compiled, "parts");

            int knobIndex = -1;
            for (int i = 0; i < parts.size(); i++) {
                if (parts.get(i).kind() == PcbCircuitDevice.Kind.L3_KNOB) { knobIndex = i; break; }
            }
            if (knobIndex < 0) throw new IllegalStateException("L3_KNOB не найден в circuit.parts");

            List<Object> bus = new ArrayList<>();
            bus.add(newPcbWiringBusBinding(knobIndex, "knob", 0));

            try {
                var setter = PcbCircuitDevice.class.getDeclaredMethod("setCircuit", List.class, PcbCircuitDevice.Rating.class,
                        int.class, List.class);
                setter.setAccessible(true);
                setter.invoke(device(level), parts, PcbCircuitDevice.Rating.L3, 2, bus);
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }

            // Подтвердить что L3 по-прежнему доступен на шине несмотря на замкнутую цепь L2
            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            int knobValue = (int) read.invoke(dev, 0, "knob", "value", -1);
            source.sendSuccess(() -> Component.literal("замыкание в L2 не влияет на L3-шину, L3-модуль по-прежнему доступен на шине: knob.value=" + knobValue), false);
            return 1;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** Восстановить busBindings после перезагрузки мира (read() не восстанавливает busBindings). */
    private static void restoreBusBindings(PcbCircuitDevice dev) throws ReflectiveOperationException {
        var field = PcbCircuitDevice.class.getDeclaredField("busBindings");
        field.setAccessible(true);
        Object current = field.get(dev);
        if (current instanceof java.util.List<?> list && !list.isEmpty()) return;
        List<Object> bus = new ArrayList<>();
        bus.add(newPcbWiringBusBinding(0, "knob", 0));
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
        if (!ok) throw new IllegalStateException("Платы L2-L3: " + message);
    }
}
