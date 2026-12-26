package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Контракт шины L3 (doc:93 §3, doc:59 §6.1): имена модулей одной шины CPU и их регистры с правами доступа.
 * Передаётся компилятору: обращение к имени, которого нет в контракте, — ошибка «нет модуля».
 * <p>
 * Пример: модуль "knob" с регистром "value" (read-only), модуль "strip" с
 * strip[0..4] (read/write), модуль "ram1" с ram1[0..255] (read/write).
 */
public final class ModuleContract {
    public enum Access { READ, WRITE, READ_WRITE }

    /** Регистр модуля: имя, право доступа и размер (для индексного — число слов). */
    public static final class Register {
        public final String name;
        public final Access access;
        public final boolean indexed; // массив (ram[], strip[]) или скаляр (value)
        /** Число элементов индексного регистра; 0 — скаляр или размер задаёт модуль. */
        public final int size;

        public Register(String name, Access access, boolean indexed, int size) {
            this.name = name;
            this.access = access;
            this.indexed = indexed;
            this.size = size;
        }

        public Register(String name, Access access, boolean indexed) {
            this(name, access, indexed, 0);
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

        /** Индексный регистр известного размера либо скаляр. */
        public void addRegister(String regName, Access access, boolean indexed, int size) {
            registers.put(regName, new Register(regName, access, indexed, size));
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
