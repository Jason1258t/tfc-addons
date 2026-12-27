package ee.extras.pcb;

import ee.extras.pcb.lang.Bytecode;
import ee.extras.pcb.lang.Compiler;
import ee.extras.pcb.lang.CompilerError;
import ee.extras.pcb.lang.Instruction;
import ee.extras.pcb.lang.LangError;
import ee.extras.pcb.lang.Lexer;
import ee.extras.pcb.lang.ModuleContract;
import ee.extras.pcb.lang.Parser;
import ee.extras.pcb.lang.Program;
import ee.extras.pcb.vm.HostApi;
import ee.extras.pcb.vm.Vm;
import ee.extras.pcb.vm.VmNbt;
import ee.extras.pcb.vm.VmState;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * Устройство процессора L3: VM + HostApi над реальными узлами платы. Одно на часть L3_CPU.
 * <p>
 * Цикл работы (doc:59 §6.1): за тик платы процессор исполняет не больше бюджета операций,
 * только когда есть питание платы, разрешение исполнения (Пуск/Стоп) и программа. Память
 * модулей читается и пишется только через именованную шину этого CPU; общих массивов нет.
 * <p>
 * Состояние машины (PC, стек, переменные, стеки возврата) сохраняется вместе с отпечатком
 * программы. После перезагрузки сервера или выгрузки чанка программа продолжается с той же
 * точки; если программа в ПЗУ заменена или отпечаток не совпадает — новая программа
 * начинается с начала. Потеря питания останавливает процессор и переводит выходы P0..P3 в 0.
 */
public final class PcbCpuDevice {
    private static final String RUNNING = "Running";
    private static final String PROGRAM = "Program";
    private static final String OUTPUTS = "Outputs";

    private final int moduleIndex;
    private final BlockPos pos;
    private final Level level;
    private final PcbCircuitDevice device;
    private final VmState state = new VmState();
    private Vm vm;
    private final HostApiImpl host;
    private Bytecode program;
    private boolean eepromLoaded = false;
    /** Последняя ошибка загрузки программы из ПЗУ: строка и сообщение, если программа не скомпилировалась. */
    private String loadError;
    private int loadErrorLine = -1;
    private int lastBudget = 0;
    /** Значения выводов P0..P3 для публикации в конце тика (задержка 1 тик). */
    private final int[] pinValues = new int[4];
    /** Питание платы по последнему тику. */
    private boolean powered;
    /** Разрешение исполнения (Пуск/Стоп); сохраняется вместе с состоянием. */
    private boolean running = true;
    private boolean burnt;

    public PcbCpuDevice(int moduleIndex, BlockPos pos, Level level, PcbCircuitDevice device) {
        this.moduleIndex = moduleIndex;
        this.pos = pos;
        this.level = level;
        this.device = device;
        this.host = new HostApiImpl(this);
        this.vm = new Vm(state, null, host);
    }

    public int moduleIndex() {
        return moduleIndex;
    }

    public boolean hasProgram() {
        return program != null;
    }

    /** Установить программу: состояние машины очищается, новая программа начинается с начала. */
    public void setProgram(Bytecode program) {
        this.program = program;
        clearState();
        // Новая программа сама выводит свои значения; чужие выходы не наследуются.
        java.util.Arrays.fill(pinValues, 0);
        java.util.Arrays.fill(host.pinOutputs, 0);
        lastBudget = 0;
        eepromLoaded = program != null;
        loadError = null;
        loadErrorLine = -1;
        if (program != null) refreshModules();
        vm = new Vm(state, program, host);
    }

    public Bytecode program() {
        return program;
    }

    /** Имена модулей шины этого CPU — единственные, к которым программа может обращаться. */
    void refreshModules() {
        // Регистрация идемпотентна: уже восстановленные из NBT имена сохраняют свои индексы маркеров.
        if (device != null) {
            for (String name : device.cpuBus(moduleIndex).contract().moduleNames()) state.registerModule(name);
        }
        state.rebuildIndexMaps();
    }

    private void clearState() {
        state.variables.clear();
        state.arrays.clear();
        state.modules.clear();
        state.callStack.clear();
        state.returnSize = 0;
        state.stackSize = 0;
        state.pc = 0;
        state.waitTicks = 0;
        state.halted = false;
        state.error = null;
        state.errorLine = -1;
        state.rebuildIndexMaps();
    }

    /** Загрузить программу из чипа ПЗУ: исходник компилируется под шину этого CPU. */
    public void loadEepromProgram(ItemStack stack, CompoundTag tag) {
        String source = stack == null ? null : stack.get(PcbItems.EEPROM_SOURCE.get());
        if (stack == null || stack.isEmpty() || source == null || source.isEmpty()) {
            program = null;
            eepromLoaded = false;
            loadError = null;
            loadErrorLine = -1;
            clearState();
            vm = new Vm(state, null, host);
            return;
        }
        try {
            Lexer lexer = new Lexer(source);
            Parser parser = new Parser(lexer.tokenize());
            Bytecode compiled = Compiler.compile(parser.parse(), device == null ? null : device.cpuBus(moduleIndex).contract());
            setProgram(compiled);
        } catch (CompilerError e) {
            unloadable(e.getMessage(), e.line);
        } catch (LangError e) {
            unloadable(e.getMessage(), e.line);
        }
    }

    /** Ошибка компиляции программы в ПЗУ — программа не загружена, ошибка доступна редактору. */
    private void unloadable(String message, int line) {
        program = null;
        eepromLoaded = false;
        loadError = message;
        loadErrorLine = line;
        clearState();
        vm = new Vm(state, null, host);
    }

    public boolean eepromLoaded() {
        return eepromLoaded;
    }

    /** Почему программа из ПЗУ не загрузилась; null, если загрузилась или ПЗУ пуст. */
    public String loadError() {
        return loadError;
    }

    public int loadErrorLine() {
        return loadErrorLine;
    }

    /** Питание платы на текущий тик (устанавливается схемой перед исполнением). */
    public void setPowered(boolean powered) {
        this.powered = powered;
    }

    public boolean powered() {
        return powered;
    }

    public void setBurnt(boolean burnt) {
        this.burnt = burnt;
    }

    public boolean burnt() {
        return burnt;
    }

    /** Получить последнее опубликованное значение выхода P0..P3. */
    public int pinOutput(int pin) {
        if (pin >= 0 && pin < 4) return pinValues[pin];
        return 0;
    }

    /** Исполнить один тик VM с заданным бюджетом операций. Возвращает израсходовано операций. */
    public int tick(int budgetOps) {
        if (burnt || !powered) {
            // Без питания процессор стоит; состояние и запасённые программой выходы сохраняются,
            // опубликованные значения — безопасный ноль до возврата питания.
            lastBudget = 0;
            java.util.Arrays.fill(pinValues, 0);
            return 0;
        }
        if (program == null || !running) {
            lastBudget = 0;
            return 0;
        }
        if (vm == null) vm = new Vm(state, program, host);
        int spent = vm.tick(budgetOps);
        lastBudget = spent;
        // Публикация выходов P0..P3 после исполнения (задержка 1 тик).
        for (int p = 0; p < 4; p++) {
            pinValues[p] = host.getPinOutput(p);
        }
        return spent;
    }

    /** Нагрузка процессора, Вт: 0 без питания или программы, иначе 1 Вт на операцию, минимум 1 Вт. */
    public int watts() {
        return !powered || burnt || program == null ? 0 : Math.max(1, lastBudget);
    }

    public int lastBudget() {
        return lastBudget;
    }

    public boolean running() {
        return running;
    }

    public boolean halted() {
        return vm != null && vm.halted();
    }

    public boolean errored() {
        return vm != null && vm.errored();
    }

    public String errorMessage() {
        return vm != null ? vm.errorMessage() : null;
    }

    public int errorLine() {
        return vm != null ? vm.errorLine() : -1;
    }

    public int pc() {
        return vm != null ? vm.pc() : 0;
    }

    public int callDepth() {
        return vm != null ? vm.callDepth() : 0;
    }

    public int returnDepth() {
        return vm != null ? vm.returnDepth() : 0;
    }

    public int stackSize() {
        return vm != null ? vm.stackSize() : 0;
    }

    public int waitTicks() {
        return state.waitTicks;
    }

    /** Значение переменной машины (несуществующая равна 0). */
    public int variable(String name) {
        Integer value = state.variables.get(name);
        return value == null ? 0 : value;
    }

    /** Запустить CPU: после halt()/ошибки машина сбрасывается, иначе исполнение продолжается. */
    public void start() {
        if (vm != null && (vm.halted() || vm.errored())) reset();
        running = true;
    }

    /** Остановить CPU до следующего start: состояние и выходы заморожены. */
    public void stop() {
        running = false;
    }

    /** Сбросить CPU: pc=0, стек/переменные/ошибки очищены, программа и разрешение исполнения остаются. */
    public void reset() {
        if (vm != null) vm.unload();
        clearState();
        if (program != null) refreshModules();
        java.util.Arrays.fill(pinValues, 0);
        java.util.Arrays.fill(host.pinOutputs, 0);
        lastBudget = 0;
    }

    /** Сохранить состояние VM в NBT вместе с отпечатком программы и разрешением исполнения. */
    public void saveNbt(CompoundTag tag) {
        CompoundTag cpu = new CompoundTag();
        VmNbt.save(state, new NbtBackend(cpu));
        cpu.putBoolean("EepromLoaded", eepromLoaded);
        cpu.putInt("LastBudget", lastBudget);
        cpu.putBoolean(RUNNING, running);
        cpu.putLong(PROGRAM, program == null ? 0 : fingerprint(program));
        cpu.putIntArray(OUTPUTS, host.pinOutputs);
        tag.put("Cpu" + moduleIndex, cpu);
    }

    /** Восстановить состояние VM из NBT — только для той же программы; иначе новая программа с начала. */
    public void loadNbt(CompoundTag tag, Bytecode bytecode) {
        CompoundTag cpu = tag.getCompound("Cpu" + moduleIndex);
        // Старые сохранения не содержали разрешения: процессор исполнялся при любом питании.
        running = !cpu.contains(RUNNING) || cpu.getBoolean(RUNNING);
        lastBudget = 0;
        java.util.Arrays.fill(pinValues, 0);
        java.util.Arrays.fill(host.pinOutputs, 0);
        if (bytecode == null) {
            // Программы нет — VM в состоянии "без программы", pc=0, стек пуст.
            program = null;
            eepromLoaded = false;
            clearState();
            vm = new Vm(state, null, host);
            return;
        }
        program = bytecode;
        eepromLoaded = true;
        clearState();
        // Продолжать можно только состояние той же программы; старый формат без отпечатка
        // относился к другой раскладке байткода и не переносится.
        if (!cpu.isEmpty() && cpu.contains(PROGRAM) && cpu.contains("pc") && cpu.getLong(PROGRAM) == fingerprint(bytecode)) {
            try {
                VmNbt.load(state, bytecode, new NbtBackend(cpu));
                state.rebuildIndexMaps();
                // Выходы — часть состояния: программа, ждущая в цикле, не должна их потерять.
                int[] outputs = cpu.getIntArray(OUTPUTS);
                System.arraycopy(outputs, 0, host.pinOutputs, 0, Math.min(outputs.length, host.pinOutputs.length));
                refreshModules();
                vm = new Vm(state, bytecode, host);
                return;
            } catch (VmNbt.InvalidNbt ignored) {
                // Повреждённый NBT — начинаем с чистого состояния, но с программой.
                clearState();
            }
        }
        refreshModules();
        vm = new Vm(state, bytecode, host);
    }

    /** Отпечаток программы: меняется при любом изменении исходника или раскладки байткода. */
    static long fingerprint(Bytecode code) {
        CRC32 crc = new CRC32();
        for (Instruction instr : code.instructions) {
            crc.update(instr.opcode.ordinal());
            crc.update(instr.line);
            for (Object operand : instr.operands) {
                crc.update(String.valueOf(operand).getBytes(StandardCharsets.UTF_8));
                crc.update(0);
            }
        }
        for (String string : code.stringPool) {
            crc.update(string.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
        }
        return crc.getValue();
    }

    /* ---------- HostApiImpl ---------- */

    /** Реализация HostApi над реальными узлами платы и шинными регистрами этого CPU. */
    public static final class HostApiImpl implements HostApi {
        private final PcbCpuDevice cpu;
        /** Последние прочитанные значения пинов P0..P3 из цепи EE. */
        private final int[] pinInputs = new int[4];
        /** Значения для публикации на выводах P0..P3 в конце тика. */
        private final int[] pinOutputs = new int[4];

        public HostApiImpl(PcbCpuDevice cpu) {
            this.cpu = cpu;
        }

        void setPinInput(int pin, int value) {
            if (pin >= 0 && pin < 4) pinInputs[pin] = value;
        }

        int getPinOutput(int pin) {
            if (pin >= 0 && pin < 4) return pinOutputs[pin];
            return 0;
        }

        @Override
        public int readPin(String name) {
            if (name == null) return 0;
            try {
                int pin = Integer.parseInt(name.substring(1));
                return pin >= 0 && pin < 4 ? pinInputs[pin] : 0;
            } catch (RuntimeException ignored) {
                return 0;
            }
        }

        @Override
        public void writePin(String name, int value) {
            if (name == null) return;
            try {
                int pin = Integer.parseInt(name.substring(1));
                if (pin >= 0 && pin < 4) pinOutputs[pin] = value;
            } catch (RuntimeException ignored) {}
        }

        @Override
        public int readReg(String module, String reg, int index) {
            if (module == null) throw new IllegalArgumentException("Нет имени модуля");
            if (cpu.onBus(module)) return cpu.device.readCpuBusReg(cpu.moduleIndex, module, reg, index);
            if ("create".equals(module) && "value".equals(reg)) {
                return cpu.device.readBusReg(cpu.moduleIndex, module, reg, index);
            }
            throw new IllegalArgumentException("Модуль недоступен на шине CPU: " + module);
        }

        @Override
        public int writeReg(String module, String reg, int index, int value) {
            if (module == null) throw new IllegalArgumentException("Нет имени модуля");
            if (cpu.onBus(module)) return cpu.device.writeCpuBusReg(cpu.moduleIndex, module, reg, index, value);
            if ("create".equals(module) && "value".equals(reg)) {
                cpu.device.writeBusReg(module, reg, index, value);
                return 0;
            }
            throw new IllegalArgumentException("Модуль недоступен на шине CPU: " + module);
        }

        @Override
        public void writeText(String module, String text) {
            if (module == null || text == null) return;
            if ("create".equals(module)) {
                cpu.device.writeBusText(module, text);
            }
        }

        @Override
        public void printDisplayText(String module, String text) {
            cpu.device.printCpuDisplayText(cpu.moduleIndex, module, text);
        }

        @Override
        public void onPrint(String text) {
            // Встроенный print() без дисплея ничего не выводит; текст на дисплей — display.print().
        }

        @Override
        public boolean powered() {
            return cpu.powered;
        }
    }

    /** Модуль есть в контракте шины этого CPU (именованная связная сеть CPU). */
    private boolean onBus(String module) {
        return device != null && device.cpuBus(moduleIndex).has(module);
    }

    /* ---------- NBT backend для CompoundTag ---------- */

    /** Адаптер CompoundTag к интерфейсу VmNbt.Backend. */
    private static final class NbtBackend implements VmNbt.Backend {
        private final CompoundTag root;

        NbtBackend(CompoundTag root) {
            this.root = root;
        }

        @Override
        public void putInt(String k, int v) {
            root.putInt(k, v);
        }

        @Override
        public int getInt(String k) {
            return root.getInt(k);
        }

        @Override
        public void putString(String k, String v) {
            root.putString(k, v);
        }

        @Override
        public String getString(String k) {
            return root.getString(k);
        }

        @Override
        public void putIntArray(String k, int[] v) {
            root.putIntArray(k, v);
        }

        @Override
        public int[] getIntArray(String k) {
            return root.getIntArray(k);
        }

        @Override
        public VmNbt.Backend compound(String k) {
            if (!root.contains(k)) root.put(k, new CompoundTag());
            return new NbtBackend(root.getCompound(k));
        }

        @Override
        public boolean contains(String k) {
            return root.contains(k);
        }

        @Override
        public Set<String> keys() {
            return root.getAllKeys();
        }

        @Override
        public void remove(String k) {
            root.remove(k);
        }
    }
}
