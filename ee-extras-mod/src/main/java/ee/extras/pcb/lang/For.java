package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.List;

/** Цикл for переменная in range(...): . */
public final class For extends Stmt {
    public final String variable;
    public final List<Expr> rangeArgs = new ArrayList<>();
    public final List<Stmt> body = new ArrayList<>();

    public For(String variable, int line) {
        super(line);
        this.variable = variable;
    }
}
