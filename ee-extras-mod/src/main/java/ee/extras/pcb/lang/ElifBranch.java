package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.List;

/** Ветка elif: условие + тело. */
public final class ElifBranch extends AstNode {
    public final Expr condition;
    public final List<Stmt> body = new ArrayList<>();

    public ElifBranch(Expr condition, int line) {
        super(line);
        this.condition = condition;
    }
}
