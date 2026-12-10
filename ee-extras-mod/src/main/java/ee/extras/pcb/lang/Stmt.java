package ee.extras.pcb.lang;

/** Базовый класс оператора. */
public abstract class Stmt extends AstNode {
    protected Stmt(int line) {
        super(line);
    }
}
