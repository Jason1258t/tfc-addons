package ee.extras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.mojang.brigadier.CommandDispatcher;
import ee.extras.pcb.PcbCircuitBlock;
import ee.extras.pcb.PcbCircuitBlockEntity;
import ee.extras.pcb.PcbCircuitDevice;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbProgramPackets;
import ee.extras.pcb.PcbTopology;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import java.util.List;

import static ee.extras.devtest.PcbMemoryFixture.CPU;

/**
 * Физическая память L3 в настоящем мире (#1200): плата с процессором, клоком, двумя ОЗУ и двумя
 * NVRAM данных; питание модулей — настоящие провода от батареи 5 В DC к клеммам платы.
 * Sentinel-значения пишет и читает программа; питание снимается удалением батареи; холодный
 * рестарт — шаг цепочки stand.json на сохранённом мире. Слова памяти читаются только публичным
 * снимком платы, единственная запись мимо программы — ячейка-снимок ram1[21] перед сохранением.
 * На плате также два дисплея: программа печатает только на именованный d1, d2 остаётся пустым.
 */
public final class PcbMemoryLive {
    private static final BlockPos BOARD = new BlockPos(24, -60, 24), SUPPLY = BOARD.east(4);
    /** Имена четырёх модулей памяти на шине (для проверок без игрового мира). */
    public static final String[] MEMORIES = {"ram1", "ram2", "nvram1", "nvram2"};

    /** Четыре разных sentinel-значения, по одному на модуль; программа сама читает их обратно. */
    public static final String SENTINELS = """
            ram1[5] = 1111
            ram2[5] = 2222
            nvram1[7] = 3333
            nvram2[7] = 4444
            ok = 0
            if ram1[5] == 1111 and ram2[5] == 2222 and nvram1[7] == 3333 and nvram2[7] == 4444:
                if ram1[7] == 0 and ram2[7] == 0 and nvram1[5] == 0 and nvram2[5] == 0:
                    ok = 1
            ram2[255] = ok
            halt()
            """;
    /** Только читает сохранённые значения NVRAM; вердикт кладёт в ОЗУ. */
    public static final String READ_NVRAM = """
            ok = 0
            if nvram1[7] == 3333 and nvram2[7] == 4444:
                ok = 1
            ram2[254] = ok
            halt()
            """;
    /** Обращение к обесточенному ОЗУ — ошибка программы со строкой (в сцене не показывается: клок на общей сети питания). */
    public static final String READ_UNPOWERED = "pin(\"P0\", ram1[0])\nhalt()\n";
    /** Запись в NVRAM, цикл которой обрывается отключением питания. */
    public static final String CYCLE_OLD = "nvram2[9] = 77\nhalt()\n", CYCLE_CUT = "nvram2[9] = 555\nhalt()\n";
    /** Поколение запуска в ram1[20] растёт только с первого оператора программы; счётчик — ram1[0]. */
    public static final String COUNTER = """
            def step():
                ram1[0] = ram1[0] + 1
                wait(4)
                return ram1[0]
            ram1[20] = ram1[20] + 1
            while True:
                x = step()
            """;
    /** Печать на именованный дисплей: строки, число, курсор; второй дисплей не называется. */
    public static final String DISPLAY = """
            d1.clear()
            d1.print("AB")
            d1.print(12345)
            d1.cursor(1, 3)
            d1.print("XY")
            halt()
            """;
    public static final List<String> EMPTY_DISPLAY = List.of("", "", "", "");
    /** Ячейка-снимок счётчика перед сохранением (адрес 21 программой не используется). */
    public static final int SNAPSHOT = 21;

    private static void check(boolean ok, String msg) { if (!ok) throw new IllegalStateException("MEM L3: " + msg); }
    private static PcbCircuitDevice device(ServerLevel level) { return DevicesSavedData.load(level).getDevice(BOARD, PcbCircuitDevice.class); }
    private static void log(CommandSourceStack s, String msg) { System.out.println(msg); s.sendSuccess(() -> Component.literal(msg), false); }

    /** Индекс детали по имени на шине — из сохранённой платы, не из чертежа. */
    private static int part(PcbCircuitDevice dev, String name) {
        CompoundTag tag = new CompoundTag();
        dev.write(tag);
        for (var row : tag.getList("BusBindings", Tag.TAG_COMPOUND)) {
            var binding = (CompoundTag) row;
            if (binding.getString("Name").equals(name)) return binding.getInt("Part");
        }
        throw new IllegalStateException("MEM L3: нет привязки " + name);
    }

    private static String status(PcbCircuitDevice dev, String name) {
        String status = dev.memoryStatus(part(dev, name));
        check(status != null, name + " не модуль памяти");
        return status;
    }

    private static int word(PcbCircuitDevice dev, String name, int index) { return dev.memoryWords(part(dev, name))[index]; }

    private static PcbProgramPackets.CpuStatus cpu(PcbCircuitDevice dev) { return PcbModulesTest.call(PcbCircuitDevice.class, dev, "cpuStatus", 0); }

    /** Программа — в физический чип ПЗУ платы, как из редактора. */
    private static void install(PcbCircuitDevice dev, String source) {
        check(PcbModulesTest.<Boolean>call(PcbCircuitDevice.class, dev, "writeEepromProgram", source), "программа не записана в ПЗУ");
    }

    /** Настоящее питание модулей: батарея 5 В DC проводами на клеммы платы (0 — плюс, 1 — земля). */
    private static void supply(ServerLevel level, boolean on) {
        if (!on) { DevTest.place(level, SUPPLY, Blocks.AIR.defaultBlockState()); return; }
        DevTest.place(level, SUPPLY, CEEBlocks.CREATIVE_BATTERY.getDefaultState());
        var infrastructure = InfrastructureSavedData.load(level);
        wire(infrastructure, level, new InWorldNode(1, SUPPLY), new InWorldNode(0, BOARD));
        wire(infrastructure, level, new InWorldNode(0, SUPPLY), new InWorldNode(1, BOARD));
        // Как в принятой сцене pcb-cpu-binding-live: 5 В DC и то же положение ползунка батареи.
        var battery = DevicesSavedData.load(level).getDevice(SUPPLY, CreativeBatteryDevice.class);
        check(battery != null, "батарея не создана на " + SUPPLY);
        battery.voltage = 5;
        battery.acFrequency = 0;
        ((com.simibubi.create.foundation.blockEntity.SmartBlockEntity) level.getBlockEntity(SUPPLY))
                .getBehaviour(com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour.TYPE).setValue(5000);
    }

    private static void wire(InfrastructureSavedData infrastructure, ServerLevel level, InWorldNode from, InWorldNode to) {
        for (BlockPos p : new BlockPos[] {from.sourcePos(), to.sourcePos()}) {
            BlockState st = level.getBlockState(p);
            if (st.getBlock() instanceof ElectricalDeviceBlock<?> eb) eb.ensureNodesExist(level, p, st);
        }
        if (!infrastructure.isConnected(from, to)) infrastructure.connect(from, to, CEEWireTypes.COPPER.get());
    }

    private static void powered(PcbCircuitDevice dev, boolean expected) {
        for (String name : MEMORIES) {
            check(status(dev, name).contains("отключена") != expected, name + ": " + status(dev, name));
        }
    }

    private static void nvramIntact(PcbCircuitDevice dev, String what) {
        check(word(dev, "nvram1", 7) == 3333 && word(dev, "nvram2", 7) == 4444, what + ": nvram1[7]=" + word(dev, "nvram1", 7) + " nvram2[7]=" + word(dev, "nvram2", 7));
    }

    private static void halted(PcbCircuitDevice dev, String what) {
        var c = cpu(dev);
        check(c.halted() && !c.errored(), what + ": " + c.error() + " строка " + c.errorLine());
    }

    /** Запись NVRAM начинается на следующем тике платы; батарея удаляется через столько тиков после этого — внутри цикла (20 тиков). */
    private static final int CYCLE_CUT_DELAY = 5;
    /** Слежение за циклом записи по тикам сервера: TickTask с номером тика не откладывает выполнение. */
    private static boolean listening, cycleArmed;
    /** С момента старта сервера: тик, когда устройство платы появилось, счёт при загрузке и тик первого шага программы. */
    private static boolean bootWatch = true;
    private static int bootDeviceTick = -1, bootStepTick = -1, bootCount, resumeCount;
    private static int cycleInstalled, cycleWrite, cycleCut, cycleOff, cycleLeftAtCut;
    private static String cycleError;

    /** Тики относительно установки программы: начало записи, удаление батареи и (когда известно) потеря питания платой. */
    private static String cycleTrace() {
        return "write=+" + (cycleWrite - cycleInstalled) + " cut=+" + (cycleCut - cycleInstalled)
                + " left=" + cycleLeftAtCut + (cycleOff < 0 ? "" : " off=+" + (cycleOff - cycleInstalled));
    }

    /** Оставшиеся тики цикла записи из статуса модуля («запись N тиков»); 0, если записи нет. */
    private static int cycleLeft(String status) {
        int at = status.indexOf("запись ");
        return at < 0 ? 0 : Integer.parseInt(status.substring(at + 7, status.indexOf(" тиков", at)));
    }

    /** Перезапуск на сохранённом мире: плата и её программа должны ожить сами, без команды сцены. */
    private static void bootStep(ServerTickEvent.Post event) {
        var dev = device(event.getServer().overworld());
        if (dev == null) return;
        int tick = event.getServer().getTickCount();
        int count = word(dev, "ram1", 0);
        if (bootDeviceTick < 0) {
            bootDeviceTick = tick;
            bootCount = count;
        } else if (count != bootCount && bootStepTick < 0) {
            bootStepTick = tick;
        }
    }

    /** Батарея удаляется только когда цикл записи уже идёт; фиксируются тики старта записи, отключения и потери питания платой. */
    private static void cycleWatch(ServerTickEvent.Post event) {
        if (bootWatch) bootStep(event);
        if (!cycleArmed) return;
        var server = event.getServer();
        var level = server.overworld();
        int tick = server.getTickCount();
        try {
            String status = status(device(level), "nvram2");
            if (cycleWrite < 0) {
                if (status.contains("запись")) cycleWrite = tick;
                else if (tick - cycleInstalled > 40) throw new IllegalStateException("цикл записи не начался: " + status);
            } else if (cycleCut < 0) {
                if (tick - cycleWrite >= CYCLE_CUT_DELAY) {
                    cycleLeftAtCut = cycleLeft(status);
                    cycleCut = tick;
                    supply(level, false);
                    System.out.println("MEM_L3_CYCLE_CUT " + cycleTrace());
                }
            } else if (status.contains("отключена")) {
                cycleOff = tick;
                cycleArmed = false;
                System.out.println("MEM_L3_CYCLE_LOST " + cycleTrace() + " latency=" + (cycleOff - cycleCut));
            } else if (tick - cycleCut > 40) {
                throw new IllegalStateException("плата не потеряла питание после удаления батареи: " + status);
            }
        } catch (RuntimeException e) {
            cycleArmed = false;
            cycleError = e.toString() + " " + cycleTrace();
            System.err.println("MEM_L3_FAIL cycle-watch: " + cycleError);
        }
    }

    static void register(CommandDispatcher<CommandSourceStack> d) {
        if (!listening) {
            listening = true;
            NeoForge.EVENT_BUS.addListener(PcbMemoryLive::cycleWatch);
        }
        var root = Commands.literal("pcbmemory").requires(s -> s.hasPermission(2));
        for (var sub : java.util.List.of(
                new Sub("build", PcbMemoryLive::build),
                new Sub("input-build", PcbMemoryLive::inputBuild),
                new Sub("input-press", PcbMemoryLive::inputPress),
                new Sub("input-pressed-check", PcbMemoryLive::inputPressedCheck),
                new Sub("input-release", PcbMemoryLive::inputRelease),
                new Sub("input-release-check", PcbMemoryLive::inputReleaseCheck),
                new Sub("sensor-build", s -> buildBoard(s, PcbMemoryFixture.sensorTopology(), 1, "MEM_L3_SENSOR_PLACED")),
                new Sub("sensor-cold-dark", s -> sensorHeatLight(s, 20, false)),
                new Sub("sensor-hot-bright", s -> sensorHeatLight(s, 100, true)),
                new Sub("sensor-forward", s -> sensorRotation(s, 128)),
                new Sub("sensor-reverse", s -> sensorRotation(s, -128)),
                new Sub("sensor-read", s -> { install(device(s.getLevel()), SENSOR_READ); return "MEM_L3_SENSOR_READ"; }),
                new Sub("sensor-check-cold", s -> sensorHeatLightCheck(s, false)),
                new Sub("sensor-check-hot", s -> sensorHeatLightCheck(s, true)),
                new Sub("sensor-check-forward", s -> sensorRotationCheck(s, 128)),
                new Sub("sensor-check-reverse", s -> sensorRotationCheck(s, -128)),
                new Sub("sentinels", s -> { install(device(s.getLevel()), SENTINELS); return "MEM_L3_SENTINELS_STARTED"; }),
                new Sub("sentinels-check", PcbMemoryLive::sentinelsCheck),
                new Sub("display", s -> { install(device(s.getLevel()), DISPLAY); return "MEM_L3_DISPLAY_STARTED"; }),
                new Sub("display-check", PcbMemoryLive::displayCheck),
                new Sub("cut", s -> { supply(s.getLevel(), false); return "MEM_L3_CUT_STARTED"; }),
                new Sub("cut-check", PcbMemoryLive::cutCheck),
                new Sub("restore", s -> { supply(s.getLevel(), true); return "MEM_L3_RESTORE_STARTED"; }),
                new Sub("restore-check", PcbMemoryLive::restoreCheck),
                new Sub("readback-check", PcbMemoryLive::readbackCheck),
                new Sub("cycle-prepare", s -> { install(device(s.getLevel()), CYCLE_OLD); return "MEM_L3_CYCLE_PREPARED"; }),
                new Sub("cycle-cut", PcbMemoryLive::cycleCut),
                new Sub("cycle-check", PcbMemoryLive::cycleCheck),
                new Sub("counter", s -> { install(device(s.getLevel()), COUNTER); return "MEM_L3_COUNTER_STARTED"; }),
                new Sub("counter-snapshot", PcbMemoryLive::counterSnapshot),
                new Sub("resume-check", PcbMemoryLive::resumeCheck),
                new Sub("resume-rate", PcbMemoryLive::resumeRate),
                new Sub("reinstall-check", PcbMemoryLive::reinstallCheck),
                new Sub("off-check", PcbMemoryLive::offCheck),
                new Sub("cold-off-check", PcbMemoryLive::coldOffCheck),
                new Sub("pass", PcbMemoryLive::pass))) {
            root.then(Commands.literal(sub.name()).executes(c -> sub.run(c.getSource())));
        }
        d.register(root);
    }

    /** Подкоманда: любая ошибка печатается в журнал и в RCON и валит шаг. */
    private record Sub(String name, java.util.function.Function<CommandSourceStack, String> body) {
        int run(CommandSourceStack source) {
            try {
                String marker = body.apply(source);
                log(source, marker);
                return 1;
            } catch (Throwable e) {
                Throwable root = e;
                while (root.getCause() != null && root.getCause() != root) root = root.getCause();
                System.err.println("MEM_L3_FAIL " + name + ": " + root);
                root.printStackTrace();
                source.sendFailure(Component.literal("MEM_L3_FAIL " + name + ": " + root));
                throw new IllegalStateException("MEM_L3_FAIL " + name + ": " + root);
            }
        }
    }

    /** Плата ставится обычным путём placement; питание модулей — с клемм 0/1. */
    private static String build(CommandSourceStack s) {
        return buildBoard(s, PcbMemoryFixture.topology(true), 4, "MEM_L3_PLACED memory=4 displays=2 terminals=2");
    }

    private static String inputBuild(CommandSourceStack s) {
        return buildBoard(s, PcbMemoryFixture.inputTopology(), 1, "MEM_L3_INPUT_PLACED");
    }

    private static String buildBoard(CommandSourceStack s, CompoundTag topology, int expectedMemories, String marker) {
        bootWatch = false;
        var level = s.getLevel();
        supply(level, false);
        DevTest.place(level, BOARD, Blocks.AIR.defaultBlockState());
        DevTest.place(level, BOARD, PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM, true));
        for (var p : new BlockPos[] {BOARD.north(), BOARD.south(), BOARD.west(), BOARD.east()}) DevTest.place(level, p, Blocks.REDSTONE_BLOCK.defaultBlockState());
        var stack = PcbItems.L3_BOARD.toStack();
        PcbTopology.attach(stack, topology);
        ((PcbCircuitBlock) level.getBlockState(BOARD).getBlock()).setPlacedBy(level, BOARD, level.getBlockState(BOARD), FakePlayerFactory.getMinecraft(level), stack);
        var dev = device(level);
        check(dev != null && cpu(dev).running(), "плата не создана");
        PcbModulesTest.call(PcbCircuitBlockEntity.class, level.getBlockEntity(BOARD), "setEeprom", new ItemStack(PcbItems.L3_EEPROM_ITEM.get()));
        CompoundTag tag = new CompoundTag();
        dev.write(tag);
        check(tag.getInt("Terminals") == 2, "клемм на плате: " + tag.getInt("Terminals"));
        int memories = 0;
        for (var t : tag.getList("Circuit", Tag.TAG_COMPOUND)) {
            var p = (CompoundTag) t;
            String kind = p.getString("Kind");
            if (!kind.equals("L3_RAM") && !kind.equals("L3_NVRAM")) continue;
            memories++;
            check(p.getInt("B") == 0 && p.getInt("CoilA") == 1, kind + " питается не с клемм 0/1: " + p);
        }
        check(memories == expectedMemories, "модулей памяти на плате: " + memories);
        part(dev, "cpu");
        part(dev, "d1");
        part(dev, "d2");
        supply(level, true);
        return marker;
    }

    private static final String INPUT = """
            ram1[0] = kbd.code
            ram1[1] = kbd.pressed
            ram1[2] = btn.value
            ram1[3] = other.value
            d1.clear()
            d1.print("AB")
            d1.print(0)
            n = 1
            d1.print(n)
            d1.print("XY")
            d1.print(1)
            halt()
            """;

    /** Нативная операция устройства, та же, что выполняет обработчик нажатия платы. */
    private static void press(PcbCircuitDevice dev, String name, long now, int key) {
        int target = part(dev, name), ordinal = 0;
        CompoundTag tag = new CompoundTag();
        dev.write(tag);
        var circuit = tag.getList("Circuit", Tag.TAG_COMPOUND);
        for (int i = 0; i < target; i++)
            if (!circuit.getCompound(i).getString("Kind").equals("TRACE")) ordinal++;
        PcbModulesTest.call(PcbCircuitDevice.class, dev, "interactComponent", ordinal, now, false, key);
    }

    private static String inputPress(CommandSourceStack s) {
        var dev = device(s.getLevel());
        install(dev, INPUT);
        long now = s.getLevel().getGameTime();
        press(dev, "kbd", now, 16);
        press(dev, "btn", now, -1);
        return "MEM_L3_INPUT_STIMULUS code=16 btn=pressed";
    }

    private static String inputPressedCheck(CommandSourceStack s) {
        var dev = device(s.getLevel());
        halted(dev, "программа входов");
        Object[] d1 = display(dev, PcbMemoryFixture.INPUT_DISPLAY1), d2 = display(dev, PcbMemoryFixture.INPUT_DISPLAY2);
        check(d1[0].equals(List.of("AB01XY1", "", "", "")) && d2[0].equals(EMPTY_DISPLAY), "typed display " + d1[0] + " other " + d2[0]);
        check(word(dev, "ram1", 0) == 16 && word(dev, "ram1", 1) == 1 && word(dev, "ram1", 2) == 1000 && word(dev, "ram1", 3) == 0,
                "input codes=" + word(dev, "ram1", 0) + "," + word(dev, "ram1", 1) + "," + word(dev, "ram1", 2) + "," + word(dev, "ram1", 3));
        return "MEM_L3_INPUT_PRESSED code=16 pressed=1 btn=1000 other=0 display=AB01XY1";
    }

    private static String inputRelease(CommandSourceStack s) {
        install(device(s.getLevel()), INPUT);
        return "MEM_L3_INPUT_RELEASE_STARTED";
    }

    private static String inputReleaseCheck(CommandSourceStack s) {
        var dev = device(s.getLevel());
        halted(dev, "программа отпускания кнопки");
        for (int i = 0; i < 4; i++) check(word(dev, "ram1", i) == 0, "не сброшен вход " + i);
        return "MEM_L3_INPUT_PASS released=0,0,0,0";
    }

    private static final String SENSOR_READ = """
            ram1[0] = temp.value
            ram1[1] = light.value
            ram1[2] = rpm.value
            halt()
            """;

    private static String sensorHeatLight(CommandSourceStack s, float temperature, boolean bright) {
        PcbBridgeTest.BOARD = BOARD;
        PcbSensorTest.light(s, bright);
        // Ограждение света из принятой L2-фикстуры заменяет соседние блоки. Вернуть красный камень платы.
        for (var p : new BlockPos[] {BOARD.north(), BOARD.south(), BOARD.west(), BOARD.east()})
            DevTest.place(s.getLevel(), p, Blocks.REDSTONE_BLOCK.defaultBlockState());
        PcbSensorTest.heat(s, temperature);
        return "MEM_L3_SENSOR_STIMULUS temperature=" + temperature + " bright=" + bright;
    }

    private static String sensorRotation(CommandSourceStack s, int speed) {
        PcbBridgeTest.BOARD = BOARD;
        PcbRotationTest.speed(s, speed);
        return "MEM_L3_SENSOR_STIMULUS rpm=" + speed;
    }

    private static CompoundTag sensorMeasurement(PcbCircuitDevice dev, String name) {
        CompoundTag tag = new CompoundTag();
        dev.write(tag);
        return tag.getCompound("Sensors").getCompound(Integer.toString(part(dev, name)));
    }

    private static void sensorValue(PcbCircuitDevice dev, String name, int cell, double actual, double fraction, double tolerance, String source) {
        var m = sensorMeasurement(dev, name);
        check(m.getBoolean("Powered") && source.equals(m.getString("Source")), "датчик " + name + ": " + m);
        check(Math.abs(m.getDouble("Reading") - actual) <= tolerance, "датчик " + name + ": " + m + " direct=" + actual);
        int expected = (int) Math.clamp(fraction * 1000, 0, 1000);
        int value = word(dev, "ram1", cell);
        check(Math.abs(value - expected) <= (name.equals("temp") ? 16 : 1), "CPU " + name + "=" + value + " independent=" + expected);
        check(Math.abs(value - m.getDouble("Fraction") * 1000) <= (name.equals("temp") ? 16 : 1), "CPU not sensor " + name + "=" + value + " " + m);
    }

    private static String sensorHeatLightCheck(CommandSourceStack s, boolean hot) {
        var level = s.getLevel(); var dev = device(level);
        halted(dev, "программа датчиков");
        var heat = level.getCapability(net.dries007.tfc.common.capabilities.BlockCapabilities.HEAT, BOARD.below(), net.minecraft.core.Direction.UP);
        check(heat != null, "нет физического теплоносителя TFC");
        double t = heat.getTemperature(), light = level.getMaxLocalRawBrightness(BOARD.above());
        check(hot ? t > 85 && light >= 12 : t < 30 && light <= 1, "нет физического контраста t=" + t + " light=" + light);
        sensorValue(dev, "temp", 0, t, .1 + .8 * Math.clamp((t + 40) / 200, 0, 1), 3, "блок за платой");
        sensorValue(dev, "light", 1, light, .1 + .8 * Math.clamp(light / 15, 0, 1), .01, "свет перед платой");
        return "MEM_L3_SENSOR_HEAT_LIGHT " + (hot ? "hot-bright" : "cold-dark") + " t=" + t + " light=" + light + " cpu=" + word(dev, "ram1", 0) + "," + word(dev, "ram1", 1);
    }

    private static String sensorRotationCheck(CommandSourceStack s, int expected) {
        var level = s.getLevel(); var dev = device(level);
        halted(dev, "программа датчиков");
        var shaft = level.getBlockEntity(BOARD.below());
        check(shaft instanceof com.simibubi.create.content.kinetics.base.KineticBlockEntity, "нет настоящего вала Create");
        double rpm = ((com.simibubi.create.content.kinetics.base.KineticBlockEntity) shaft).getSpeed();
        check(Math.abs(rpm - expected) <= .01, "физическая скорость " + rpm + " ожидалось " + expected);
        sensorValue(dev, "rpm", 2, rpm, .5 + .4 * Math.clamp(rpm / 256, -1, 1), .01, "механизм Create за платой");
        return "MEM_L3_SENSOR_ROTATION rpm=" + rpm + " cpu=" + word(dev, "ram1", 2);
    }

    private static String sentinelsCheck(CommandSourceStack s) {
        var dev = device(s.getLevel());
        powered(dev, true);
        halted(dev, "программа sentinel");
        check(word(dev, "ram1", 5) == 1111 && word(dev, "ram2", 5) == 2222, "ОЗУ: ram1[5]=" + word(dev, "ram1", 5) + " ram2[5]=" + word(dev, "ram2", 5));
        check(word(dev, "nvram1", 7) == 3333 && word(dev, "nvram2", 7) == 4444, "NVRAM: nvram1[7]=" + word(dev, "nvram1", 7) + " nvram2[7]=" + word(dev, "nvram2", 7));
        check(word(dev, "ram1", 7) == 0 && word(dev, "ram2", 7) == 0 && word(dev, "nvram1", 5) == 0 && word(dev, "nvram2", 5) == 0, "значение попало в чужой модуль");
        check(word(dev, "ram2", 255) == 1, "программа прочитала другие значения: " + word(dev, "ram2", 255));
        return "MEM_L3_SENTINELS ram1=1111 ram2=2222 nvram1=3333 nvram2=4444 selfcheck=1";
    }

    /** Строки и курсор дисплея по якорю модуля — из NBT устройства платы. */
    private static Object[] display(PcbCircuitDevice dev, int anchor) {
        CompoundTag tag = new CompoundTag();
        dev.write(tag);
        var all = tag.getList("L3Display" + anchor, Tag.TAG_STRING);
        return new Object[] {List.of(all.getString(0), all.getString(1), all.getString(2), all.getString(3)),
                tag.getIntArray("L3DisplayCursorRow")[anchor], tag.getIntArray("L3DisplayCursorCol")[anchor]};
    }

    private static String displayCheck(CommandSourceStack s) {
        var dev = device(s.getLevel());
        var c = cpu(dev);
        check(c.halted() && !c.errored(), "программа дисплея: " + c.error() + " строка " + c.errorLine());
        Object[] d1 = display(dev, PcbMemoryFixture.DISPLAY1), d2 = display(dev, PcbMemoryFixture.DISPLAY2);
        check(d1[0].equals(List.of("AB12345", "   XY", "", "")) && (int) d1[1] == 1 && (int) d1[2] == 5, "d1: " + d1[0] + " курсор " + d1[1] + ":" + d1[2]);
        check(d2[0].equals(EMPTY_DISPLAY), "d2 затронут: " + d2[0]);
        return "MEM_L3_DISPLAY d1=AB12345|   XY d2=empty cursor=1:5";
    }

    private static String cutCheck(CommandSourceStack s) {
        var dev = device(s.getLevel());
        powered(dev, false);
        check(word(dev, "ram1", 5) == 0 && word(dev, "ram2", 5) == 0 && word(dev, "ram2", 255) == 0, "ОЗУ не стёрто без питания");
        nvramIntact(dev, "без питания");
        return "MEM_L3_CUT ram=0,0 nvram=3333,4444 supply=off";
    }

    private static String restoreCheck(CommandSourceStack s) {
        var dev = device(s.getLevel());
        powered(dev, true);
        check(word(dev, "ram1", 5) == 0, "ОЗУ должно остаться стёртым: " + word(dev, "ram1", 5));
        install(dev, READ_NVRAM);
        return "MEM_L3_RESTORED supply=on ram=0";
    }

    private static String readbackCheck(CommandSourceStack s) {
        var dev = device(s.getLevel());
        halted(dev, "чтение NVRAM");
        check(word(dev, "ram2", 254) == 1, "программа не прочитала сохранённые значения NVRAM: " + word(dev, "ram2", 254));
        nvramIntact(dev, "после чтения");
        return "MEM_L3_READBACK nvram=3333,4444 selfcheck=1 before-any-rewrite";
    }

    /** Запись NVRAM начинается на следующем тике платы; удаление батареи по тикам сервера — {@link #cycleWatch}. */
    private static String cycleCut(CommandSourceStack s) {
        var level = s.getLevel();
        var dev = device(level);
        check(word(dev, "nvram2", 9) == 77, "прежнее значение nvram2[9]=" + word(dev, "nvram2", 9));
        check(cycleLeft(status(dev, "nvram2")) == 0, "nvram2 занята записью: " + status(dev, "nvram2"));
        install(dev, CYCLE_CUT);
        cycleInstalled = level.getServer().getTickCount();
        cycleWrite = cycleCut = cycleOff = -1;
        cycleLeftAtCut = 0;
        cycleError = null;
        cycleArmed = true;
        return "MEM_L3_CYCLE_CUT_SCHEDULED ticks=" + CYCLE_CUT_DELAY + " after-write-start";
    }

    /** Запись шла, когда батарея удалена; питание вернулось — значение прежнее, программа завершилась без ошибки. */
    private static String cycleCheck(CommandSourceStack s) {
        var dev = device(s.getLevel());
        powered(dev, true);
        check(cycleError == null, "слежение за циклом: " + cycleError);
        check(cycleWrite > cycleInstalled && cycleCut > cycleWrite && cycleOff > cycleCut, "цикл записи не наблюдается: " + cycleTrace());
        check(cycleLeftAtCut > 0 && cycleLeftAtCut < 20, "при отключении цикл записи не шёл: " + cycleTrace());
        check(word(dev, "nvram2", 9) == 77, "запись, прерванная отключением питания, не отброшена: nvram2[9]=" + word(dev, "nvram2", 9));
        var c = cpu(dev);
        check(c.halted() && !c.errored(), "программа записи: " + c.error() + " строка " + c.errorLine());
        return "MEM_L3_CYCLE_DISCARDED nvram2[9]=77 written=555 " + cycleTrace();
    }

    private static String counterSnapshot(CommandSourceStack s) {
        var dev = device(s.getLevel());
        int generation = word(dev, "ram1", 20), count = word(dev, "ram1", 0);
        check(generation == 1 && count >= 4, "счётчик не идёт: поколение=" + generation + " счёт=" + count);
        dev.writeBusRegByName("ram1", "[]", SNAPSHOT, count);
        check(word(dev, "ram1", SNAPSHOT) == count, "снимок не записан");
        return "MEM_L3_SNAPSHOT generation=1 count=" + count + " cell=ram1[21]";
    }

    /** После холодного рестарта с питанием: ОЗУ сохранилось, программа не начиналась заново и сама сделала шаги — процессор ожил без команды. */
    private static String resumeCheck(CommandSourceStack s) {
        var dev = device(s.getLevel());
        powered(dev, true);
        int snapshot = word(dev, "ram1", SNAPSHOT), count = word(dev, "ram1", 0), generation = word(dev, "ram1", 20);
        check(snapshot >= 4, "ОЗУ не сохранилось через рестарт: ram1[21]=" + snapshot);
        check(generation == 1, "программа началась заново: поколение=" + generation);
        var c = cpu(dev);
        check(c.running() && !c.halted() && !c.errored(), "процессор после рестарта: " + c.error() + " строка " + c.errorLine()
                + (c.loadError() == null ? "" : " ПЗУ: " + c.loadError()));
        check(bootStepTick > bootDeviceTick && count > bootCount, "программа не продолжилась после рестарта: счёт=" + count
                + " при загрузке=" + bootCount + " board=+" + bootDeviceTick + " step=+" + bootStepTick);
        bootWatch = false;
        resumeCount = count;
        return "MEM_L3_RESUMED generation=1 snapshot=" + snapshot + " count=" + count + " board=+" + bootDeviceTick
                + " first-step=+" + bootStepTick + " loaded-count=" + bootCount;
    }

    /** Счётчик после рестарта идёт с полной скоростью (~шаг за 5 тиков), и только затем сцена меняет программу. */
    private static String resumeRate(CommandSourceStack s) {
        var dev = device(s.getLevel());
        int count = word(dev, "ram1", 0);
        var c = cpu(dev);
        check(c.running() && !c.halted() && !c.errored(), "процессор после рестарта: " + c.error() + " строка " + c.errorLine());
        check(count >= resumeCount + 4, "счётчик после рестарта идёт медленно: " + resumeCount + " → " + count);
        int rate = count - resumeCount;
        install(dev, READ_NVRAM);
        return "MEM_L3_RESUME_RATE count=+" + rate + " in-2s";
    }

    /** Та же программа, записанная заново, начинает выполняться с первого оператора. */
    private static String reinstallCheck(CommandSourceStack s) {
        var dev = device(s.getLevel());
        int snapshot = word(dev, "ram1", SNAPSHOT), count = word(dev, "ram1", 0), generation = word(dev, "ram1", 20);
        check(generation == 2, "переустановка не начала программу заново: поколение=" + generation);
        check(count > snapshot, "ОЗУ сброшено переустановкой: " + count);
        return "MEM_L3_REINSTALLED generation=2 count=" + count;
    }

    private static String offCheck(CommandSourceStack s) {
        var dev = device(s.getLevel());
        powered(dev, false);
        check(word(dev, "ram1", 0) == 0 && word(dev, "ram1", SNAPSHOT) == 0 && word(dev, "ram1", 20) == 0 && word(dev, "ram2", 254) == 0, "ОЗУ не стёрто без питания");
        nvramIntact(dev, "перед сохранением без питания");
        return "MEM_L3_OFF ram=0 nvram=3333,4444";
    }

    /** После холодного рестарта, начатого без батареи: плата обесточена, NVRAM цела. */
    private static String coldOffCheck(CommandSourceStack s) {
        bootWatch = false;
        var dev = device(s.getLevel());
        powered(dev, false);
        check(word(dev, "ram1", 0) == 0 && word(dev, "ram1", SNAPSHOT) == 0, "ОЗУ не стёрто: " + word(dev, "ram1", 0));
        nvramIntact(dev, "после рестарта без питания");
        return "MEM_L3_COLD_OFF supply=off ram=0 nvram=3333,4444";
    }

    /** Итог: сохранённые значения прочитаны программой после рестарта без питания — до какой-либо записи. */
    private static String pass(CommandSourceStack s) {
        readbackCheck(s);
        return "MEM_L3_LIVE_PASS cold power cut, sentinels read before any rewrite";
    }
}
