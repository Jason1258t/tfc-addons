package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.List;

/** Вызов: встроенная функция или объект.метод(...). */
public final class Call extends Expr {
    public final Expr callee;
    public final List<Expr> args = new ArrayList<>();

    public Call(Expr callee, int line) {
        super(line);
        this.callee = callee;
    }
}
