package ee.extras.pcb.lang;

import java.util.ArrayList;
import java.util.List;

/**
 * Одна инструкция стекового байткода.
 * <p>
 * Поля:
 * <ul>
 *   <li>{@link #opcode} — код операции</li>
 *   <li>{@link #operands} — операнды (строки/числа, зависят от опкода)</li>
 *   <li>{@link #line} — исходная строка программы (карта строк, по одной на инструкцию)</li>
 * </ul>
 */
public final class Instruction {
    public final Opcode opcode;
    public final List<Object> operands;
    public final int line;

    public Instruction(Opcode opcode, int line, Object... operands) {
        this.opcode = opcode;
        this.line = line;
        this.operands = new ArrayList<>();
        for (Object o : operands) {
            this.operands.add(o);
        }
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(opcode.name());
        for (Object o : operands) {
            sb.append(' ').append(o);
        }
        sb.append("  // line ").append(line);
        return sb.toString();
    }
}
