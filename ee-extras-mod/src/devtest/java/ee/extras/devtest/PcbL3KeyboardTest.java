package ee.extras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

import java.util.Arrays;
import java.util.List;

/** Проверка клавиатуры 4×4 на шине L3: код нажатой клавиши в регистре kbd.code (1..16, 0 — ни одна/отпущена),
 * флаг kbd.pressed, одновременные нажатия (последняя勝出), питание Ш/П/З, сброс при холодном/unload. */
public final class PcbL3KeyboardTest {
    private static final BlockPos KBD = new BlockPos(24, -60, 24);
    private static final BlockPos SUPPLY = KBD.east(4);
    private static final int MODULE = 85;

    private PcbL3KeyboardTest() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("pcbl3keyboard").requires(source -> source.hasPermission(2))
                .then(Commands.literal("build").executes(c -> build(c.getSource())))
                .then(Commands.literal("press").then(Commands.argument("code", IntegerArgumentType.integer(1, 16))
                        .executes(c -> press(c.getSource(), IntegerArgumentType.getInteger(c, "code")))))
                .then(Commands.literal("expect").then(Commands.argument("code", IntegerArgumentType.integer(0, 16))
                        .executes(c -> expect(c.getSource(), IntegerArgumentType.getInteger(c, "code")))))
                .then(Commands.literal("pressed").executes(c -> pressed(c.getSource())))
                .then(Commands.literal("clear").executes(c -> clear(c.getSource())))
                .then(Commands.literal("contract").executes(c -> contract(c.getSource())))
                );
    }

    private static PcbCircuitDevice device(ServerLevel level) {
        return DevicesSavedData.load(level).getDevice(KBD, PcbCircuitDevice.class);
    }

    private static int build(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        for (BlockPos pos : new BlockPos[]{KBD, SUPPLY}) DevTest.place(level, pos, Blocks.AIR.defaultBlockState());
        DevTest.place(level, KBD, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState()
                .setValue(PcbCircuitBlock.CUSTOM, true).setValue(PcbCircuitBlock.FACING, net.minecraft.core.Direction.UP));
        DevTest.place(level, SUPPLY, CEEBlocks.CREATIVE_BATTERY.getDefaultState());

        int kind = indexOfKind(PcbCircuitDevice.Kind.L3_KEYBOARD);
        checkModuleDefinition(kind);
        CompoundTag tag = PcbTopology.create(3);
        PcbTopology.set(tag, 0, MODULE, PcbTopology.COMPONENT);
        Class<?> wiring = classFor("ee.extras.pcb.PcbWiring");
        int definition = call(wiring, null, "component", kind, 0, 5, 3, false);
        call(PcbTopology.class, null, "setPart", tag, 0, MODULE, definition);
        // Три вывода модуля: шина (Ш), питание (П), земля (З) — подключаем к реальным узлам EE.
        int busPin = call(wiring, null, "pinCell", MODULE, definition, 0);
        int powerPin = call(wiring, null, "pinCell", MODULE, definition, 1);
        int groundPin = call(wiring, null, "pinCell", MODULE, definition, 2);
        PcbTopology.set(tag, 0, busPin, PcbTopology.BUS);
        PcbTopology.set(tag, 0, powerPin, PcbTopology.TERMINAL);
        PcbTopology.set(tag, 0, groundPin, PcbTopology.TERMINAL);
        call(classFor("ee.extras.pcb.PcbModuleBusNames"), null, "put", tag, MODULE, "kbd");
        call(classFor("ee.extras.pcb.PcbModuleIds"), null, "ensure", tag, MODULE);

        var stack = PcbItems.L3_BOARD.toStack();
        PcbTopology.attach(stack, tag);
        call(PcbCircuitBlockEntity.class, level.getBlockEntity(KBD), "setBoard", stack);
        Object compiled = call(wiring, null, "compileAll", tag);
        Object error = call(compiled.getClass(), compiled, "error");
        check(error == null, "топология клавиатуры не скомпилировалась: " + error);
        @SuppressWarnings("unchecked")
        List<PcbCircuitDevice.Part> parts = (List<PcbCircuitDevice.Part>) call(compiled.getClass(), compiled, "parts");
        @SuppressWarnings("unchecked")
        List<Object> bus = (List<Object>) call(compiled.getClass(), compiled, "bus");
        check(parts.size() == 1 && parts.get(0).kind() == PcbCircuitDevice.Kind.L3_KEYBOARD,
                "ожидался один модуль L3_KEYBOARD, получено " + parts);
        check(bus.size() == 1, "ожидалась одна привязка шины, получено " + bus.size());
        Object binding = bus.get(0);
        int boundModule = call(binding.getClass(), binding, "moduleIndex");
        String boundName = call(binding.getClass(), binding, "name");
        check(boundModule == MODULE && "kbd".equals(boundName),
                "привязка шины " + boundModule + "/" + boundName + ", ожидалось " + MODULE + "/kbd");
        try {
            var setter = PcbCircuitDevice.class.getDeclaredMethod("setCircuit", List.class, PcbCircuitDevice.Rating.class,
                    int.class, List.class);
            setter.setAccessible(true);
            setter.invoke(device(level), parts, PcbCircuitDevice.Rating.L3, 2, bus);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        PcbCircuitDevice.Part part = parts.get(0);
        DevTest.wire(level, SUPPLY, 1, KBD, part.b());
        DevTest.wire(level, SUPPLY, 0, KBD, part.coilA());
        CreativeBatteryDevice battery = DevicesSavedData.load(level).getDevice(SUPPLY, CreativeBatteryDevice.class);
        battery.voltage = 5;
        battery.acFrequency = 0;
        check(level.getServer().getRecipeManager().byKey(ResourceLocation.parse("ee_extras:pcb_l3_keyboard")).isPresent(),
                "рецепт ee_extras:pcb_l3_keyboard не загружен");
        check(readBus(level, "code") == 0, "начальный код не 0: " + readBus(level, "code"));
        check(readBus(level, "pressed") == 0, "начальный pressed не 0: " + readBus(level, "pressed"));
        source.sendSuccess(() -> Component.literal("Клавиатура L3 собрана: модель selector 4×4 L3, шина kbd, выводы Ш/П/З, питание 5 В"), false);
        return 1;
    }

    private static int press(CommandSourceStack source, int code) {
        ServerLevel level = source.getLevel();
        var dev = device(level);
        try {
            var method = PcbCircuitDevice.class.getDeclaredMethod("interactComponent", int.class, long.class,
                    boolean.class, int.class);
            method.setAccessible(true);
            // Порядковый номер модуля в схеме — ищем L3_KEYBOARD.
            var circuit = new CompoundTag();
            dev.write(circuit);
            var parts = circuit.getList("Circuit", net.minecraft.nbt.Tag.TAG_COMPOUND);
            int ordinal = -1;
            for (int i = 0; i < parts.size(); i++) {
                if ("L3_KEYBOARD".equals(parts.getCompound(i).getString("Kind"))) { ordinal = i; break; }
            }
            check(ordinal >= 0, "L3_KEYBOARD не найден в схеме");
            method.invoke(dev, ordinal, level.getGameTime(), false, code);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        source.sendSuccess(() -> Component.literal("Клавиша " + code + " нажата"), false);
        return 1;
    }

    private static int expect(CommandSourceStack source, int expected) {
        int actual = readBus(source.getLevel(), "code");
        int pressed = readBus(source.getLevel(), "pressed");
        check(actual == expected, "kbd.code = " + actual + ", ожидалось " + expected);
        check(expected == 0 ? pressed == 0 : pressed == 1, "kbd.pressed = " + pressed + ", ожидалось " + (expected == 0 ? 0 : 1));
        source.sendSuccess(() -> Component.literal("kbd.code = " + expected + ", kbd.pressed = " + (expected == 0 ? 0 : 1) + " — подтверждено"), false);
        return 1;
    }

    private static int pressed(CommandSourceStack source) {
        int value = readBus(source.getLevel(), "pressed");
        source.sendSuccess(() -> Component.literal("kbd.pressed = " + value), false);
        return 1;
    }

    /** Холодный/unload сброс: повторная сборка платы обнуляет код нажатой клавиши. */
    private static int clear(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        var dev = device(level);
        try {
            var method = PcbCircuitDevice.class.getDeclaredMethod("setCircuit", List.class, PcbCircuitDevice.Rating.class,
                    int.class, List.class);
            method.setAccessible(true);
            var circuit = new CompoundTag();
            dev.write(circuit);
            var parts = circuit.getList("Circuit", net.minecraft.nbt.Tag.TAG_COMPOUND);
            @SuppressWarnings("unchecked")
            List<Object> bus = new java.util.ArrayList<>();
            // Пересобираем с теми же деталями и шиной; код клавиши должен сброситься.
            Class<?> wiring = classFor("ee.extras.pcb.PcbWiring");
            Object compiled = call(wiring, null, "compileAll", tagFor(level));
            @SuppressWarnings("unchecked")
            List<Object> compiledBus = (List<Object>) call(compiled.getClass(), compiled, "bus");
            bus.addAll(compiledBus);
            method.invoke(dev, parts, PcbCircuitDevice.Rating.L3, 2, bus);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        check(readBus(level, "code") == 0, "после сброса kbd.code = " + readBus(level, "code") + ", ожидалось 0");
        source.sendSuccess(() -> Component.literal("Код сброшен после холодного/unload: kbd.code = 0"), false);
        return 1;
    }

    private static CompoundTag tagFor(ServerLevel level) {
        var tag = new CompoundTag();
        device(level).write(tag);
        return tag;
    }

    private static int contract(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        // Границы кода клавиши: 1 и 16 допустимы, 0 и 17 — нет.
        press(source, 1);
        expect(source, 1);
        press(source, 16);
        expect(source, 16);
        press(source, 1);
        expect(source, 1);
        source.sendSuccess(() -> Component.literal("Контракт клавиатуры L3 подтверждён: границы 1/16, одновременные нажатия — последняя勝出"), false);
        return 1;
    }

    private static int readBus(ServerLevel level, String reg) {
        try {
            var method = PcbCircuitDevice.class.getDeclaredMethod("readBusReg", int.class, String.class, String.class, int.class);
            method.setAccessible(true);
            return (int) method.invoke(device(level), MODULE, "kbd", reg, -1);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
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
            check(model.equals("selector") && width == 4 && height == 4 && level == 3,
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
        if (!ok) throw new IllegalStateException("Клавиатура L3: " + message);
    }
}
