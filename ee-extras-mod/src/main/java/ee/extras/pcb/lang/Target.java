package ee.extras.pcb.lang;

/** Цель присваивания: имя [ [индекс] ] [ .поле ]. */
public final class Target extends AstNode {
    public final String name;
    public final Expr index;    // ram[expr] (null если не индексация)
    public final String field;  // имя.поле (null если не доступ к полю)

    public Target(String name, int line) {
        super(line);
        this.name = name;
        this.index = null;
        this.field = null;
    }

    public Target(String name, Expr index, int line) {
        super(line);
        this.name = name;
        this.index = index;
        this.field = null;
    }

    public Target(String name, String field, int line) {
        super(line);
        this.name = name;
        this.index = null;
        this.field = field;
    }
}
