package ee.extras.pcb.vm;

import ee.extras.pcb.lang.Bytecode;
import ee.extras.pcb.lang.Instruction;
import ee.extras.pcb.lang.LangLimits;
import ee.extras.pcb.lang.Opcode;

import java.util.Map;

/**
 * Интерпретатор стекового байткода игрового языка L3.
 * Чистый Java: нет доступа к хосту/JVM/IO (нет reflection, File, Network,
 * System.exit, ClassLoader). Единственное взаимодействие — через HostApi.
 * <p>
 * int16 wrap на арифметике и при записи в переменные/массивы/регистры.
 * Стек вычислений — int[] с маркерами модулей (см. VmState).
 * <p>
 * Остановка с ошибкой — только через {@link VmError}: любое исключение внутри тика
 * останавливает программу с номером строки и не покидает VM. Конец программы —
 * остановка без ошибки. За один тик исполняется не больше budgetOps операций,
 * инструкция не разрывается между тиками.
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
        int size = bytecode.size();
        while (spent < budgetOps) {
            if (state.halted || state.error != null || state.waitTicks > 0) {
                break;
            }
            if (state.pc >= size) {
                state.halted = true; // конец программы — остановка без ошибки
                break;
            }
            if (state.pc < 0) {
                setError("неверный адрес команды: pc=" + state.pc, -1);
                break;
            }
            Instruction instr = bytecode.get(state.pc);
            int cost = instr.opcode.cost;
            if (spent + cost > budgetOps) {
                break; // инструкция целиком переносится на следующий тик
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
            } catch (RuntimeException e) {
                setError("внутренняя ошибка VM: " + e, instr.line);
                break;
            }
        }
        return spent;
    }

    /** Загрузка программы: сброс исполнения, переменные/массивы/возвратный стек не очищаются. */
    public void loadProgram(Bytecode program) {
        this.bytecode = program;
        state.pc = 0;
        state.stackSize = 0;
        state.returnSize = 0;
        state.callStack.clear();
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
        state.callStack.clear();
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

    public int errorLine() {
        return state.errorLine;
    }

    public int pc() {
        return state.pc;
    }

    public int stackSize() {
        return state.stackSize;
    }

    public int callDepth() {
        return state.callStack.size();
    }

    public int returnDepth() {
        return state.returnSize;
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
            case CONST_INT -> push(wrapInt16(operandInt(instr, 0)), line);
            case CONST_BOOL -> push(operandInt(instr, 0) != 0 ? 1 : 0, line);
            case CONST_STRING -> push(operandInt(instr, 0), line);
            case LOAD_VAR -> loadVar((String) instr.operands.get(0), line);
            case STORE_VAR -> storeVar((String) instr.operands.get(0), line);
            case LOAD_FIELD -> loadField((String) instr.operands.get(0), line);
            case STORE_FIELD -> storeField((String) instr.operands.get(0), line);
            case STORE_TEXT_FIELD -> storeTextField((String) instr.operands.get(0), line);
            case LOAD_INDEX -> loadIndex(line, false);
            case PEEK_INDEX -> loadIndex(line, true);
            case STORE_INDEX -> storeIndex(line);
            case POP -> pop(line);
            case ADD -> binop((a, b) -> a + b, line);
            case SUB -> binop((a, b) -> a - b, line);
            case MUL -> binop((a, b) -> a * b, line);
            case DIV -> binopDiv(line);
            case MOD -> binopMod(line);
            case NEG -> unop(a -> -a, line);
            case NOT -> unop(a -> a == 0 ? 1 : 0, line);
            case TILDE -> unop(a -> ~a, line);
            case EQ -> cmp((a, b) -> a == b, line);
            case NE -> cmp((a, b) -> a != b, line);
            case LT -> cmp((a, b) -> a < b, line);
            case LE -> cmp((a, b) -> a <= b, line);
            case GT -> cmp((a, b) -> a > b, line);
            case GE -> cmp((a, b) -> a >= b, line);
            case AND -> binop((a, b) -> a & b, line);
            case OR -> binop((a, b) -> a | b, line);
            case XOR -> binop((a, b) -> a ^ b, line);
            case JMP -> jumped = jmp(operandInt(instr, 0), line);
            case JZ -> jumped = jz(operandInt(instr, 0), line);
            case JNZ -> jumped = jnz(operandInt(instr, 0), line);
            case GOSUB -> jumped = gosub(operandInt(instr, 0), operandInt(instr, 1), line);
            case RETURN -> jumped = ret(line);
            case CALL_FUNC -> jumped = callFunc(instr, line);
            case RETURN_FUNC -> jumped = retFunc(line);
            case BREAK, CONTINUE -> jumped = jmp(operandInt(instr, 0), line);
            case CALL -> call((String) instr.operands.get(0), operandInt(instr, 1), line,
                    instr.operands.size() > 2 && Boolean.TRUE.equals(instr.operands.get(2)));
            case HALT -> state.halted = true;
            case NOP -> { }
            default -> throw new VmError("неизвестная команда байткода: " + op, line);
        }
        return jumped;
    }

    /* ---------- стек ---------- */

    private void push(int value, int line) throws VmError {
        if (state.stackSize >= state.stack.length) {
            throw new VmError("переполнение стека вычислений", line);
        }
        state.stack[state.stackSize++] = value;
    }

    private int pop(int line) throws VmError {
        if (state.stackSize == 0) {
            throw new VmError("недостаточно значений на стеке вычислений", line);
        }
        return state.stack[--state.stackSize];
    }

    private int peek(int line) throws VmError {
        if (state.stackSize == 0) {
            throw new VmError("недостаточно значений на стеке вычислений", line);
        }
        return state.stack[state.stackSize - 1];
    }

    /* ---------- переменные / массивы / модули ---------- */

    private void loadVar(String name, int line) throws VmError {
        VmState.CallFrame frame = state.currentCallFrame();
        if (frame != null && frame.locals.containsKey(name)) {
            push(frame.locals.get(name), line);
            return;
        }
        if (state.modules.containsKey(name)) {
            push(state.MODULE_MARKER_BIT | state.moduleIndexByName.get(name), line);
        } else {
            push(state.variables.getOrDefault(name, 0), line);
        }
    }

    private void storeVar(String name, int line) throws VmError {
        int value = pop(line);
        if (state.modules.containsKey(name)) {
            throw new VmError("нельзя присвоить модуль шины: " + name, line);
        }
        VmState.CallFrame frame = state.currentCallFrame();
        if (frame != null && frame.locals.containsKey(name)) {
            frame.locals.put(name, wrapInt16(value));
        } else {
            state.variables.put(name, wrapInt16(value));
        }
    }

    private String module(int marker, int line) throws VmError {
        String module = state.moduleNameByIndex(state.moduleIndexOf(marker));
        if (module == null) {
            throw new VmError("неизвестный модуль", line);
        }
        return module;
    }

    private void loadField(String fieldName, int line) throws VmError {
        int obj = pop(line);
        if (!state.isModuleMarker(obj)) {
            throw new VmError("поле есть только у модуля шины", line);
        }
        push(host.readReg(module(obj, line), fieldName, -1), line);
    }

    private void storeField(String fieldName, int line) throws VmError {
        int value = pop(line);
        int obj = pop(line);
        if (!state.isModuleMarker(obj)) {
            throw new VmError("поле есть только у модуля шины", line);
        }
        stall(host.writeReg(module(obj, line), fieldName, -1, wrapInt16(value)));
    }

    private void storeTextField(String fieldName, int line) throws VmError {
        if (!"text".equals(fieldName)) {
            throw new VmError("Строка допустима только для поля text", line);
        }
        int stringIndex = pop(line);
        int obj = pop(line);
        if (!state.isModuleMarker(obj)) {
            throw new VmError("поле есть только у модуля шины", line);
        }
        host.writeText(module(obj, line), stringPoolArg(stringIndex, line));
    }

    /** Шина может удержать процессор (медленная запись памяти): остаток тика не исполняется. */
    private void stall(int ticks) {
        if (ticks > 0) state.waitTicks = Math.max(state.waitTicks, ticks);
    }

    private void loadIndex(int line, boolean keep) throws VmError {
        if (keep) {
            // Пара [модуль, индекс] остаётся под прочитанным значением: STORE_INDEX снимет её после операции.
            if (state.stackSize < 2) {
                throw new VmError("недостаточно значений на стеке вычислений", line);
            }
            push(readIndexed(state.stack[state.stackSize - 2], state.stack[state.stackSize - 1], line), line);
            return;
        }
        int index = pop(line);
        int array = pop(line);
        push(readIndexed(array, index, line), line);
    }

    private int readIndexed(int array, int index, int line) throws VmError {
        if (state.isModuleMarker(array)) {
            return wrapInt16(host.readReg(module(array, line), null, index));
        }
        throw new VmError("индексация есть только у модуля шины", line);
    }

    private void storeIndex(int line) throws VmError {
        int value = pop(line);
        int index = pop(line);
        int array = pop(line);
        if (!state.isModuleMarker(array)) {
            throw new VmError("индексация есть только у модуля шины", line);
        }
        stall(host.writeReg(module(array, line), null, index, wrapInt16(value)));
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
        int b = pop(line);
        int a = pop(line);
        push(wrapInt16(f.apply(a, b)), line);
    }

    private void binopDiv(int line) throws VmError {
        int b = pop(line);
        int a = pop(line);
        if (b == 0) {
            throw new VmError("деление на ноль", line);
        }
        push(wrapInt16(a / b), line);
    }

    private void binopMod(int line) throws VmError {
        int b = pop(line);
        int a = pop(line);
        if (b == 0) {
            throw new VmError("деление на ноль", line);
        }
        push(wrapInt16(a % b), line);
    }

    private void unop(IntUnop f, int line) throws VmError {
        push(wrapInt16(f.apply(pop(line))), line);
    }

    private void cmp(IntCmp f, int line) throws VmError {
        int b = pop(line);
        int a = pop(line);
        push(f.test(a, b) ? 1 : 0, line);
    }

    /* ---------- переходы ---------- */

    private boolean jmp(int address, int line) {
        state.pc = address;
        return true;
    }

    private boolean jz(int address, int line) throws VmError {
        if (pop(line) == 0) {
            state.pc = address;
            return true;
        }
        return false;
    }

    private boolean jnz(int address, int line) throws VmError {
        if (pop(line) != 0) {
            state.pc = address;
            return true;
        }
        return false;
    }

    private boolean gosub(int labelAddress, int returnAddress, int line) throws VmError {
        if (state.returnSize >= state.returnStack.length) {
            throw new VmError("переполнен стек возвратов", line);
        }
        state.returnStack[state.returnSize++] = returnAddress;
        state.pc = labelAddress;
        return true;
    }

    private boolean ret(int line) throws VmError {
        if (state.returnSize == 0) {
            throw new VmError("return без вызова gosub", line);
        }
        state.pc = state.returnStack[--state.returnSize];
        return true;
    }

    /** Вызов функции def: кадр объявляет параметры и локальные переменные (не присвоенные равны 0). */
    private boolean callFunc(Instruction instr, int line) throws VmError {
        if (state.callStack.size() >= LangLimits.MAX_CALL_DEPTH) {
            throw new VmError("переполнен стек вызовов функций", line);
        }
        int argCount = operandInt(instr, 1);
        int returnAddress = operandInt(instr, 2);
        int bodyAddress = operandInt(instr, 3);
        int[] args = new int[argCount];
        for (int i = argCount - 1; i >= 0; i--) {
            args[i] = pop(line);
        }
        VmState.CallFrame frame = new VmState.CallFrame();
        for (int i = 4; i < instr.operands.size(); i++) {
            String name = (String) instr.operands.get(i);
            int parameter = i - 4;
            frame.locals.put(name, parameter < argCount ? wrapInt16(args[parameter]) : 0);
        }
        frame.retAddr = returnAddress;
        state.callStack.add(frame);
        state.pc = bodyAddress;
        return true;
    }

    /** Возврат из функции def: кадр снимается, результат кладётся в вызывающий код. */
    private boolean retFunc(int line) throws VmError {
        if (state.callStack.isEmpty()) {
            throw new VmError("return без вызова функции", line);
        }
        int result = pop(line);
        VmState.CallFrame frame = state.callStack.remove(state.callStack.size() - 1);
        state.pc = frame.retAddr;
        push(result, line);
        return true;
    }

    /* ---------- встроенные функции ---------- */

    private void call(String name, int argCount, int line, boolean displayLiteral) throws VmError {
        int[] args = new int[argCount];
        for (int i = argCount - 1; i >= 0; i--) {
            args[i] = pop(line);
        }
        // Имя модуля на вершине стека — вызов метода модуля, в том числе без аргументов (display.clear()).
        if (state.stackSize > 0 && state.isModuleMarker(peek(line))) {
            String moduleName = module(pop(line), line);
            callModule(moduleName, name, args, line, displayLiteral);
            return;
        }
        switch (name) {
            case "wait" -> {
                if (argCount != 1) {
                    throw new VmError("wait принимает один аргумент", line);
                }
                state.waitTicks = Math.max(0, wrapInt16(args[0]));
                push(0, line);
            }
            case "halt" -> {
                if (argCount != 0) {
                    throw new VmError("halt не принимает аргументов", line);
                }
                state.halted = true;
                push(0, line);
            }
            case "pin" -> {
                if (argCount != 1 && argCount != 2) {
                    throw new VmError("pin принимает имя вывода и, при записи, значение", line);
                }
                String pin = stringPoolArg(args[0], line);
                if (argCount == 1) {
                    push(wrapInt16(host.readPin(pin)), line);
                } else {
                    host.writePin(pin, wrapInt16(args[1]));
                    push(0, line);
                }
            }
            case "print" -> {
                StringBuilder text = new StringBuilder();
                for (int arg : args) text.append(stringOrNumber(arg));
                host.onPrint(text.toString());
                push(0, line);
            }
            default -> throw new VmError("неизвестная встроенная функция: " + name, line);
        }
    }

    /** Метод модуля (display.print/clear/cursor): результат 0, шина может удержать процессор. */
    private void callModule(String moduleName, String name, int[] args, int line, boolean displayLiteral) throws VmError {
        switch (name) {
            case "print" -> {
                if (args.length != 1) {
                    throw new VmError("display.print требует один аргумент", line);
                }
                if (displayLiteral) host.printDisplayText(moduleName, stringPoolArg(args[0], line));
                else stall(host.writeReg(moduleName, "print", -1, wrapInt16(args[0])));
            }
            case "clear" -> {
                if (args.length != 0) {
                    throw new VmError("display.clear не принимает аргументов", line);
                }
                stall(host.writeReg(moduleName, "clear", -1, 0));
            }
            case "cursor" -> {
                if (args.length != 2) {
                    throw new VmError("display.cursor требует строку и столбец", line);
                }
                stall(host.writeReg(moduleName, "cursor", wrapInt16(args[1]), wrapInt16(args[0])));
            }
            default -> throw new VmError("неизвестный метод модуля: " + moduleName + "." + name, line);
        }
        push(0, line);
    }

    private String stringPoolArg(int index, int line) throws VmError {
        if (index < 0 || index >= bytecode.stringPool.size()) {
            throw new VmError("неверный индекс строки", line);
        }
        return bytecode.stringPool.get(index);
    }

    private String stringOrNumber(int value) {
        if (value >= 0 && value < bytecode.stringPool.size()) {
            return bytecode.stringPool.get(value);
        }
        return String.valueOf(value);
    }

    /* ---------- вспомогательное ---------- */

    private static int operandInt(Instruction instr, int i) {
        Object o = instr.operands.get(i);
        if (o instanceof Number) {
            return ((Number) o).intValue();
        }
        return Integer.parseInt(String.valueOf(o));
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
}
