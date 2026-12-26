package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * Компилятор AST → стековый байткод игрового языка L3 (doc:59 §6.1, doc:93 §12).
 * Не interprète, не VM, не шина, не NBT — только компиляция.
 * <p>
 * Каждая инструкция имеет цену ({@link Opcode#cost}); общая цена — занимаемый
 * объём ПЗУ. Максимальная глубина стека выражений фиксируется (карта строк и
 * стек вычислений ведутся параллельно). int16 wrap на арифметике.
 * AND/OR компилируются с short-circuit переходами. break/continue/goto/gosub
 * génерируют прямые переходы к меткам. Переходы из циклов при пустом стеке
 * выражений обрабатываются корректно.
 */
public final class Compiler {
    private final Program program;
    private final ModuleContract contract;
    private final Bytecode out = new Bytecode();

    /** Метка -> индекс инструкции в байткоде (заполняется в первом проходе). */
    private final Map<String, Integer> labelAddrs = new HashMap<>();
    /** Метки, к которым есть неразрешённые переходы (для проверки отсутствующих). */
    private final java.util.Set<String> referencedLabels = new java.util.HashSet<>();

    /** Стек меток циклов: для break/continue — адреса начала и конца цикла. */
    private final Deque<LoopCtx> loops = new LinkedList<>();

    /** Адрес возврата gosub для стека возвратов (очередь вложенных вызовов). */
    private final Deque<Integer> returnAddrs = new LinkedList<>();

    /** Текущая компилируемая функция def (null — верхний уровень программы). */
    private Def currentFunc = null;
    /** Имя функции -> адрес начала её тела в байткоде. */
    private final Map<String, Integer> funcAddrs = new HashMap<>();
    /** Имя функции -> индексы инструкций CALL_FUNC, требующих пропатчивания адреса тела. */
    private final Map<String, List<Integer>> callFuncPatches = new HashMap<>();

    /** Текущая максимальная глубина стека выражений. */
    private int curStackDepth = 0;
    /** Пиковая глубина стека. */
    private int maxStackDepth = 0;

    private static class LoopCtx {
        final int startAddr; // адрес начала тела цикла (для continue)
        int endAddr;         // адрес после цикла (для break) — заполняется патчем
        final List<Integer> breakPatches = new ArrayList<>();
        final List<Integer> continuePatches = new ArrayList<>();

        LoopCtx(int startAddr) {
            this.startAddr = startAddr;
            this.endAddr = -1;
        }
    }

    private Compiler(Program program, ModuleContract contract) {
        this.program = program;
        this.contract = contract;
    }

    /** Точка входа. Возвращает Bytecode или бросает CompilerError. */
    public static Bytecode compile(Program program, ModuleContract contract) throws CompilerError {
        Compiler c = new Compiler(program, contract);
        c.compile();
        return c.out;
    }

    private void compile() throws CompilerError {
        // Первый проход: расставить адреса меток (только верхний уровень;
        // меток внутри тел функций def не бывает).
        int pc = 0;
        for (Stmt stmt : program.statements) {
            if (stmt instanceof Label lbl) {
                if (labelAddrs.containsKey(lbl.name)) {
                    throw new CompilerError("Повторяющаяся метка: " + lbl.name, stmt.line);
                }
                labelAddrs.put(lbl.name, pc);
            }
            if (!(stmt instanceof Def)) {
                pc += estimateSize(stmt);
            }
        }
        // Второй проход: сгенерировать основной код (без тел функций def).
        for (Stmt stmt : program.statements) {
            if (stmt instanceof Def) continue;
            compileStmt(stmt);
        }
        // Третий проход: сгенерировать тела функций def (после основного кода).
        for (Stmt stmt : program.statements) {
            if (stmt instanceof Def d) compileFuncBody(d);
        }
        // Проверить, что все упомянутые метки определены.
        for (String name : referencedLabels) {
            if (!labelAddrs.containsKey(name)) {
                throw new CompilerError("Неизвестная метка: " + name, -1);
            }
        }
        // Пропатчить CALL_FUNC — адреса тел функций уже известны.
        patchCallFuncs();
        // Заплаты break/continue — конец цикла уже известен после генерации.
        patchLoops();
        out.maxStackDepth = maxStackDepth;
        if (out.totalCost > LangLimits.MAX_PROGRAM_INSTRUCTIONS) {
            throw new CompilerError(
                    "Программа слишком большая (" + out.totalCost + " > "
                            + LangLimits.MAX_PROGRAM_INSTRUCTIONS + " инструкций байткода)",
                    program.line);
        }
    }

    /** Пропатчить адреса тел функций во всех инструкциях вызова CALL_FUNC. */
    private void patchCallFuncs() throws CompilerError {
        for (Map.Entry<String, List<Integer>> e : callFuncPatches.entrySet()) {
            String name = e.getKey();
            Integer addr = funcAddrs.get(name);
            if (addr == null) {
                throw new CompilerError("Неизвестная функция: " + name, -1);
            }
            for (int idx : e.getValue()) {
                Instruction instr = out.get(idx);
                int argCount = (Integer) instr.operands.get(1);
                int retAddr = (Integer) instr.operands.get(2);
                List<Object> newOperands = new ArrayList<>();
                newOperands.add(name);
                newOperands.add(argCount);
                newOperands.add(retAddr);
                newOperands.add(addr);
                // Имена параметров шли с индекса 3 в исходной инструкции.
                for (int i = 3; i < instr.operands.size(); i++) {
                    newOperands.add(instr.operands.get(i));
                }
                patch(idx, Opcode.CALL_FUNC, newOperands.toArray());
            }
        }
    }

    /** Скомпилировать тело функции def и зарезервировать его адрес в байткоде. */
    private void compileFuncBody(Def d) throws CompilerError {
        Def saved = currentFunc;
        currentFunc = d;
        funcAddrs.put(d.name, out.instructions.size());
        for (Stmt s : d.body) compileStmt(s);
        // Неявный возврат 0, если функция не вернула значение явно.
        int lastLine = d.body.isEmpty() ? d.line : d.body.get(d.body.size() - 1).line;
        emit(Opcode.CONST_INT, lastLine, 0);
        emit(Opcode.RETURN_FUNC, lastLine);
        currentFunc = saved;
    }

    /* ---------- отладка ---------- */

    private void checkPcz() {
        // Заглушка для будущей отладки PC.
    }

    private void pushStack(int delta) {
        curStackDepth += delta;
        if (curStackDepth > maxStackDepth) maxStackDepth = curStackDepth;
    }

    private void emit(Opcode op, int line, Object... operands) {
        out.add(new Instruction(op, line, operands));
        int delta = op.stackDelta;
        curStackDepth += delta;
        if (curStackDepth > maxStackDepth) {
            maxStackDepth = curStackDepth;
        }
    }

    private int emitPlaceholder(Opcode op, int line, Object... operands) {
        int idx = out.instructions.size();
        out.add(new Instruction(op, line, operands));
        return idx;
    }

    private void patch(int idx, Opcode op, Object... operands) {
        Instruction instr = out.get(idx);
        // Пересоздаём инструкцию с новыми операндами (JMP/JZ/JNZ адрес).
        out.instructions.set(idx, new Instruction(op, instr.line, operands));
    }

    /* ---------- оценка размера ---------- */

    private static int estimateSize(Stmt stmt) {
        return Parser.estimateStmt(stmt);
    }

    /* ---------- операторы ---------- */

    private void compileStmt(Stmt stmt) throws CompilerError {
        if (stmt instanceof Label lbl) {
            return;
        }
        if (stmt instanceof Def d) {
            // Тело функции компилируется отдельно (compileFuncBody), здесь не генерируем код.
            return;
        }
        if (stmt instanceof Goto g) {
            referencedLabels.add(g.label);
            emit(Opcode.JMP, g.line, resolveLabel(g.label));
            return;
        }
        if (stmt instanceof Gosub gs) {
            referencedLabels.add(gs.label);
            int retAddr = out.instructions.size() + 1;
            emit(Opcode.GOSUB, gs.line, resolveLabel(gs.label), retAddr);
            returnAddrs.push(retAddr);
            return;
        }
        if (stmt instanceof Return r) {
            if (r.value != null) {
                compileExpr(r.value);
            }
            if (currentFunc != null) {
                // return из функции def — возврат из кадра вызова со значением на стеке.
                emit(Opcode.RETURN_FUNC, r.line);
            } else {
                // return из gosub — без значения, через стек возвратов.
                if (returnAddrs.isEmpty()) {
                    throw new CompilerError("return без вызова gosub", stmt.line);
                }
                emit(Opcode.RETURN, r.line);
                returnAddrs.pop();
            }
            return;
        }
        if (stmt instanceof If iff) {
            compileIf(iff);
            return;
        }
        if (stmt instanceof While w) {
            compileWhile(w);
            return;
        }
        if (stmt instanceof For f) {
            compileFor(f);
            return;
        }
        if (stmt instanceof Assign a) {
            compileAssign(a);
            return;
        }
        if (stmt instanceof ExprStmt es) {
            compileExpr(es.expr);
            emit(Opcode.NOP, es.line);
            return;
        }
        if (stmt instanceof Break b) {
            if (loops.isEmpty()) {
                throw new CompilerError("break вне цикла", b.line);
            }
            loops.peek().breakPatches.add(emitPlaceholder(Opcode.JMP, b.line));
            return;
        }
        if (stmt instanceof Continue c) {
            if (loops.isEmpty()) {
                throw new CompilerError("continue вне цикла", c.line);
            }
            loops.peek().continuePatches.add(emitPlaceholder(Opcode.JMP, c.line));
            return;
        }
        if (stmt instanceof Pass) {
            emit(Opcode.NOP, stmt.line);
            return;
        }
        throw new CompilerError("Неизвестный оператор", stmt.line);
    }

    private void compileIf(If iff) throws CompilerError {
        compileExpr(iff.condition);
        int jumpFalse = emitPlaceholder(Opcode.JZ, iff.condition.line);
        for (Stmt s : iff.thenBranch) compileStmt(s);
        int jumpEnd = -1;
        if (!iff.elifBranches.isEmpty() || !iff.elseBranch.isEmpty()) {
            jumpEnd = emitPlaceholder(Opcode.JMP, iff.line);
        }
        patch(jumpFalse, Opcode.JZ, out.instructions.size());
        for (int i = 0; i < iff.elifBranches.size(); i++) {
            ElifBranch eb = iff.elifBranches.get(i);
            compileExpr(eb.condition);
            int ejf = emitPlaceholder(Opcode.JZ, eb.condition.line);
            for (Stmt s : eb.body) compileStmt(s);
            int ej = -1;
            if (i + 1 < iff.elifBranches.size() || !iff.elseBranch.isEmpty()) {
                ej = emitPlaceholder(Opcode.JMP, iff.line);
            }
            patch(ejf, Opcode.JZ, out.instructions.size());
            if (ej >= 0) {
                patch(ej, Opcode.JMP, out.instructions.size());
            }
        }
        if (!iff.elseBranch.isEmpty()) {
            for (Stmt s : iff.elseBranch) compileStmt(s);
        }
        if (jumpEnd >= 0) {
            patch(jumpEnd, Opcode.JMP, out.instructions.size());
        }
    }

    private void compileWhile(While w) throws CompilerError {
        int start = out.instructions.size();
        LoopCtx ctx = new LoopCtx(start);
        loops.push(ctx);
        compileExpr(w.condition);
        int jumpFalse = emitPlaceholder(Opcode.JZ, w.condition.line);
        for (Stmt s : w.body) compileStmt(s);
        emit(Opcode.JMP, w.line, start);
        patch(jumpFalse, Opcode.JZ, out.instructions.size());
        ctx.endAddr = out.instructions.size();
        loops.pop();
    }

    private void compileFor(For f) throws CompilerError {
        int start = out.instructions.size();
        LoopCtx ctx = new LoopCtx(start);
        loops.push(ctx);
        Call rangeCall = new Call(Primary.name("range", f.line), f.line);
        rangeCall.args.addAll(f.rangeArgs);
        compileExpr(rangeCall);
        compileAssign(new Assign(new Target(f.variable, f.line), "=", rangeCall, f.line));
        for (Stmt s : f.body) compileStmt(s);
        emit(Opcode.JMP, f.line, start);
        ctx.endAddr = out.instructions.size();
        loops.pop();
    }

    private void compileAssign(Assign a) throws CompilerError {
        if (a.target.index != null) {
            validateRegister(a.target.name,"[]",true,true,a.line);
            // ram[expr] = value: стек должен быть [array, index, value].
            // Компилируем массив, индекс, затем значение, потом STORE_INDEX.
            bindName(a.target.name);
            emit(Opcode.LOAD_VAR, a.value.line, a.target.name);
            compileExpr(a.target.index);
            compileExpr(a.value);
            emit(Opcode.STORE_INDEX, a.value.line);
        } else if (a.target.field != null) {
            validateRegister(a.target.name,a.target.field,false,true,a.line);
            if (contract != null && contract.hasModule(a.target.name) && a.value instanceof Primary p && p.kind == Primary.Kind.STRING) {
                throw new CompilerError("Числовой регистр: " + a.target.name + "." + a.target.field,a.line);
            }
            // имя.поле = value: стек [объект, значение], потом STORE_FIELD.
            bindName(a.target.name);
            emit(Opcode.LOAD_VAR, a.value.line, a.target.name);
            compileExpr(a.value);
            if (a.value instanceof Primary p && p.kind == Primary.Kind.STRING) {
                emit(Opcode.STORE_TEXT_FIELD, a.value.line, a.target.field);
            } else {
                emit(Opcode.STORE_FIELD, a.value.line, a.target.field);
            }
        } else {
            // имя = value
            bindName(a.target.name);
            compileExpr(a.value);
            emit(Opcode.STORE_VAR, a.value.line, a.target.name);
        }
    }

    private void bindName(String name) {
    }

    /* ---------- выражения ---------- */

    private void compileExpr(Expr e) throws CompilerError {
        if (e instanceof Primary p) {
            compilePrimary(p);
            return;
        }
        if (e instanceof Binary b) {
            compileBinary(b);
            return;
        }
        if (e instanceof Unary u) {
            compileUnary(u);
            return;
        }
        if (e instanceof Call c) {
            compileCall(c);
            return;
        }
        if (e instanceof Index ix) {
            compileIndex(ix);
            return;
        }
        if (e instanceof Field fld) {
            compileField(fld);
            return;
        }
        throw new CompilerError("Неизвестное выражение", e.line);
    }

    private void compilePrimary(Primary p) throws CompilerError {
        switch (p.kind) {
            case INT -> {
                emit(Opcode.CONST_INT, p.line, wrapInt16(p.intValue));
            }
            case BOOL -> {
                emit(Opcode.CONST_BOOL, p.line, p.boolValue ? 1 : 0);
            }
            case STRING -> {
                emit(Opcode.CONST_STRING, p.line, out.stringIndex(p.stringValue));
            }
            case NAME -> {
                bindName(p.name);
                emit(Opcode.LOAD_VAR, p.line, p.name);
            }
        }
    }

    private void compileBinary(Binary b) throws CompilerError {
        String op = b.op;
        if ("and".equals(op) || "or".equals(op)) {
            compileLogical(b);
            return;
        }
        compileExpr(b.left);
        compileExpr(b.right);
        Opcode code = switch (op) {
            case "+" -> Opcode.ADD;
            case "-" -> Opcode.SUB;
            case "*" -> Opcode.MUL;
            case "//" -> Opcode.DIV;
            case "%" -> Opcode.MOD;
            case "==" -> Opcode.EQ;
            case "!=" -> Opcode.NE;
            case "<" -> Opcode.LT;
            case "<=" -> Opcode.LE;
            case ">" -> Opcode.GT;
            case ">=" -> Opcode.GE;
            case "&" -> Opcode.AND;
            case "|" -> Opcode.OR;
            case "^" -> Opcode.XOR;
            default -> throw new CompilerError("Неизвестная операция: " + op, b.line);
        };
        emit(code, b.line);
    }

    private void compileLogical(Binary b) throws CompilerError {
        compileExpr(b.left);
        if ("and".equals(b.op)) {
            int jumpFalse = emitPlaceholder(Opcode.JZ, b.line);
            compileExpr(b.right);
            int jumpEnd = emitPlaceholder(Opcode.JMP, b.line);
            patch(jumpFalse, Opcode.JZ, out.instructions.size());
            patch(jumpEnd, Opcode.JMP, out.instructions.size());
        } else {
            int jumpTrue = emitPlaceholder(Opcode.JNZ, b.line);
            compileExpr(b.right);
            int jumpEnd = emitPlaceholder(Opcode.JMP, b.line);
            patch(jumpTrue, Opcode.JNZ, out.instructions.size());
            patch(jumpEnd, Opcode.JMP, out.instructions.size());
        }
    }

    private void compileUnary(Unary u) throws CompilerError {
        compileExpr(u.operand);
        Opcode code = switch (u.op) {
            case "-" -> Opcode.NEG;
            case "not" -> Opcode.NOT;
            case "~" -> Opcode.TILDE;
            default -> throw new CompilerError("Неизвестная унарная операция: " + u.op, u.line);
        };
        emit(code, u.line);
    }

    private void compileCall(Call c) throws CompilerError {
        if (c.callee instanceof Primary p && p.kind == Primary.Kind.NAME) {
            String name = p.name;
            if (program.functions.containsKey(name)) {
                // Вызов пользовательской функции def: аргументы на стеке, CALL_FUNC создаёт кадр.
                bindName(name);
                for (Expr a : c.args) {
                    compileExpr(a);
                }
                int retAddr = out.instructions.size() + 1;
                List<Object> operands = new ArrayList<>();
                operands.add(name);
                operands.add(c.args.size());
                operands.add(retAddr);
                Def def = program.functions.get(name);
                for (String pname : def.params) operands.add(pname);
                int idx = emitPlaceholder(Opcode.CALL_FUNC, c.line, operands.toArray());
                callFuncPatches.computeIfAbsent(name, k -> new ArrayList<>()).add(idx);
                return;
            }
            bindName(name);
            for (Expr a : c.args) {
                compileExpr(a);
            }
            emit(Opcode.CALL, c.line, name, c.args.size());
        } else if (c.callee instanceof Field fld) {
            compileExpr(fld.object);
            for (Expr a : c.args) {
                compileExpr(a);
            }
            emit(Opcode.CALL, c.line, fld.name, c.args.size());
        } else {
            throw new CompilerError("Недопустимый вызов", c.line);
        }
    }

    private void compileIndex(Index ix) throws CompilerError {
        if (ix.array instanceof Primary p && p.kind == Primary.Kind.NAME) validateRegister(p.name,"[]",true,false,ix.line);
        compileExpr(ix.array);
        compileExpr(ix.index);
        emit(Opcode.LOAD_INDEX, ix.line);
    }

    private void compileField(Field fld) throws CompilerError {
        if (fld.object instanceof Primary p && p.kind == Primary.Kind.NAME) validateRegister(p.name,fld.name,false,false,fld.line);
        compileExpr(fld.object);
        emit(Opcode.LOAD_FIELD, fld.line, fld.name);
    }

    /** Проверяем реальные объявления шинных модулей, не меняя компиляцию обычных локальных переменных. */
    private void validateRegister(String module,String register,boolean indexed,boolean write,int line) throws CompilerError {
        if (contract == null || !contract.hasModule(module)) return; // незнакомые имена разрешаются/отклоняются VM, legacy сохраняется
        var def = contract.getModule(module).registers.get(register);
        if (def == null || def.indexed != indexed || (write ? def.access == ModuleContract.Access.READ : def.access == ModuleContract.Access.WRITE)) {
            throw new CompilerError("Недоступный регистр: " + module + "." + register,line);
        }
    }

    private long wrapInt16(long v) {
        v &= 0xFFFFL;
        if (v >= 0x8000L) v -= 0x10000L;
        return v;
    }

    private int resolveLabel(String name) throws CompilerError {
        Integer addr = labelAddrs.get(name);
        if (addr == null) {
            throw new CompilerError("Неизвестная метка: " + name, -1);
        }
        return addr;
    }

    private void patchLoops() {
        for (LoopCtx ctx : loops) {
            int end = ctx.endAddr >= 0 ? ctx.endAddr : out.instructions.size();
            for (int idx : ctx.breakPatches) {
                patch(idx, Opcode.JMP, end);
            }
            for (int idx : ctx.continuePatches) {
                patch(idx, Opcode.JMP, ctx.startAddr);
            }
        }
    }
}
