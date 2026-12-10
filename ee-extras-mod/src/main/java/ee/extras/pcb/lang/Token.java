package ee.extras.pcb.lang;

/** Один токен: тип, текст, строка и столбец в исходнике. */
public final class Token {
    public final TokenType type;
    public final String text;
    public final int line;
    public final int column;

    public Token(TokenType type, String text, int line, int column) {
        this.type = type;
        this.text = text;
        this.line = line;
        this.column = column;
    }

    @Override
    public String toString() {
        return type + (text.isEmpty() ? "" : " '" + text + "'") + " @" + line + ":" + column;
    }
}
