package ee.extras.pcb.vm;

import ee.extras.pcb.lang.Bytecode;
import ee.extras.pcb.lang.LangLimits;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Сериализация/десериализация состояния VM в NBT с валидацией.
 * Backend абстрагирует конкретный формат NBT (для теста — HashMap).
 */
public final class VmNbt {
    private VmNbt() {
    }

    /** Бэкенд NBT: набор соединений с поддержкой composed соединений. */
    public interface Backend {
        void putInt(String k, int v);

        int getInt(String k);

        void putString(String k, String v);

        String getString(String k);

        void putIntArray(String k, int[] v);

        int[] getIntArray(String k);

        Backend compound(String k);

        boolean contains(String k);

        Set<String> keys();

        void remove(String k);
    }

    /** Ошибка повреждённого NBT. */
    public static class InvalidNbt extends Exception {
        public InvalidNbt(String message) {
            super(message);
        }
    }

    private static final String PC = "pc";
    private static final String STACK = "stack";
    private static final String STACK_SIZE = "stackSize";
    private static final String VARIABLES = "variables";
    private static final String ARRAYS = "arrays";
    private static final String MODULES = "modules";
    /** Порядок модулей: индекс маркера на стеке должен пережить сохранение (ключи NBT не упорядочены). */
    private static final String MODULE_ORDER = "moduleOrder";
    private static final String RETURN_STACK = "returnStack";
    private static final String RETURN_SIZE = "returnSize";
    private static final String CALL_STACK = "callStack";
    private static final String CALL_STACK_SIZE = "callStackSize";
    private static final String RET_ADDR = "retAddr";
    private static final String LOCALS = "locals";
    private static final String WAIT_TICKS = "waitTicks";
    private static final String HALTED = "halted";
    private static final String ERROR = "error";
    private static final String ERROR_LINE = "errorLine";

    /** Сохранить состояние в backend. */
    public static void save(VmState s, Backend out) {
        out.putInt(PC, s.pc);
        out.putInt(STACK_SIZE, s.stackSize);
        if (s.stackSize > 0) {
            int[] copy = new int[s.stackSize];
            System.arraycopy(s.stack, 0, copy, 0, s.stackSize);
            out.putIntArray(STACK, copy);
        }
        Backend vars = out.compound(VARIABLES);
        for (Map.Entry<String, Integer> e : s.variables.entrySet()) {
            vars.putInt(e.getKey(), e.getValue());
        }
        Backend arrs = out.compound(ARRAYS);
        for (Map.Entry<String, int[]> e : s.arrays.entrySet()) {
            arrs.putIntArray(e.getKey(), e.getValue());
        }
        Backend mods = out.compound(MODULES);
        Backend order = out.compound(MODULE_ORDER);
        int index = 0;
        for (String name : s.modules.keySet()) {
            mods.putString(name, name);
            order.putString(Integer.toString(index++), name);
        }
        out.putInt(RETURN_SIZE, s.returnSize);
        if (s.returnSize > 0) {
            int[] copy = new int[s.returnSize];
            System.arraycopy(s.returnStack, 0, copy, 0, s.returnSize);
            out.putIntArray(RETURN_STACK, copy);
        }
        out.putInt(CALL_STACK_SIZE, s.callStack.size());
        Backend calls = out.compound(CALL_STACK);
        int ci = 0;
        for (VmState.CallFrame frame : s.callStack) {
            Backend f = calls.compound(Integer.toString(ci));
            f.putInt(RET_ADDR, frame.retAddr);
            Backend locs = f.compound(LOCALS);
            for (Map.Entry<String, Integer> e : frame.locals.entrySet()) {
                locs.putInt(e.getKey(), e.getValue());
            }
            ci++;
        }
        out.putInt(WAIT_TICKS, s.waitTicks);
        out.putInt(HALTED, s.halted ? 1 : 0);
        if (s.error != null) {
            out.putString(ERROR, s.error);
        }
        out.putInt(ERROR_LINE, s.errorLine);
    }

    /** Загрузить состояние из backend с валидацией. */
    public static void load(VmState s, Bytecode bytecode, Backend in) throws InvalidNbt {
        if (!in.contains(PC)) {
            throw new InvalidNbt("отсутствует поле pc");
        }
        int pc = in.getInt(PC);
        // pc == длина программы — допустимое состояние: программа дошла до конца и остановлена.
        if (pc < 0 || pc > bytecode.size()) {
            throw new InvalidNbt("неверный PC: " + pc + " (длина байткода " + bytecode.size() + ")");
        }
        s.pc = pc;

        if (!in.contains(STACK_SIZE)) {
            throw new InvalidNbt("отсутствует поле stackSize");
        }
        int stackSize = in.getInt(STACK_SIZE);
        if (stackSize < 0 || stackSize > s.stack.length) {
            throw new InvalidNbt("неверный stackSize: " + stackSize);
        }
        s.stackSize = stackSize;
        if (in.contains(STACK)) {
            int[] stack = in.getIntArray(STACK);
            if (stack.length < stackSize) {
                throw new InvalidNbt("массив stack короче stackSize");
            }
            System.arraycopy(stack, 0, s.stack, 0, stackSize);
        }

        s.variables.clear();
        if (in.contains(VARIABLES)) {
            Backend vars = in.compound(VARIABLES);
            for (String key : vars.keys()) {
                int v = vars.getInt(key);
                checkInt16(v, "переменная " + key);
                s.variables.put(key, v);
            }
        }

        s.arrays.clear();
        if (in.contains(ARRAYS)) {
            Backend arrs = in.compound(ARRAYS);
            for (String key : arrs.keys()) {
                s.arrays.put(key, arrs.getIntArray(key));
            }
        }

        s.modules.clear();
        if (in.contains(MODULE_ORDER)) {
            Backend order = in.compound(MODULE_ORDER);
            for (int i = 0; order.contains(Integer.toString(i)); i++) {
                String name = order.getString(Integer.toString(i));
                s.modules.put(name, name);
            }
        } else if (in.contains(MODULES)) {
            // Старое сохранение без порядка: имена те же, индексы маркеров восстановит устройство.
            Backend mods = in.compound(MODULES);
            for (String key : mods.keys()) {
                s.modules.put(key, key);
            }
        }

        if (!in.contains(RETURN_SIZE)) {
            throw new InvalidNbt("отсутствует поле returnSize");
        }
        int returnSize = in.getInt(RETURN_SIZE);
        if (returnSize < 0 || returnSize > 8) {
            throw new InvalidNbt("неверный returnSize: " + returnSize + " (макс. 8)");
        }
        s.returnSize = returnSize;
        if (in.contains(RETURN_STACK)) {
            int[] rs = in.getIntArray(RETURN_STACK);
            if (rs.length < returnSize) {
                throw new InvalidNbt("массив returnStack короче returnSize");
            }
            System.arraycopy(rs, 0, s.returnStack, 0, returnSize);
            for (int i = 0; i < returnSize; i++) {
                if (s.returnStack[i] < 0 || s.returnStack[i] > bytecode.size()) {
                    throw new InvalidNbt("адрес возврата вне программы: " + s.returnStack[i]);
                }
            }
        }

        if (!in.contains(CALL_STACK_SIZE)) {
            throw new InvalidNbt("отсутствует поле callStackSize");
        }
        int callSize = in.getInt(CALL_STACK_SIZE);
        if (callSize < 0 || callSize > LangLimits.MAX_CALL_DEPTH) {
            throw new InvalidNbt("неверный callStackSize: " + callSize + " (макс. " + LangLimits.MAX_CALL_DEPTH + ")");
        }
        s.callStack.clear();
        if (in.contains(CALL_STACK)) {
            Backend calls = in.compound(CALL_STACK);
            for (int i = 0; i < callSize; i++) {
                Backend f = calls.compound(Integer.toString(i));
                VmState.CallFrame frame = new VmState.CallFrame();
                frame.retAddr = f.getInt(RET_ADDR);
                if (frame.retAddr < 0 || frame.retAddr > bytecode.size()) {
                    throw new InvalidNbt("адрес возврата функции вне программы: " + frame.retAddr);
                }
                Backend locs = f.compound(LOCALS);
                for (String key : locs.keys()) {
                    int v = locs.getInt(key);
                    checkInt16(v, "локальная переменная " + key);
                    frame.locals.put(key, v);
                }
                s.callStack.add(frame);
            }
        }

        if (!in.contains(WAIT_TICKS)) {
            throw new InvalidNbt("отсутствует поле waitTicks");
        }
        int waitTicks = in.getInt(WAIT_TICKS);
        if (waitTicks < 0) {
            throw new InvalidNbt("неверный waitTicks: " + waitTicks);
        }
        s.waitTicks = waitTicks;

        s.halted = in.contains(HALTED) && in.getInt(HALTED) != 0;

        s.error = null;
        s.errorLine = -1;
        if (in.contains(ERROR)) {
            s.error = in.getString(ERROR);
            if (in.contains(ERROR_LINE)) {
                s.errorLine = in.getInt(ERROR_LINE);
            }
        }
    }

    private static void checkInt16(int v, String what) throws InvalidNbt {
        if (v < -32768 || v > 32767) {
            throw new InvalidNbt("значение вне int16: " + what + "=" + v);
        }
    }

    /** Простой backend на HashMap для тестов (не в репо — здесь для удобства компиляции пакета). */
    public static class MapBackend implements Backend {
        private final Map<String, Object> map = new HashMap<>();

        @Override
        public void putInt(String k, int v) {
            map.put(k, v);
        }

        @Override
        public int getInt(String k) {
            Object v = map.get(k);
            if (v == null) {
                throw new IllegalArgumentException("отсутствует ключ: " + k);
            }
            return ((Number) v).intValue();
        }

        @Override
        public void putString(String k, String v) {
            map.put(k, v);
        }

        @Override
        public String getString(String k) {
            Object v = map.get(k);
            return v == null ? null : String.valueOf(v);
        }

        @Override
        public void putIntArray(String k, int[] v) {
            map.put(k, v.clone());
        }

        @Override
        public int[] getIntArray(String k) {
            Object v = map.get(k);
            if (v == null) {
                return null;
            }
            return ((int[]) v).clone();
        }

        @Override
        public Backend compound(String k) {
            Object v = map.get(k);
            MapBackend c;
            if (v instanceof MapBackend) {
                c = (MapBackend) v;
            } else {
                c = new MapBackend();
                map.put(k, c);
            }
            return c;
        }

        @Override
        public boolean contains(String k) {
            return map.containsKey(k);
        }

        @Override
        public Set<String> keys() {
            return map.keySet();
        }

        @Override
        public void remove(String k) {
            map.remove(k);
        }
    }
}
