package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.List;

/** Определение функции: def имя(param1, param2): тело.
 * <p>
 * Функция объявляется только на верхнем уровне программы (как метка).
 * Параметры и локальные переменные принадлежат кадру вызова функции;
 * рекурсия запрещена — компилятор проверяет граф вызовов (§6.1 doc:59).
 */
public final class Def extends Stmt {
    public final String name;
    public final List<String> params = new ArrayList<>();
    public final List<Stmt> body = new ArrayList<>();

    public Def(String name, int line) {
        super(line);
        this.name = name;
    }
}
