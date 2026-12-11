package ee.extras.pcb.lang;

/** Исключение лексера/парсера с русским сообщением и номером строки. */
public final class LangError extends Exception {
    public final int line;

    public LangError(String message, int line) {
        super(message);
        this.line = line;
    }

    public LangError(String message) {
        this(message, -1);
    }

    @Override
    public String getMessage() {
        if (line >= 0) {
            return "строка " + line + ": " + super.getMessage();
        }
        return super.getMessage();
    }
}
