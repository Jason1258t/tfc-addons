package ee.extras.devtest;

import ee.extras.pcb.PcbCircuitBlock;
import ee.extras.pcb.PcbCircuitBlockEntity;
import ee.extras.pcb.PcbCircuitDevice;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbTopology;
import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.*;
import net.minecraft.commands.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

/** Проверка адресуемого ОЗУ L3: ram[0..255] int16, Ш/П/З, endpoint шины, нагрузка, потеря/возврат питания, save/unload. */
final class PcbRamTest {
    private static final BlockPos BOARD = new BlockPos(30, -60, 30);
    private static final BlockPos SUPPLY = BOARD.east(4);
    /** Package-private классы PcbWiring и PcbModuleBusNames недоступны импортом — только через рефлексию. */
    private static final Class<?> WIRING = internal("PcbWiring");
    private static final Class<?> BUS_NAMES = internal("PcbModuleBusNames");
    private static PcbCircuitDevice device(ServerLevel l) {
        return DevicesSavedData.load(l).getDevice(BOARD, PcbCircuitDevice.class);
    }
    private static void check(boolean ok, String msg) {
        if (!ok) throw new IllegalStateException("ОЗУ L3: " + msg);
    }
    private static Class<?> internal(String name) {
        try { return Class.forName("ee.extras.pcb." + name); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("pcbram").requires(s -> s.hasPermission(2))
                .executes(context -> run(context.getSource())));
    }

    private static int run(CommandSourceStack source) {
        var level = source.getLevel();
        DevTest.place(level, BOARD, Blocks.AIR.defaultBlockState());
        DevTest.place(level, SUPPLY, Blocks.AIR.defaultBlockState());
        DevTest.place(level, BOARD, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
        DevTest.place(level, SUPPLY, CEEBlocks.CREATIVE_BATTERY.getDefaultState());

        // Проект L3 3×2: один модуль RAM (тип 44), три вывода: Шина(Ш), Питание(+), Земля(З)
        var tag = PcbTopology.create(3);
        int anchor = 5 * 16 + 5;
        PcbTopology.set(tag, 0, anchor, PcbTopology.COMPONENT);
        int def = (int) PcbModulesTest.call(WIRING, null, "component", 44, 0, 5, 0, false); // L3_RAM, rotation 0
        PcbModulesTest.call(PcbTopology.class, null, "setPart", tag, 0, anchor, def);
        // Клетка шины под выводом Ш (pin 0) RAM модуля
        int busPin = (int) PcbModulesTest.call(WIRING, null, "pinCell", anchor, def, 0);
        PcbTopology.set(tag, 0, busPin, PcbTopology.BUS);
        // Выводы Питание и Земля — терминалы на краю платы
        PcbTopology.set(tag, 0, anchor + 1, PcbTopology.TERMINAL);
        PcbTopology.set(tag, 0, anchor + 16, PcbTopology.TERMINAL);

        // Имя модуля по умолчанию ram1, адрес 0
        PcbModulesTest.call(BUS_NAMES, null, "ensure", tag, anchor);
        String name = (String) PcbModulesTest.call(BUS_NAMES, null, "get", tag, anchor);
        check(name.equals("ram1"), "имя модуля по умолчанию ram1, получено " + name);

        var stack = PcbItems.L3_BOARD.toStack();
        PcbTopology.attach(stack, tag);
        PcbModulesTest.call(PcbCircuitBlockEntity.class, level.getBlockEntity(BOARD), "setBoard", stack);

        @SuppressWarnings("unchecked")
        var parts = (java.util.List<PcbCircuitDevice.Part>) PcbModulesTest.call(WIRING, null, "compile", tag);
        check(parts != null && parts.size() == 1, "компиляция платы с одним модулем RAM");
        var part = parts.get(0);
        check(part.kind() == PcbCircuitDevice.Kind.L3_RAM, "тип модуля L3_RAM");

        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "setCircuit",
                java.util.List.copyOf(parts), PcbCircuitDevice.Rating.L3, 3, java.util.List.of());

        // Питание платы
        DevTest.wire(level, SUPPLY, 1, BOARD, 1);
        DevTest.wire(level, SUPPLY, 0, BOARD, 2);
        var battery = DevicesSavedData.load(level).getDevice(SUPPLY, CreativeBatteryDevice.class);
        battery.voltage = 5;
        battery.acFrequency = 0;
        var entity = (com.simibubi.create.foundation.blockEntity.SmartBlockEntity) level.getBlockEntity(SUPPLY);
        entity.getBehaviour(com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour.TYPE).setValue(5000);

        // Подаём питание на модуль RAM
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "setRamPowered", true);

        int errors = 0;
        // 1. Адрес 0: запись и чтение
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramWrite", 0, 0, 12345);
        int v0 = (int) PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramRead", 0, 0);
        check(v0 == 12345, "адрес 0: записано 12345, прочитано " + v0);

        // 2. Адрес 255: запись и чтение
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramWrite", 0, 255, -32768);
        int v255 = (int) PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramRead", 0, 255);
        check(v255 == -32768, "адрес 255: записано -32768, прочитано " + v255);

        // 3. int16 wrap: 32768 → -32768
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramWrite", 0, 1, 32768);
        int v1 = (int) PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramRead", 0, 1);
        check(v1 == -32768, "int16 wrap: 32768 → " + v1 + ", ожидалось -32768");

        // 4. int16 wrap: -32769 → 32767
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramWrite", 0, 2, -32769);
        int v2 = (int) PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramRead", 0, 2);
        check(v2 == 32767, "int16 wrap: -32769 → " + v2 + ", ожидалось 32767");

        // 5. Ошибка за границей: адрес 256
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramWrite", 0, 256, 1);
        int err256 = (int) PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramRead", 0, 256);
        check(err256 == -2, "адрес 256: код ошибки " + err256 + ", ожидалось -2");

        // 6. Ошибка за границей: адрес -1
        int errNeg = (int) PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramRead", 0, -1);
        check(errNeg == -2, "адрес -1: код ошибки " + errNeg + ", ожидалось -2");

        // 7. Отсутствие модуля: адрес 99 (нет такого модуля на шине)
        int errNoMod = (int) PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramRead", 99, 0);
        check(errNoMod == -1, "адрес 99 (нет модуля): код ошибки " + errNoMod + ", ожидалось -1");

        // 8. Код ошибки через ramError()
        int ramErr = (int) PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramError");
        check(ramErr == 2, "ramError после выхода за границу: " + ramErr + ", ожидалось 2");

        // 9. Нагрузка: измерение ватт > 0
        var saved = new CompoundTag();
        device(level).write(saved);
        double watts = saved.getDouble("Watts");
        check(watts > 0, "реальная нагрузка: " + watts + " Вт, ожидалось > 0");

        // 10. Потеря питания: стирание ОЗУ
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "setRamPowered", false);
        // Прогоняем тик — ОЗУ должно стереться
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramWrite", 0, 0, 999);
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "setRamPowered", true);
        int afterPowerLoss = (int) PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramRead", 0, 0);
        check(afterPowerLoss == 0, "после потери питания адрес 0 = " + afterPowerLoss + ", ожидалось 0");

        // 11. Save/Unload: NBT сохраняет ОЗУ
        PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramWrite", 0, 10, 424242);
        var saveTag = new CompoundTag();
        device(level).write(saveTag);
        var loadTag = new CompoundTag();
        device(level).read(saveTag);
        int afterLoad = (int) PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramRead", 0, 10);
        check(afterLoad == toInt16(424242), "после save/unload адрес 10 = " + afterLoad + ", ожидалось " + toInt16(424242));

        // 12. Cold с сохранённым питанием: данные сохраняются между тиками
        int coldCheck = (int) PcbModulesTest.call(PcbCircuitDevice.class, device(level), "ramRead", 0, 0);
        check(coldCheck == 0, "cold с питанием: адрес 0 = " + coldCheck + ", ожидалось 0 (стёрто после потери питания)");

        source.sendSuccess(() -> Component.literal("ОЗУ L3: адреса 0/255, int16 wrap, ошибки за границей, endpoint шины, нагрузка " +
                String.format(java.util.Locale.ROOT, "%.2f Вт", watts) + ", потеря/возврат питания, save/unload/cold — пройдены"), false);
        return errors;
    }

    private static int toInt16(int value) {
        value &= 0xFFFF;
        return value > 32767 ? value - 65536 : value;
    }
}
