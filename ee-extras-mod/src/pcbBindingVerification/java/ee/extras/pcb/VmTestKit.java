package ee.extras.pcb;

import ee.extras.pcb.lang.Bytecode;
import ee.extras.pcb.lang.Compiler;
import ee.extras.pcb.lang.CompilerError;
import ee.extras.pcb.lang.Lexer;
import ee.extras.pcb.lang.ModuleContract;
import ee.extras.pcb.lang.Parser;
import ee.extras.pcb.vm.HostApi;
import ee.extras.pcb.vm.Vm;
import ee.extras.pcb.vm.VmNbt;
import ee.extras.pcb.vm.VmState;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Изолированная машина для проверок VM без игрового мира: компиляция, host с пинами/регистрами, прогон по тикам. */
final class VmTestKit {
    private VmTestKit() {}

    /** Полностью пустое состояние (перед повторной загрузкой NBT). */
    static void clear(VmState state) {
        state.pc = 0; state.stackSize = 0; state.returnSize = 0; state.waitTicks = 0; state.halted = false;
        state.error = null; state.errorLine = -1;
        state.variables.clear(); state.arrays.clear(); state.modules.clear(); state.callStack.clear();
        state.rebuildIndexMaps();
    }

    /**
     * Описание модуля: name[].N — индексный регистр на N слов; name.reg[.ro] — скалярный регистр.
     * Несколько описаний с одним именем дополняют один модуль (несколько регистров или методов).
     */
    static ModuleContract contract(String... definitions) {
        var contract = new ModuleContract();
        for (String definition : definitions) {
            String[] parts = definition.split("\\.");
            boolean indexed = parts[0].endsWith("[]");
            String name = indexed ? parts[0].substring(0, parts[0].length() - 2) : parts[0];
            ModuleContract.ModuleDef module = contract.getModule(name);
            if (module == null) {
                module = new ModuleContract.ModuleDef(name);
                contract.addModule(module);
            }
            if (indexed) module.addRegister("[]", ModuleContract.Access.READ_WRITE, true);
            else module.addRegister(parts[1], definition.endsWith(".ro") ? ModuleContract.Access.READ : ModuleContract.Access.READ_WRITE, false);
        }
        return contract;
    }

    static List<String> names(ModuleContract contract) { return contract.moduleNames(); }

    /** Host без мира: пины P0..P3, скалярные регистры и индексные массивы модулей. */
    static final class Host implements HostApi {
        boolean powered = true;
        final int[] pins = new int[4];
        final Map<String, Integer> regs = new LinkedHashMap<>();
        final Map<String, int[]> arrays = new LinkedHashMap<>();
        /** Скалярные регистры контракта module.reg; значения появляются после первой записи. */
        final java.util.Set<String> known = new java.util.HashSet<>();

        @Override public int readPin(String name) {
            try { return pins[Integer.parseInt(name.substring(1))]; }
            catch (RuntimeException e) { return 0; }
        }

        @Override public void writePin(String name, int value) {
            try { pins[Integer.parseInt(name.substring(1))] = value; }
            catch (RuntimeException ignored) {}
        }

        @Override public int readReg(String module, String reg, int index) {
            if (reg == null) {
                int[] array = arrays.get(module);
                if (array == null) throw new IllegalArgumentException("Модуль недоступен на шине CPU: " + module);
                if (index < 0 || index >= array.length) throw new IllegalArgumentException("Неверный адрес регистра: " + module + "[" + index + "]");
                return array[index];
            }
            if (!known.contains(module + "." + reg)) throw new IllegalArgumentException("Модуль недоступен на шине CPU: " + module);
            return regs.getOrDefault(module + "." + reg, 0);
        }

        @Override public int writeReg(String module, String reg, int index, int value) {
            if (reg == null) {
                int[] array = arrays.get(module);
                if (array == null) throw new IllegalArgumentException("Модуль недоступен на шине CPU: " + module);
                if (index < 0 || index >= array.length) throw new IllegalArgumentException("Неверный адрес регистра: " + module + "[" + index + "]");
                array[index] = value;
                return 0;
            }
            if (!known.contains(module + "." + reg)) throw new IllegalArgumentException("Модуль недоступен на шине CPU: " + module);
            regs.put(module + "." + reg, value);
            return 0;
        }

        @Override public void writeText(String module, String text) {}

        @Override public void onPrint(String text) {}

        @Override public boolean powered() { return powered; }
    }

    /** Машина: состояние, host и VM; модули контракта зарегистрированы в состоянии. */
    static final class Machine {
        final VmState state = new VmState();
        final Host host = new Host();
        final Bytecode code;
        final Vm vm;
        final List<Integer> spent = new ArrayList<>();

        Machine(Bytecode code, ModuleContract contract) {
            this.code = code;
            for (String name : contract.moduleNames()) {
                state.registerModule(name);
                for (String register : contract.getModule(name).registers.keySet())
                    if (!register.equals("[]")) host.known.add(name + "." + register);
            }
            vm = new Vm(state, code, host);
        }

        /** Исполнить один тик с бюджетом; записывает израсходованные операции. */
        int tick(int budget) {
            int used = vm.tick(budget);
            spent.add(used);
            return used;
        }

        /** Исполнить до maxTicks тиков, пока программа не остановится (halt/ошибка). */
        int run(int budget, int maxTicks) {
            int ticks = 0;
            while (ticks < maxTicks && !vm.halted() && !vm.errored()) { tick(budget); ticks++; }
            return ticks;
        }

        int pin(int index) { return host.pins[index]; }
        int maxSpent() { return spent.stream().mapToInt(Integer::intValue).max().orElse(0); }
    }

    /** Отклонённая компиляция с номером строки; unchecked, чтобы fixtures оставались компактными. */
    static final class Rejected extends RuntimeException {
        final int line;
        Rejected(String message, int line) { super(message); this.line = line; }
    }

    /** Компиляция как в устройстве: ошибка лексера/парсера передаётся с её строкой. */
    static Bytecode compile(String source, ModuleContract contract) {
        try {
            var tokens = new Lexer(source).tokenize();
            return Compiler.compile(new Parser(tokens).parse(), contract);
        } catch (ee.extras.pcb.lang.LangError e) {
            throw new Rejected(e.getMessage(), e.line);
        } catch (CompilerError e) {
            throw new Rejected(e.getMessage(), e.line);
        }
    }

    /** Загрузка состояния; true — состояние непротиворечиво, false — NBT отклонён. */
    static boolean load(VmState state, Bytecode code, VmNbt.Backend backend) {
        clear(state);
        try {
            VmNbt.load(state, code, backend);
            state.rebuildIndexMaps(); // как устройство после загрузки
            return true;
        } catch (VmNbt.InvalidNbt e) {
            return false;
        }
    }

    /** Скомпилировать и собрать машину; массивы модулей контракта создаются по 256 слов, если не заданы. */
    static Machine machine(String source, ModuleContract contract, Map<String, int[]> arrays) {
        var machine = new Machine(compile(source, contract), contract);
        for (String name : contract.moduleNames()) {
            int[] array = arrays == null ? null : arrays.get(name);
            if (contract.getModule(name).registers.containsKey("[]")) machine.host.arrays.put(name, array != null ? array : new int[256]);
        }
        return machine;
    }

    /** Размер индексного регистра модуля по описанию name[].N (по умолчанию 256). */
    static int size(String definition) {
        String[] parts = definition.split("\\.");
        return parts.length > 1 ? Integer.parseInt(parts[1]) : 256;
    }
}
