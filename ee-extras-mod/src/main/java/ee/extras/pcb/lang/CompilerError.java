package ee.extras.pcb.lang;

/** Ошибка компиляции AST в байткод с русским сообщением и номером строки. */
public final class CompilerError extends Exception {
    public final int line;

    public CompilerError(String message, int line) {
        super(message);
        this.line = line;
    }

    public CompilerError(String message) {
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
