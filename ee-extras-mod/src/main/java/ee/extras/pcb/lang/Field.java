package ee.extras.pcb.lang;

/** Доступ к полю/регистру: объект.имя. */
public final class Field extends Expr {
    public final Expr object;
    public final String name;

    public Field(Expr object, String name, int line) {
        super(line);
        this.object = object;
        this.name = name;
    }
}
