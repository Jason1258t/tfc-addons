package ee.extras.pcb;

import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.lang.Bytecode;
import ee.extras.pcb.lang.Compiler;
import ee.extras.pcb.lang.CompilerError;
import ee.extras.pcb.lang.ModuleContract;
import ee.extras.pcb.lang.Program;
import ee.extras.pcb.lang.Lexer;
import ee.extras.pcb.lang.Parser;
import ee.extras.pcb.vm.HostApi;
import ee.extras.pcb.vm.Vm;
import ee.extras.pcb.vm.VmState;
import ee.extras.pcb.vm.VmNbt;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ee.extras.pcb.lang.Token;

/** Устройство процессора L3: VM + HostApi над реальными узлами платы. Ассоциировано с частью L3_CPU. */
public final class PcbCpuDevice {
    private final int moduleIndex;
    private final BlockPos pos;
    private final Level level;
    private final PcbCircuitDevice device;
    private final VmState state = new VmState();
    private Vm vm;
    private final HostApiImpl host;
    private Bytecode program;
    private boolean eepromLoaded = false;
    private int lastBudget = 0;
    /** Значения выводов P0..P3 для публикации в конце тика (задержка 1 тик). */
    private final int[] pinValues = new int[4];
    private boolean powered;
    private boolean burnt;

    /** Минимальный контракт шины: модуль ram с read/write на индекс 0..255. */
    static final ModuleContract RAM_CONTRACT;
    static {
        ModuleContract.ModuleDef ram = new ModuleContract.ModuleDef("ram");
        ram.addRegister("[]", ModuleContract.Access.READ_WRITE, true);
        RAM_CONTRACT = new ModuleContract();
        RAM_CONTRACT.addModule(ram);
    }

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

    public void setProgram(Bytecode program) {
        this.program = program;
        if (program != null) {
            vm.loadProgram(program);
            state.modules.clear();
            state.arrays.clear();
            state.variables.clear();
            state.callStack.clear();
            state.rebuildIndexMaps();
            state.registerModule("ram");
            registerDisplayModules();
        }
        eepromLoaded = program != null;
    }

    public Bytecode program() {
        return program;
    }

    /** Реальные имена поддерживаемых регистров своей шины; старый дисплейный путь сохраняется отдельно. */
    void registerDisplayModules() {
        for (String name : device.cpuBus(moduleIndex).contract().moduleNames()) state.registerModule(name);
        for (PcbWiring.BusBinding binding : device.busBindings()) {
            if (binding.name().startsWith("display")) state.registerModule(binding.name());
        }
    }

    /** Загрузка программы из предмета ПЗУ: читает исходный код из компонента предмета и компилирует его. */
    public void loadEepromProgram(ItemStack stack, CompoundTag tag) {
        if (stack == null || stack.isEmpty()) {
            program = null;
            eepromLoaded = false;
            vm = new Vm(state, null, host);
            return;
        }
        String source = stack.get(PcbItems.EEPROM_SOURCE.get());
        if (source == null || source.isEmpty()) {
            program = null;
            eepromLoaded = false;
            vm = new Vm(state, null, host);
            return;
        }
        try {
            Lexer lexer = new Lexer(source);
            List<Token> tokens = lexer.tokenize();
            Parser parser = new Parser(tokens);
            Program parsed = parser.parse();
            Bytecode compiled = Compiler.compile(parsed, device.cpuBus(moduleIndex).contract());
            setProgram(compiled);
            eepromLoaded = true;
        } catch (CompilerError e) {
            // Ошибка компиляции программы в ПЗУ — программа не загружена.
            program = null;
            eepromLoaded = false;
            vm = new Vm(state, null, host);
        } catch (Exception e) {
            program = null;
            eepromLoaded = false;
            vm = new Vm(state, null, host);
        }
    }

    public boolean eepromLoaded() {
        return eepromLoaded;
    }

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

    /** Установить значение входа P0..P3 из цепи EE (вызывается до исполнения тика). */
    void setPinInput(int pin, int value) {
        if (pin >= 0 && pin < 4) {
            host.setPinInput(pin, value);
        }
    }

    /** Получить последнее опубликованное значение выхода P0..P3. */
    int pinOutput(int pin) {
        if (pin >= 0 && pin < 4) return pinValues[pin];
        return 0;
    }

    /** Сохранить состояние VM в NBT. */
    public void saveNbt(CompoundTag tag) {
        CompoundTag cpu = new CompoundTag();
        VmNbt.save(state, new NbtBackend(cpu));
        cpu.putBoolean("EepromLoaded", eepromLoaded);
        cpu.putInt("LastBudget", lastBudget);
        tag.put("Cpu" + moduleIndex, cpu);
    }

    /** Загрузить состояние VM из NBT. */
    public void loadNbt(CompoundTag tag, Bytecode bytecode) {
        CompoundTag cpu = tag.getCompound("Cpu" + moduleIndex);
        if (cpu == null || cpu.isEmpty()) return;
        eepromLoaded = cpu.getBoolean("EepromLoaded");
        lastBudget = cpu.getInt("LastBudget");
        // КРИТИЧНЫЙ БАГ #12: если program == null, VM всё равно должна быть создана,
        // иначе после перезагрузки мира процессор не оживёт, даже если программа позже
        // установится через setProgram. Состояние VM восстанавливается только если есть байткод.
        if (bytecode != null) {
            try {
                VmNbt.load(state, bytecode, new NbtBackend(cpu));
                vm = new Vm(state, bytecode, host);
                state.rebuildIndexMaps();
                registerDisplayModules();
            } catch (VmNbt.InvalidNbt ignored) {
                // Повреждённый NBT — начинаем с чистого состояния, но с программой.
                vm = new Vm(state, bytecode, host);
            }
        } else {
            // Программы нет — VM в состоянии "без программы", pc=0, стек пуст.
            vm = new Vm(state, null, host);
        }
    }

    /** Исполнить один тик VM с заданным бюджетом операций. Возвращает израсходовано операций. */
    public int tick(int budgetOps) {
        if (burnt || !powered || budgetOps <= 0) {
            lastBudget = 0;
            return 0;
        }
        if (program == null) {
            lastBudget = 0;
            return 0;
        }
        if (vm == null) vm = new Vm(state, program, host);
        int spent = vm.tick(budgetOps);
        lastBudget = spent;
        // Публиковать выходы P0..P3 после исполнения (задержка 1 тик — значения берутся из host).
        for (int p = 0; p < 4; p++) {
            pinValues[p] = host.getPinOutput(p);
        }
        return spent;
    }

    public int lastBudget() {
        return lastBudget;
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

    public int pc() {
        return vm != null ? vm.pc() : 0;
    }

    /** Запустить CPU (разрешить исполнение тиков). */
    public void start() {
        powered = true;
        if (vm == null) vm = new Vm(state, program, host);
    }

    /** Остановить CPU (запретить исполнение тиков до следующего start). */
    public void stop() {
        powered = false;
    }

    /** Сбросить CPU: pc=0, стек/переменные/ошибки очищены, программа остаётся. */
    public void reset() {
        if (vm != null) vm.unload();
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
        if (program != null) {
            state.registerModule("ram");
            registerDisplayModules();
        }
    }

    /** Чтение ячейки ОЗУ через шину L3 (вызывается из HostApiImpl). */
    int hostReadRam(String reg, int index) {
        if (device == null) return 0;
        return device.ramReadDirect(index);
    }

    /** Запись в ячейку ОЗУ через шину L3 (вызывается из HostApiImpl). */
    void hostWriteRam(String reg, int index, int value) {
        if (device == null) return;
        device.ramWriteDirect(index, value);
    }

    /* ---------- HostApiImpl ---------- */

    /** Реализация HostApi над реальными узлами платы и шинными регистрами. */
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
            switch (name) {
                case "P0": return pinInputs[0];
                case "P1": return pinInputs[1];
                case "P2": return pinInputs[2];
                case "P3": return pinInputs[3];
                default:
                    try {
                        int p = Integer.parseInt(name.substring(1));
                        if (p >= 0 && p < 4) return pinInputs[p];
                    } catch (Exception ignored) {}
                    return 0;
            }
        }

        @Override
        public void writePin(String name, int value) {
            if (name == null) return;
            switch (name) {
                case "P0": pinOutputs[0] = value; break;
                case "P1": pinOutputs[1] = value; break;
                case "P2": pinOutputs[2] = value; break;
                case "P3": pinOutputs[3] = value; break;
                default:
                    try {
                        int p = Integer.parseInt(name.substring(1));
                        if (p >= 0 && p < 4) pinOutputs[p] = value;
                    } catch (Exception ignored) {}
            }
        }

        @Override
        public int readReg(String module, String reg, int index) {
            if (module == null) throw new IllegalArgumentException("Нет имени модуля");
            if ("ram".equals(module)) {
                if (reg != null && !"[]".equals(reg) || index < 0 || index > 255) throw new IllegalArgumentException("Неверный адрес ОЗУ: " + index);
                return cpu.hostReadRam(reg, index);
            }
            if (cpu.device.cpuBus(cpu.moduleIndex).has(module)) return cpu.device.readCpuBusReg(cpu.moduleIndex,module,reg,index);
            if ("create".equals(module) && "value".equals(reg)) {
                return cpu.device.readBusReg(cpu.moduleIndex, module, reg, index);
            }
            return cpu.device.readCpuBusReg(cpu.moduleIndex,module,reg,index);
        }

        @Override
        public int writeReg(String module, String reg, int index, int value) {
            if (module == null) throw new IllegalArgumentException("Нет имени модуля");
            if ("ram".equals(module)) {
                if (reg != null && !"[]".equals(reg) || index < 0 || index > 255) throw new IllegalArgumentException("Неверный адрес ОЗУ: " + index);
                cpu.hostWriteRam(reg,index,value);
                return 0;
            }
            if (cpu.device.cpuBus(cpu.moduleIndex).has(module)) {
                cpu.device.writeCpuBusReg(cpu.moduleIndex,module,reg,index,value);
                return 0;
            }
            if ("create".equals(module) && "value".equals(reg)) {
                cpu.device.writeBusReg(module,reg,index,value);
                return 0;
            }
            if (reg != null && module.startsWith("display") && cpu.device.findDisplayModuleIndex(module) >= 0) {
                int display = cpu.device.findDisplayModuleIndex(module);
                if (display < 0) return 0;
                switch (reg) {
                    case "print" -> {
                        Bytecode program = cpu.program();
                        if (program == null) return 0;
                        String text = value >= 0 && value < program.stringPool.size()
                                ? program.stringPool.get(value) : Integer.toString(value);
                        cpu.device.setDisplayPrint(display, text);
                    }
                    case "clear" -> cpu.device.clearDisplay(display);
                    case "cursor" -> cpu.device.setDisplayCursor(display, value, index);
                    default -> { }
                }
                return 0;
            }
            cpu.device.writeCpuBusReg(cpu.moduleIndex,module,reg,index,value);
            return 0;
        }

        @Override
        public void writeText(String module, String text) {
            if (module == null || text == null) return;
            if ("create".equals(module)) {
                cpu.device.writeBusText(module, text);
            }
        }

        @Override
        public void onPrint(String text) {
            // Вывод на дисплей — редактор отдельной задачей (#580).
        }

        @Override
        public boolean powered() {
            return cpu.powered;
        }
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
