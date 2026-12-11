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

import java.util.ArrayList;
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
        DevTest.place(level, KNOB, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        DevTest.place(level, SUPPLY, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        DevTest.place(level, KNOB, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
        DevTest.place(level, SUPPLY, com.george_vi.electroenergetics.CEEBlocks.CREATIVE_BATTERY.getDefaultState());
        int l3KnobType = indexOfKind(PcbCircuitDevice.Kind.L3_KNOB);
        var tag = PcbTopology.create(3);
        PcbTopology.set(tag, 0, 85, PcbTopology.COMPONENT);
        call(classFor("ee.extras.pcb.PcbTopology"), null, "setPart", tag, 0, 85,
                call(classFor("ee.extras.pcb.PcbWiring"), null, "component", l3KnobType, 0, 5, 3, false));
        // Вывод 0 (Ш) — слева (ячейка 84), подключаем к шине
        PcbTopology.set(tag, 0, 84, PcbTopology.BUS);
        // Вывод 1 (П) — справа (ячейка 86), терминал питания
        PcbTopology.set(tag, 0, 86, PcbTopology.TERMINAL);
        // Вывод 2 (З) — сверху (ячейка 69), терминал земли
        PcbTopology.set(tag, 0, 69, PcbTopology.TERMINAL);
        // Имя на шине "knob" для модуля в ячейке 85
        call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, 85, "knob");
        call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, 85);
        var stack = PcbItems.L3_BOARD.toStack();
        PcbTopology.attach(stack, tag);
        call(PcbCircuitBlockEntity.class, level.getBlockEntity(KNOB), "setBoard", stack);
        var part = new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.L3_KNOB, 0, 0, 1e9, 0, 0, 24, false, 85, l3KnobType, -1);
        List<PcbCircuitDevice.Part> parts = new ArrayList<>();
        parts.add(part);
        List<Object> bus = new java.util.ArrayList<>();
        bus.add(newPcbWiringBusBinding(85, "knob", 0));
        try {
            var setter = PcbCircuitDevice.class.getDeclaredMethod("setCircuit", List.class, PcbCircuitDevice.Rating.class, int.class, List.class);
            setter.setAccessible(true);
            setter.invoke(device(level), parts, PcbCircuitDevice.Rating.L3, 2, bus);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        // Подключаем питание от креативной батареи
        DevTest.wire(level, SUPPLY, 0, KNOB, 1);
        DevTest.wire(level, SUPPLY, 1, KNOB, 2);
        var battery = com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level)
                .getDevice(SUPPLY, com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice.class);
        battery.voltage = 5; battery.acFrequency = 0;
        source.sendSuccess(() -> Component.literal("Адресуемый ползунок L3 собран на шине «knob», позиция 50"), false);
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

    private static int set(CommandSourceStack source, int value) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            var adj = PcbCircuitDevice.class.getDeclaredMethod("adjustComponent", int.class, int.class);
            adj.setAccessible(true);
            var circuit = new CompoundTag(); dev.write(circuit);
            var parts = circuit.getList("Circuit", net.minecraft.nbt.Tag.TAG_COMPOUND);
            int ordinal = -1;
            for (int i = 0; i < parts.size(); i++) {
                if ("L3_KNOB".equals(parts.getCompound(i).getString("Kind"))) { ordinal = i; break; }
            }
            if (ordinal < 0) throw new IllegalStateException("L3_KNOB не найден в схеме");
            boolean ok = (boolean) adj.invoke(dev, ordinal, value);
            if (!ok) throw new IllegalStateException("adjustComponent вернул false");
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        source.sendSuccess(() -> Component.literal("Позиция ползунка установлена: " + value), false);
        return 1;
    }

    private static int expect(CommandSourceStack source, int expected) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            int actual = (int) read.invoke(dev, 85, "knob", "value", -1);
            if (actual != expected) throw new IllegalStateException("readBusReg knob.value = " + actual + ", ожидалось " + expected);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        source.sendSuccess(() -> Component.literal("knob.value = " + expected + " — подтверждено"), false);
        return 1;
    }

    private static int writeAttempt(CommandSourceStack source) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            var write = PcbCircuitDevice.class.getDeclaredMethod("writeBusReg", int.class, String.class, String.class, int.class, int.class);
            write.setAccessible(true);
            write.invoke(dev, 85, "knob", "value", -1, 999);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        try {
            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            int actual = (int) read.invoke(dev, 85, "knob", "value", -1);
            if (actual != 50) throw new IllegalStateException("После записи knob.value изменился на " + actual + ", должен остаться 50");
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        source.sendSuccess(() -> Component.literal("Запись в knob.value отклонена (read-only), позиция осталась 50"), false);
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
        if (!ok) throw new IllegalStateException("Платы L3: " + message);
    }
}
