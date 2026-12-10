package ee.extras.pcb.lang;

/** Унарная операция: - ~ not. */
public final class Unary extends Expr {
    public final String op;
    public final Expr operand;

    public Unary(String op, Expr operand, int line) {
        super(line);
        this.op = op;
        this.operand = operand;
    }
}
