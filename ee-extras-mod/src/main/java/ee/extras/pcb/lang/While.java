package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.List;

/** Цикл while условие: . */
public final class While extends Stmt {
    public final Expr condition;
    public final List<Stmt> body = new ArrayList<>();

    public While(Expr condition, int line) {
        super(line);
        this.condition = condition;
    }
}
