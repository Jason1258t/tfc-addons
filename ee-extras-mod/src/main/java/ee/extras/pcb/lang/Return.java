package ee.extras.pcb.lang;

/** Возврат из подпрограммы return (без аргументов по §6.1). */
public final class Return extends Stmt {
    public final Expr value; // null: return без значения

    public Return(Expr value, int line) {
        super(line);
        this.value = value;
    }
}
