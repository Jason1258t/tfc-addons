package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.List;

/** Условный оператор if / elif / else. */
public final class If extends Stmt {
    public final Expr condition;
    public final List<Stmt> thenBranch = new ArrayList<>();
    public final List<ElifBranch> elifBranches = new ArrayList<>();
    public final List<Stmt> elseBranch = new ArrayList<>();

    public If(Expr condition, int line) {
        super(line);
        this.condition = condition;
    }
}
