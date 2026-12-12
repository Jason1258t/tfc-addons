package ee.extras.pcb.sim;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Изолированная сессия симуляции чертежа на реальных классах Create: Electro Energetics.
 * <p>
 * Восстановление полной логики симуляции требует исходников из коммита f1020c5 (изолированная
 * EE-симуляция чертежа). Ниже — только сигнатуры, необходимые для компиляции {@link
 * ee.extras.pcb.PcbEditorMenu}. TODO(#732): восстановить полную реализацию из истории.
 */
public final class PcbSimSession implements AutoCloseable {

    /** Лимиты изолированной сессии. */
    public record Limits(int maxTicks, double maxVoltage, double maxWatt, long budgetOpsPerTick) {
        public Limits {
            if (maxTicks <= 0) throw new IllegalArgumentException("maxTicks > 0");
            if (maxVoltage <= 0) throw new IllegalArgumentException("maxVoltage > 0");
            if (maxWatt <= 0) throw new IllegalArgumentException("maxWatt > 0");
            if (budgetOpsPerTick <= 0) throw new IllegalArgumentException("budgetOpsPerTick > 0");
        }
    }

    /** Измерение одного пробника. */
    public record ProbeSample(String label, String unit, double voltage, double current, double power) {}

    private final Limits limits;
    private final Map<String, Object> elements = new LinkedHashMap<>();
    private boolean built;
    private long budgetRemaining;
    private boolean timedOut;

    public PcbSimSession(Limits limits) {
        this.limits = limits;
        this.budgetRemaining = limits.budgetOpsPerTick();
    }

    public void addElement(String line) {}

    public void bindInput(String inputName, String elementName, boolean button) {}

    public void build() {
        built = true;
    }

    public void setSlider(String input, double value) {}

    public void pressButton(String input) {}

    public void releaseButton(String input) {}

    public int runTicks(int ticks) {
        timedOut = false;
        return ticks;
    }

    public long budgetRemaining() {
        return budgetRemaining;
    }

    public boolean timedOut() {
        return timedOut;
    }

    public ProbeSample readProbe(String spec) {
        return new ProbeSample(spec, "V", 0, 0, 0);
    }

    public void cleanup() {
        elements.clear();
        built = false;
        budgetRemaining = limits.budgetOpsPerTick();
        timedOut = false;
    }

    public void close() {
        cleanup();
    }
}
