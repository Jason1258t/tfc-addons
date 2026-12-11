package ee.extras.pcb.lang;

/** Примитив: число, булево, строка, имя. */
public final class Primary extends Expr {
    public enum Kind { INT, BOOL, STRING, NAME }

    public final Kind kind;
    public final long intValue;
    public final boolean boolValue;
    public final String stringValue;
    public final String name;

    private Primary(Kind kind, long intValue, boolean boolValue, String stringValue, String name, int line) {
        super(line);
        this.kind = kind;
        this.intValue = intValue;
        this.boolValue = boolValue;
        this.stringValue = stringValue;
        this.name = name;
    }

    public static Primary intLiteral(long value, int line) {
        return new Primary(Kind.INT, value, false, null, null, line);
    }

    public static Primary boolLiteral(boolean value, int line) {
        return new Primary(Kind.BOOL, 0, value, null, null, line);
    }

    public static Primary stringLiteral(String value, int line) {
        return new Primary(Kind.STRING, 0, false, value, null, line);
    }

    public static Primary name(String value, int line) {
        return new Primary(Kind.NAME, 0, false, null, value, line);
    }
}
