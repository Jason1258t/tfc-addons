package ee.extras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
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
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

import java.util.Arrays;
import java.util.List;

/** Проверка программируемого таймера L3: .period 1..12000, .left/.done, питание, отсчёт и сохранение NBT. */
public final class PcbL3TimerTest {
    private static final BlockPos TIMER = new BlockPos(32, -60, 24);
    private static final BlockPos SUPPLY = TIMER.east(4);
    private static final BlockPos LOGIC_POWER = TIMER.north();
    private static final int MODULE = 85;
    private static int sampledLeft = -1;
    private static int frozenLeft = -1;

    private PcbL3TimerTest() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("pcbl3timer").requires(source -> source.hasPermission(2))
                .then(Commands.literal("build").executes(c -> build(c.getSource())))
                .then(Commands.literal("write").then(Commands.literal("period")
                        .then(Commands.argument("value", IntegerArgumentType.integer())
                                .executes(c -> writePeriod(c.getSource(), IntegerArgumentType.getInteger(c, "value"))))))
                .then(Commands.literal("read").then(Commands.argument("reg", StringArgumentType.word())
                        .executes(c -> read(c.getSource(), StringArgumentType.getString(c, "reg")))))
                .then(Commands.literal("expect").then(Commands.argument("reg", StringArgumentType.word())
                        .then(Commands.argument("value", IntegerArgumentType.integer())
                                .executes(c -> expect(c.getSource(), StringArgumentType.getString(c, "reg"),
                                        IntegerArgumentType.getInteger(c, "value"))))))
                .then(Commands.literal("contract").executes(c -> contract(c.getSource())))
                .then(Commands.literal("sample").executes(c -> sample(c.getSource())))
                .then(Commands.literal("elapsed").executes(c -> elapsed(c.getSource())))
                .then(Commands.literal("power")
                        .then(Commands.literal("on").executes(c -> power(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> power(c.getSource(), false))))
                .then(Commands.literal("expect-off").executes(c -> expectOff(c.getSource())))
                .then(Commands.literal("reload").executes(c -> reload(c.getSource()))));
    }

    private static PcbCircuitDevice device(ServerLevel level) {
        return DevicesSavedData.load(level).getDevice(TIMER, PcbCircuitDevice.class);
    }

    private static int build(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        sampledLeft = frozenLeft = -1;
        for (BlockPos pos : new BlockPos[]{TIMER, SUPPLY, LOGIC_POWER}) DevTest.place(level, pos, Blocks.AIR.defaultBlockState());
        DevTest.place(level, TIMER, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState()
                .setValue(PcbCircuitBlock.CUSTOM, true).setValue(PcbCircuitBlock.FACING, Direction.UP));
        DevTest.place(level, SUPPLY, CEEBlocks.CREATIVE_BATTERY.getDefaultState());

        int timerType = indexOfKind(PcbCircuitDevice.Kind.L3_TIMER);
        checkModuleDefinition(timerType);
        CompoundTag tag = PcbTopology.create(3);
        PcbTopology.set(tag, 0, MODULE, PcbTopology.COMPONENT);
        Class<?> wiring = classFor("ee.extras.pcb.PcbWiring");
        int definition = call(wiring, null, "component", timerType, 0, 5, 3, false);
        call(PcbTopology.class, null, "setPart", tag, 0, MODULE, definition);
        // Три настоящих вывода модуля: шина, питание и земля.
        int busPin = call(wiring, null, "pinCell", MODULE, definition, 0);
        int powerPin = call(wiring, null, "pinCell", MODULE, definition, 1);
        int groundPin = call(wiring, null, "pinCell", MODULE, definition, 2);
        PcbTopology.set(tag, 0, busPin, PcbTopology.BUS);
        PcbTopology.set(tag, 0, powerPin, PcbTopology.TERMINAL);
        PcbTopology.set(tag, 0, groundPin, PcbTopology.TERMINAL);
        call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, MODULE, "timer");
        call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, MODULE);

        var stack = PcbItems.L3_BOARD.toStack();
        PcbTopology.attach(stack, tag);
        call(PcbCircuitBlockEntity.class, level.getBlockEntity(TIMER), "setBoard", stack);
        Object compiled = call(wiring, null, "compileAll", tag);
        Object error = call(compiled.getClass(), compiled, "error");
        check(error == null, "топология не скомпилировалась: " + error);
        @SuppressWarnings("unchecked")
        List<PcbCircuitDevice.Part> parts = (List<PcbCircuitDevice.Part>) call(compiled.getClass(), compiled, "parts");
        @SuppressWarnings("unchecked")
        List<Object> bus = (List<Object>) call(compiled.getClass(), compiled, "bus");
        check(parts.size() == 1 && parts.get(0).kind() == PcbCircuitDevice.Kind.L3_TIMER,
                "ожидался один модуль L3_TIMER, получено " + parts);
        check(bus.size() == 1, "ожидалась одна привязка шины, получено " + bus.size());
        Object binding = bus.get(0);
        int boundModule = call(binding.getClass(), binding, "moduleIndex");
        String boundName = call(binding.getClass(), binding, "name");
        check(boundModule == MODULE && "timer".equals(boundName),
                "привязка шины " + boundModule + "/" + boundName + ", ожидалось " + MODULE + "/timer");
        try {
            var setter = PcbCircuitDevice.class.getDeclaredMethod("setCircuit", List.class, PcbCircuitDevice.Rating.class,
                    int.class, List.class);
            setter.setAccessible(true);
            setter.invoke(device(level), parts, PcbCircuitDevice.Rating.L3, 2, bus);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }

        PcbCircuitDevice.Part timer = parts.get(0);
        DevTest.wire(level, SUPPLY, 1, TIMER, timer.b());
        DevTest.wire(level, SUPPLY, 0, TIMER, timer.coilA());
        CreativeBatteryDevice battery = DevicesSavedData.load(level).getDevice(SUPPLY, CreativeBatteryDevice.class);
        battery.voltage = 5;
        battery.acFrequency = 0;
        // Текущее питание логики платы определяется реальным редстоун-сигналом на северной стороне.
        DevTest.place(level, LOGIC_POWER, Blocks.REDSTONE_BLOCK.defaultBlockState());
        check(level.getServer().getRecipeManager().byKey(ResourceLocation.parse("ee_extras:pcb_l3_timer")).isPresent(),
                "рецепт ee_extras:pcb_l3_timer не загружен");
        check(Arrays.equals(state(level), new int[]{0, 0, 0}), "начальное состояние не 0/0/0: " + Arrays.toString(state(level)));
        source.sendSuccess(() -> Component.literal("Таймер L3 собран: модель clock 2×3, шина timer, выводы Ш/П/З, питание 5 В"), false);
        return 1;
    }

    private static int writePeriod(CommandSourceStack source, int value) {
        ServerLevel level = source.getLevel();
        int[] before = state(level);
        writeBus(level, "period", value);
        int[] after = state(level);
        boolean valid = value >= 1 && value <= 12000;
        if (valid) {
            check(Arrays.equals(after, new int[]{value, value, 0}),
                    "после записи period=" + value + " состояние " + Arrays.toString(after));
        } else {
            check(Arrays.equals(before, after), "запрещённая запись period=" + value + " изменила состояние на "
                    + Arrays.toString(after) + ", было " + Arrays.toString(before));
        }
        source.sendSuccess(() -> Component.literal(valid
                ? "timer.period = " + value + ", left сброшен на " + value + ", done = 0"
                : "Запись timer.period = " + value + " отклонена; состояние не изменилось: " + Arrays.toString(after)), false);
        return 1;
    }

    private static int read(CommandSourceStack source, String reg) {
        int value = readBus(source.getLevel(), reg);
        source.sendSuccess(() -> Component.literal("timer." + reg + " = " + value), false);
        return 1;
    }

    private static int expect(CommandSourceStack source, String reg, int expected) {
        int actual = readBus(source.getLevel(), reg);
        check(actual == expected, "timer." + reg + " = " + actual + ", ожидалось " + expected);
        source.sendSuccess(() -> Component.literal("timer." + reg + " = " + expected + " — подтверждено"), false);
        return 1;
    }

    /** Мгновенная часть приёмки: обе границы, запрещённые значения, read-only регистры и NBT. */
    private static int contract(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        for (int valid : new int[]{1, 12000}) {
            writeBus(level, "period", valid);
            check(Arrays.equals(state(level), new int[]{valid, valid, 0}), "граница period=" + valid + " не принята");
        }
        int[] baseline = state(level);
        for (int invalid : new int[]{0, -1, 12001}) {
            writeBus(level, "period", invalid);
            check(Arrays.equals(state(level), baseline), "period=" + invalid + " изменил состояние");
        }
        writeBus(level, "left", 777);
        writeBus(level, "done", 1);
        check(Arrays.equals(state(level), baseline), "запись в read-only .left/.done изменила состояние");
        CompoundTag saved = new CompoundTag();
        device(level).write(saved);
        device(level).read(saved);
        check(Arrays.equals(state(level), baseline), "NBT round-trip изменил period/left/done: " + Arrays.toString(state(level)));
        writeBus(level, "period", 20);
        source.sendSuccess(() -> Component.literal("Контракт таймера L3 подтверждён: 1/12000, 0/-1/12001 отклонены, "
                + ".left/.done read-only, NBT сохранён; установлен period = 20"), false);
        return 1;
    }

    private static int sample(CommandSourceStack source) {
        sampledLeft = readBus(source.getLevel(), "left");
        check(sampledLeft > 0, "для проверки отсчёта нужен left > 0, получено " + sampledLeft);
        source.sendSuccess(() -> Component.literal("Начало проверки отсчёта: timer.left = " + sampledLeft), false);
        return 1;
    }

    private static int elapsed(CommandSourceStack source) {
        check(sampledLeft > 0, "сначала выполните pcbl3timer sample при left > 0");
        int left = readBus(source.getLevel(), "left");
        int done = readBus(source.getLevel(), "done");
        check(left < sampledLeft || left == 0 && done == 1,
                "left не уменьшился: было " + sampledLeft + ", стало " + left + ", done=" + done);
        source.sendSuccess(() -> Component.literal("Отсчёт подтверждён: left " + sampledLeft + " → " + left + ", done = " + done), false);
        return 1;
    }

    private static int power(CommandSourceStack source, boolean on) {
        ServerLevel level = source.getLevel();
        if (!on) frozenLeft = readBus(level, "left");
        DevTest.place(level, LOGIC_POWER, (on ? Blocks.REDSTONE_BLOCK : Blocks.AIR).defaultBlockState());
        source.sendSuccess(() -> Component.literal(on ? "Питание логики платы включено" :
                "Питание логики платы отключено при left = " + frozenLeft + "; после тика done должен быть 0, left заморожен"), false);
        return 1;
    }

    private static int expectOff(CommandSourceStack source) {
        check(frozenLeft >= 0, "сначала выполните pcbl3timer power off");
        int left = readBus(source.getLevel(), "left");
        int done = readBus(source.getLevel(), "done");
        check(done == 0, "при потере питания done = " + done + ", ожидалось 0");
        check(left == frozenLeft, "при потере питания left = " + left + ", ожидалась заморозка на " + frozenLeft);
        source.sendSuccess(() -> Component.literal("Потеря питания подтверждена: done = 0, left заморожен на " + left), false);
        return 1;
    }

    private static int reload(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        int[] before = state(level);
        CompoundTag saved = new CompoundTag();
        device(level).write(saved);
        device(level).read(saved);
        int[] after = state(level);
        check(Arrays.equals(before, after), "NBT: было " + Arrays.toString(before) + ", стало " + Arrays.toString(after));
        source.sendSuccess(() -> Component.literal("NBT period/left/done сохранён: " + Arrays.toString(after)), false);
        return 1;
    }

    private static int[] state(ServerLevel level) {
        return new int[]{readBus(level, "period"), readBus(level, "left"), readBus(level, "done")};
    }

    private static int readBus(ServerLevel level, String reg) {
        checkRegister(reg);
        try {
            var method = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            method.setAccessible(true);
            return (int) method.invoke(device(level), MODULE, "timer", reg, -1);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void writeBus(ServerLevel level, String reg, int value) {
        checkRegister(reg);
        try {
            var method = PcbCircuitDevice.class.getDeclaredMethod("writeBusReg", int.class, String.class, String.class,
                    int.class, int.class);
            method.setAccessible(true);
            method.invoke(device(level), MODULE, "timer", reg, -1, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void checkRegister(String reg) {
        check(reg.equals("period") || reg.equals("left") || reg.equals("done"),
                "неизвестный регистр " + reg + ", ожидается period/left/done");
    }

    private static void checkModuleDefinition(int type) {
        try {
            var all = classFor("ee.extras.pcb.PcbModules").getDeclaredField("ALL");
            all.setAccessible(true);
            Object module = ((Object[]) all.get(null))[type];
            String model = call(module.getClass(), module, "model");
            int width = call(module.getClass(), module, "width");
            int height = call(module.getClass(), module, "height");
            int level = call(module.getClass(), module, "level");
            String bus = call(module.getClass(), module, "pinName", 0);
            String power = call(module.getClass(), module, "pinName", 1);
            String ground = call(module.getClass(), module, "pinName", 2);
            check(model.equals("clock") && width == 2 && height == 3 && level == 3,
                    "описание модуля " + model + " " + width + "×" + height + " L" + level);
            check(bus.startsWith("Шина") && power.startsWith("Питание") && ground.startsWith("Земля"),
                    "выводы модуля: " + bus + "/" + power + "/" + ground);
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
                Object value = call(modules[i].getClass(), modules[i], "kind");
                if (value == kind) return i;
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException("Тип не найден: " + kind);
    }

    private static Class<?> classFor(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T call(Class<?> type, Object receiver, String name, Object... args) {
        try {
            Class<?>[] signature = new Class<?>[args.length];
            for (int i = 0; i < args.length; i++) {
                signature[i] = args[i] instanceof Integer ? int.class
                        : args[i] instanceof Boolean ? boolean.class
                        : args[i] instanceof Long ? long.class
                        : args[i] instanceof Double ? double.class
                        : args[i].getClass();
            }
            var method = type.getDeclaredMethod(name, signature);
            method.setAccessible(true);
            return (T) method.invoke(receiver, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("Таймер L3: " + message);
    }
}
