package ee.extras.pcb.vm;

import java.util.Map;

import ee.extras.pcb.lang.Bytecode;
import ee.extras.pcb.lang.Instruction;
import ee.extras.pcb.lang.LangLimits;
import ee.extras.pcb.lang.Opcode;

/**
 * Интерпретатор стекового байткода игрового языка L3.
 * Чистый Java: нет доступа к хосту/JVM/IO (нет reflection, File, Network,
 * System.exit, ClassLoader). Единственное взаимодействие — через HostApi.
 * <p>
 * int16 wrap на арифметике и при записи в переменные/массивы/регистры.
 * Стек вычислений — int[] с маркерами массивов/модулей (см. VmState).
 */
public final class Vm {
    private final VmState state;
    private Bytecode bytecode;
    private final HostApi host;

    public Vm(VmState state, Bytecode bytecode, HostApi host) {
        this.state = state;
        this.bytecode = bytecode;
        this.host = host;
    }

    /** Выполняет до budgetOps операций VM. Возвращает израсходовано операций. */
    public int tick(int budgetOps) {
        if (bytecode == null || state.halted || state.error != null) {
            return 0;
        }
        if (host != null && !host.powered()) {
            return 0; // без питания процессор стоит, не тратит бюджет
        }
        if (state.waitTicks > 0) {
            state.waitTicks--;
            return 0;
        }
        int spent = 0;
        while (spent < budgetOps) {
            if (state.halted || state.error != null || state.waitTicks > 0) {
                break;
            }
            if (state.pc < 0 || state.pc >= bytecode.size()) {
                setError("неверный адрес команды: pc=" + state.pc, state.pc);
                break;
            }
            Instruction instr = bytecode.get(state.pc);
            int cost = instr.opcode.cost;
            if (spent + cost > budgetOps) {
                break; // приостановиться, не исполнять
            }
            spent += cost;
            try {
                if (!execute(instr)) {
                    state.pc++; // нет перехода — идём к следующей команде
                }
            } catch (VmError e) {
                setError(e.getMessage(), e.line);
                break;
            } catch (IllegalArgumentException e) {
                // Хост отклоняет недоступный регистр/адрес: это ошибка программы, не краш тика мира.
                setError(e.getMessage(), instr.line);
                break;
            }
            if (state.halted || state.error != null || state.waitTicks > 0) {
                break;
            }
        }
        return spent;
    }

    /** Загрузка программы: сброс исполнения, массивы/переменные/возвратный стек не очищаются. */
    public void loadProgram(Bytecode program) {
        this.bytecode = program;
        state.pc = 0;
        state.stackSize = 0;
        state.returnSize = 0;
        state.waitTicks = 0;
        state.halted = false;
        state.error = null;
        state.errorLine = -1;
    }

    /** Сброс состояния без исполнения программы и без догоняющих тиков. */
    public void unload() {
        state.pc = 0;
        state.stackSize = 0;
        state.returnSize = 0;
        state.waitTicks = 0;
        state.halted = false;
        state.error = null;
        state.errorLine = -1;
    }

    public boolean halted() {
        return state.halted;
    }

    public boolean errored() {
        return state.error != null;
    }

    public String errorMessage() {
        return state.error;
    }

    public int pc() {
        return state.pc;
    }

    public int stackSize() {
        return state.stackSize;
    }

    public Map<String, Integer> variables() {
        return state.variables;
    }

    public Map<String, int[]> arrays() {
        return state.arrays;
    }

    /* ---------- исполнение одной инструкции ---------- */

    private boolean execute(Instruction instr) throws VmError {
        Opcode op = instr.opcode;
        int line = instr.line;
        boolean jumped = false;
        switch (op) {
            case CONST_INT:
                push(wrapInt16(NumberUtils.toInt(instr.operands.get(0))));
                break;
            case CONST_BOOL:
                push(NumberUtils.toInt(instr.operands.get(0)) != 0 ? 1 : 0);
                break;
            case CONST_STRING:
                push(NumberUtils.toInt(instr.operands.get(0)));
                break;
            case LOAD_VAR:
                loadVar((String) instr.operands.get(0), line);
                break;
            case STORE_VAR:
                storeVar((String) instr.operands.get(0), line);
                break;
            case LOAD_FIELD:
                loadField((String) instr.operands.get(0), line);
                break;
            case STORE_FIELD:
                storeField((String) instr.operands.get(0), line);
                break;
            case STORE_TEXT_FIELD:
                storeTextField((String) instr.operands.get(0), line);
                break;
            case LOAD_INDEX:
                loadIndex(line);
                break;
            case STORE_INDEX:
                storeIndex(line);
                break;
            case ADD:
                binop((a, b) -> a + b, line);
                break;
            case SUB:
                binop((a, b) -> a - b, line);
                break;
            case MUL:
                binop((a, b) -> a * b, line);
                break;
            case DIV:
                binopDiv(line);
                break;
            case MOD:
                binopMod(line);
                break;
            case NEG:
                unop((a) -> -a, line);
                break;
            case NOT:
                unop((a) -> (a == 0 ? 1 : 0), line);
                break;
            case TILDE:
                unop((a) -> ~a, line);
                break;
            case EQ:
                cmp((a, b) -> a == b, line);
                break;
            case NE:
                cmp((a, b) -> a != b, line);
                break;
            case LT:
                cmp((a, b) -> a < b, line);
                break;
            case LE:
                cmp((a, b) -> a <= b, line);
                break;
            case GT:
                cmp((a, b) -> a > b, line);
                break;
            case GE:
                cmp((a, b) -> a >= b, line);
                break;
            case AND:
                binop((a, b) -> a & b, line);
                break;
            case OR:
                binop((a, b) -> a | b, line);
                break;
            case XOR:
                binop((a, b) -> a ^ b, line);
                break;
            case JMP:
                jumped = jmp(operandInt(instr, 0), line);
                break;
            case JZ:
                jumped = jz(operandInt(instr, 0), line);
                break;
            case JNZ:
                jumped = jnz(operandInt(instr, 0), line);
                break;
            case GOSUB:
                jumped = gosub(operandInt(instr, 0), operandInt(instr, 1), line);
                break;
            case RETURN:
                jumped = ret(line);
                break;
            case CALL_FUNC:
                jumped = callFunc(instr, line);
                break;
            case RETURN_FUNC:
                jumped = retFunc(line);
                break;
            case BREAK, CONTINUE:
                jumped = jmp(operandInt(instr, 0), line);
                break;
            case CALL:
                call((String) instr.operands.get(0), operandInt(instr, 1), line);
                break;
            case HALT:
                state.halted = true;
                break;
            case NOP:
                break;
            default:
                throw new VmError("unknown marker", line);
        }
        return jumped;
    }

    /* ---------- стек ---------- */

    private void push(int v) throws VmError {
        if (state.stackSize >= state.stack.length) {
            throw new VmError("переполнение стека", -1);
        }
        state.stack[state.stackSize++] = v;
    }

    private int pop() throws VmError {
        if (state.stackSize == 0) {
            throw new VmError("подflow стека", -1);
        }
        return state.stack[--state.stackSize];
    }

    private int peek() throws VmError {
        if (state.stackSize == 0) {
            throw new VmError("подflow стека", -1);
        }
        return state.stack[state.stackSize - 1];
    }

    /* ---------- переменные / массивы / модули ---------- */

    private void loadVar(String name, int line) throws VmError {
        VmState.CallFrame frame = state.currentCallFrame();
        if (frame != null && frame.locals.containsKey(name)) {
            push(frame.locals.get(name));
            return;
        }
        if (state.arrays.containsKey(name)) {
            state.registerArray(name);
            push(state.ARRAY_MARKER_BIT | state.arrayIndexByName.get(name));
        } else if (state.modules.containsKey(name)) {
            state.registerModule(name);
            push(state.MODULE_MARKER_BIT | state.moduleIndexByName.get(name));
        } else {
            push(state.variables.getOrDefault(name, 0));
        }
    }

    private void storeVar(String name, int line) throws VmError {
        int value = pop();
        if (state.arrays.containsKey(name) || state.modules.containsKey(name)) {
            throw new VmError("нельзя присвоить массив/модуль: " + name, line);
        }
        VmState.CallFrame frame = state.currentCallFrame();
        if (frame != null) {
            frame.locals.put(name, wrapInt16(value));
        } else {
            state.variables.put(name, wrapInt16(value));
        }
    }

    private void loadField(String fieldName, int line) throws VmError {
        int obj = pop();
        if (state.isModuleMarker(obj)) {
            String module = state.moduleNameByIndex(state.moduleIndexOf(obj));
            if (module == null) {
                throw new VmError("неизвестный модуль", line);
            }
            push(host.readReg(module, fieldName, -1));
        } else {
            throw new VmError("поле не модуля", line);
        }
    }

    private void storeField(String fieldName, int line) throws VmError {
        int value = pop();
        int obj = pop();
        if (state.isModuleMarker(obj)) {
            String module = state.moduleNameByIndex(state.moduleIndexOf(obj));
            if (module == null) {
                throw new VmError("неизвестный модуль", line);
            }
            host.writeReg(module, fieldName, -1, wrapInt16(value));
        } else {
            throw new VmError("поле не модуля", line);
        }
    }

    private void storeTextField(String fieldName, int line) throws VmError {
        int stringIndex = pop();
        int obj = pop();
        if (state.isModuleMarker(obj)) {
            String module = state.moduleNameByIndex(state.moduleIndexOf(obj));
            if (module == null) {
                throw new VmError("неизвестный модуль", line);
            }
            String text = stringPoolArg(stringIndex, line);
            host.writeText(module, text);
        } else {
            throw new VmError("поле не модуля", line);
        }
    }

    private void loadIndex(int line) throws VmError {
        int index = pop();
        int array = pop();
        if (state.isArrayMarker(array)) {
            int ai = state.arrayIndexOf(array);
            String name = state.arrayNameByIndex(ai);
            int[] arr = name == null ? null : state.arrays.get(name);
            if (arr == null) {
                throw new VmError("неизвестный массив", line);
            }
            checkIndex(arr.length, index, line);
            push(wrapInt16(arr[index]));
        } else if (state.isModuleMarker(array)) {
            String name = state.moduleNameByIndex(state.moduleIndexOf(array));
            if (name == null) throw new VmError("неизвестный модуль", line);
            push(host.readReg(name, null, index));
        } else {
            throw new VmError("не массив", line);
        }
    }

    private void storeIndex(int line) throws VmError {
        int value = pop();
        int index = pop();
        int array = pop();
        if (state.isArrayMarker(array)) {
            int ai = state.arrayIndexOf(array);
            String name = state.arrayNameByIndex(ai);
            int[] arr = name == null ? null : state.arrays.get(name);
            if (arr == null) {
                throw new VmError("неизвестный массив", line);
            }
            checkIndex(arr.length, index, line);
            arr[index] = wrapInt16(value);
        } else if (state.isModuleMarker(array)) {
            String name = state.moduleNameByIndex(state.moduleIndexOf(array));
            if (name == null) throw new VmError("неизвестный модуль", line);
            host.writeReg(name, null, index, wrapInt16(value));
        } else {
            throw new VmError("не массив", line);
        }
    }

    /* ---------- арифметика / сравнение ---------- */

    private interface IntBinop {
        int apply(int a, int b);
    }

    private interface IntUnop {
        int apply(int a);
    }

    private interface IntCmp {
        boolean test(int a, int b);
    }

    private void binop(IntBinop f, int line) throws VmError {
        int b = pop();
        int a = pop();
        push(wrapInt16(f.apply(a, b)));
    }

    private void binopDiv(int line) throws VmError {
        int b = pop();
        int a = pop();
        if (b == 0) {
            throw new VmError("деление на ноль", line);
        }
        push(wrapInt16(a / b));
    }

    private void binopMod(int line) throws VmError {
        int b = pop();
        int a = pop();
        if (b == 0) {
            throw new VmError("деление на ноль", line);
        }
        push(wrapInt16(a % b));
    }

    private void unop(IntUnop f, int line) throws VmError {
        int a = pop();
        push(wrapInt16(f.apply(a)));
    }

    private void cmp(IntCmp f, int line) throws VmError {
        int b = pop();
        int a = pop();
        push(f.test(a, b) ? 1 : 0);
    }

    /* ---------- переходы ---------- */

    private boolean jmp(int offset, int line) {
        state.pc = offset;
        return true;
    }

    private boolean jz(int offset, int line) throws VmError {
        int v = pop();
        if (v == 0) {
            state.pc = offset;
            return true;
        }
        return false;
    }

    private boolean jnz(int offset, int line) throws VmError {
        int v = pop();
        if (v != 0) {
            state.pc = offset;
            return true;
        }
        return false;
    }

    private boolean gosub(int labelAddr, int retAddr, int line) throws VmError {
        if (state.returnSize >= state.returnStack.length) {
            throw new VmError("переполнен стек возвратов", line);
        }
        state.returnStack[state.returnSize++] = retAddr;
        state.pc = labelAddr;
        return true;
    }

    private boolean ret(int line) throws VmError {
        if (state.returnSize == 0) {
            throw new VmError("return без вызова", line);
        }
        state.pc = state.returnStack[--state.returnSize];
        return true;
    }

    /** Вызов функции def: создать кадр с параметрами и локальными переменными, перейти к телу. */
    private boolean callFunc(Instruction instr, int line) throws VmError {
        if (state.callStack.size() >= LangLimits.MAX_CALL_DEPTH) {
            throw new VmError("переполнен стек вызовов функций", line);
        }
        int argCount = operandInt(instr, 1);
        int retAddr = operandInt(instr, 2);
        int addr = operandInt(instr, 3);
        // Аргументы уже на стеке вычислений — снимаем их и кладём в локальные кадра под именами параметров.
        int[] args = new int[argCount];
        for (int i = argCount - 1; i >= 0; i--) {
            args[i] = pop();
        }
        VmState.CallFrame frame = new VmState.CallFrame();
        for (int i = 4; i < instr.operands.size(); i++) {
            String pname = (String) instr.operands.get(i);
            int pi = i - 4;
            frame.locals.put(pname, pi < argCount ? args[pi] : 0);
        }
        frame.retAddr = retAddr;
        state.callStack.add(frame);
        state.pc = addr;
        return true;
    }

    /** Возврат из функции def: удалить кадр, перейти к адресу возврата, результат остаётся на стеке. */
    private boolean retFunc(int line) throws VmError {
        if (state.callStack.isEmpty()) {
            throw new VmError("return без вызова функции", line);
        }
        int result = pop();
        VmState.CallFrame frame = state.callStack.remove(state.callStack.size() - 1);
        state.pc = frame.retAddr;
        push(result);
        return true;
    }

    /* ---------- встроенные функции ---------- */

    private void call(String name, int argCount, int line) throws VmError {
        int[] args = new int[argCount];
        for (int i = argCount - 1; i >= 0; i--) {
            args[i] = pop();
        }
        if (state.stackSize > 0 && state.isModuleMarker(peek())) {
            String moduleName = state.moduleNameByIndex(state.moduleIndexOf(peek()));
            pop();
            if (moduleName == null) {
                throw new VmError("неизвестный модуль", line);
            }
            if (!moduleName.startsWith("display")) {
                throw new VmError("неизвестный метод модуля " + moduleName + ": " + name, line);
            }
            callDisplay(moduleName, name, args, line);
            return;
        }
        switch (name) {
            case "wait" -> {
                if (argCount < 1) {
                    throw new VmError("wait требует аргумент", line);
                }
                state.waitTicks = Math.max(0, wrapInt16(args[0]));
            }
            case "halt" -> {
                state.halted = true;
            }
            case "pin" -> {
                if (argCount < 1) {
                    throw new VmError("pin требует аргумент", line);
                }
                if (argCount == 1) {
                    String str = stringPoolArg(args[0], line);
                    push(host.readPin(str));
                } else {
                    String str = stringPoolArg(args[0], line);
                    host.writePin(str, wrapInt16(args[1]));
                }
            }
            case "print" -> {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < argCount; i++) {
                    sb.append(stringOrNumber(args[i]));
                }
                host.onPrint(sb.toString());
            }
            default -> throw new VmError("неизвестная встроенная функция: " + name, line);
        }
    }

    private void callDisplay(String moduleName, String name, int[] args, int line) throws VmError {
        switch (name) {
            case "print" -> {
                if (args.length != 1) {
                    throw new VmError("display.print требует один аргумент", line);
                }
                host.writeReg(moduleName, "print", -1, wrapInt16(args[0]));
            }
            case "clear" -> {
                if (args.length != 0) {
                    throw new VmError("display.clear не принимает аргументы", line);
                }
                host.writeReg(moduleName, "clear", -1, 0);
            }
            case "cursor" -> {
                if (args.length != 2) {
                    throw new VmError("display.cursor требует строку и столбец", line);
                }
                host.writeReg(moduleName, "cursor", wrapInt16(args[1]), wrapInt16(args[0]));
            }
            default -> throw new VmError("неизвестный метод дисплея: " + name, line);
        }
    }

    private String stringPoolArg(int idx, int line) throws VmError {
        if (idx < 0 || idx >= bytecode.stringPool.size()) {
            throw new VmError("неверный индекс строки", line);
        }
        return bytecode.stringPool.get(idx);
    }

    private String stringOrNumber(int v) {
        if (v >= 0 && v < bytecode.stringPool.size()) {
            return bytecode.stringPool.get(v);
        }
        return String.valueOf(v);
    }

    /* ---------- вспомогательное ---------- */

    private static int operandInt(Instruction instr, int i) {
        Object o = instr.operands.get(i);
        if (o instanceof Number) {
            return ((Number) o).intValue();
        }
        return NumberUtils.toInt(String.valueOf(o));
    }

    private void setError(String message, int line) {
        state.error = message;
        state.errorLine = line;
    }

    private static int wrapInt16(int v) {
        v &= 0xFFFF;
        if (v >= 0x8000) {
            v -= 0x10000;
        }
        return v;
    }

    private void checkIndex(int size, int index, int line) throws VmError {
        if (index < 0 || index >= size) {
            throw new VmError("неверный адрес: индекс " + index + " вне [0," + size + ")", line);
        }
    }

    /** Утилита преобразования операнда в int. */
    private static final class NumberUtils {
        private NumberUtils() {
        }

        static int toInt(Object o) {
            if (o instanceof Number) {
                return ((Number) o).intValue();
            }
            return Integer.parseInt(String.valueOf(o));
        }
    }
}
