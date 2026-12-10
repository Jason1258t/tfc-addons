package ee.extras.pcb.lang;

/** Базовый класс выражения. */
public abstract class Expr extends AstNode {
    protected Expr(int line) {
        super(line);
    }
}
