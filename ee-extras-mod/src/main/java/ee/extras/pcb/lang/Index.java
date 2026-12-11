package ee.extras.pcb.lang;

/** Индексация массива: массив[expr] (ram[addr]). */
public final class Index extends Expr {
    public final Expr array;
    public final Expr index;

    public Index(Expr array, Expr index, int line) {
        super(line);
        this.array = array;
        this.index = index;
    }
}
