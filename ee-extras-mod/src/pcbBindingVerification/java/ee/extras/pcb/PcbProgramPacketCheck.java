package ee.extras.pcb;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import static ee.extras.devtest.PcbMemoryFixture.CPU;

/**
 * Контракт редактора программы L3 без игрового мира: wire-форматы пяти пакетов, допуск запроса
 * (тот же контейнер и та же плата), ответы устройства с номером строки, управление CPU и цикл
 * процессора — сохранение PC/стека/переменных с отпечатком программы, Пуск/Стоп/Сброс, потеря питания.
 */
public final class PcbProgramPacketCheck {
    private static final List<String> failures = new ArrayList<>();
    private static int passed;
    private static final PcbWiring.Compiled DRAWING = PcbWiring.compileAll(ee.extras.devtest.PcbMemoryFixture.topology());

    private PcbProgramPacketCheck() {}

    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }

    /** Шаг проверки: разрешает проверяемые исключения компилятора и устройства. */
    private interface Case { void run() throws Exception; }

    private static void ok(String name, Case body) {
        try {
            body.run();
            passed++;
            System.out.println("PRG L3 PASS " + name);
        } catch (Throwable e) {
            Throwable root = e;
            while (root.getCause() != null && root.getCause() != root) root = root.getCause();
            failures.add(name + ": " + e + (root == e ? "" : " ← " + root));
            System.out.println("PRG L3 FAIL " + name + ": " + e + (root == e ? "" : " ← " + root));
            if (System.getenv("EE_CHECK_TRACE") != null) e.printStackTrace(System.out);
        }
    }

    private static <T> void roundtrip(StreamCodec<ByteBuf, T> codec, T expected) {
        ByteBuf buffer = Unpooled.buffer();
        try {
            codec.encode(buffer, expected);
            T actual = codec.decode(buffer);
            if (!expected.equals(actual) || buffer.isReadable()) throw new AssertionError("передача: ожидалось " + expected + ", получено " + actual);
        } finally {
            buffer.release();
        }
    }

    private static String code(String... lines) { return String.join("\n", lines) + "\n"; }

    private static PcbCircuitDevice device() throws Exception { return PcbChecks.device(PcbChecks.tag(DRAWING, 2)); }

    private static PcbCpuDevice cpu(PcbCircuitDevice dev) { return new PcbCpuDevice(CPU, BlockPos.ZERO, null, dev); }

    /** Один тик платы без мира: память под питанием, затем бюджет CPU. */
    private static void ticks(PcbCircuitDevice dev, PcbCpuDevice cpu, boolean power, int count) {
        for (int n = 0; n < count; n++) {
            for (int i = 0; i < DRAWING.parts().size(); i++) {
                PcbMemory memory = dev.memory(i);
                if (memory != null) memory.update(power);
            }
            cpu.setPowered(power);
            cpu.tick(200);
        }
    }

    /** Счётчик в именованном ОЗУ: каждый шаг — вызов def, внутри него wait(4). Шаг = 5 тиков. */
    private static final String COUNTER = code(
            "def step():",
            "    ram1[0] = ram1[0] + 1",
            "    wait(4)",
            "    return ram1[0]",
            "while True:",
            "    x = step()");

    private static int count(PcbCircuitDevice dev) {
        for (int i = 0; i < DRAWING.parts().size(); i++) {
            if (DRAWING.parts().get(i).kind() == PcbCircuitDevice.Kind.L3_RAM) return dev.memoryWords(i)[0];
        }
        throw new AssertionError("в чертеже нет ОЗУ");
    }

    /** Сохранённое состояние платы (память и CPU) после двух тиков: машина внутри step(), в wait(4) осталось 3 тика. */
    private static CompoundTag afterTwoTicks(PcbCircuitDevice dev, PcbCpuDevice cpu, String source) throws ee.extras.pcb.lang.CompilerError {
        cpu.setProgram(dev.compileSource(source));
        ticks(dev, cpu, true, 2);
        CompoundTag tag = new CompoundTag();
        dev.write(tag);
        cpu.saveNbt(tag); // состояние проверяемого процессора — то же NBT, что пишет устройство
        return tag;
    }

    public static void main(String[] args) throws Exception {
        codecs();
        admission();
        endpoint();
        cpuState();
        System.out.println("PRG L3: " + passed + " passed, " + failures.size() + " failed");
        for (String failure : failures) System.out.println("PRG L3 FAILED " + failure);
        if (!failures.isEmpty()) throw new AssertionError("PRG L3: " + failures.size() + " failed");
        System.out.println("PRG L3 (packet codecs, admission, endpoint, CPU cycle): PASS");
    }

    private static void codecs() {
        ok("codec: five payloads roundtrip with Cyrillic and edge values", () -> {
            BlockPos pos = new BlockPos(-1234, 91, 98765);
            roundtrip(PcbProgramPackets.ProgramCode.CODEC, new PcbProgramPackets.ProgramCode(987654, pos.getX(), pos.getY(), pos.getZ(),
                    "ram1[5] = 1111\npin(\"P0\", ram1[5])\nhalt()\n"));
            check(new PcbProgramPackets.ProgramCode(1, pos.getX(), pos.getY(), pos.getZ(), "").pos().equals(pos), "позиция");
            roundtrip(PcbProgramPackets.WriteEeprom.CODEC, new PcbProgramPackets.WriteEeprom(-7, 1, 2, 3, "界"));
            roundtrip(PcbProgramPackets.CpuControl.CODEC, new PcbProgramPackets.CpuControl(42, 1, 2, 3, PcbProgramPackets.CPU_RESET));
            roundtrip(PcbProgramPackets.CompileResult.CODEC, new PcbProgramPackets.CompileResult(42, false, "Нет модуля ram на шине", 3));
            roundtrip(PcbProgramPackets.CompileResult.CODEC, new PcbProgramPackets.CompileResult(42, true, "", -1));
            roundtrip(PcbProgramPackets.CpuStatus.CODEC, new PcbProgramPackets.CpuStatus(-5, true, false, true, 1234, 200, 19,
                    "ОЗУ ram1 без питания", 7, "Недоступный регистр: x.value", 2));
            roundtrip(PcbProgramPackets.CpuStatus.CODEC, new PcbProgramPackets.CpuStatus(0, false, false, false, 0, 0, 0, "", -1, "", -1));
        });
        ok("brief: long messages are cut to the codec limit in UTF-8 bytes", () -> {
            check(PcbProgramPackets.brief(null).isEmpty() && PcbProgramPackets.brief("").isEmpty(), "пустые");
            check(PcbProgramPackets.brief("коротко").equals("коротко"), "короткое");
            for (String text : List.of("я".repeat(5000), "界".repeat(5000), "a".repeat(5000), "ab界я".repeat(900))) {
                String brief = PcbProgramPackets.brief(text);
                int bytes = brief.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                check(bytes <= PcbProgramPackets.TEXT_LIMIT && bytes > PcbProgramPackets.TEXT_LIMIT - 8 && brief.endsWith("…"),
                        "длина " + bytes + " из «" + text.charAt(0) + "»");
                ByteBuf buffer = Unpooled.buffer();
                ByteBufCodecs.stringUtf8(PcbProgramPackets.TEXT_LIMIT).encode(buffer, brief);
                check(ByteBufCodecs.stringUtf8(PcbProgramPackets.TEXT_LIMIT).decode(buffer).equals(brief), "переносится кодеком");
                buffer.release();
            }
        });
    }

    private static void admission() {
        ok("admission: a request must name the open menu's container and the same board", () -> {
            // Само меню без игры не создаётся (нужна загрузка реестров); проверяется сравнение допуска.
            BlockPos pos = new BlockPos(10, -60, 7);
            check(PcbProgramPackets.matches(7, pos, 7, pos), "свой запрос");
            check(!PcbProgramPackets.matches(7, pos, 8, pos), "чужой контейнер");
            check(!PcbProgramPackets.matches(7, pos, 7, pos.above()), "чужая плата");
            check(!PcbProgramPackets.matches(7, pos.above(), 7, pos), "другое меню");
            check(PcbProgramPackets.matches(7, pos, 7, pos.immutable()), "та же позиция другим объектом");
        });
    }

    private static void endpoint() throws Exception {
        ok("endpoint: board without CPU refuses control with a reason", () -> {
            var bare = new PcbCircuitDevice(null, BlockPos.ZERO, null, null);
            var refused = bare.cpuControl(PcbProgramPackets.CPU_START);
            check(!refused.ok() && refused.error().equals("На плате нет процессора") && refused.line() == -1, "управление: " + refused.error());
            var status = bare.cpuStatus(3);
            check(!status.running() && !status.errored() && status.error().equals("На плате нет процессора") && status.container() == 3, "статус");
        });
        ok("endpoint: compile errors carry a line; installing needs the board in the world", () -> {
            PcbCircuitDevice dev = device();
            check(dev.checkProgram("ram1[5] = 1111\nhalt()\n").ok(), "корректная программа");
            var implicit = dev.checkProgram("pin(\"P0\", ram[0])\nhalt()\n");
            check(!implicit.ok() && implicit.line() == 1 && implicit.error().contains("Нет модуля ram на шине"), "неявное ОЗУ: " + implicit.error());
            var register = dev.checkProgram("x = 0\nnvram1.busy = 1\n");
            check(!register.ok() && register.line() == 2 && register.error().contains("Недоступный регистр"), "регистр: " + register.error());
            var syntax = dev.checkProgram("if x >\n");
            check(!syntax.ok() && syntax.line() == 1, "синтаксис: " + syntax.error());
            var missing = dev.installProgram("ram1[5] = 1111\nhalt()\n");
            check(!missing.ok() && missing.line() == -1 && missing.error().contains("ПЗУ"), "без платы в мире: " + missing.error());
            var bad = dev.installProgram("ram[1] = 0\n");
            check(!bad.ok() && bad.line() == 1 && bad.error().contains("Нет модуля ram на шине"), "установка с ошибкой: " + bad.error());
        });
        ok("endpoint: CPU control switches the first CPU's run state", () -> {
            PcbCircuitDevice dev = device();
            var initial = dev.cpuStatus(5);
            check(initial.running() && !initial.halted() && !initial.errored() && initial.container() == 5, "исходно");
            check(dev.cpuControl(PcbProgramPackets.CPU_STOP).ok() && !dev.cpuStatus(5).running(), "стоп");
            check(dev.cpuControl(PcbProgramPackets.CPU_START).ok() && dev.cpuStatus(5).running(), "пуск");
            check(dev.cpuControl(PcbProgramPackets.CPU_RESET).ok() && dev.cpuStatus(5).pc() == 0, "сброс");
            var unknown = dev.cpuControl(9);
            check(!unknown.ok() && unknown.error().contains("Неизвестная команда процессора"), "неизвестная: " + unknown.error());
        });
    }

    private static void cpuState() throws Exception {
        ok("cpu state: save/load resumes inside a def call, not from the start", () -> {
            PcbCircuitDevice first = device();
            CompoundTag saved = afterTwoTicks(first, cpu(first), COUNTER);
            check(count(first) == 1, "после двух тиков: " + count(first));
            PcbCircuitDevice second = PcbChecks.device(saved); // та же плата: память и состояние CPU из NBT
            PcbCpuDevice resumed = cpu(second);
            resumed.loadNbt(saved, second.compileSource(COUNTER)); // NBT платы: метод сам берёт Cpu<модуль>
            check(resumed.running() && resumed.callDepth() == 1 && resumed.waitTicks() == 3 && resumed.variable("x") == 0,
                    "машина внутри вызова восстановлена: running=" + resumed.running() + ", depth=" + resumed.callDepth()
                            + ", wait=" + resumed.waitTicks() + ", x=" + resumed.variable("x"));
            check(count(second) == 1, "память платы восстановлена");
            ticks(second, resumed, true, 3); // остаток wait(4): ожидание тикает, машина не исполняет
            check(count(second) == 1 && resumed.variable("x") == 0, "ещё в wait: x=" + resumed.variable("x"));
            ticks(second, resumed, true, 1);
            check(resumed.variable("x") == 1 && count(second) == 2 && resumed.callDepth() == 1, "продолжила с сохранённой точки: x=" + resumed.variable("x"));
            // Контроль: та же программа без восстановления через 5 тиков даёт первый шаг.
            PcbCircuitDevice control = device();
            PcbCpuDevice fresh = cpu(control);
            fresh.setProgram(control.compileSource(COUNTER));
            ticks(control, fresh, true, 5);
            check(fresh.variable("x") == 0 && count(control) == 1, "свежий процессор был бы на первом шаге");
        });
        ok("cpu state: replaced program or old save without fingerprint starts fresh", () -> {
            PcbCircuitDevice first = device();
            CompoundTag saved = afterTwoTicks(first, cpu(first), COUNTER);
            PcbCircuitDevice second = device();
            String other = code("x = 100", "while True:", "    x = x + 1", "    wait(3)");
            check(PcbCpuDevice.fingerprint(first.compileSource(COUNTER)) == PcbCpuDevice.fingerprint(second.compileSource(COUNTER)), "тот же исходник — тот же отпечаток");
            check(PcbCpuDevice.fingerprint(first.compileSource(COUNTER)) != PcbCpuDevice.fingerprint(second.compileSource(other)), "другой исходник — другой отпечаток");
            PcbCpuDevice replaced = cpu(second);
            replaced.loadNbt(saved, second.compileSource(other));
            check(replaced.variable("x") == 0 && replaced.callDepth() == 0 && replaced.pc() == 0 && replaced.waitTicks() == 0, "новая программа с начала");
            ticks(second, replaced, true, 1);
            check(replaced.variable("x") == 101, "начала свою программу: " + replaced.variable("x"));
            CompoundTag old = saved.copy();
            old.getCompound("Cpu" + CPU).remove("Program");
            PcbCircuitDevice third = PcbChecks.device(old);
            PcbCpuDevice legacy = cpu(third);
            legacy.loadNbt(old, third.compileSource(COUNTER));
            check(legacy.callDepth() == 0 && legacy.waitTicks() == 0 && legacy.running(), "старое сохранение без отпечатка не продолжается");
            ticks(third, legacy, true, 5);
            // Память платы — не состояние процессора: счёт в ОЗУ сохранён (1), новый прогон делает первый шаг.
            check(legacy.variable("x") == 0 && count(third) == 2, "та же программа началась заново: x=" + legacy.variable("x") + ", счёт=" + count(third));
        });
        ok("cpu state: Stop is persisted and freezes the machine; Start continues", () -> {
            PcbCircuitDevice first = device();
            PcbCpuDevice cpu = cpu(first);
            CompoundTag saved = afterTwoTicks(first, cpu, COUNTER);
            cpu.stop();
            saved = new CompoundTag();
            first.write(saved);
            cpu.saveNbt(saved);
            check(saved.getCompound("Cpu" + CPU).contains("Running") && !cpu.running(), "остановлен");
            PcbCircuitDevice second = PcbChecks.device(saved);
            PcbCpuDevice stopped = cpu(second);
            stopped.loadNbt(saved, second.compileSource(COUNTER));
            check(!stopped.running() && stopped.callDepth() == 1, "стоп сохранён, стек на месте");
            ticks(second, stopped, true, 30); // стоп: ни один тик не расходуется, ожидание не тикает
            check(stopped.variable("x") == 0 && stopped.lastBudget() == 0 && stopped.waitTicks() == 3 && count(second) == 1,
                    "машина заморожена: x=" + stopped.variable("x") + ", бюджет=" + stopped.lastBudget() + ", wait=" + stopped.waitTicks() + ", счёт=" + count(second));
            stopped.start();
            ticks(second, stopped, true, 5);
            check(stopped.variable("x") == 1 && count(second) == 2 && stopped.callDepth() == 1,
                    "продолжила с той же точки: x=" + stopped.variable("x") + ", счёт=" + count(second));
        });
        ok("cpu state: old save without the run flag executes", () -> {
            PcbCircuitDevice first = device();
            PcbCpuDevice cpu = cpu(first);
            CompoundTag saved = afterTwoTicks(first, cpu, COUNTER);
            saved.getCompound("Cpu" + CPU).remove("Running");
            PcbCircuitDevice second = PcbChecks.device(saved);
            PcbCpuDevice legacy = cpu(second);
            legacy.loadNbt(saved, second.compileSource(COUNTER));
            check(legacy.running(), "старые сохранения исполнялись");
            ticks(second, legacy, true, 5);
            check(legacy.variable("x") == 1, "исполняется: x=" + legacy.variable("x"));
        });
        ok("cpu state: Start after halt or error restarts the program; Reset keeps the run flag", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = cpu(dev);
            cpu.setProgram(dev.compileSource(code("ram1[0] = ram1[0] + 1", "pin(\"P0\", ram1[0])", "halt()")));
            ticks(dev, cpu, true, 5);
            check(cpu.halted() && !cpu.errored() && cpu.pinOutput(0) == 1 && count(dev) == 1, "первый прогон");
            ticks(dev, cpu, true, 5);
            check(cpu.pinOutput(0) == 1 && count(dev) == 1, "после halt() машина стоит");
            cpu.start();
            check(cpu.running() && !cpu.halted() && cpu.pc() == 0, "пуск после остановки сбрасывает");
            ticks(dev, cpu, true, 5);
            check(cpu.halted() && count(dev) == 2 && cpu.pinOutput(0) == 2, "второй прогон с начала: " + cpu.pinOutput(0));
            cpu.reset();
            check(cpu.running() && cpu.pc() == 0 && !cpu.halted(), "сброс сохраняет разрешение");
            cpu.setProgram(dev.compileSource(code("pin(\"P0\", ram1[300])", "pin(\"P1\", 1)", "halt()")));
            ticks(dev, cpu, true, 5);
            check(cpu.errored() && cpu.errorLine() == 1 && cpu.pinOutput(1) == 0, "ошибка исполнения со строкой: " + cpu.errorMessage());
            ticks(dev, cpu, true, 5);
            check(cpu.errored(), "после ошибки машина стоит");
            cpu.start();
            check(cpu.running() && !cpu.errored() && cpu.pc() == 0, "пуск после ошибки сбрасывает");
            cpu.stop();
            cpu.reset();
            check(!cpu.running() && !cpu.errored(), "сброс остановленной машины не запускает её");
        });
        ok("cpu state: without power nothing is spent, outputs are zero, state is kept", () -> {
            PcbCircuitDevice dev = device();
            PcbCpuDevice cpu = cpu(dev);
            cpu.setProgram(dev.compileSource(code("pin(\"P0\", 77)", "x = 0", "while True:", "    x = x + 1", "    wait(2)")));
            ticks(dev, cpu, true, 3);
            int x = cpu.variable("x");
            check(x == 1 && cpu.pinOutput(0) == 77 && cpu.watts() >= 1, "под питанием: x=" + x + ", " + cpu.watts() + " Вт");
            ticks(dev, cpu, false, 20);
            check(cpu.variable("x") == x && cpu.pinOutput(0) == 0 && cpu.lastBudget() == 0 && cpu.watts() == 0, "без питания");
            ticks(dev, cpu, true, 2);
            check(cpu.variable("x") == x + 1 && cpu.pinOutput(0) == 77, "с питанием продолжилась: x=" + cpu.variable("x"));
        });
    }
}
