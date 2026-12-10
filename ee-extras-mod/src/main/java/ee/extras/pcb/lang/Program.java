package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.List;

/** Программа — последовательность операторов. */
public final class Program extends AstNode {
    public final List<Stmt> statements = new ArrayList<>();

    public Program(int line) {
        super(line);
    }
}
