package ee.extras.pcb.lang;

/** Выражение как оператор (вызов встроенной функции или .print(...)). */
public final class ExprStmt extends Stmt {
    public final Expr expr;

    public ExprStmt(Expr expr, int line) {
        super(line);
        this.expr = expr;
    }
}
