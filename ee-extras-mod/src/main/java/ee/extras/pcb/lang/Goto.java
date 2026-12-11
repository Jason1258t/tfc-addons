package ee.extras.pcb.lang;

/** Безусловный переход goto имя. */
public final class Goto extends Stmt {
    public final String label;

    public Goto(String label, int line) {
        super(line);
        this.label = label;
    }
}
