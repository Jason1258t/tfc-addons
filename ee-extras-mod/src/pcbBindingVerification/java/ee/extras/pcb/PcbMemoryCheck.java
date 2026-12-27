package ee.extras.pcb;

import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.foundation.nodes.Node;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.PcbCircuitDevice.Part;
import ee.extras.pcb.lang.CompilerError;
import ee.extras.pcb.lang.ModuleContract;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import static ee.extras.devtest.PcbMemoryFixture.*;

/**
 * Физическая память L3 без игрового мира: ОЗУ (256 слов, стирается без питания) и NVRAM данных
 * (64 слова, цикл записи 20 тиков, хранится в NBT платы) — отдельный экземпляр на модуль, доступ
 * только по имени привязанного модуля на шине CPU, окно питания 3–6 В постоянного по узлам П–З,
 * потеря питания и возврат, сохранение/загрузка платы, миграция старого общего массива.
 * Электрическое доказательство настоящим источником и проводами — сцена стенда PcbMemoryLive.
 */
public final class PcbMemoryCheck {
    private static final List<String> failures = new ArrayList<>();
    private static int passed;
    private static final PcbWiring.Compiled DRAWING = PcbWiring.compileAll(topology());
    private static final PcbWiring.Compiled DISPLAYS = PcbWiring.compileAll(topology(true));

    private PcbMemoryCheck() {}

    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }

    /** Шаг проверки: разрешает проверяемые исключения компилятора и устройства. */
    private interface Case { void run() throws Exception; }

    private static void ok(String name, Case body) {
        try {
            body.run();
            passed++;
            System.out.println("MEM L3 PASS " + name);
        } catch (Throwable e) {
            failures.add(name + ": " + e);
            System.out.println("MEM L3 FAIL " + name + ": " + e);
            if (System.getenv("EE_CHECK_TRACE") != null) e.printStackTrace(System.out);
        }
    }

    /** Отказ модулем памяти (без питания, вне диапазона, занято записью) с фрагментом сообщения. */
    private static void refuses(Runnable action, String fragment) {
        try {
            action.run();
        } catch (IllegalArgumentException e) {
            check(e.getMessage().contains(fragment), "сообщение «" + e.getMessage() + "» без «" + fragment + "»");
            return;
        }
        throw new AssertionError("ожидался отказ «" + fragment + "»");
    }

    private static String code(String... lines) { return String.join("\n", lines) + "\n"; }

    private static int part(Kind kind, int anchor) {
        for (int i = 0; i < DRAWING.parts().size(); i++) {
            var part = DRAWING.parts().get(i);
            if (part.kind() == kind && part.moduleIndex() == anchor) return i;
        }
        throw new AssertionError("в чертеже нет " + kind + " @" + anchor);
    }

    private static int[] words(PcbCircuitDevice dev, Kind kind, int anchor) {
        return dev.memoryWords(part(kind, anchor));
    }

    private static PcbCircuitDevice device() throws Exception { return PcbChecks.device(PcbChecks.tag(DRAWING, 2)); }

    private static PcbCpuDevice cpu(PcbCircuitDevice dev) { return new PcbCpuDevice(CPU, BlockPos.ZERO, null, dev); }

    /** Один тик платы без мира: питание памяти задаётся напрямую (в игре — измерение П–З), затем бюджет CPU. */
    private static int tick(PcbCircuitDevice dev, PcbCpuDevice cpu, boolean boardPower, boolean memoryPower, int budget) {
        for (int i = 0; i < DRAWING.parts().size(); i++) {
            PcbMemory memory = dev.memory(i);
            if (memory != null) memory.update(memoryPower);
        }
        cpu.setPowered(boardPower);
        return cpu.tick(budget);
    }

    private static void ticks(PcbCircuitDevice dev, PcbCpuDevice cpu, boolean board, boolean memory, int count) {
        for (int i = 0; i < count; i++) tick(dev, cpu, board, memory, 200);
    }

    /** Загрузить программу и довести до остановки (плате и памяти подано питание). */
    private static void run(PcbCircuitDevice dev, PcbCpuDevice cpu, String source) throws CompilerError {
        cpu.setProgram(dev.compileSource(source));
        ticks(dev, cpu, true, true, 400);
        check(cpu.halted() && !cpu.errored(), "программа не завершилась: " + cpu.errorMessage() + ", строка " + cpu.errorLine());
    }

    private static void rejected(PcbCircuitDevice dev, String source, int line, String fragment) {
        try {
            dev.compileSource(source);
        } catch (CompilerError e) {
            check(e.line == line && e.getMessage().contains(fragment), "строка " + e.line + ": " + e.getMessage());
            return;
        }
        throw new AssertionError("принята программа «" + source.strip() + "», ожидалась ошибка «" + fragment + "»");
    }

    private static void failed(PcbCpuDevice cpu, int line, String fragment) {
        check(cpu.errored(), "ожидалась ошибка «" + fragment + "»: " + cpu.errorMessage());
        check(cpu.errorLine() == line, "строка ошибки " + cpu.errorLine() + ", ожидалась " + line + ": " + cpu.errorMessage());
        check(cpu.errorMessage().contains(fragment), "сообщение «" + cpu.errorMessage() + "» без «" + fragment + "»");
    }

    /** Результаты шага EE с заданными напряжениями (микротики) на узлах П и З модуля. */
    private static final class Supply extends SimulationResults {
        private final Part part;
        private final double[] plus, minus;

        Supply(Part part, double[] plus, double[] minus) {
            super(new double[0], 4, null, null, null);
            this.part = part;
            this.plus = plus;
            this.minus = minus;
        }

        @Override
        public double[] getVoltages(Node node) {
            if (!(node instanceof InWorldNode in)) return new double[0];
            if (in.id() == part.b()) return plus;
            return in.id() == part.coilA() ? minus : new double[0];
        }
    }

    public static void main(String[] args) throws Exception {
        unit();
        window();
        drawing();
        programs();
        ok("input fixture compiles with correctly scoped keyboard and buttons", () -> {
            var compiled = PcbWiring.compileAll(ee.extras.devtest.PcbMemoryFixture.inputTopology());
            check(compiled.error() == null, "compile " + compiled.error());
            var dev = PcbChecks.device(PcbChecks.tag(compiled, 2));
            var contract = dev.cpuBus(CPU).contract();
            check(contract.hasModule("kbd") && contract.hasModule("btn") && contract.hasModule("other"), "input bindings");
            rejected(dev, code("kbd.pressed = 1", "halt()"), 1, "kbd.pressed");
            rejected(dev, code("btn.value = 1000", "halt()"), 1, "btn.value");
        });
        ok("L3 sensor fixture compiles physical CPU bindings and read-only access", () -> {
            var compiled = PcbWiring.compileAll(ee.extras.devtest.PcbMemoryFixture.sensorTopology());
            check(compiled.error() == null, "compile " + compiled.error());
            var dev = PcbChecks.device(PcbChecks.tag(compiled, 2));
            var contract = dev.cpuBus(CPU).contract();
            for (String name : List.of("temp", "light", "rpm")) {
                check(contract.hasModule(name), "missing binding " + name);
                rejected(dev, code(name + ".value = 1000", "halt()"), 1, name + ".value");
            }
        });
        displays();
        persistence();
        legacy();
        System.out.println("MEM L3: " + passed + " passed, " + failures.size() + " failed");
        for (String failure : failures) System.out.println("MEM L3 FAILED " + failure);
        if (!failures.isEmpty()) throw new AssertionError("MEM L3: " + failures.size() + " failed");
        System.out.println("MEM L3 (RAM, NVRAM, supply window, isolation, programs, NBT, legacy): PASS");
    }

    private static void unit() {
        ok("ram: 256 int16 words, immediate write, bounds", () -> {
            PcbMemory ram = PcbMemory.create(Kind.L3_RAM);
            check(ram.size() == 256 && !ram.nonvolatile() && PcbMemory.create(Kind.L3_CPU) == null, "размеры");
            ram.update(true);
            check(ram.write("ram1", 255, 70000) == 0 && ram.read("ram1", 255) == 4464, "int16: " + ram.read("ram1", 255));
            check(ram.write("ram1", 0, -40000) == 0 && ram.read("ram1", 0) == 25536, "отрицательные: " + ram.read("ram1", 0));
            refuses(() -> ram.read("ram1", 256), "Неверный адрес регистра: ram1[256], доступно 0..255");
            refuses(() -> ram.write("ram1", -1, 1), "ram1[-1]");
        });
        ok("ram: power loss wipes, stays zero after power returns", () -> {
            PcbMemory ram = PcbMemory.create(Kind.L3_RAM);
            ram.update(true);
            ram.write("ram1", 7, 1234);
            ram.update(false);
            refuses(() -> ram.read("ram1", 7), "ОЗУ ram1 без питания");
            refuses(() -> ram.write("ram1", 7, 9), "ОЗУ ram1 без питания");
            ram.update(true);
            check(ram.read("ram1", 7) == 0, "стирание: " + ram.read("ram1", 7));
        });
        ok("nvram: 64 words, write cycle 20 ticks, old value until commit", () -> {
            PcbMemory nv = PcbMemory.create(Kind.L3_NVRAM);
            check(nv.size() == 64 && nv.nonvolatile(), "размер");
            nv.update(true);
            nv.write("nvram1", 63, 100);
            refuses(() -> nv.read("nvram1", 64), "доступно 0..63");
            ticksOf(nv, PcbMemory.NVRAM_WRITE_TICKS);
            check(nv.read("nvram1", 63) == 100, "первая запись");
            check(nv.write("nvram1", 63, 200) == PcbMemory.NVRAM_WRITE_TICKS && nv.busy(), "захват шины на цикл");
            ticksOf(nv, PcbMemory.NVRAM_WRITE_TICKS - 1);
            check(nv.busy() && nv.read("nvram1", 63) == 100, "в цикле читается прежнее значение");
            nv.update(true);
            check(!nv.busy() && nv.read("nvram1", 63) == 200, "новое значение только в конце цикла");
        });
        ok("nvram: second write during the cycle is refused", () -> {
            PcbMemory nv = PcbMemory.create(Kind.L3_NVRAM);
            nv.update(true);
            nv.write("nvram1", 0, 5);
            refuses(() -> nv.write("nvram1", 1, 6), "занята записью");
            check(nv.busy(), "цикл продолжается");
            ticksOf(nv, PcbMemory.NVRAM_WRITE_TICKS);
            check(nv.read("nvram1", 0) == 5 && nv.read("nvram1", 1) == 0, "попала только первая запись");
        });
        ok("nvram: power loss mid-cycle discards the write, stored value survives", () -> {
            PcbMemory nv = PcbMemory.create(Kind.L3_NVRAM);
            nv.update(true);
            nv.write("nvram1", 9, 111);
            ticksOf(nv, PcbMemory.NVRAM_WRITE_TICKS);
            nv.write("nvram1", 9, 222);
            ticksOf(nv, 10);
            nv.update(false);
            refuses(() -> nv.read("nvram1", 9), "Энергонезависимая память nvram1 без питания");
            nv.update(true);
            ticksOf(nv, PcbMemory.NVRAM_WRITE_TICKS);
            check(!nv.busy() && nv.read("nvram1", 9) == 111, "запись отброшена: " + nv.read("nvram1", 9));
        });
        ok("load: RAM 100 Ohm, NVRAM 500 Ohm idle / 50 Ohm in write cycle", () -> {
            PcbMemory ram = PcbMemory.create(Kind.L3_RAM), nv = PcbMemory.create(Kind.L3_NVRAM);
            check(ram.ohms() == 100 && nv.ohms() == 500, "покой: " + ram.ohms() + " / " + nv.ohms());
            nv.update(true);
            nv.write("nvram1", 0, 1);
            check(nv.ohms() == 50, "цикл: " + nv.ohms());
            ticksOf(nv, PcbMemory.NVRAM_WRITE_TICKS);
            check(nv.ohms() == 500, "после цикла: " + nv.ohms());
        });
        ok("nvram NBT: words and in-flight cycle survive save/load", () -> {
            PcbMemory nv = PcbMemory.create(Kind.L3_NVRAM);
            nv.update(true);
            nv.write("nvram1", 63, -2);
            ticksOf(nv, PcbMemory.NVRAM_WRITE_TICKS);
            nv.write("nvram1", 0, 32767);
            ticksOf(nv, 5);
            CompoundTag tag = new CompoundTag();
            nv.write(tag);
            PcbMemory loaded = PcbMemory.create(Kind.L3_NVRAM);
            loaded.read(tag);
            check(loaded.busy() && loaded.read("nvram1", 63) == -2 && loaded.read("nvram1", 0) == 0, "незавершённый цикл восстановлен");
            ticksOf(loaded, PcbMemory.NVRAM_WRITE_TICKS - 5);
            check(!loaded.busy() && loaded.read("nvram1", 0) == 32767, "цикл после загрузки завершается");
        });
        ok("nvram NBT: corrupt pending cycle is dropped, words kept", () -> {
            PcbMemory nv = PcbMemory.create(Kind.L3_NVRAM);
            nv.update(true);
            nv.write("nvram1", 1, 42);
            ticksOf(nv, PcbMemory.NVRAM_WRITE_TICKS);
            CompoundTag tag = new CompoundTag();
            nv.write(tag);
            tag.putInt("PendingIndex", 64);
            tag.putInt("PendingValue", 777);
            tag.putInt("Cycle", 20);
            PcbMemory badIndex = PcbMemory.create(Kind.L3_NVRAM);
            badIndex.read(tag);
            check(!badIndex.busy() && badIndex.read("nvram1", 1) == 42, "адрес вне диапазона");
            tag.putInt("PendingIndex", 1);
            tag.putInt("Cycle", 99);
            PcbMemory badCycle = PcbMemory.create(Kind.L3_NVRAM);
            badCycle.read(tag);
            check(!badCycle.busy() && badCycle.read("nvram1", 1) == 42, "срок вне диапазона");
        });
        ok("legacy adoption: old shared array goes to one module, truncated to its size", () -> {
            PcbMemory ram = PcbMemory.create(Kind.L3_RAM), nv = PcbMemory.create(Kind.L3_NVRAM);
            int[] legacy = new int[300];
            legacy[0] = 5;
            legacy[255] = 6;
            legacy[299] = 7;
            ram.adopt(legacy);
            nv.adopt(legacy);
            ram.update(true);
            nv.update(true);
            check(ram.read("x", 0) == 5 && ram.read("x", 255) == 6, "ОЗУ: 256 слов");
            check(nv.read("x", 0) == 5 && nv.read("x", 63) == 0, "NVRAM: обрезано до 64");
        });
    }

    private static void ticksOf(PcbMemory memory, int count) {
        for (int i = 0; i < count; i++) memory.update(true);
    }

    private static void window() {
        Part part = new Part(Kind.L3_RAM, 0, 10, 0, 20, 0, 0);
        ok("supply: 5 V DC powers RAM at 0.25 W and NVRAM at 0.05 / 0.5 W in cycle", () -> {
            PcbMemory ram = PcbMemory.create(Kind.L3_RAM);
            var m = ram.measure(new Supply(part, dc(5), dc(0)), part, BlockPos.ZERO);
            check(ram.supplied(), "5 В: модуль обесточен");
            check(Math.abs(m.watts() - 0.25) < 1e-9 && Math.abs(m.volts() - 5) < 1e-9 && Math.abs(m.amps() - 0.05) < 1e-9, "ОЗУ: " + m);
            PcbMemory nv = PcbMemory.create(Kind.L3_NVRAM);
            var idle = nv.measure(new Supply(part, dc(5), dc(0)), part, BlockPos.ZERO);
            check(nv.supplied() && Math.abs(idle.watts() - 0.05) < 1e-9, "NVRAM покой: " + idle);
            nv.update(true);
            nv.write("nvram1", 0, 1);
            var busy = nv.measure(new Supply(part, dc(5), dc(0)), part, BlockPos.ZERO);
            check(Math.abs(busy.watts() - 0.5) < 1e-9 && Math.abs(busy.amps() - 0.1) < 1e-9, "NVRAM запись: " + busy);
        });
        ok("supply: only 3..6 V DC counts — undervoltage, overvoltage, AC, reverse, open", () -> {
            for (double volts : new double[] {2.9, 6.1, 7, 0}) {
                PcbMemory ram = PcbMemory.create(Kind.L3_RAM);
                ram.measure(new Supply(part, dc(volts), dc(0)), part, BlockPos.ZERO);
                check(!ram.supplied(), volts + " В не должно питать");
            }
            for (double volts : new double[] {3, 6}) {
                PcbMemory ram = PcbMemory.create(Kind.L3_RAM);
                ram.measure(new Supply(part, dc(volts), dc(0)), part, BlockPos.ZERO);
                check(ram.supplied(), volts + " В должно питать");
            }
            PcbMemory ac = PcbMemory.create(Kind.L3_RAM);
            var m = ac.measure(new Supply(part, new double[] {0, 5, 0, -5}, dc(0)), part, BlockPos.ZERO);
            check(!ac.supplied() && Double.isFinite(m.watts()), "переменное 5 В");
            PcbMemory reverse = PcbMemory.create(Kind.L3_RAM);
            reverse.measure(new Supply(part, dc(-5), dc(0)), part, BlockPos.ZERO);
            check(!reverse.supplied(), "обратная полярность");
            PcbMemory floating = PcbMemory.create(Kind.L3_RAM);
            var open = floating.measure(new Supply(part, new double[0], new double[0]), part, BlockPos.ZERO);
            check(!floating.supplied() && Double.isFinite(open.watts()) && Double.isFinite(open.volts()), "без измерения");
            // Напряжение измеряется между П и З: смещённая земля при 5 В разницы питает.
            PcbMemory shifted = PcbMemory.create(Kind.L3_RAM);
            shifted.measure(new Supply(part, dc(8), dc(3)), part, BlockPos.ZERO);
            check(shifted.supplied(), "разница П–З 5 В");
        });
    }

    private static double[] dc(double volts) { return new double[] {volts, volts, volts, volts}; }

    private static void drawing() throws Exception {
        ok("drawing: CPU, clock, two RAM and two NVRAM compile onto real bus and supply nets", () -> {
            check(DRAWING.error() == null, "compileAll: " + DRAWING.error());
            for (int anchor : new int[] {RAM1, RAM2}) part(Kind.L3_RAM, anchor);
            for (int anchor : new int[] {NVRAM1, NVRAM2}) part(Kind.L3_NVRAM, anchor);
            Part cpu = DRAWING.parts().get(part(Kind.L3_CPU, CPU)), clock = DRAWING.parts().get(part(Kind.CLOCK, CLOCK));
            Set<String> names = new HashSet<>();
            for (var binding : DRAWING.bus()) names.add(binding.name());
            check(names.containsAll(Set.of("ram1", "ram2", "nvram1", "nvram2")) && names.size() == 5, "шина: " + names);
            for (var binding : DRAWING.bus()) check(binding.address() >= 0, "адрес " + binding);
            // Память сидит на тех же узлах, что и питание клока: П — общая шина плюса, З — общая земля.
            for (int anchor : new int[] {RAM1, RAM2, NVRAM1, NVRAM2}) {
                Part memory = DRAWING.parts().get(part(memoryKind(anchor), anchor));
                check(memory.b() == clock.a() && memory.b() == clock.coilA(), anchor + ": П не на шине плюса");
                check(memory.coilA() == clock.b() && clock.a() != clock.b(), anchor + ": З не на общей земле");
                check(memory.a() == cpu.a(), anchor + ": Ш не на шине CPU");
            }
        });
        ok("contract: named memory only, sizes and busy flag, no implicit ram", () -> {
            PcbCircuitDevice dev = device();
            ModuleContract contract = dev.cpuBus(CPU).contract();
            check(contract.hasModule("ram1") && contract.hasModule("ram2") && contract.hasModule("nvram1") && contract.hasModule("nvram2"), "имена");
            check(!contract.hasModule("ram") && !contract.hasModule("nvram"), "неявных имён нет");
            check(contract.getModule("ram1").registers.get("[]").size == 256, "ОЗУ 256");
            var nv = contract.getModule("nvram1").registers;
            check(nv.get("[]").size == 64 && nv.get("busy").access == ModuleContract.Access.READ, "NVRAM 64 + busy RO");
        });
        ok("eeprom: the program chip is not data memory and has no bus registers", () -> {
            Part cpu = new Part(Kind.L3_CPU, 0, 1, 0, 2, 0, 0, false, CPU, 0);
            Part rom = new Part(Kind.L3_EEPROM, 0, 1, 0, 2, 0, 0, false, 46, 0);
            var bus = new PcbCpuBus(List.of(cpu, rom), List.of(new PcbWiring.BusBinding(0, "cpu", 0), new PcbWiring.BusBinding(1, "rom", 1)), CPU);
            check(!bus.has("rom") && !PcbMemory.supports(Kind.L3_EEPROM), "ПЗУ программы не адресуется как память");
        });
    }

    private static Kind memoryKind(int anchor) {
        return anchor == RAM1 || anchor == RAM2 ? Kind.L3_RAM : Kind.L3_NVRAM;
    }

    private static void programs() throws Exception {
        ok("program: sentinels reach only their own module", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = cpu(dev);
            run(dev, cpu, code("ram1[5] = 1111", "ram2[5] = 2222", "nvram1[7] = 3333", "nvram2[7] = 4444",
                    "pin(\"P0\", nvram1[7])", "pin(\"P1\", nvram2[7])", "pin(\"P2\", ram1[5])", "pin(\"P3\", ram2[5])", "halt()"));
            check(words(dev, Kind.L3_RAM, RAM1)[5] == 1111 && words(dev, Kind.L3_RAM, RAM2)[5] == 2222, "ОЗУ");
            check(words(dev, Kind.L3_NVRAM, NVRAM1)[7] == 3333 && words(dev, Kind.L3_NVRAM, NVRAM2)[7] == 4444, "NVRAM");
            check(words(dev, Kind.L3_RAM, RAM1)[7] == 0 && words(dev, Kind.L3_RAM, RAM2)[7] == 0, "ОЗУ: сосед untouched");
            check(words(dev, Kind.L3_NVRAM, NVRAM1)[5] == 0 && words(dev, Kind.L3_NVRAM, NVRAM2)[5] == 0, "NVRAM: сосед untouched");
            check(cpu.pinOutput(0) == 3333 && cpu.pinOutput(1) == 4444 && cpu.pinOutput(2) == 1111 && cpu.pinOutput(3) == 2222,
                    "выводы: " + cpu.pinOutput(0) + "," + cpu.pinOutput(1) + "," + cpu.pinOutput(2) + "," + cpu.pinOutput(3));
        });
        ok("contract: implicit ram[...] is a compile error with line", () -> {
            PcbCircuitDevice dev = device();
            rejected(dev, code("ram[2] = 42", "halt()"), 1, "Нет модуля ram на шине");
            rejected(dev, code("x = 0", "pin(\"P0\", ram[0])", "halt()"), 2, "Нет модуля ram на шине");
            rejected(dev, code("ram3[0] = 1", "halt()"), 1, "Нет модуля ram3 на шине");
            rejected(dev, code("ram1.busy = 1", "halt()"), 1, "Недоступный регистр");
            rejected(dev, code("nvram1.busy = 1", "halt()"), 1, "Недоступный регистр");
        });
        ok("contract: broken binding table names nothing — no fallback to any memory", () -> {
            // Таблица с потерянной строкой отвергается целиком (имя не должно указать на чужой модуль).
            CompoundTag tag = PcbChecks.tag(DRAWING, 2);
            var rows = tag.getList(PcbBusBindingsNbt.KEY, Tag.TAG_COMPOUND);
            for (int i = rows.size() - 1; i >= 0; i++) {
                if (rows.getCompound(i).getString("Name").equals("nvram2")) rows.remove(i);
            }
            PcbCircuitDevice cut = PcbChecks.device(tag);
            check(cut.busBindings().isEmpty(), "неполная таблица принята: " + cut.busBindings().size());
            for (String name : List.of("ram1", "ram2", "nvram1", "nvram2")) {
                check(!cut.cpuBus(CPU).has(name), name + " остался на шине");
                rejected(cut, code(name + "[0] = 1", "halt()"), 1, "Нет модуля " + name + " на шине");
            }
            for (int i = 0; i < DRAWING.parts().size(); i++) {
                PcbMemory memory = cut.memory(i);
                if (memory != null) memory.update(true);
            }
            cut.writeBusRegByName("ram1", "[]", 3, 99);
            check(words(cut, Kind.L3_RAM, RAM1)[3] == 0 && cut.readBusRegByName("ram1", "[]", 0) == 0, "по имени память недостижима");
        });
        ok("contract: old save without the table recovers names only from the same board", () -> {
            CompoundTag tag = PcbChecks.tag(DRAWING, 2);
            tag.remove(PcbBusBindingsNbt.KEY);
            PcbCircuitDevice old = PcbChecks.device(tag);
            check(old.busBindings().isEmpty() && !old.cpuBus(CPU).has("ram1"), "без таблицы имён нет");
            rejected(old, code("ram1[0] = 1", "halt()"), 1, "Нет модуля ram1 на шине");
            check(old.restoreLegacyBusBindings(topology()) && old.cpuBus(CPU).has("ram1") && old.cpuBus(CPU).has("nvram2"), "имена восстановлены по чертежу");
            PcbCpuDevice cpu = cpu(old);
            run(old, cpu, code("ram1[3] = 5", "nvram1[3] = 6", "pin(\"P0\", ram1[3] + nvram1[3])", "halt()"));
            check(cpu.pinOutput(0) == 11, "после восстановления: " + cpu.pinOutput(0));
        });
        ok("program: unpowered memory is a runtime error with line and no effect", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = cpu(dev);
            cpu.setProgram(dev.compileSource(code("ram1[0] = 5", "pin(\"P0\", 1)", "halt()")));
            ticks(dev, cpu, true, false, 50); // плата под питанием, модуль памяти — нет
            failed(cpu, 1, "ОЗУ ram1 без питания");
            check(words(dev, Kind.L3_RAM, RAM1)[0] == 0 && cpu.pinOutput(0) == 0, "записи и вывода нет");
            cpu.setProgram(dev.compileSource(code("pin(\"P0\", nvram1[3])", "pin(\"P1\", 1)", "halt()")));
            ticks(dev, cpu, true, false, 50);
            failed(cpu, 1, "Энергонезависимая память nvram1 без питания");
            check(cpu.pinOutput(1) == 0, "после ошибки программа стоит");
            // Питание пришло: новая загрузка той же программы исполняется.
            cpu.setProgram(dev.compileSource(code("ram1[0] = 5", "pin(\"P0\", 1)", "halt()")));
            ticks(dev, cpu, true, true, 50);
            check(cpu.halted() && !cpu.errored() && words(dev, Kind.L3_RAM, RAM1)[0] == 5, "с питанием исполняется");
        });
        ok("program: index out of range is a runtime error with line", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = cpu(dev);
            run(dev, cpu, code("ram1[255] = 7", "nvram1[63] = 8", "halt()"));
            check(words(dev, Kind.L3_RAM, RAM1)[255] == 7 && words(dev, Kind.L3_NVRAM, NVRAM1)[63] == 8, "последние адреса");
            cpu.setProgram(dev.compileSource(code("i = 256", "ram1[i] = 1", "pin(\"P0\", 1)", "halt()")));
            ticks(dev, cpu, true, true, 50);
            failed(cpu, 2, "Неверный адрес регистра: ram1[256]");
            check(words(dev, Kind.L3_RAM, RAM1)[0] == 0 && cpu.pinOutput(0) == 0, "нет эффекта");
            cpu.setProgram(dev.compileSource(code("nvram1[64] = 1", "halt()")));
            ticks(dev, cpu, true, true, 50);
            failed(cpu, 1, "Неверный адрес регистра: nvram1[64]");
            check(!dev.memory(part(Kind.L3_NVRAM, NVRAM1)).busy(), "отказ не начинает цикл");
        });
        ok("program: NVRAM write holds the CPU until the value is committed", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = cpu(dev);
            cpu.setProgram(dev.compileSource(code("nvram1[0] = 77", "x = 1", "pin(\"P0\", 2)", "halt()")));
            int ticks = 0;
            do {
                tick(dev, cpu, true, true, 200);
                ticks++;
                check(ticks < 100, "процессор не продолжил после записи");
            } while (cpu.variable("x") != 1);
            check(ticks >= PcbMemory.NVRAM_WRITE_TICKS + 1 && ticks <= PcbMemory.NVRAM_WRITE_TICKS + 3, "захват " + ticks + " тиков");
            check(words(dev, Kind.L3_NVRAM, NVRAM1)[0] == 77 && !dev.memory(part(Kind.L3_NVRAM, NVRAM1)).busy(), "значение закреплено до продолжения");
        });
        ok("program: nvram.busy reads 1 during the cycle and 0 after", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = cpu(dev);
            int nvram = part(Kind.L3_NVRAM, NVRAM1);
            cpu.setProgram(dev.compileSource(code("nvram1[1] = 5", "pin(\"P1\", nvram1.busy)", "halt()")));
            tick(dev, cpu, true, true, 200);
            check(dev.readCpuBusReg(CPU, "nvram1", "busy", -1) == 1, "в цикле");
            check(dev.readCpuBusReg(CPU, "nvram1", null, 1) == 0, "в цикле читается прежнее значение");
            ticks(dev, cpu, true, true, 60);
            check(cpu.halted() && cpu.pinOutput(1) == 0 && dev.readCpuBusReg(CPU, "nvram1", "busy", -1) == 0, "после цикла");
        });
        ok("power: cut wipes RAM, keeps NVRAM, zeroes pins; program continues from wiped RAM", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = cpu(dev);
            cpu.setProgram(dev.compileSource(code("x = 0", "nvram1[0] = 50", "while True:", "    ram1[0] = ram1[0] + 1",
                    "    x = ram1[0]", "    pin(\"P0\", x)", "    wait(5)")));
            ticks(dev, cpu, true, true, 80);
            int count = words(dev, Kind.L3_RAM, RAM1)[0];
            check(count >= 3 && cpu.pinOutput(0) == count && words(dev, Kind.L3_NVRAM, NVRAM1)[0] == 50, "до отключения: " + count);
            ticks(dev, cpu, false, false, 12); // питание платы и памяти снято
            check(words(dev, Kind.L3_RAM, RAM1)[0] == 0, "ОЗУ стёрто");
            check(words(dev, Kind.L3_NVRAM, NVRAM1)[0] == 50, "NVRAM сохранила");
            check(cpu.pinOutput(0) == 0 && cpu.lastBudget() == 0, "выводы в нуле, бюджет не тратится");
            check(cpu.variable("x") == count, "состояние машины заморожено");
            for (int i = 0; i < 12 && cpu.variable("x") == count; i++) tick(dev, cpu, true, true, 200);
            check(words(dev, Kind.L3_RAM, RAM1)[0] == 1 && cpu.variable("x") == 1, "счёт ОЗУ начался с нуля: " + words(dev, Kind.L3_RAM, RAM1)[0]);
            check(words(dev, Kind.L3_NVRAM, NVRAM1)[0] == 50, "NVRAM не изменилась");
        });
        ok("live programs: the exact sources of the stand scene behave on the same drawing", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = cpu(dev);
            run(dev, cpu, ee.extras.devtest.PcbMemoryLive.SENTINELS);
            check(words(dev, Kind.L3_RAM, RAM1)[5] == 1111 && words(dev, Kind.L3_RAM, RAM2)[5] == 2222
                    && words(dev, Kind.L3_NVRAM, NVRAM1)[7] == 3333 && words(dev, Kind.L3_NVRAM, NVRAM2)[7] == 4444
                    && words(dev, Kind.L3_RAM, RAM2)[255] == 1, "sentinel-программа и её самопроверка");
            run(dev, cpu, ee.extras.devtest.PcbMemoryLive.READ_NVRAM);
            check(words(dev, Kind.L3_RAM, RAM2)[254] == 1, "чтение NVRAM после загрузки");
            PcbCircuitDevice shown = PcbChecks.device(PcbChecks.tag(DISPLAYS, 2));
            boardPower(shown, true);
            PcbCpuDevice shownCpu = attachedCpu(shown);
            run(shown, shownCpu, ee.extras.devtest.PcbMemoryLive.DISPLAY);
            check(lines(shown, DISPLAY1).equals(List.of("AB12345", "   XY", "", "")) && lines(shown, DISPLAY2).equals(EMPTY_DISPLAY), "программа дисплея сцены");
            run(dev, cpu, ee.extras.devtest.PcbMemoryLive.CYCLE_OLD);
            check(words(dev, Kind.L3_NVRAM, NVRAM2)[9] == 77, "прежнее значение");
            run(dev, cpu, ee.extras.devtest.PcbMemoryLive.CYCLE_CUT);
            check(words(dev, Kind.L3_NVRAM, NVRAM2)[9] == 555, "запись с законченным циклом");
            cpu.setProgram(dev.compileSource(ee.extras.devtest.PcbMemoryLive.COUNTER));
            ticks(dev, cpu, true, true, 31);
            check(words(dev, Kind.L3_RAM, RAM1)[20] == 1 && words(dev, Kind.L3_RAM, RAM1)[0] >= 5 && words(dev, Kind.L3_RAM, RAM1)[0] <= 7,
                    "счётчик: поколение=" + words(dev, Kind.L3_RAM, RAM1)[20] + " счёт=" + words(dev, Kind.L3_RAM, RAM1)[0]);
            cpu.setProgram(dev.compileSource(ee.extras.devtest.PcbMemoryLive.COUNTER)); // переустановка
            ticks(dev, cpu, true, true, 6);
            check(words(dev, Kind.L3_RAM, RAM1)[20] == 2 && words(dev, Kind.L3_RAM, RAM1)[0] >= 6, "переустановка: новое поколение");
            cpu.setProgram(dev.compileSource(ee.extras.devtest.PcbMemoryLive.READ_UNPOWERED));
            ticks(dev, cpu, true, false, 5);
            failed(cpu, 1, "ОЗУ ram1 без питания");
        });
        ok("cc port: by-name access follows bindings; unbound or unpowered has no effect", () -> {
            PcbCircuitDevice dev = device();
            for (int i = 0; i < DRAWING.parts().size(); i++) {
                PcbMemory memory = dev.memory(i);
                if (memory != null) memory.update(true);
            }
            dev.writeBusRegByName("ram2", "[]", 9, 77);
            check(dev.readBusRegByName("ram2", "[]", 9) == 77 && words(dev, Kind.L3_RAM, RAM1)[9] == 0, "по имени");
            check(dev.readBusRegByName("ram2", "[]", 300) == -1, "вне диапазона");
            check(dev.readBusRegByName("ghost", "[]", 0) == 0, "без привязки");
            dev.writeBusRegByName("ghost", "[]", 0, 5);
            dev.writeBusRegByName("nvram1", "[]", 2, 88);
            check(dev.readBusRegByName("nvram1", "[]", 2) == 0 && dev.memory(part(Kind.L3_NVRAM, NVRAM1)).busy(), "цикл записи от CC");
            ticksOf(dev, 20);
            check(dev.readBusRegByName("nvram1", "[]", 2) == 88, "запись от CC завершена");
            for (int i = 0; i < DRAWING.parts().size(); i++) {
                PcbMemory memory = dev.memory(i);
                if (memory != null) memory.update(false);
            }
            check(dev.readBusRegByName("ram2", "[]", 9) == -1 && dev.readBusRegByName("nvram1", "[]", 2) == -1, "без питания");
            dev.writeBusRegByName("nvram1", "[]", 2, 99);
            for (int i = 0; i < DRAWING.parts().size(); i++) {
                PcbMemory memory = dev.memory(i);
                if (memory != null) memory.update(true);
            }
            check(dev.readBusRegByName("nvram1", "[]", 2) == 88, "запись без питания отброшена");
        });
    }

    private static void ticksOf(PcbCircuitDevice dev, int count) {
        for (int n = 0; n < count; n++) {
            for (int i = 0; i < DRAWING.parts().size(); i++) {
                PcbMemory memory = dev.memory(i);
                if (memory != null) memory.update(true);
            }
        }
    }

    private static final List<String> EMPTY_DISPLAY = List.of("", "", "", "");

    /** Строки дисплея по якорю модуля — из NBT платы (L3Display<якорь>, по четыре строки). */
    private static List<String> lines(PcbCircuitDevice dev, int anchor) {
        CompoundTag tag = new CompoundTag();
        dev.write(tag);
        var all = tag.getList("L3Display" + anchor, Tag.TAG_STRING);
        return List.of(all.getString(0), all.getString(1), all.getString(2), all.getString(3));
    }

    /**
     * Проверяемый процессор ставится в карту процессоров устройства: печать строки на дисплей берёт
     * пул строк из программы именно этого CPU, как в живой плате.
     */
    private static PcbCpuDevice attachedCpu(PcbCircuitDevice dev) throws ReflectiveOperationException {
        PcbCpuDevice cpu = cpu(dev);
        var field = PcbCircuitDevice.class.getDeclaredField("cpus");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        var cpus = (Map<Integer, PcbCpuDevice>) field.get(dev);
        cpus.put(CPU, cpu);
        return cpu;
    }

    /** Курсор дисплея по якорю модуля: строка и столбец. */
    private static int[] cursor(PcbCircuitDevice dev, int anchor) {
        CompoundTag tag = new CompoundTag();
        dev.write(tag);
        return new int[] {tag.getIntArray("L3DisplayCursorRow")[anchor], tag.getIntArray("L3DisplayCursorCol")[anchor]};
    }

    /** Питание платы (красный камень) в postTick; без мира выставляется напрямую — дисплей пишет только под питанием. */
    private static void boardPower(PcbCircuitDevice dev, boolean on) throws ReflectiveOperationException {
        var field = PcbCircuitDevice.class.getDeclaredField("powered");
        field.setAccessible(true);
        field.set(dev, on);
    }

    /** Типизированный маршрут дисплея: методы получает только имя, привязанное к настоящему L3_DISPLAY на шине этого CPU. */
    private static void displays() throws Exception {
        ok("display: powered board writes land only on the named display; the other one stays empty", () -> {
            check(DISPLAYS.error() == null, "compileAll: " + DISPLAYS.error());
            PcbCircuitDevice dev = PcbChecks.device(PcbChecks.tag(DISPLAYS, 2));
            ModuleContract contract = dev.cpuBus(CPU).contract();
            check(contract.hasModule("d1") && contract.hasModule("d2")
                    && contract.getModule("d1").registers.get("print").access == ModuleContract.Access.WRITE, "дисплеи на шине, методы только для записи");
            PcbCpuDevice cpu = cpu(dev);
            // Без питания платы дисплей не принимает запись (принятый контракт дисплея).
            run(dev, cpu, code("d1.print(\"AB\")", "halt()"));
            check(lines(dev, DISPLAY1).equals(EMPTY_DISPLAY), "без питания платы дисплей записал текст");
            boardPower(dev, true);
            cpu = attachedCpu(dev);
            run(dev, cpu, code("d1.clear()", "d1.print(\"AB\")", "d1.cursor(1, 3)", "d1.print(77)", "halt()"));
            check(lines(dev, DISPLAY1).equals(List.of("AB", "   77", "", "")), "d1: " + lines(dev, DISPLAY1));
            check(lines(dev, DISPLAY2).equals(EMPTY_DISPLAY), "d2 затронут: " + lines(dev, DISPLAY2));
            run(dev, cpu, code("d2.print(\"RZ\")", "d1.print(\"X\")", "d1.clear()", "halt()"));
            check(lines(dev, DISPLAY1).equals(EMPTY_DISPLAY) && lines(dev, DISPLAY2).equals(List.of("RZ", "", "", "")),
                    "второй прогон: d1=" + lines(dev, DISPLAY1) + " d2=" + lines(dev, DISPLAY2));
        });
        ok("display: accepted scenarios print / overflow / clear / cursor (PcbL3DisplayTest)", () -> {
            String longText = "12345678901234567890ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
            PcbCircuitDevice dev = PcbChecks.device(PcbChecks.tag(DISPLAYS, 2));
            boardPower(dev, true);
            PcbCpuDevice cpu = attachedCpu(dev);
            run(dev, cpu, code("d1.clear()", "d1.print(\"AB\")", "d1.print(12345)", "d1.cursor(1, 3)", "d1.print(\"XY\")", "halt()"));
            check(lines(dev, DISPLAY1).equals(List.of("AB12345", "   XY", "", "")) && cursor(dev, DISPLAY1)[0] == 1 && cursor(dev, DISPLAY1)[1] == 5,
                    "print: " + lines(dev, DISPLAY1) + " " + Arrays.toString(cursor(dev, DISPLAY1)));
            run(dev, cpu, code("d1.clear()", "d1.print(\"" + longText + "\")", "halt()"));
            check(lines(dev, DISPLAY1).equals(List.of(longText.substring(20, 40), longText.substring(40, 60), longText.substring(60, 80), longText.substring(80)))
                    && cursor(dev, DISPLAY1)[0] == 3 && cursor(dev, DISPLAY1)[1] == 2, "overflow: " + lines(dev, DISPLAY1) + " " + Arrays.toString(cursor(dev, DISPLAY1)));
            run(dev, cpu, code("d1.clear()", "d1.print(\"OLD\")", "d1.clear()", "d1.print(\"NEW\")", "halt()"));
            check(lines(dev, DISPLAY1).equals(List.of("NEW", "", "", "")) && cursor(dev, DISPLAY1)[0] == 0 && cursor(dev, DISPLAY1)[1] == 3,
                    "clear: " + lines(dev, DISPLAY1) + " " + Arrays.toString(cursor(dev, DISPLAY1)));
            run(dev, cpu, code("d1.clear()", "d1.print(\"ROOT\")", "d1.cursor(2, 5)", "d1.print(\"XY\")", "d1.cursor(0, 1)", "d1.print(\"Z\")", "halt()"));
            check(lines(dev, DISPLAY1).equals(List.of("RZOT", "", "     XY", "")) && cursor(dev, DISPLAY1)[0] == 0 && cursor(dev, DISPLAY1)[1] == 2,
                    "cursor: " + lines(dev, DISPLAY1) + " " + Arrays.toString(cursor(dev, DISPLAY1)));
            check(lines(dev, DISPLAY2).equals(EMPTY_DISPLAY), "второй дисплей не затронут");
        });
        ok("display: numeric values cannot alias string-pool indices", () -> {
            PcbCircuitDevice dev = PcbChecks.device(PcbChecks.tag(DISPLAYS, 2));
            boardPower(dev, true);
            PcbCpuDevice cpu = attachedCpu(dev);
            run(dev, cpu, code("d1.clear()", "d1.print(\"AB\")", "d1.print(0)", "x = 1", "d1.print(x)", "d1.print(\"XY\")", "d1.print(1)", "halt()"));
            check(lines(dev, DISPLAY1).equals(List.of("AB01XY1", "", "", "")), "string/numeric alias: " + lines(dev, DISPLAY1));
            check(lines(dev, DISPLAY2).equals(EMPTY_DISPLAY), "d2 затронут");
        });
        ok("display: methods are write-only and exist only for a name bound to a real display", () -> {
            PcbCircuitDevice dev = PcbChecks.device(PcbChecks.tag(DISPLAYS, 2));
            rejected(dev, code("x = d1.clear", "halt()"), 1, "Недоступный регистр: d1.clear");
            rejected(dev, code("d3.print(\"x\")", "halt()"), 1, "Нет модуля d3 на шине");
            rejected(dev, code("ram1.print(\"x\")", "halt()"), 1, "Неизвестный метод модуля: ram1.print");
            // Прежний доступ по префиксу имени «display…» больше не открывает дисплей: нужна настоящая привязка.
            rejected(dev, code("display1.print(\"x\")", "halt()"), 1, "Нет модуля display1 на шине");
        });
    }

    private static void persistence() throws Exception {
        ok("persistence: device NBT keeps every module's words; cold CPU reads the saved value first", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = cpu(dev);
            run(dev, cpu, code("ram1[5] = 1111", "ram2[200] = -2222", "nvram1[7] = 3333", "nvram2[63] = -4444", "halt()"));
            CompoundTag tag = new CompoundTag();
            dev.write(tag);
            check(!tag.contains("Ram"), "общего массива Ram больше нет");
            check(tag.getCompound("Memories").getAllKeys().size() == 4, "записей памяти: " + tag.getCompound("Memories").getAllKeys());
            PcbCircuitDevice cold = PcbChecks.device(tag);
            for (int anchor : new int[] {RAM1, RAM2}) check(Arrays.equals(cold.memoryWords(part(Kind.L3_RAM, anchor)), dev.memoryWords(part(Kind.L3_RAM, anchor))), "ОЗУ @" + anchor);
            for (int anchor : new int[] {NVRAM1, NVRAM2}) check(Arrays.equals(cold.memoryWords(part(Kind.L3_NVRAM, anchor)), dev.memoryWords(part(Kind.L3_NVRAM, anchor))), "NVRAM @" + anchor);
            // Холодный CPU читает сохранённое значение до какой-либо записи.
            PcbCpuDevice coldCpu = cpu(cold);
            run(cold, coldCpu, code("pin(\"P0\", nvram2[63])", "pin(\"P1\", nvram1[7])", "pin(\"P2\", ram2[200])", "halt()"));
            check(coldCpu.pinOutput(0) == -4444 && coldCpu.pinOutput(1) == 3333 && coldCpu.pinOutput(2) == -2222,
                    "прочитано после загрузки: " + coldCpu.pinOutput(0) + "," + coldCpu.pinOutput(1) + "," + coldCpu.pinOutput(2));
        });
        ok("persistence: unpowered RAM from a save is wiped on the first tick without supply", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = cpu(dev);
            run(dev, cpu, code("ram1[5] = 1111", "nvram1[7] = 3333", "halt()"));
            CompoundTag tag = new CompoundTag();
            dev.write(tag);
            PcbCircuitDevice cold = PcbChecks.device(tag);
            ticks(cold, cpu(cold), true, false, 3);
            check(words(cold, Kind.L3_RAM, RAM1)[5] == 0 && words(cold, Kind.L3_NVRAM, NVRAM1)[7] == 3333, "ОЗУ стёрто, NVRAM цела");
        });
        // Слова памяти хранит EE (simulated_devices), состояние CPU — блок платы в чанке: после рестарта
        // та же программа продолжает счёт с полной скоростью, а не начинает заново.
        for (int waited : new int[] {1, 2, 3, 4}) ok("resume: counter continues at full speed after NBT round trip, saved with " + waited + " wait ticks left", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = attachedCpu(dev);
            cpu.setProgram(dev.compileSource(ee.extras.devtest.PcbMemoryLive.COUNTER));
            ticks(dev, cpu, true, true, 20);
            for (int guard = 0; cpu.waitTicks() != waited && guard < 10; guard++) tick(dev, cpu, true, true, 200);
            check(cpu.waitTicks() == waited, "подготовка: waitTicks=" + cpu.waitTicks());
            CompoundTag deviceTag = new CompoundTag(), cpuTag = new CompoundTag();
            dev.write(deviceTag);
            dev.saveAllCpuNbt(cpuTag);
            int before = words(dev, Kind.L3_RAM, RAM1)[0];
            PcbCircuitDevice cold = PcbChecks.device(deviceTag);
            PcbCpuDevice resumed = attachedCpu(cold);
            // Как loadAllCpuNbt платы: программа из ПЗУ, затем состояние той же программы.
            resumed.setProgram(cold.compileSource(ee.extras.devtest.PcbMemoryLive.COUNTER));
            resumed.loadNbt(cpuTag, resumed.program());
            int[] rate = new int[40];
            for (int n = 0; n < rate.length; n++) {
                tick(cold, resumed, true, true, 200);
                rate[n] = words(cold, Kind.L3_RAM, RAM1)[0] - before;
            }
            String trace = "прирост по тикам: " + Arrays.toString(rate) + ", ошибка: " + resumed.errorMessage();
            check(resumed.running() && !resumed.errored() && !resumed.halted(), "процессор после загрузки: " + trace);
            check(words(cold, Kind.L3_RAM, RAM1)[20] == 1, "программа началась заново: поколение=" + words(cold, Kind.L3_RAM, RAM1)[20]);
            check(rate[39] >= 7 && rate[waited] == 1, "счётчик после загрузки идёт медленно или рвётся: " + trace);
        });
    }

    private static void legacy() throws Exception {
        ok("legacy save: shared Ram array migrates to the first RAM module only", () -> {
            CompoundTag tag = PcbChecks.tag(DRAWING, 2);
            int[] shared = new int[256];
            shared[0] = 31337;
            shared[255] = -5;
            tag.putIntArray("Ram", shared); // старый формат: один общий массив на плату, без Memories
            PcbCircuitDevice old = PcbChecks.device(tag);
            int first = Math.min(part(Kind.L3_RAM, RAM1), part(Kind.L3_RAM, RAM2)), second = Math.max(part(Kind.L3_RAM, RAM1), part(Kind.L3_RAM, RAM2));
            String firstName = first == part(Kind.L3_RAM, RAM1) ? "ram1" : "ram2", secondName = firstName.equals("ram1") ? "ram2" : "ram1";
            check(Arrays.equals(old.memoryWords(first), shared), "первое ОЗУ приняло массив");
            check(Arrays.equals(old.memoryWords(second), new int[256]), "второе ОЗУ не тронуто");
            for (int anchor : new int[] {NVRAM1, NVRAM2}) check(Arrays.equals(old.memoryWords(part(Kind.L3_NVRAM, anchor)), new int[64]), "NVRAM не тронута");
            PcbCpuDevice cpu = cpu(old);
            run(old, cpu, code("pin(\"P0\", " + firstName + "[0])", "pin(\"P1\", " + secondName + "[0])", "halt()"));
            check(cpu.pinOutput(0) == 31337 && cpu.pinOutput(1) == 0, "мигрировавшие слова читаются по имени: " + cpu.pinOutput(0));
            CompoundTag saved = new CompoundTag();
            old.write(saved);
            check(!saved.contains("Ram") && saved.getCompound("Memories").contains(Integer.toString(first)), "сохранено по модулям");
        });
}
}
