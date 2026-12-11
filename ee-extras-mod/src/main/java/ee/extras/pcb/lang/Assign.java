package ee.extras.pcb.lang;

/** Присваивание: цель = expr (+= -= *= //= %=). */
public final class Assign extends Stmt {
    public final Target target;
    public final String op;
    public final Expr value;

    public Assign(Target target, String op, Expr value, int line) {
        super(line);
        this.target = target;
        this.op = op;
        this.value = value;
    }
}
