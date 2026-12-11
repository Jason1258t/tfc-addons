package ee.extras.pcb.lang;

/** Вызов подпрограммы gosub имя. */
public final class Gosub extends Stmt {
    public final String label;

    public Gosub(String label, int line) {
        super(line);
        this.label = label;
    }
}
