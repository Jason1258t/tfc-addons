package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Программа — последовательность операторов верхнего уровня и определений функций. */
public final class Program extends AstNode {
    public final List<Stmt> statements = new ArrayList<>();
    /** Определения функций def: имя -> объявление. Заполняется парсером. */
    public final Map<String, Def> functions = new HashMap<>();

    public Program(int line) {
        super(line);
    }

    /** Вернуть определение функции по имени или null. */
    public Def getFunction(String name) {
        return functions.get(name);
    }
}
