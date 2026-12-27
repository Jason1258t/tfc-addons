package ee.extras.pcb.lang;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Компилятор AST → стековый байткод игрового языка L3 (doc:59 §6.1, doc:93 §12).
 * Только компиляция: не интерпретирует, не знает о шине, VM и NBT.
 * <p>
 * Адреса меток — фактические индексы инструкций: метки верхнего уровня собираются при
 * генерации, переходы к ним патчатся после. Переход из тела {@code def} наружу запрещён:
 * кадр вызова нельзя покидать. Локальные имена функции — параметры и всё, чему тело
 * присваивает; чтение локальной до присваивания даёт 0.
 * <p>
 * Выражение всегда оставляет на стеке ровно одно значение; значение оператора-выражения
 * снимается ({@link Opcode#POP}), поэтому между операторами стек пуст. int16 wrap на арифметике;
 * {@code and}/{@code or} — короткие: возвращают решающий операнд.
 * Обращение к модулю ({@code name[...]}, {@code name.field}, {@code name.method(...)}) возможно
 * только для модуля из контракта этой шины — иначе ошибка «нет модуля» с номером строки.
 */
public final class Compiler {
    /** Префикс скрытых переменных цикла for; такое имя не записать в исходнике. */
    private static final String HIDDEN = "$for";
    private static final Set<String> PINS = Set.of("P0", "P1", "P2", "P3");

    private final Program program;
    private final ModuleContract contract;
    private final Bytecode out = new Bytecode();

    /** Метка верхнего уровня -> индекс первой инструкции после неё. */
    private final Map<String, Integer> labelAddrs = new HashMap<>();

    /** Переход, отправленный до того, как адрес метки стал известен. */
    private record LabelJump(int index, String label) {}
    private final List<LabelJump> labelJumps = new ArrayList<>();

    /** Открытый цикл: условие, шаг (для continue) и незапатченные переходы break/continue. */
    private static final class LoopCtx {
        int startAddr;
        int continueAddr;
        int endAddr = -1;
        final List<Integer> breakPatches = new ArrayList<>();
        final List<Integer> continuePatches = new ArrayList<>();

        LoopCtx(int startAddr, int continueAddr) {
            this.startAddr = startAddr;
            this.continueAddr = continueAddr;
        }
    }
    /** Циклы текущей функции; все циклы программы копятся отдельно для патчей после генерации. */
    private final Deque<LoopCtx> loops = new ArrayDeque<>();
    private final List<LoopCtx> allLoops = new ArrayList<>();

    /** Текущая компилируемая функция (null — верхний уровень программы). */
    private Def currentFunc;
    /** Имя функции -> адрес начала её тела. */
    private final Map<String, Integer> funcAddrs = new HashMap<>();
    /** Имя функции -> индексы CALL_FUNC, ждущие адреса тела. */
    private final Map<String, List<Integer>> callFuncPatches = new HashMap<>();

    /** Приблизительная глубина стека выражений (только для отчёта). */
    private int depth;
    private int maxDepth;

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
        // Основной код: метки верхнего уровня получают фактические адреса.
        for (Stmt stmt : program.statements) {
            if (!(stmt instanceof Def)) compileStmt(stmt);
        }
        // Тела функций def — после основного кода.
        for (Stmt stmt : program.statements) {
            if (stmt instanceof Def d) compileFuncBody(d);
        }
        patchLabels();
        for (LoopCtx ctx : allLoops) {
            for (int index : ctx.breakPatches) patch(index, Opcode.JMP, Math.max(ctx.endAddr, 0));
            for (int index : ctx.continuePatches) patch(index, Opcode.JMP, ctx.continueAddr);
        }
        patchCallFuncs();
        out.maxStackDepth = maxDepth;
        int size = Math.max(out.totalCost, out.instructions.size());
        if (size > LangLimits.MAX_PROGRAM_INSTRUCTIONS) {
            throw new CompilerError("Программа слишком большая (" + size + " > "
                    + LangLimits.MAX_PROGRAM_INSTRUCTIONS + " инструкций байткода)", program.line);
        }
    }

    /* ---------- генерация ---------- */

    private void emit(Opcode op, int line, Object... operands) {
        out.add(new Instruction(op, line, operands));
        track(op, operands);
    }

    private int emitPlaceholder(Opcode op, int line, Object... operands) {
        int index = out.instructions.size();
        out.add(new Instruction(op, line, operands));
        return index;
    }

    private void patch(int index, Opcode op, Object... operands) {
        Instruction instr = out.get(index);
        out.instructions.set(index, new Instruction(op, instr.line, operands));
    }

    /** Переход к метке: адрес подставляется после генерации, когда метка известна. */
    private void jump(Opcode op, int line, String label, int... trailing) throws CompilerError {
        Object[] operands = new Object[1 + trailing.length];
        operands[0] = -1;
        for (int i = 0; i < trailing.length; i++) operands[1 + i] = trailing[i];
        labelJumps.add(new LabelJump(emitPlaceholder(op, line, operands), label));
    }

    private void patchLabels() throws CompilerError {
        for (LabelJump jump : labelJumps) {
            Integer address = labelAddrs.get(jump.label());
            if (address == null) throw new CompilerError("Неизвестная метка: " + jump.label(), out.get(jump.index()).line);
            Instruction instr = out.get(jump.index());
            Object[] operands = instr.operands.toArray();
            operands[0] = address;
            out.instructions.set(jump.index(), new Instruction(instr.opcode, instr.line, operands));
        }
    }

    /** Пропатчить адреса тел функций во всех инструкциях вызова CALL_FUNC. */
    private void patchCallFuncs() throws CompilerError {
        for (Map.Entry<String, List<Integer>> e : callFuncPatches.entrySet()) {
            Integer address = funcAddrs.get(e.getKey());
            if (address == null) throw new CompilerError("Неизвестная функция: " + e.getKey(), program.line);
            for (int index : e.getValue()) {
                Instruction instr = out.get(index);
                // [имя, число аргументов, адрес возврата, адрес тела, параметры..., локальные...]
                Object[] operands = instr.operands.toArray();
                operands[3] = address;
                out.instructions.set(index, new Instruction(Opcode.CALL_FUNC, instr.line, operands));
            }
        }
    }

    /* ---------- операторы ---------- */

    private void compileStmt(Stmt stmt) throws CompilerError {
        depth = 0;
        if (stmt instanceof Label lbl) {
            if (labelAddrs.putIfAbsent(lbl.name, out.instructions.size()) != null) {
                throw new CompilerError("Повторяющаяся метка: " + lbl.name, stmt.line);
            }
            return;
        }
        if (stmt instanceof Def) return; // тело компилируется отдельно (compileFuncBody)
        if (stmt instanceof Goto g) {
            requireTopLevel(stmt, "goto");
            jump(Opcode.JMP, g.line, g.label);
            return;
        }
        if (stmt instanceof Gosub gs) {
            requireTopLevel(stmt, "gosub");
            jump(Opcode.GOSUB, gs.line, gs.label, out.instructions.size() + 1);
            return;
        }
        if (stmt instanceof Return r) {
            if (currentFunc != null) {
                if (r.value != null) compileExpr(r.value);
                else emit(Opcode.CONST_INT, r.line, 0);
                emit(Opcode.RETURN_FUNC, r.line);
            } else {
                if (r.value != null) throw new CompilerError("return со значением допустим только внутри функции", stmt.line);
                emit(Opcode.RETURN, r.line);
            }
            return;
        }
        if (stmt instanceof If iff) {
            compileIf(iff);
        } else if (stmt instanceof While w) {
            compileWhile(w);
        } else if (stmt instanceof For f) {
            compileFor(f);
        } else if (stmt instanceof Assign a) {
            compileAssign(a);
        } else if (stmt instanceof ExprStmt es) {
            // halt() как оператор — отдельная команда без значения на стеке.
            if (es.expr instanceof Call c && c.callee instanceof Primary p && p.kind == Primary.Kind.NAME
                    && p.name.equals("halt") && c.args.isEmpty() && !program.functions.containsKey("halt")) {
                emit(Opcode.HALT, es.line);
            } else {
                compileExpr(es.expr);
                emit(Opcode.POP, es.line);
            }
        } else if (stmt instanceof Break b) {
            LoopCtx loop = loops.peek();
            if (loop == null) throw new CompilerError("break вне цикла", b.line);
            loop.breakPatches.add(emitPlaceholder(Opcode.JMP, b.line, -1));
        } else if (stmt instanceof Continue c) {
            LoopCtx loop = loops.peek();
            if (loop == null) throw new CompilerError("continue вне цикла", c.line);
            loop.continuePatches.add(emitPlaceholder(Opcode.JMP, c.line, -1));
        } else if (stmt instanceof Pass) {
            emit(Opcode.NOP, stmt.line);
        } else {
            throw new CompilerError("Неизвестный оператор", stmt.line);
        }
    }

    private void requireTopLevel(Stmt stmt, String what) throws CompilerError {
        if (currentFunc != null) throw new CompilerError(what + " из функции недопустим: тело функции нельзя покидать", stmt.line);
    }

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

    /** Каждая выполненная ветка переходит за весь оператор; остальные условия не вычисляются. */
    private void compileIf(If iff) throws CompilerError {
        List<Integer> endJumps = new ArrayList<>();
        compileExpr(iff.condition);
        int skipThen = emitPlaceholder(Opcode.JZ, iff.condition.line, -1);
        for (Stmt s : iff.thenBranch) compileStmt(s);
        endJumps.add(emitPlaceholder(Opcode.JMP, iff.line, -1));
        patch(skipThen, Opcode.JZ, out.instructions.size());
        for (ElifBranch eb : iff.elifBranches) {
            compileExpr(eb.condition);
            int skipBody = emitPlaceholder(Opcode.JZ, eb.condition.line, -1);
            for (Stmt s : eb.body) compileStmt(s);
            endJumps.add(emitPlaceholder(Opcode.JMP, eb.condition.line, -1));
            patch(skipBody, Opcode.JZ, out.instructions.size());
        }
        for (Stmt s : iff.elseBranch) compileStmt(s);
        for (int index : endJumps) patch(index, Opcode.JMP, out.instructions.size());
    }

    private void compileWhile(While w) throws CompilerError {
        int start = out.instructions.size();
        LoopCtx ctx = new LoopCtx(start, start);
        loops.push(ctx);
        allLoops.add(ctx);
        compileExpr(w.condition);
        int exit = emitPlaceholder(Opcode.JZ, w.condition.line, -1);
        for (Stmt s : w.body) compileStmt(s);
        emit(Opcode.JMP, w.line, start);
        patch(exit, Opcode.JZ, out.instructions.size());
        ctx.endAddr = out.instructions.size();
        loops.pop();
    }

    /**
     * for v in range([start,] stop[, step]). Предел вычисляется один раз, шаг — целый литерал либо
     * выражение; служебные имена скрыты и различаются по уровню вложенности цикла. Предел
     * проверяется до тела по следующему кандидату, поэтому после цикла переменная держит
     * последнее пройденное значение (как в Python), а пустой цикл оставляет начальное.
     */
    private void compileFor(For f) throws CompilerError {
        if (f.rangeArgs.isEmpty() || f.rangeArgs.size() > 3) {
            throw new CompilerError("range принимает от 1 до 3 аргументов", f.line);
        }
        int nesting = loops.size();
        String limit = HIDDEN + nesting + "limit", step = HIDDEN + nesting + "step", next = HIDDEN + nesting + "next";
        boolean hasStart = f.rangeArgs.size() >= 2;
        compileExpr(hasStart ? f.rangeArgs.get(0) : Primary.intLiteral(0, f.line));
        emit(Opcode.STORE_VAR, f.line, f.variable);
        emit(Opcode.LOAD_VAR, f.line, f.variable);
        emit(Opcode.STORE_VAR, f.line, next);
        compileExpr(f.rangeArgs.get(hasStart ? 1 : 0));
        emit(Opcode.STORE_VAR, f.line, limit);
        Expr stepExpr = f.rangeArgs.size() == 3 ? f.rangeArgs.get(2) : null;
        Long literal = stepExpr == null ? 1L : null;
        if (stepExpr instanceof Primary p && p.kind == Primary.Kind.INT) {
            literal = wrapInt16(p.intValue);
            if (literal == 0) throw new CompilerError("Шаг range не может быть нулём", f.line);
        } else if (stepExpr != null) {
            compileExpr(stepExpr);
            emit(Opcode.STORE_VAR, f.line, step);
        }
        LoopCtx ctx = new LoopCtx(0, 0);
        loops.push(ctx);
        allLoops.add(ctx);
        emit(Opcode.JMP, f.line, -1);
        int checkJump = out.instructions.size() - 1;
        int body = out.instructions.size();
        for (Stmt s : f.body) compileStmt(s);
        ctx.continueAddr = out.instructions.size();
        // next = v + step
        emit(Opcode.LOAD_VAR, f.line, f.variable);
        if (literal != null) emit(Opcode.CONST_INT, f.line, (int) (long) literal);
        else emit(Opcode.LOAD_VAR, f.line, step);
        emit(Opcode.ADD, f.line);
        emit(Opcode.STORE_VAR, f.line, next);
        ctx.startAddr = out.instructions.size();
        patch(checkJump, Opcode.JMP, ctx.startAddr);
        if (literal != null) {
            // Постоянный шаг: выход при next >= stop (положительный) или next <= stop (отрицательный).
            emit(Opcode.LOAD_VAR, f.line, next);
            emit(Opcode.LOAD_VAR, f.line, limit);
            emit(literal > 0 ? Opcode.GE : Opcode.LE, f.line);
        } else {
            // Знак шага неизвестен до выполнения: проверяем его на каждой итерации.
            emit(Opcode.LOAD_VAR, f.line, step);
            emit(Opcode.CONST_INT, f.line, 0);
            emit(Opcode.LT, f.line);
            int positive = emitPlaceholder(Opcode.JZ, f.line, -1);
            emit(Opcode.LOAD_VAR, f.line, next);
            emit(Opcode.LOAD_VAR, f.line, limit);
            emit(Opcode.LE, f.line);
            int test = emitPlaceholder(Opcode.JMP, f.line, -1);
            patch(positive, Opcode.JZ, out.instructions.size());
            emit(Opcode.LOAD_VAR, f.line, next);
            emit(Opcode.LOAD_VAR, f.line, limit);
            emit(Opcode.GE, f.line);
            patch(test, Opcode.JMP, out.instructions.size());
        }
        int exit = emitPlaceholder(Opcode.JNZ, f.line, -1);
        emit(Opcode.LOAD_VAR, f.line, next);
        emit(Opcode.STORE_VAR, f.line, f.variable);
        emit(Opcode.JMP, f.line, body);
        patch(exit, Opcode.JNZ, out.instructions.size());
        ctx.endAddr = out.instructions.size();
        loops.pop();
    }

    private void compileAssign(Assign a) throws CompilerError {
        boolean compound = !a.op.equals("=");
        Opcode operation = switch (a.op) {
            case "=" -> null;
            case "+=" -> Opcode.ADD;
            case "-=" -> Opcode.SUB;
            case "*=" -> Opcode.MUL;
            case "//=" -> Opcode.DIV;
            case "%=" -> Opcode.MOD;
            default -> throw new CompilerError("Неизвестное присваивание: " + a.op, a.line);
        };
        if (a.target.index != null) {
            validateRegister(a.target.name, "[]", true, true, a.line);
            emit(Opcode.LOAD_VAR, a.line, a.target.name);
            compileExpr(a.target.index);
            if (compound) emit(Opcode.PEEK_INDEX, a.line);
            compileExpr(a.value);
            if (compound) emit(operation, a.line);
            emit(Opcode.STORE_INDEX, a.value.line);
        } else if (a.target.field != null) {
            validateRegister(a.target.name, a.target.field, false, true, a.line);
            emit(Opcode.LOAD_VAR, a.line, a.target.name);
            if (compound) {
                emit(Opcode.LOAD_VAR, a.line, a.target.name);
                emit(Opcode.LOAD_FIELD, a.line, a.target.field);
            }
            compileExpr(a.value);
            if (compound) {
                emit(operation, a.line);
                emit(Opcode.STORE_FIELD, a.value.line, a.target.field);
            } else if (a.value instanceof Primary p && p.kind == Primary.Kind.STRING) {
                emit(Opcode.STORE_TEXT_FIELD, a.value.line, a.target.field);
            } else {
                emit(Opcode.STORE_FIELD, a.value.line, a.target.field);
            }
        } else {
            if (contract != null && contract.hasModule(a.target.name)) {
                throw new CompilerError("Нельзя присвоить модуль шины: " + a.target.name, a.line);
            }
            if (compound) emit(Opcode.LOAD_VAR, a.line, a.target.name);
            compileExpr(a.value);
            if (compound) emit(operation, a.line);
            emit(Opcode.STORE_VAR, a.value.line, a.target.name);
        }
    }

    /* ---------- выражения ---------- */

    private void compileExpr(Expr e) throws CompilerError {
        if (e instanceof Primary p) compilePrimary(p);
        else if (e instanceof Binary b) compileBinary(b);
        else if (e instanceof Unary u) compileUnary(u);
        else if (e instanceof Call c) compileCall(c);
        else if (e instanceof Index ix) {
            if (ix.array instanceof Primary p && p.kind == Primary.Kind.NAME) validateRegister(p.name, "[]", true, false, ix.line);
            compileExpr(ix.array);
            compileExpr(ix.index);
            emit(Opcode.LOAD_INDEX, ix.line);
        } else if (e instanceof Field fld) {
            if (fld.object instanceof Primary p && p.kind == Primary.Kind.NAME) validateRegister(p.name, fld.name, false, false, fld.line);
            compileExpr(fld.object);
            emit(Opcode.LOAD_FIELD, fld.line, fld.name);
        } else {
            throw new CompilerError("Неизвестное выражение", e.line);
        }
    }

    private void compilePrimary(Primary p) throws CompilerError {
        switch (p.kind) {
            case INT -> emit(Opcode.CONST_INT, p.line, wrapInt16(p.intValue));
            case BOOL -> emit(Opcode.CONST_BOOL, p.line, p.boolValue ? 1 : 0);
            case STRING -> emit(Opcode.CONST_STRING, p.line, out.stringIndex(p.stringValue));
            case NAME -> emit(Opcode.LOAD_VAR, p.line, p.name);
        }
    }

    private void compileBinary(Binary b) throws CompilerError {
        if ("and".equals(b.op) || "or".equals(b.op)) {
            compileLogical(b);
            return;
        }
        compileExpr(b.left);
        compileExpr(b.right);
        Opcode code = switch (b.op) {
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
            default -> throw new CompilerError("Неизвестная операция: " + b.op, b.line);
        };
        emit(code, b.line);
    }

    /** Короткие and/or: правая часть не вычисляется, если левая уже решила результат. */
    private void compileLogical(Binary b) throws CompilerError {
        boolean and = "and".equals(b.op);
        compileExpr(b.left);
        int decide = emitPlaceholder(Opcode.JZ, b.line, -1);
        if (and) {
            compileExpr(b.right);
            int end = emitPlaceholder(Opcode.JMP, b.line, -1);
            patch(decide, Opcode.JZ, out.instructions.size());
            emit(Opcode.CONST_INT, b.line, 0);
            patch(end, Opcode.JMP, out.instructions.size());
        } else {
            emit(Opcode.CONST_INT, b.line, 1);
            int end = emitPlaceholder(Opcode.JMP, b.line, -1);
            patch(decide, Opcode.JZ, out.instructions.size());
            compileExpr(b.right);
            patch(end, Opcode.JMP, out.instructions.size());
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
            compileNamedCall(c, p.name);
        } else if (c.callee instanceof Field fld && fld.object instanceof Primary p && p.kind == Primary.Kind.NAME) {
            var module = module(p.name, c.line);
            if (module != null) {
                ModuleContract.Register reg = module.registers.get(fld.name);
                if (reg == null || reg.indexed || reg.access == ModuleContract.Access.READ) {
                    throw new CompilerError("Неизвестный метод модуля: " + p.name + "." + fld.name, c.line);
                }
            }
            compileExpr(fld.object);
            for (Expr a : c.args) compileExpr(a);
            // Строковый литерал имеет индекс в пуле, но число с тем же значением — число.
            if ("print".equals(fld.name) && c.args.size() == 1
                    && c.args.get(0) instanceof Primary arg && arg.kind == Primary.Kind.STRING) {
                emit(Opcode.CALL, c.line, fld.name, c.args.size(), true);
            } else {
                emit(Opcode.CALL, c.line, fld.name, c.args.size());
            }
        } else {
            throw new CompilerError("Недопустимый вызов", c.line);
        }
    }

    /** Вызов по имени: функция def либо встроенная wait/halt/pin/print. */
    private void compileNamedCall(Call c, String name) throws CompilerError {
        Def def = program.functions.get(name);
        if (def != null) {
            if (c.args.size() != def.params.size()) {
                throw new CompilerError("Неверное число аргументов функции " + name + ": " + c.args.size()
                        + ", ожидалось " + def.params.size(), c.line);
            }
            for (Expr a : c.args) compileExpr(a);
            Set<String> locals = localsOf(def);
            List<Object> operands = new ArrayList<>();
            operands.add(name);
            operands.add(c.args.size());
            operands.add(out.instructions.size() + 1);
            operands.add(-1); // адрес тела — патчится после генерации
            operands.addAll(def.params);
            for (String local : locals) if (!def.params.contains(local)) operands.add(local);
            callFuncPatches.computeIfAbsent(name, k -> new ArrayList<>()).add(emitPlaceholder(Opcode.CALL_FUNC, c.line, operands.toArray()));
            return;
        }
        switch (name) {
            case "wait" -> {
                arity(c, 1, "wait");
                compileArgs(c);
                emit(Opcode.CALL, c.line, "wait", 1);
            }
            case "halt" -> {
                arity(c, 0, "halt");
                emit(Opcode.CALL, c.line, "halt", 0);
            }
            case "pin" -> {
                if (c.args.size() < 1 || c.args.size() > 2) {
                    throw new CompilerError("pin принимает имя вывода и, при записи, значение", c.line);
                }
                if (!(c.args.get(0) instanceof Primary pin) || pin.kind != Primary.Kind.STRING) {
                    throw new CompilerError("Имя вывода pin — строковый литерал \"P0\" … \"P3\"", c.line);
                }
                if (!PINS.contains(pin.stringValue)) {
                    throw new CompilerError("Неизвестный вывод " + pin.stringValue + ": доступны P0 … P3", c.line);
                }
                compileArgs(c);
                emit(Opcode.CALL, c.line, "pin", c.args.size());
            }
            case "print" -> {
                compileArgs(c);
                emit(Opcode.CALL, c.line, "print", c.args.size());
            }
            case "range" -> throw new CompilerError("range допустим только в заголовке for", c.line);
            default -> throw new CompilerError("Неизвестная функция: " + name, c.line);
        }
    }

    private static void arity(Call c, int count, String name) throws CompilerError {
        if (c.args.size() != count) {
            throw new CompilerError(name + " принимает " + count + " аргумент" + (count == 1 ? "" : "а")
                    + ", получено " + c.args.size(), c.line);
        }
    }

    private void compileArgs(Call c) throws CompilerError {
        for (Expr a : c.args) compileExpr(a);
    }

    /** Локальные имена функции: параметры и всё, чему тело присваивает, включая скрытые переменные for. */
    private Set<String> localsOf(Def d) throws CompilerError {
        Set<String> locals = new LinkedHashSet<>(d.params);
        collectAssigned(d.body, 0, locals);
        long visible = locals.stream().filter(name -> !name.startsWith(HIDDEN)).count();
        if (visible > LangLimits.MAX_LOCALS_PER_FUNC) {
            throw new CompilerError("Слишком много параметров и локальных переменных в функции " + d.name
                    + " (" + visible + " > " + LangLimits.MAX_LOCALS_PER_FUNC + ")", d.line);
        }
        return locals;
    }

    private static void collectAssigned(List<Stmt> stmts, int nesting, Set<String> names) {
        for (Stmt s : stmts) {
            if (s instanceof Assign a) {
                if (a.target.index == null && a.target.field == null) names.add(a.target.name);
            } else if (s instanceof For f) {
                names.add(f.variable);
                names.add(HIDDEN + nesting + "limit");
                names.add(HIDDEN + nesting + "step");
                names.add(HIDDEN + nesting + "next");
                collectAssigned(f.body, nesting + 1, names);
            } else if (s instanceof While w) {
                collectAssigned(w.body, nesting + 1, names);
            } else if (s instanceof If i) {
                collectAssigned(i.thenBranch, nesting, names);
                for (ElifBranch eb : i.elifBranches) collectAssigned(eb.body, nesting, names);
                collectAssigned(i.elseBranch, nesting, names);
            }
        }
    }

    /** Модуль шины этого CPU; null только когда контракт неизвестен (компиляция без шины). */
    private ModuleContract.ModuleDef module(String name, int line) throws CompilerError {
        if (contract == null) return null;
        ModuleContract.ModuleDef def = contract.getModule(name);
        if (def == null) throw new CompilerError("Нет модуля " + name + " на шине", line);
        return def;
    }

    /** Обращение name.register проверяется по контракту шины: имя, регистр, индексность и право записи. */
    private void validateRegister(String name, String register, boolean indexed, boolean write, int line) throws CompilerError {
        ModuleContract.ModuleDef module = module(name, line);
        if (module == null) return;
        ModuleContract.Register reg = module.registers.get(register);
        if (reg == null || reg.indexed != indexed || (write ? reg.access == ModuleContract.Access.READ : reg.access == ModuleContract.Access.WRITE)) {
            throw new CompilerError("Недоступный регистр: " + name + "." + register, line);
        }
    }

    private long wrapInt16(long v) {
        v &= 0xFFFFL;
        if (v >= 0x8000L) v -= 0x10000L;
        return v;
    }

    /** Приблизительная глубина стека: между операторами стек пуст, поэтому отсчёт идёт от нуля. */
    private void track(Opcode op, Object... operands) {
        depth += switch (op) {
            case CONST_INT, CONST_BOOL, CONST_STRING, LOAD_VAR, PEEK_INDEX -> 1;
            case STORE_VAR, POP -> -1;
            case STORE_FIELD, STORE_TEXT_FIELD -> -2;
            case LOAD_INDEX -> -1;
            case STORE_INDEX -> -3;
            case JZ, JNZ -> -1;
            case CALL_FUNC -> -((Number) operands[1]).intValue();
            case CALL -> switch ((String) operands[0]) {
                case "pin" -> ((Number) operands[1]).intValue() == 2 ? -2 : 0;
                default -> -((Number) operands[1]).intValue();
            };
            case ADD, SUB, MUL, DIV, MOD, EQ, NE, LT, LE, GT, GE, AND, OR, XOR -> -1;
            default -> 0;
        };
        depth = Math.max(depth, 0);
        maxDepth = Math.max(maxDepth, depth);
    }
}
