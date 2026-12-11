package ee.extras.pcb.vm;

/**
 * Ошибка VM с номером строки программы и русским сообщением.
 * Используется для деления на 0, неверного адреса, переполнения стека
 * возвратов, return без вызова, подflow стека, неверной метки.
 */
public class VmError extends Exception {
    public final int line;

    public VmError(String message, int line) {
        super(message);
        this.line = line;
    }

    public VmError(String message, Throwable cause, int line) {
        super(message, cause);
        this.line = line;
    }
}
