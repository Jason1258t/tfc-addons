package ee.extras.pcb.lang;

/** Метка верхнего уровня: label имя: */
public final class Label extends Stmt {
    public final String name;

    public Label(String name, int line) {
        super(line);
        this.name = name;
    }
}
