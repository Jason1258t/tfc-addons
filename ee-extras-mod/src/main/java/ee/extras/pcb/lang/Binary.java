package ee.extras.pcb.lang;

/** Бинарная операция. */
public final class Binary extends Expr {
    public final Expr left, right;
    public final String op;

    public Binary(Expr left, String op, Expr right, int line) {
        super(line);
        this.left = left;
        this.op = op;
        this.right = right;
    }
}
