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

import java.util.ArrayList;
import java.util.List;

/** Проверка адресуемой полосы L3: независимые секции strip[0..4], ошибка адреса 5 и неверного имени. */
public final class PcbL3StripTest {
    private static final BlockPos STRIP = new BlockPos(24, -60, 24);
    private static final BlockPos SUPPLY = STRIP.east(4);
    private PcbL3StripTest() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("pcbl3strip").requires(source -> source.hasPermission(2))
                .then(Commands.literal("build").executes(c -> build(c.getSource())))
                .then(Commands.literal("set")
                        .then(Commands.argument("section", IntegerArgumentType.integer(0, 4)))
                        .then(Commands.argument("value", IntegerArgumentType.integer(0, 1000))
                                .executes(c -> set(c.getSource(),
                                        IntegerArgumentType.getInteger(c, "section"),
                                        IntegerArgumentType.getInteger(c, "value")))))
                .then(Commands.literal("expect")
                        .then(Commands.argument("section", IntegerArgumentType.integer(0, 4)))
                        .then(Commands.argument("value", IntegerArgumentType.integer(0, 1000))
                                .executes(c -> expect(c.getSource(),
                                        IntegerArgumentType.getInteger(c, "section"),
                                        IntegerArgumentType.getInteger(c, "value")))))
                .then(Commands.literal("addr5").executes(c -> badAddress(c.getSource())))
                .then(Commands.literal("badname").executes(c -> badName(c.getSource()))));
    }

    private static PcbCircuitDevice device(ServerLevel level) {
        return com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level).getDevice(STRIP, PcbCircuitDevice.class);
    }

    private static int build(CommandSourceStack source) {
        var level = source.getLevel();
        DevTest.place(level, STRIP, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        DevTest.place(level, SUPPLY, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        DevTest.place(level, STRIP, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
        DevTest.place(level, SUPPLY, com.george_vi.electroenergetics.CEEBlocks.CREATIVE_BATTERY.getDefaultState());
        int l3StripType = indexOfKind(PcbCircuitDevice.Kind.L3_STRIP);
        var tag = PcbTopology.create(3);
        PcbTopology.set(tag, 0, 85, PcbTopology.COMPONENT);
        call(classFor("ee.extras.pcb.PcbTopology"), null, "setPart", tag, 0, 85,
                call(classFor("ee.extras.pcb.PcbWiring"), null, "component", l3StripType, 0, 5, 3, false));
        // Вывод 0 (Ш) — слева (ячейка 84), подключаем к шине L3
        PcbTopology.set(tag, 0, 84, PcbTopology.BUS);
        // Вывод 1 (П) — справа (ячейка 87), терминал питания
        PcbTopology.set(tag, 0, 87, PcbTopology.TERMINAL);
        // Вывод 2 (З) — ниже корпуса (ячейка 101), терминал земли
        PcbTopology.set(tag, 0, 101, PcbTopology.TERMINAL);
        // Имя на шине "strip" для модуля в ячейке 85
        call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, 85, "strip");
        call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, 85);
        var stack = PcbItems.L3_BOARD.toStack();
        PcbTopology.attach(stack, tag);
        call(PcbCircuitBlockEntity.class, level.getBlockEntity(STRIP), "setBoard", stack);
        var part = new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.L3_STRIP, 0, 0, 1e9, 0, 0, 24, false, 85, l3StripType, -1);
        List<PcbCircuitDevice.Part> parts = new ArrayList<>();
        parts.add(part);
        List<Object> bus = new java.util.ArrayList<>();
        bus.add(newPcbWiringBusBinding(85, "strip", 0));
        try {
            var setter = PcbCircuitDevice.class.getDeclaredMethod("setCircuit", List.class, PcbCircuitDevice.Rating.class, int.class, List.class);
            setter.setAccessible(true);
            setter.invoke(device(level), parts, PcbCircuitDevice.Rating.L3, 2, bus);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        // Питание от креативной батареи на выводы П(1) и З(2)
        DevTest.wire(level, SUPPLY, 0, STRIP, 1);
        DevTest.wire(level, SUPPLY, 1, STRIP, 2);
        var battery = com.george_vi.electroenergetics.devices.device.DevicesSavedData.load(level)
                .getDevice(SUPPLY, com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice.class);
        battery.voltage = 5; battery.acFrequency = 0;
        source.sendSuccess(() -> Component.literal("Адресуемая полоса L3 собрана на шине «strip», 5 секций"), false);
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

    private static int set(CommandSourceStack source, int section, int value) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            var write = PcbCircuitDevice.class.getDeclaredMethod("writeBusReg", int.class, String.class, String.class, int.class, int.class);
            write.setAccessible(true);
            write.invoke(dev, 85, "strip", null, section, value);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        source.sendSuccess(() -> Component.literal("strip[" + section + "] = " + value), false);
        return 1;
    }

    private static int expect(CommandSourceStack source, int section, int expected) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            int actual = (int) read.invoke(dev, 85, "strip", null, section);
            if (actual != expected) throw new IllegalStateException("strip[" + section + "] = " + actual + ", ожидалось " + expected);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        source.sendSuccess(() -> Component.literal("strip[" + section + "] = " + expected + " — подтверждено"), false);
        return 1;
    }

    private static int badAddress(CommandSourceStack source) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            int actual = (int) read.invoke(dev, 85, "strip", null, 5);
            if (actual != -2) throw new IllegalStateException("strip[5] = " + actual + ", ожидалась ошибка адреса -2");
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        source.sendSuccess(() -> Component.literal("strip[5] — ошибка адреса за пределами 0..4 — подтверждена"), false);
        return 1;
    }

    private static int badName(CommandSourceStack source) {
        var level = source.getLevel();
        var dev = device(level);
        try {
            var read = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            read.setAccessible(true);
            int actual = (int) read.invoke(dev, 85, "nope", null, 0);
            if (actual != -1) throw new IllegalStateException("readBusReg(nope) = " + actual + ", ожидалась ошибка модуля -1");
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        source.sendSuccess(() -> Component.literal("неверное имя модуля — ошибка — подтверждена"), false);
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
}
