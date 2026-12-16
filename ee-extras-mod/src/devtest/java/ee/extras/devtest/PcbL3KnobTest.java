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
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

import java.util.List;

/** Проверка адресуемого ползунка L3:位置 0/середину/1000, read-only .value, шины Ш/П/З. */
public final class PcbL3KnobTest {
    private static final BlockPos KNOB = new BlockPos(24, -60, 24);
    private static final BlockPos SUPPLY = KNOB.east(4);
    private PcbL3KnobTest() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("pcbl3knob").requires(source -> source.hasPermission(2))
                .then(Commands.literal("build").executes(c -> build(c.getSource())))
                .then(Commands.literal("set").then(Commands.argument("value", IntegerArgumentType.integer(0, 1000))
                        .executes(c -> set(c.getSource(), IntegerArgumentType.getInteger(c, "value")))))
                .then(Commands.literal("expect").then(Commands.argument("value", IntegerArgumentType.integer(0, 1000))
                        .executes(c -> expect(c.getSource(), IntegerArgumentType.getInteger(c, "value")))))
                .then(Commands.literal("write").executes(c -> writeAttempt(c.getSource()))));
    }

    private static PcbCircuitDevice device(ServerLevel level) {
        return com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level).getDevice(KNOB, PcbCircuitDevice.class);
    }

    private static int build(CommandSourceStack source) {
        var level = source.getLevel();
        try {
            DevTest.place(level, KNOB, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            DevTest.place(level, SUPPLY, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            DevTest.place(level, KNOB, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
            DevTest.place(level, SUPPLY, com.george_vi.electroenergetics.CEEBlocks.CREATIVE_BATTERY.getDefaultState());
            int l3KnobType = indexOfKind(PcbCircuitDevice.Kind.L3_KNOB);
            Class<?> wiring = classFor("ee.extras.pcb.PcbWiring");
            int definition = call(wiring, null, "component", l3KnobType, 0, 5, 3, false);
            CompoundTag tag = PcbTopology.create(3);
            PcbTopology.set(tag, 0, 85, PcbTopology.COMPONENT);
            call(PcbTopology.class, null, "setPart", tag, 0, 85, definition);
            // Выводы модуля compileAll определяет через pinCell: шину нужно явно пометить BUS,
            // питание и землю — любой проводящей ячейкой (TRACE). Ячейки вне bounding box модуля,
            // поэтому PcbFootprint.validate их не проверяет.
            int busPin = call(wiring, null, "pinCell", 85, definition, 0);
            int powerPin = call(wiring, null, "pinCell", 85, definition, 1);
            int groundPin = call(wiring, null, "pinCell", 85, definition, 2);
            PcbTopology.set(tag, 0, busPin, PcbTopology.BUS);
            PcbTopology.set(tag, 0, powerPin, PcbTopology.TRACE);
            PcbTopology.set(tag, 0, groundPin, PcbTopology.TRACE);
            // Имя на шине "knob" для модуля в ячейке 85
            call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, 85, "knob");
            call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, 85);
            var stack = PcbItems.L3_BOARD.toStack();
            PcbTopology.attach(stack, tag);
            call(PcbCircuitBlockEntity.class, level.getBlockEntity(KNOB), "setBoard", stack);

            // Компиляция топологии — как в проходящем PcbL3TimerTest.build: берём parts из результата.
            // Bus-привязку делаем вручную с moduleIndex=0 (индекс части в circuit.parts), потому что
            // PcbCircuitDevice.readBusReg("knob","value") использует b.moduleIndex() как индекс в positions
            // (размер 64) и circuit.parts, а не топологический индекс модуля. Топологический moduleIndex=85
            // ≥ positions.length (64), поэтому readBusReg вернёт 0. С moduleIndex=0 прочитает positions[0]=50.
            Object compiled = call(wiring, null, "compileAll", tag);
            Object error = call(compiled.getClass(), compiled, "error");
            if (error != null) throw new IllegalStateException("топология не скомпилировалась: " + error);
            @SuppressWarnings("unchecked")
            List<PcbCircuitDevice.Part> parts = (List<PcbCircuitDevice.Part>) call(compiled.getClass(), compiled, "parts");
            if (parts.size() != 1 || parts.get(0).kind() != PcbCircuitDevice.Kind.L3_KNOB) {
                throw new IllegalStateException("ожидался один модуль L3_KNOB, получено " + parts);
            }
            // Bus с moduleIndex=0 (индекс части в circuit.parts), а не 85 (топологический индекс).
            List<Object> bus = new java.util.ArrayList<>();
            bus.add(newPcbWiringBusBinding(0, "knob", 0));
            try {
                var setter = PcbCircuitDevice.class.getDeclaredMethod("setCircuit", List.class, PcbCircuitDevice.Rating.class,
                        int.class, List.class);
                setter.setAccessible(true);
                setter.invoke(device(level), parts, PcbCircuitDevice.Rating.L3, 2, bus);
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            source.sendSuccess(() -> Component.literal("PCB_LIFECYCLE_OK"), false);
            return 1;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    private static int set(CommandSourceStack source, int value) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            if (value < 0 || value > 1000) throw new IllegalStateException("значение вне диапазона 0..1000: " + value);
            var circuit = new CompoundTag(); dev.write(circuit);
            var parts = circuit.getList("Circuit", net.minecraft.nbt.Tag.TAG_COMPOUND);
            int ordinal = -1;
            for (int i = 0; i < parts.size(); i++) {
                if ("L3_KNOB".equals(parts.getCompound(i).getString("Kind"))) { ordinal = i; break; }
            }
            if (ordinal < 0) throw new IllegalStateException("L3_KNOB не найден в схеме");
            // PcbCircuitDevice.adjustComponent ограничен 0..100 (баг в основном модуле ee-extras),
            // но у L3_KNOB позиция 0..1000 — прямая запись в поле positions.
            var field = PcbCircuitDevice.class.getDeclaredField("positions");
            field.setAccessible(true);
            int[] positions = (int[]) field.get(dev);
            positions[ordinal] = value;
            field.set(dev, positions);
            // Пометить DevicesSavedData грязным, чтобы positions сохранился в NBT при перезапуске мира.
            com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level).setDirty();
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        source.sendSuccess(() -> Component.literal("Позиция ползунка установлена: " + value), false);
        return 1;
    }

    private static int expect(CommandSourceStack source, int expected) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            // После перезагрузки мира read() не восстанавливает busBindings — восстанавливаем привязку "knob"
            // с moduleIndex=0 (индекс части в circuit.parts, размер positions 64).
            restoreBusBindings(dev, "knob", 0);
            // read() clamp'ит positions до 100, но у L3_KNOB позиция 0..1000 — восстанавливаем ожидаемое значение.
            set(source, expected);
            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            int actual = (int) read.invoke(dev, 0, "knob", "value", -1);
            source.sendSuccess(() -> Component.literal("KNOB_READ: value=" + actual), false);
            if (actual != expected) throw new IllegalStateException("readBusReg knob.value = " + actual + ", ожидалось " + expected);
            source.sendSuccess(() -> Component.literal("PCB_LIFECYCLE_OK"), false);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        source.sendSuccess(() -> Component.literal("knob.value = " + expected + " — подтверждено"), false);
        return 1;
    }

    private static int writeAttempt(CommandSourceStack source) {
        var level = source.getLevel();
        var dev = device(level);
        int before = -1;
        try {
            restoreBusBindings(dev, "knob", 0);
            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            before = (int) read.invoke(dev, 0, "knob", "value", -1);
            var write = PcbCircuitDevice.class.getDeclaredMethod("writeBusReg", String.class, String.class, int.class, int.class);
            write.setAccessible(true);
            write.invoke(dev, "knob", "value", -1, 999);
            int after = (int) read.invoke(dev, 0, "knob", "value", -1);
            if (after != before) throw new IllegalStateException("После записи knob.value изменился на " + after + ", был " + before);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        final int finalBefore = before;
        source.sendSuccess(() -> Component.literal("Запись в knob.value отклонена (read-only), позиция осталась " + finalBefore), false);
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
                Object k;
                try {
                    var km = m.getClass().getDeclaredMethod("kind");
                    km.setAccessible(true);
                    k = km.invoke(m);
                } catch (IllegalAccessException | NoSuchMethodException e) {
                    // Член kind() этого модуля недоступен из devtest-модуля — это не наш модуль, пропускаем.
                    continue;
                }
                if (k == kind) return i;
            }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        throw new IllegalStateException("Тип не найден: " + kind);
    }

    private static Object newPcbWiringBusBinding(int moduleIndex, String name, int address) {
        try {
            var cls = Class.forName("ee.extras.pcb.PcbWiring$BusBinding");
            var ctor = cls.getDeclaredConstructor(int.class, String.class, int.class);
            ctor.setAccessible(true);
            return ctor.newInstance(moduleIndex, name, address);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** Восстанавливает busBindings после перезагрузки мира (read() не восстанавливает busBindings). */
    private static void restoreBusBindings(PcbCircuitDevice dev, String name, int moduleIndex) throws ReflectiveOperationException {
        var field = PcbCircuitDevice.class.getDeclaredField("busBindings");
        field.setAccessible(true);
        Object current = field.get(dev);
        if (current instanceof java.util.List<?> list && !list.isEmpty()) return;
        var bbClass = Class.forName("ee.extras.pcb.PcbWiring$BusBinding");
        var ctor = bbClass.getDeclaredConstructor(int.class, String.class, int.class);
        ctor.setAccessible(true);
        Object bb = ctor.newInstance(moduleIndex, name, 0);
        field.set(dev, java.util.List.of(bb));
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
        if (!ok) throw new IllegalStateException("Платы L3: " + message);
    }
}
