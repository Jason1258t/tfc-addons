package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Контракт шины L3 (doc:93 §3): имена модулей и их регистры с правами доступа.
 * Передаётся компилятору для связывания имён модулей при компиляции.
 * <p>
 * Пример: модуль "knob" с регистром "value" (read-only), модуль "strip" с
 * регистрами strip[0..4] (read/write), модуль "ram" с ram[addr] (read/write).
 */
public final class ModuleContract {
    public enum Access { READ, WRITE, READ_WRITE }

    /** Регистр модуля: имя + право доступа. */
    public static final class Register {
        public final String name;
        public final Access access;
        public final boolean indexed; // массив (ram[], strip[]) или скаляр (value)

        public Register(String name, Access access, boolean indexed) {
            this.name = name;
            this.access = access;
            this.indexed = indexed;
        }
    }

    /** Описание модуля на шине. */
    public static final class ModuleDef {
        public final String name;
        public final Map<String, Register> registers = new HashMap<>();

        public ModuleDef(String name) {
            this.name = name;
        }

        public void addRegister(String regName, Access access, boolean indexed) {
            registers.put(regName, new Register(regName, access, indexed));
        }
    }

    private final Map<String, ModuleDef> modules = new HashMap<>();
    private final List<String> moduleOrder = new ArrayList<>();

    public void addModule(ModuleDef def) {
        modules.put(def.name, def);
        moduleOrder.add(def.name);
    }

    public ModuleDef getModule(String name) {
        return modules.get(name);
    }

    public boolean hasModule(String name) {
        return modules.containsKey(name);
    }

    public List<String> moduleNames() {
        return new ArrayList<>(moduleOrder);
    }

    public int moduleCount() {
        return modules.size();
    }
}
