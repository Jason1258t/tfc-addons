package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Рекурсивный спуск парсер игрового Python-подобного языка (doc:59 §6.1).
 * Строит ограниченное AST с исходными строками. Не interprète, не шина, не NBT.
 */
public final class Parser {
    private final List<Token> tokens;
    private Program program; // заполняется в parse()
    private int pos = 0;
    private int blockDepth = 0;
    private boolean inLabelContext = true; // верхний уровень — можно label
    private final Set<String> labels = new HashSet<>();

    public Parser(List<Token> tokens) {
        this.tokens = tokens;
    }

    public Program parse() throws LangError {
        this.program = new Program(current().line);
        Program program = this.program;
        while (!check(TokenType.EOF)) {
            if (check(TokenType.NEWLINE)) {
                advance();
                continue;
            }
            program.statements.add(statement());
        }
        consume(TokenType.EOF);
        validate(program);
        return program;
    }

    private void validate(Program program) throws LangError {
        int size = estimateSize(program);
        if (size > LangLimits.MAX_PROGRAM_INSTRUCTIONS) {
            throw new LangError(
                    "Программа слишком большая (" + size + " > "
                            + LangLimits.MAX_PROGRAM_INSTRUCTIONS + " инструкций)", program.line);
        }
        for (Stmt stmt : program.statements) {
            validateStmt(stmt);
        }
        checkNoRecursion(program);
    }

    /** Проверка графа вызовов функций: прямая и косвенная рекурсия отвергаются. */
    private void checkNoRecursion(Program program) throws LangError {
        // Функция -> (вызываемая функция -> строка вызова).
        java.util.Map<String, java.util.Map<String, Integer>> calls = new java.util.HashMap<>();
        for (Def d : program.functions.values()) {
            calls.put(d.name, collectCalls(d.body));
        }
        java.util.Map<String, Integer> state = new java.util.HashMap<>(); // 0=не посещена, 1=в стеке, 2=готово
        for (Def d : program.functions.values()) {
            if (state.getOrDefault(d.name, 0) == 0) {
                visit(d.name, calls, state, new java.util.ArrayList<>());
            }
        }
    }

    private void visit(String name,
                       java.util.Map<String, java.util.Map<String, Integer>> calls,
                       java.util.Map<String, Integer> state,
                       java.util.List<String> path) throws LangError {
        state.put(name, 1); // в стеке
        path.add(name);
        for (java.util.Map.Entry<String, Integer> callee : calls.getOrDefault(name, java.util.Map.of()).entrySet()) {
            int st = state.getOrDefault(callee.getKey(), 0);
            if (st == 1) {
                java.util.List<String> cycle = new java.util.ArrayList<>(path);
                cycle.add(callee.getKey());
                // Строка того вызова, который замыкает цикл.
                throw new LangError("Рекурсивный вызов функций: " + String.join(" -> ", cycle), callee.getValue());
            }
            if (st == 0) {
                visit(callee.getKey(), calls, state, path);
            }
        }
        path.remove(path.size() - 1);
        state.put(name, 2); // готово
    }

    /** Собрать вызовы функций из списка операторов (тела функции или блока): имя -> строка вызова. */
    private java.util.Map<String, Integer> collectCalls(List<Stmt> stmts) {
        java.util.Map<String, Integer> out = new java.util.HashMap<>();
        for (Stmt s : stmts) {
            collectCallsStmt(s, out);
        }
        return out;
    }

    private void collectCallsStmt(Stmt s, java.util.Map<String, Integer> out) {
        if (s instanceof If iff) {
            collectCallsExpr(iff.condition, out);
            for (Stmt st : iff.thenBranch) collectCallsStmt(st, out);
            for (ElifBranch eb : iff.elifBranches) {
                collectCallsExpr(eb.condition, out);
                for (Stmt st : eb.body) collectCallsStmt(st, out);
            }
            for (Stmt st : iff.elseBranch) collectCallsStmt(st, out);
        } else if (s instanceof While w) {
            collectCallsExpr(w.condition, out);
            for (Stmt st : w.body) collectCallsStmt(st, out);
        } else if (s instanceof For f) {
            for (Expr a : f.rangeArgs) collectCallsExpr(a, out);
            for (Stmt st : f.body) collectCallsStmt(st, out);
        } else if (s instanceof Assign a) {
            collectCallsExpr(a.value, out);
        } else if (s instanceof ExprStmt es) {
            collectCallsExpr(es.expr, out);
        } else if (s instanceof Return r) {
            if (r.value != null) collectCallsExpr(r.value, out);
        } else if (s instanceof Def d) {
            // Вложенные def не допускаются (только верхний уровень), но на всякий случай.
            for (Stmt st : d.body) collectCallsStmt(st, out);
        }
    }

    private void collectCallsExpr(Expr e, java.util.Map<String, Integer> out) {
        if (e == null) return;
        if (e instanceof Call c) {
            if (c.callee instanceof Primary p && p.kind == Primary.Kind.NAME) {
                // Только вызовы определённых пользователем функций, не встроенных.
                if (program.functions.containsKey(p.name)) {
                    out.putIfAbsent(p.name, c.line);
                }
            }
            for (Expr a : c.args) collectCallsExpr(a, out);
        } else if (e instanceof Binary b) {
            collectCallsExpr(b.left, out);
            collectCallsExpr(b.right, out);
        } else if (e instanceof Unary u) {
            collectCallsExpr(u.operand, out);
        } else if (e instanceof Index ix) {
            collectCallsExpr(ix.array, out);
            collectCallsExpr(ix.index, out);
        } else if (e instanceof Field fld) {
            collectCallsExpr(fld.object, out);
        }
    }

    /** Приблизительная оценка размера программы в инструкциях байткода. */
    private static int estimateSize(Program program) {
        int size = 0;
        for (Stmt stmt : program.statements) {
            size += estimateStmt(stmt);
        }
        return size;
    }

    static int estimateStmt(Stmt stmt) {
        int s = 1;
        if (stmt instanceof If iff) {
            s += estimateExpr(iff.condition);
            for (Stmt st : iff.thenBranch) s += estimateStmt(st);
            for (ElifBranch eb : iff.elifBranches) {
                s += estimateExpr(eb.condition);
                for (Stmt st : eb.body) s += estimateStmt(st);
            }
            for (Stmt st : iff.elseBranch) s += estimateStmt(st);
        } else if (stmt instanceof While w) {
            s += estimateExpr(w.condition);
            for (Stmt st : w.body) s += estimateStmt(st);
        } else if (stmt instanceof For f) {
            for (Expr a : f.rangeArgs) s += estimateExpr(a);
            for (Stmt st : f.body) s += estimateStmt(st);
        } else if (stmt instanceof Assign a) {
            s += estimateExpr(a.value);
        } else if (stmt instanceof ExprStmt es) {
            s += estimateExpr(es.expr);
        } else if (stmt instanceof Return r && r.value != null) {
            s += estimateExpr(r.value);
        } else if (stmt instanceof Gosub || stmt instanceof Goto) {
            s += 1;
        } else if (stmt instanceof Def d) {
            s += d.params.size(); // параметры передаются в кадре вызова
            for (Stmt st : d.body) s += estimateStmt(st);
        }
        return s;
    }

    private static int estimateExpr(Expr e) {
        if (e == null) return 0;
        int s = 1;
        if (e instanceof Binary b) {
            s += estimateExpr(b.left) + estimateExpr(b.right);
        } else if (e instanceof Unary u) {
            s += estimateExpr(u.operand);
        } else if (e instanceof Call c) {
            for (Expr a : c.args) s += estimateExpr(a);
        } else if (e instanceof Index ix) {
            s += estimateExpr(ix.array) + estimateExpr(ix.index);
        } else if (e instanceof Field f) {
            s += estimateExpr(f.object);
        }
        return s;
    }

    private void validateStmt(Stmt stmt) throws LangError {
        if (stmt instanceof Goto g) {
            if (!labels.contains(g.label)) {
                throw new LangError("Неизвестная метка: " + g.label, stmt.line);
            }
        } else if (stmt instanceof Gosub gs) {
            if (!labels.contains(gs.label)) {
                throw new LangError("Неизвестная метка: " + gs.label, stmt.line);
            }
        } else if (stmt instanceof If iff) {
            for (Stmt s : iff.thenBranch) validateStmt(s);
            for (ElifBranch eb : iff.elifBranches) {
                for (Stmt s : eb.body) validateStmt(s);
            }
            for (Stmt s : iff.elseBranch) validateStmt(s);
        } else if (stmt instanceof While w) {
            for (Stmt s : w.body) validateStmt(s);
        } else if (stmt instanceof For f) {
            for (Stmt s : f.body) validateStmt(s);
        } else if (stmt instanceof Def d) {
            for (Stmt s : d.body) validateStmt(s);
        }
    }

    /* ---------- операторы ---------- */

    private Stmt statement() throws LangError {
        if (check(TokenType.LABEL)) {
            if (!inLabelContext) {
                throw new LangError("Метка только на верхнем уровне", currentLine());
            }
            return labelStmt();
        }
        if (check(TokenType.IF)) return ifStmt();
        if (check(TokenType.WHILE)) return whileStmt();
        if (check(TokenType.FOR)) return forStmt();
        if (check(TokenType.DEF)) return defStmt();
        return simpleStmt();
    }

    /** label NAME : NEWLINE — только верхний уровень, не открывает блок. */
    private Stmt labelStmt() throws LangError {
        consume(TokenType.LABEL);
        Token name = consume(TokenType.NAME);
        if (!labels.add(name.text)) {
            throw new LangError("Повторяющаяся метка: " + name.text, name.line);
        }
        consume(TokenType.COLON);
        consume(TokenType.NEWLINE);
        return new Label(name.text, name.line);
    }

    /** simple = assign | call | pass | break | continue | goto NAME | gosub NAME | return | .print(...) */
    private Stmt simpleStmt() throws LangError {
        // .print(...) — вывод на дисплей
        if (check(TokenType.DOT)) {
            advance();
            Token name = consume(TokenType.NAME);
            if (!name.text.equals("print")) {
                throw new LangError("Недопустимая конструкция: ." + name.text, name.line);
            }
            consume(TokenType.LPAREN);
            List<Expr> args = new ArrayList<>();
            if (!check(TokenType.RPAREN)) {
                args.add(expression());
                while (check(TokenType.COMMA)) {
                    advance();
                    args.add(expression());
                }
            }
            consume(TokenType.RPAREN);
            Call call = new Call(Primary.name("print", name.line), name.line);
            call.args.addAll(args);
            return new ExprStmt(call, name.line);
        }

        if (check(TokenType.PASS)) { advance(); return new Pass(currentLine()); }
        if (check(TokenType.BREAK)) { advance(); return new Break(currentLine()); }
        if (check(TokenType.CONTINUE)) { advance(); return new Continue(currentLine()); }
        if (check(TokenType.GOTO)) {
            advance();
            Token name = consume(TokenType.NAME);
            return new Goto(name.text, name.line);
        }
        if (check(TokenType.GOSUB)) {
            advance();
            Token name = consume(TokenType.NAME);
            return new Gosub(name.text, name.line);
        }
        if (check(TokenType.RETURN)) {
            advance();
            Expr value = null;
            if (!check(TokenType.NEWLINE) && !check(TokenType.EOF)) {
                value = expression();
            }
            return new Return(value, currentLine());
        }

        // Запрет import / exec / и других недопустимых конструкций (def — через defStmt).
        Token t = current();
        if (t.type == TokenType.NAME) {
            String word = t.text;
            if (word.equals("import") || word.equals("exec")) {
                throw new LangError("Недопустимая конструкция: " + word, t.line);
            }
        }

        // Присваивание: цель = expr (+= -= *= //= %=)
        Expr targetExpr = parseAssignmentTarget();
        if (checkAssignmentOp()) {
            String op = consumeAssignmentOp();
            Expr value = expression();
            Target target = targetToTarget(targetExpr);
            return new Assign(target, op, value, targetExpr.line);
        }

        // Вызов как оператор (wait, pin, halt, или другое имя со скобками).
        Expr call = postfix(targetExpr);
        return new ExprStmt(call, call.line);
    }

    /** Цель присваивания: NAME [ [expr] ] [ .NAME ] — без вызова скобок. */
    private Expr parseAssignmentTarget() throws LangError {
        Expr e = primary();
        while (true) {
            if (check(TokenType.LBRACKET)) {
                advance();
                Expr index = expression();
                consume(TokenType.RBRACKET);
                e = new Index(e, index, e.line);
            } else if (check(TokenType.DOT)) {
                advance();
                Token name = consume(TokenType.NAME);
                e = new Field(e, name.text, e.line);
            } else {
                break;
            }
        }
        return e;
    }

    private Target targetToTarget(Expr e) throws LangError {
        if (e instanceof Primary p && p.kind == Primary.Kind.NAME) {
            return new Target(p.name, p.line);
        }
        if (e instanceof Index idx) {
            String name = extractName(idx.array);
            return new Target(name, idx.index, idx.line);
        }
        if (e instanceof Field fld) {
            String name = extractName(fld.object);
            return new Target(name, fld.name, fld.line);
        }
        throw new LangError("Неверная цель присваивания", e.line);
    }

    private String extractName(Expr e) {
        if (e instanceof Primary p && p.kind == Primary.Kind.NAME) return p.name;
        return "?";
    }

    private boolean checkAssignmentOp() {
        return check(TokenType.ASSIGN) || check(TokenType.PLUS_ASSIGN)
                || check(TokenType.MINUS_ASSIGN) || check(TokenType.STAR_ASSIGN)
                || check(TokenType.SLASH_SLASH_ASSIGN) || check(TokenType.PERCENT_ASSIGN);
    }

    private String consumeAssignmentOp() {
        TokenType tt = current().type;
        advance();
        return switch (tt) {
            case ASSIGN -> "=";
            case PLUS_ASSIGN -> "+=";
            case MINUS_ASSIGN -> "-=";
            case STAR_ASSIGN -> "*=";
            case SLASH_SLASH_ASSIGN -> "//=";
            case PERCENT_ASSIGN -> "%=";
            default -> "=";
        };
    }

    /** if / while / for — блок с отступом. */
    private Stmt ifStmt() throws LangError {
        consume(TokenType.IF);
        Expr cond = expression();
        consume(TokenType.COLON);
        If iff = new If(cond, cond.line);
        iff.thenBranch.addAll(block());
        while (check(TokenType.ELIF)) {
            advance();
            ElifBranch eb = new ElifBranch(expression(), currentLine());
            consume(TokenType.COLON);
            eb.body.addAll(block());
            iff.elifBranches.add(eb);
        }
        if (check(TokenType.ELSE)) {
            advance();
            consume(TokenType.COLON);
            iff.elseBranch.addAll(block());
        }
        return iff;
    }

    private Stmt whileStmt() throws LangError {
        consume(TokenType.WHILE);
        Expr cond = expression();
        consume(TokenType.COLON);
        While w = new While(cond, cond.line);
        w.body.addAll(block());
        return w;
    }

    private Stmt forStmt() throws LangError {
        consume(TokenType.FOR);
        Token var = consume(TokenType.NAME);
        consume(TokenType.IN);
        consume(TokenType.RANGE);
        consume(TokenType.LPAREN);
        For f = new For(var.text, var.line);
        if (check(TokenType.RPAREN)) throw new LangError("range принимает от 1 до 3 аргументов", var.line);
        f.rangeArgs.add(expression());
        if (check(TokenType.COMMA)) {
            advance();
            f.rangeArgs.add(expression());
            if (check(TokenType.COMMA)) {
                advance();
                f.rangeArgs.add(expression());
                if (check(TokenType.COMMA)) throw new LangError("range принимает от 1 до 3 аргументов", var.line);
            }
        }
        consume(TokenType.RPAREN);
        consume(TokenType.COLON);
        f.body.addAll(block());
        return f;
    }

    /** def NAME ( param { , param } ) : блок — только на верхнем уровне.
     * Тело функции — блок с отступом; параметры — локальные переменные кадра. */
    private Stmt defStmt() throws LangError {
        if (!inLabelContext) {
            throw new LangError("Функция только на верхнем уровне программы", currentLine());
        }
        consume(TokenType.DEF);
        Token name = consume(TokenType.NAME);
        if (program.functions.containsKey(name.text)) {
            throw new LangError("Повторяющееся определение функции: " + name.text, name.line);
        }
        consume(TokenType.LPAREN);
        List<String> params = new ArrayList<>();
        if (!check(TokenType.RPAREN)) {
            Token p = consume(TokenType.NAME);
            params.add(p.text);
            while (check(TokenType.COMMA)) {
                advance();
                p = consume(TokenType.NAME);
                params.add(p.text);
            }
        }
        consume(TokenType.RPAREN);
        if (params.size() > LangLimits.MAX_LOCALS_PER_FUNC) {
            throw new LangError(
                    "Слишком много параметров (" + params.size() + " > "
                            + LangLimits.MAX_LOCALS_PER_FUNC + ")", name.line);
        }
        // Нет дубликатов параметров.
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String p : params) {
            if (!seen.add(p)) {
                throw new LangError("Повторяющийся параметр: " + p, name.line);
            }
        }
        consume(TokenType.COLON);
        List<Stmt> body = block();
        Def def = new Def(name.text, name.line);
        def.params.addAll(params);
        def.body.addAll(body);
        program.functions.put(name.text, def);
        return def;
    }

    /** block = NEWLINE INDENT stmt { stmt } DEDENT */
    private List<Stmt> block() throws LangError {
        consume(TokenType.NEWLINE);
        consume(TokenType.INDENT);
        if (blockDepth >= LangLimits.MAX_BLOCK_NESTING) {
            throw new LangError("Слишком глубокая вложенность блоков", currentLine());
        }
        blockDepth++;
        boolean savedLabelContext = inLabelContext;
        inLabelContext = false; // внутри блоков недопустимы label
        List<Stmt> stmts = new ArrayList<>();
        while (!check(TokenType.DEDENT) && !check(TokenType.EOF)) {
            if (check(TokenType.NEWLINE)) {
                advance();
                continue;
            }
            stmts.add(statement());
        }
        consume(TokenType.DEDENT);
        blockDepth--;
        inLabelContext = savedLabelContext;
        return stmts;
    }

    /* ---------- выражения ---------- */

    /** Глубина вложенности выражений: защищает стек рекурсивного спуска от исходника противника. */
    private int expressionDepth = 0;

    private void enterExpression() throws LangError {
        if (++expressionDepth > LangLimits.MAX_EXPR_NESTING) {
            throw new LangError("Слишком глубокая вложенность выражений (более " + LangLimits.MAX_EXPR_NESTING + ")", currentLine());
        }
    }

    private Expr expression() throws LangError {
        enterExpression();
        try {
            return orExpr();
        } finally {
            expressionDepth--;
        }
    }

    private Expr orExpr() throws LangError {
        Expr left = andExpr();
        while (check(TokenType.OR)) {
            Token op = advance();
            left = new Binary(left, "or", andExpr(), mergeLine(left, op));
        }
        return left;
    }

    private Expr andExpr() throws LangError {
        Expr left = notExpr();
        while (check(TokenType.AND)) {
            Token op = advance();
            left = new Binary(left, "and", notExpr(), mergeLine(left, op));
        }
        return left;
    }

    private Expr notExpr() throws LangError {
        if (check(TokenType.NOT)) {
            enterExpression();
            try {
                Token op = advance();
                return new Unary("not", notExpr(), op.line);
            } finally {
                expressionDepth--;
            }
        }
        return cmp();
    }

    private Expr cmp() throws LangError {
        Expr left = bits();
        while (check(TokenType.EQ) || check(TokenType.NE)
                || check(TokenType.LT) || check(TokenType.LE)
                || check(TokenType.GT) || check(TokenType.GE)) {
            Token op = advance();
            left = new Binary(left, op.text, bits(), mergeLine(left, op));
        }
        return left;
    }

    private Expr bits() throws LangError {
        Expr left = shift();
        while (check(TokenType.AMP) || check(TokenType.PIPE) || check(TokenType.XOR)) {
            Token op = advance();
            left = new Binary(left, op.text, shift(), mergeLine(left, op));
        }
        return left;
    }

    private Expr shift() throws LangError {
        Expr left = arith();
        while (check(TokenType.LSHIFT) || check(TokenType.RSHIFT)) {
            Token op = advance();
            left = new Binary(left, op.text, arith(), mergeLine(left, op));
        }
        return left;
    }

    private Expr arith() throws LangError {
        Expr left = term();
        while (check(TokenType.PLUS) || check(TokenType.MINUS)) {
            Token op = advance();
            left = new Binary(left, op.text, term(), mergeLine(left, op));
        }
        return left;
    }

    private Expr term() throws LangError {
        Expr left = unary();
        while (check(TokenType.STAR) || check(TokenType.SLASH_SLASH) || check(TokenType.PERCENT)) {
            Token op = advance();
            left = new Binary(left, op.text, unary(), mergeLine(left, op));
        }
        return left;
    }

    private Expr unary() throws LangError {
        if (check(TokenType.MINUS) || check(TokenType.TILDE) || check(TokenType.NOT)) {
            enterExpression();
            try {
                Token op = advance();
                return new Unary(op.type == TokenType.MINUS ? "-" : op.type == TokenType.TILDE ? "~" : "not", unary(), op.line);
            } finally {
                expressionDepth--;
            }
        }
        return primary();
    }

    private Expr primary() throws LangError {
        Token t = current();
        switch (t.type) {
            case INT -> {
                advance();
                return Primary.intLiteral(Long.parseLong(t.text), t.line);
            }
            case TRUE -> { advance(); return Primary.boolLiteral(true, t.line); }
            case FALSE -> { advance(); return Primary.boolLiteral(false, t.line); }
            case STRING -> { advance(); return Primary.stringLiteral(t.text, t.line); }
            case NAME -> {
                advance();
                return postfix(Primary.name(t.text, t.line));
            }
            case WAIT, PIN, HALT -> {
                advance();
                return postfixCallKeyword(t.text, t.line);
            }
            case RANGE -> throw new LangError("range допустим только в заголовке for", t.line);
            case LPAREN -> {
                advance();
                Expr e = expression();
                consume(TokenType.RPAREN);
                return postfix(e);
            }
            default -> throw new LangError("Ожидалось выражение, получено: " + t, t.line);
        }
    }

    private Expr postfixCallKeyword(String keyword, int line) throws LangError {
        // wait(...) / pin(...) / halt() — вызов встроенной функции
        consume(TokenType.LPAREN);
        Call call = new Call(Primary.name(keyword, line), line);
        if (!check(TokenType.RPAREN)) {
            call.args.add(expression());
            while (check(TokenType.COMMA)) {
                advance();
                call.args.add(expression());
            }
        }
        consume(TokenType.RPAREN);
        return call;
    }

    private Expr postfix(Expr base) throws LangError {
        Expr e = base;
        while (true) {
            if (check(TokenType.LBRACKET)) {
                advance();
                Expr index = expression();
                consume(TokenType.RBRACKET);
                e = new Index(e, index, e.line);
            } else if (check(TokenType.DOT)) {
                advance();
                Token name = consume(TokenType.NAME);
                e = new Field(e, name.text, e.line);
            } else if (check(TokenType.LPAREN)) {
                advance();
                Call call = new Call(e, e.line);
                if (!check(TokenType.RPAREN)) {
                    call.args.add(expression());
                    while (check(TokenType.COMMA)) {
                        advance();
                        call.args.add(expression());
                    }
                }
                consume(TokenType.RPAREN);
                e = call;
            } else {
                break;
            }
        }
        return e;
    }

    /* ---------- вспомогательное ---------- */

    private Token current() {
        return tokens.get(pos);
    }

    private boolean check(TokenType type) {
        return current().type == type;
    }

    private Token advance() {
        return tokens.get(pos++);
    }

    private Token consume(TokenType type) throws LangError {
        if (!check(type)) {
            throw new LangError("Ожидался " + type + ", получено " + current(), current().line);
        }
        return advance();
    }

    private int currentLine() {
        return current().line;
    }

    private static int mergeLine(Expr left, Token op) {
        return left.line;
    }
}
