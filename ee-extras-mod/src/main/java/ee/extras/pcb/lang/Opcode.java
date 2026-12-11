package ee.extras.pcb.lang;

/**
 * Коды операций стекового байткода игрового языка L3 (doc:59 §6.1, doc:93 §12).
 * Формат байткода описан в этом файле — единственном месте.
 * <p>
 * Каждая инструкция имеет цену (количество операций VM на тик). Стековый байткод:
 * операнды берутся из стека, результат кладётся обратно. int16 wrap на всех
 * арифметических операциях. AND/OR компилируются с short-circuit переходами.
 * Break/continue génерируют прямые переходы к меткам цикла; при пустом стеке
 * выражений между операторами стек остаётся пустым.
 */
public enum Opcode {
    // Константы
    CONST_INT(1, 1),     // value -> push int16
    CONST_BOOL(1, 1),    // value -> push 0/1
    CONST_STRING(1, 1),  // string pool index -> push строку

    // Переменные
    LOAD_VAR(1, 1),      // name -> push переменную
    STORE_VAR(1, 1),     // name -> pop в переменную

    // Поля объектов/модулей (knob.value, strip[s] и т.п.)
    LOAD_FIELD(2, 1),    // object, field -> push значение поля
    STORE_FIELD(2, 1),   // object, field, value -> запись в поле
    STORE_TEXT_FIELD(2, -1), // object, stringIndex -> запись текста в поле модуля (.text)
    LOAD_INDEX(2, 1),    // array, index(on stack) -> push значение
    STORE_INDEX(2, 1),   // array, index(on stack), value -> запись по индексу

    // Арифметика (int16 wrap): pop 2, push 1
    ADD(1, 2), SUB(1, 2), MUL(1, 2), DIV(1, 2), MOD(1, 2),

    // Унарные: pop 1, push 1
    NEG(1, 1), NOT(1, 1), TILDE(1, 1),

    // Сравнение: pop 2, push 1 (0/1)
    EQ(1, 2), NE(1, 2), LT(1, 2), LE(1, 2), GT(1, 2), GE(1, 2),

    // Побитовые/логические: pop 2, push 1 (AND/OR — побитовые; логические and/or — через переходы)
    AND(1, 2), OR(1, 2), XOR(1, 2),

    // Переходы
    JMP(1, 0),    // offset -> безусловный переход
    JZ(1, 1),     // offset -> переход если вершина стека == 0 (pop)
    JNZ(1, 1),    // offset -> переход если вершина стека != 0 (pop)

    // Подпрограммы
    GOSUB(2, 0),  // offset -> push return address, переход (gosub/return, без параметров)
    RETURN(1, 0), // pop return address, переход

    // Функции def с параметрами и локальными переменными
    CALL_FUNC(4, 0),   // имя, argCount, retAddr -> кадр вызова, переход к телу функции
    RETURN_FUNC(2, 1), // результат на вершине стека -> кадр удалён, переход к retAddr, результат остаётся

    // Циклы (заменяются компилятором на прямые переходы к меткам цикла)
    BREAK(1, 0),    // -> переход к метке выхода из цикла
    CONTINUE(1, 0), // -> переход к метке продолжения цикла

    // Встроенные функции
    CALL(2, -1),
    HALT(1, 0),    // остановка процессора

    NOP(0, 0);     // не операция

    /** Цена инструкции в операциях VM. */
    public final int cost;
    /** Чистое изменение глубины стека (push - pop). */
    public final int stackDelta;

    Opcode(int cost, int stackDelta) {
        this.cost = cost;
        this.stackDelta = stackDelta;
    }
}
