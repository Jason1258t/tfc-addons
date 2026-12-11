package ee.extras.pcb.lang;

/** Типы токенов игрового Python-подобного языка. */
public enum TokenType {
    // Ключевые слова
    IF, ELIF, ELSE, WHILE, FOR, IN, RANGE,
    BREAK, CONTINUE, PASS,
    LABEL, GOTO, GOSUB, RETURN, DEF,
    TRUE, FALSE,
    NOT, AND, OR,
    WAIT, PIN, HALT,

    // Имена и литералы
    NAME, INT, STRING,

    // Операторы и разделители
    PLUS, MINUS, STAR, SLASH_SLASH, PERCENT, TILDE,
    AMP, PIPE, XOR, LSHIFT, RSHIFT,
    EQ, NE, LT, LE, GT, GE,
    LPAREN, RPAREN, LBRACKET, RBRACKET,
    DOT, COMMA, COLON,
    ASSIGN, PLUS_ASSIGN, MINUS_ASSIGN, STAR_ASSIGN, SLASH_SLASH_ASSIGN, PERCENT_ASSIGN,

    // Структура
    NEWLINE, INDENT, DEDENT, EOF,

    ERROR
}
