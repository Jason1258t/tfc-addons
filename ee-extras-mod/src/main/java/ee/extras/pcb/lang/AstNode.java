package ee.extras.pcb.lang;

/** Базовый узел AST с исходной строкой. */
public abstract class AstNode {
    public final int line;

    protected AstNode(int line) {
        this.line = line;
    }
}
