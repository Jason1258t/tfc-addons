package ee.extras.pcb.lang;

/** Константы лимитов игрового языка (doc:59 §6.1, doc:93 §8). */
public final class LangLimits {
    private LangLimits() {}

    /** ПЗУ: максимальное число инструкций программы (байткод/инструкции). */
    public static final int MAX_PROGRAM_INSTRUCTIONS = 4096;

    /** Максимальная вложенность блоков if/while/for. */
    public static final int MAX_BLOCK_NESTING = 16;

    /** Максимальная вложенность выражений. */
    public static final int MAX_EXPR_NESTING = 32;

    /** Глубина стека возвратов gosub/return. */
    public static final int RETURN_STACK = 8;

    /** Максимальная длина одной строки в символах. */
    public static final int MAX_LINE_LENGTH = 512;

    /** Максимальная длина одного токена в символах. */
    public static final int MAX_TOKEN_LENGTH = 128;
}
