package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Результат компиляции: стековый байткод, пул строк и карта строк.
 * <p>
 * Каждая инструкция имеет цену ({@link Opcode#cost}) и исходную строку
 * ({@link Instruction#line}). {@link #maxStackDepth} — максимальная глубина
 * стека выражений во время выполнения, вычисленная при компиляции.
 * {@link #totalCost} — сумма цен всех инструкций (занимаемый объём ПЗУ).
 */
public final class Bytecode {
    public final List<Instruction> instructions = new ArrayList<>();
    /** Пул строковых констант (индекс -> строка). */
    public final List<String> stringPool = new ArrayList<>();
    /** Карта строк: индекс инструкции -> исходная строка. */
    public final Map<Integer, Integer> lineTable = new HashMap<>();
    /** Максимальная глубина стека выражений. */
    public int maxStackDepth = 0;
    /** Суммарная цена всех инструкций (занимаемый объём ПЗУ). */
    public int totalCost = 0;

    public void add(Instruction instr) {
        int index = instructions.size();
        instructions.add(instr);
        lineTable.put(index, instr.line);
        totalCost += instr.opcode.cost;
        // Оценка глубины стека: консервативная, по опкоду.
        int delta = instr.opcode.stackDelta;
        // Для упрощения считаем пиковую глубину как текущую + delta (если >0).
        // Точный анализ выполняется в Compiler.
    }

    public int size() {
        return instructions.size();
    }

    public Instruction get(int index) {
        return instructions.get(index);
    }

    public int stringIndex(String s) {
        int idx = stringPool.indexOf(s);
        if (idx < 0) {
            idx = stringPool.size();
            stringPool.add(s);
        }
        return idx;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("Bytecode: ").append(instructions.size()).append(" инструкций, ");
        sb.append("цена=").append(totalCost).append(", макс.стек=").append(maxStackDepth);
        sb.append(", строк в пуле=").append(stringPool.size()).append("\n");
        for (int i = 0; i < instructions.size(); i++) {
            sb.append(String.format("%4d: ", i)).append(instructions.get(i)).append("\n");
        }
        return sb.toString();
    }
}
