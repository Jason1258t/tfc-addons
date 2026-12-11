package ee.extras.pcb.vm;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Состояние виртуальной машины (сериализуемое).
 * <p>
 * Кодирование маркеров на стеке int[]:
 * <ul>
 *   <li>array marker = 0x80000000 | arrayIndex</li>
 *   <li>module marker = 0xC0000000 | moduleIndex</li>
 *   <li>обычные int16-значения — биты 31/30 не установлены, различимы</li>
 * </ul>
 */
public class VmState {
    /** Маркер массива (старшие биты 10). */
    public static final int ARRAY_MARKER_BIT = 0x80000000;
    /** Маркер модуля (старшие биты 11). */
    public static final int MODULE_MARKER_BIT = 0xC0000000;

    public int pc = 0;
    public int[] stack = new int[256];
    public int stackSize = 0;
    public final Map<String, Integer> variables = new LinkedHashMap<>();
    public final Map<String, int[]> arrays = new LinkedHashMap<>();
    public final Map<String, String> modules = new LinkedHashMap<>();
    /** Имя -> стабильный индекс массива (порядок регистрации). */
    public final Map<String, Integer> arrayIndexByName = new LinkedHashMap<>();
    /** Стабильный индекс массива -> имя. */
    public final Map<Integer, String> arrayNameByIndex = new LinkedHashMap<>();
    /** Имя -> стабильный индекс модуля (порядок регистрации). */
    public final Map<String, Integer> moduleIndexByName = new LinkedHashMap<>();
    /** Стабильный индекс модуля -> имя. */
    public final Map<Integer, String> moduleNameByIndex = new LinkedHashMap<>();
    public int[] returnStack = new int[8];
    public int returnSize = 0;
    /** Стек кадров вызовов функций def: локальные переменные + адрес возврата. */
    public final java.util.ArrayList<CallFrame> callStack = new java.util.ArrayList<>();
    /** Текущий кадр вызова (вершина стека) или null, если на верхнем уровне. */
    public CallFrame currentCallFrame() {
        return callStack.isEmpty() ? null : callStack.get(callStack.size() - 1);
    }
    public int waitTicks = 0;
    public boolean halted = false;
    public String error = null;
    public int errorLine = -1;

    /** Кадр вызова функции: локальные переменные + адрес возврата в вызывающем коде. */
    public static final class CallFrame {
        public final Map<String, Integer> locals = new LinkedHashMap<>();
        public int retAddr;
    }

    /** Регистрирует именованный массив, возвращает стабильный индекс массива.
     * Безопасен, если массив уже есть в карте (прямой put) — присвоит индекс, если ещё нет. */
    public int registerArray(String name) {
        if (!arrays.containsKey(name)) {
            arrays.put(name, new int[0]);
        }
        if (!arrayIndexByName.containsKey(name)) {
            int idx = arrayIndexByName.size();
            arrayIndexByName.put(name, idx);
            arrayNameByIndex.put(idx, name);
        }
        return arrayIndexByName.get(name);
    }

    /** Регистрирует модуль, возвращает стабильный индекс модуля.
     * Безопасен, если модуль уже есть в карте — присвоит индекс, если ещё нет. */
    public int registerModule(String name) {
        if (!modules.containsKey(name)) {
            modules.put(name, name);
        }
        if (!moduleIndexByName.containsKey(name)) {
            int idx = moduleIndexByName.size();
            moduleIndexByName.put(name, idx);
            moduleNameByIndex.put(idx, name);
        }
        return moduleIndexByName.get(name);
    }

    public boolean isArrayMarker(int v) {
        return (v & 0xE0000000) == ARRAY_MARKER_BIT;
    }

    public boolean isModuleMarker(int v) {
        return (v & 0xE0000000) == MODULE_MARKER_BIT;
    }

    public boolean isMarker(int v) {
        return (v & 0xC0000000) != 0;
    }

    public int arrayIndexOf(int marker) {
        return marker & 0x3FFFFFFF;
    }

    public int arrayIndexOf(String name) {
        Integer idx = arrayIndexByName.get(name);
        return idx == null ? -1 : idx;
    }

    public int moduleIndexOf(int marker) {
        return marker & 0x3FFFFFFF;
    }

    public int moduleIndexOf(String name) {
        Integer idx = moduleIndexByName.get(name);
        return idx == null ? -1 : idx;
    }

    /** Имя массива по стабильному индексу. */
    public String arrayNameByIndex(int index) {
        return arrayNameByIndex.get(index);
    }

    /** Имя модуля по стабильному индексу. */
    public String moduleNameByIndex(int index) {
        return moduleNameByIndex.get(index);
    }

    /** Перестроить обратные карты после загрузки из NBT (восстанавливает стабильные индексы). */
    public void rebuildIndexMaps() {
        arrayIndexByName.clear();
        arrayNameByIndex.clear();
        int ai = 0;
        for (String name : arrays.keySet()) {
            arrayIndexByName.put(name, ai);
            arrayNameByIndex.put(ai, name);
            ai++;
        }
        moduleIndexByName.clear();
        moduleNameByIndex.clear();
        int mi = 0;
        for (String name : modules.keySet()) {
            moduleIndexByName.put(name, mi);
            moduleNameByIndex.put(mi, name);
            mi++;
        }
    }
}
