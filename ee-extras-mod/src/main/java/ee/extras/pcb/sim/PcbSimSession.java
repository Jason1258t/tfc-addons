package ee.extras.pcb.sim;

import com.george_vi.electroenergetics.foundation.electrical_properties.CapacitorProperties;
import com.george_vi.electroenergetics.simulation.electrical_properties.ElectricalProperties;
import com.george_vi.electroenergetics.simulation.util.CholeskySolver;
import com.george_vi.electroenergetics.simulation.util.LUSolver;
import com.george_vi.electroenergetics.simulation.util.SparseMatrix;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Изолированная «Проба»: реальная матрица/решатели EE из сохранённой реализации f1020c5,
 * без World, BlockEntity, InfrastructureSavedData или сетевых эффектов. Поддерживаемый
 * контракт намеренно ограничен R, C и идеальным V (DC); неподдерживаемые модели отклоняются.
 * Реактивный конденсатор использует EE CapacitorProperties и 8 микрошагов по 0,05/8 с.
 */
public final class PcbSimSession implements AutoCloseable {
    private static final double CONTACT = 0.01, OPEN = 1e9;
    private static final int MAX_ELEMENTS = 65, MAX_NODES = 130, MICRO_TICKS = 8;
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}_.-]{1,64}");
    private static final Pattern PROBE = Pattern.compile("^([VIU])\\(([^,()]+)(?:,([^()]+))?\\)$", Pattern.CASE_INSENSITIVE);

    public record Limits(int maxTicks, double maxVoltage, double maxWatt, long budgetOpsPerTick) {
        public Limits {
            if (maxTicks <= 0 || !Double.isFinite(maxVoltage) || maxVoltage <= 0 ||
                    !Double.isFinite(maxWatt) || maxWatt <= 0 || budgetOpsPerTick <= 0) {
                throw new IllegalArgumentException("Некорректные лимиты Пробы");
            }
        }
    }

    public record ProbeSample(String label, String unit, double voltage, double current, double power) {}

    private static final class Element {
        final String name, type;
        final int a, b;
        final double nominal;
        ElectricalProperties properties;
        double current;
        Element(String name, String type, int a, int b, double nominal) {
            this.name = name; this.type = type; this.a = a; this.b = b; this.nominal = nominal;
            if (type.equals("R")) properties = ElectricalProperties.resistor(nominal);
            else if (type.equals("C")) {
                var capacitor = new CapacitorProperties();
                capacitor.capacitance = nominal;
                properties = capacitor;
            }
        }
    }

    private static final class Binding {
        final Element element;
        final boolean button;
        boolean pressed;
        double value = 1000;
        Binding(Element element, boolean button) { this.element = element; this.button = button; }
    }

    private final Limits limits;
    private final Map<String, Integer> nodes = new LinkedHashMap<>();
    private final Map<String, Element> elements = new LinkedHashMap<>();
    private final Map<String, Binding> bindings = new LinkedHashMap<>();
    private double[] ground, volts;
    private boolean built, limited;
    private int ticks;
    private long used;
    private String failure;

    public PcbSimSession(Limits limits) { this.limits = Objects.requireNonNull(limits); }

    /** [имя:] R/C/V a b число; C в фарадах, поддерживаются SI суффиксы и uF. */
    public void addElement(String line) {
        if (built) throw new IllegalStateException("Схема уже собрана");
        if (line == null || line.length() > 256) throw new IllegalArgumentException("Некорректная строка элемента");
        String s = line.split("#|//", 2)[0].trim();
        if (s.isEmpty()) return;
        if (elements.size() >= MAX_ELEMENTS) throw new IllegalArgumentException("Слишком много элементов Пробы");
        String name = "e" + elements.size();
        int colon = s.indexOf(':');
        if (colon >= 0) { name = s.substring(0, colon).trim(); s = s.substring(colon + 1).trim(); }
        String[] parts = s.split("\\s+");
        if (parts.length == 0) throw new IllegalArgumentException("Нет типа элемента");
        String type = parts[0].toUpperCase(Locale.ROOT);
        if (!type.equals("R") && !type.equals("C") && !type.equals("V")) {
            throw new IllegalArgumentException("Модель «" + type + "» пока не поддерживается Пробой");
        }
        if (parts.length != 4 || !NAME.matcher(name).matches() || !NAME.matcher(parts[1]).matches() ||
                !NAME.matcher(parts[2]).matches() || parts[1].equals(parts[2]) || elements.containsKey(name)) {
            throw new IllegalArgumentException("Некорректный элемент или повторное имя: " + name);
        }
        double value = number(parts[3], type.equals("C"));
        if (!Double.isFinite(value) || (!type.equals("V") && value <= 0)) {
            throw new IllegalArgumentException("Недопустимый номинал: " + name);
        }
        if (type.equals("R") && (value < CONTACT || value > OPEN)) {
            throw new IllegalArgumentException("Сопротивление вне диапазона Пробы: " + name);
        }
        int newNodes = (nodes.containsKey(parts[1]) ? 0 : 1) + (nodes.containsKey(parts[2]) ? 0 : 1);
        if (nodes.size() + newNodes > MAX_NODES) throw new IllegalArgumentException("Слишком много узлов Пробы");
        elements.put(name, new Element(name, type, node(parts[1]), node(parts[2]), value));
    }

    private static double number(String text, boolean farads) {
        String s = text.replace(',', '.');
        if (farads && (s.endsWith("F") || s.endsWith("f"))) s = s.substring(0, s.length() - 1);
        double scale = 1;
        if (!s.isEmpty()) {
            scale = switch (s.charAt(s.length() - 1)) {
                case 'p' -> 1e-12; case 'n' -> 1e-9; case 'u', 'µ' -> 1e-6;
                case 'm' -> 1e-3; case 'k', 'K' -> 1e3; case 'M' -> 1e6; case 'G' -> 1e9;
                default -> 1;
            };
            if (scale != 1) s = s.substring(0, s.length() - 1);
        }
        try { return Double.parseDouble(s) * scale; }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Недопустимый номинал: " + text, e); }
    }

    private int node(String name) { return nodes.computeIfAbsent(name, n -> nodes.size()); }

    public void bindInput(String inputName, String elementName, boolean button) {
        if (built) throw new IllegalStateException("Схема уже собрана");
        Element element = elements.get(elementName);
        if (inputName == null || !NAME.matcher(inputName).matches() || bindings.containsKey(inputName) || element == null ||
                !element.type.equals("R") || bindings.values().stream().anyMatch(b -> b.element == element)) {
            throw new IllegalArgumentException("Некорректный или повторный ввод: " + inputName);
        }
        bindings.put(inputName, new Binding(element, button));
    }

    private Binding binding(String name, boolean button) {
        Binding binding = bindings.get(name);
        if (binding == null || binding.button != button) throw new IllegalArgumentException("Нет ввода: " + name);
        return binding;
    }
    public void pressButton(String name) { binding(name, true).pressed = true; }
    public void releaseButton(String name) { binding(name, true).pressed = false; }
    public void setSlider(String name, double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Некорректное положение ползунка");
        binding(name, false).value = Math.clamp(value, 0, 1000);
    }

    public void build() {
        if (built) return;
        if (elements.isEmpty()) throw new IllegalArgumentException("Пустая схема Пробы");
        int n = nodes.size();
        int[] component = new int[n];
        Arrays.setAll(component, i -> i);
        for (Element e : elements.values()) {
            int a = component[e.a], b = component[e.b];
            for (int i = 0; i < n; i++) if (component[i] == b) component[i] = a;
        }
        int[] reference = new int[n]; Arrays.fill(reference, -1);
        for (int i = 0; i < n; i++) if (reference[component[i]] < 0) reference[component[i]] = i;
        // В цепи питания абсолютное напряжение отсчитывается от минуса источника;
        // явная земля gnd приоритетна, остальные изолированные контуры получают собственный ноль.
        for (Element e : elements.values()) if (e.type.equals("V")) reference[component[e.b]] = e.b;
        Integer gnd = nodes.get("gnd");
        if (gnd != null) reference[component[gnd]] = gnd;
        ground = new double[n];
        for (int index : reference) if (index >= 0) ground[index] = 1000;
        volts = new double[n];
        built = true;
    }

    public int runTicks(int requested) {
        if (requested < 0) throw new IllegalArgumentException("Отрицательное число тиков");
        if (!built) build();
        int done = 0;
        while (done < requested && !timedOut() && failure == null) {
            used = 0;
            int steps = elements.values().stream().anyMatch(e -> e.type.equals("C")) ? MICRO_TICKS : 1;
            int countSources = (int) elements.values().stream().filter(e -> e.type.equals("V")).count();
            long size = nodes.size() + countSources;
            // Консервативная верхняя оценка плотной факторизации, включая сборку матрицы,
            // до её выделения. В пределах MAX_NODES/MAX_ELEMENTS умножение не переполняется.
            long estimate = steps * (size * size * size + size * size + 24L * elements.size() + 4 * size);
            if (estimate > limits.budgetOpsPerTick()) { stopLimited("Лимит операций Пробы"); break; }
            used = estimate;
            for (Binding b : bindings.values()) {
                double ohms = b.button ? (b.pressed ? CONTACT : OPEN) : Math.max(CONTACT, b.element.nominal * b.value / 1000);
                b.element.properties = ElectricalProperties.resistor(ohms);
            }
            try {
                for (int i = 0; i < steps; i++) {
                    solve(countSources, steps);
                    if (failure != null) break;
                }
            } catch (RuntimeException error) {
                failure = "Цепь не решается: " + error.getClass().getSimpleName();
            }
            if (failure != null) break;
            ticks++; done++;
        }
        return done;
    }

    private void stopLimited(String reason) { limited = true; failure = reason; }

    private void solve(int countSources, int steps) {
        int n = nodes.size();
        SparseMatrix matrix = new SparseMatrix(n + countSources);
        double[] rhs = new double[n + countSources], diag = ground.clone();
        List<Element> sources = new ArrayList<>();
        for (Element e : elements.values()) {
            if (e.type.equals("V")) { sources.add(e); continue; }
            if (e.properties instanceof CapacitorProperties capacitor) {
                // EE.tick принимает порядковый микрошаг и их число; capacitor не читает историю массива.
                capacitor.tick(volts, 0, steps, e.a, e.b);
            }
            double g = e.properties.conductance();
            double cs = e.properties.currentSource();
            if (!Double.isFinite(g) || !Double.isFinite(cs)) throw new IllegalStateException("Неконечный элемент");
            matrix.set(e.a, e.b, matrix.getValue(e.a, e.b) - g);
            matrix.set(e.b, e.a, matrix.getValue(e.b, e.a) - g);
            diag[e.a] += g; diag[e.b] += g;
            rhs[e.a] -= cs; rhs[e.b] += cs;
        }
        for (int i = 0; i < n; i++) matrix.set(i, i, diag[i]);
        for (int i = 0; i < sources.size(); i++) {
            Element e = sources.get(i); int ix = n + i;
            matrix.set(ix, e.a, 1); matrix.set(ix, e.b, -1);
            matrix.set(e.a, ix, 1); matrix.set(e.b, ix, -1);
            rhs[ix] = e.nominal; // Va - Vb = V: плюс первого вывода, не инвертированный источник
        }
        double[] result = countSources == 0 ? CholeskySolver.solve(matrix, rhs) : LUSolver.solve(matrix, rhs);
        if (result == null || result.length != rhs.length || Arrays.stream(result).anyMatch(v -> !Double.isFinite(v))) {
            throw new IllegalStateException("Нет конечного решения");
        }
        int src = 0;
        double[] residual = new double[n], scale = new double[n];
        double[] currents = new double[elements.size()];
        int ordinal = 0;
        for (Element e : elements.values()) {
            double voltage = result[e.a] - result[e.b];
            double current = e.type.equals("V") ? result[n + src++] : e.properties.conductance() * voltage + e.properties.currentSource();
            if (!Double.isFinite(current)) throw new IllegalStateException("Нет конечного тока");
            if (e.type.equals("V") && Math.abs(voltage - e.nominal) > 1e-6 * Math.max(1, Math.abs(e.nominal))) {
                throw new IllegalStateException("Противоречивые источники напряжения");
            }
            if (Math.abs(voltage) > limits.maxVoltage() || Math.abs(voltage * current) > limits.maxWatt()) {
                stopLimited("Лимит напряжения/мощности Пробы"); return;
            }
            residual[e.a] += current; residual[e.b] -= current;
            scale[e.a] += Math.abs(current); scale[e.b] += Math.abs(current);
            currents[ordinal++] = current;
        }
        for (int i = 0; i < n; i++) {
            if (Math.abs(residual[i] + ground[i] * result[i]) > 1e-6 * Math.max(1, scale[i])) {
                throw new IllegalStateException("Невязка уравнений цепи");
            }
        }
        ordinal = 0;
        for (Element e : elements.values()) e.current = currents[ordinal++];
        volts = Arrays.copyOf(result, n);
        // EE.afterTick ожидает массив node-major; текущий срез микрошагов даём с stride=1.
        for (Element e : elements.values()) if (e.properties instanceof CapacitorProperties capacitor) {
            capacitor.afterTick(volts, e.a, e.b, 0, 1);
        }
    }

    public ProbeSample readProbe(String spec) {
        if (ticks == 0 || failure != null) throw new IllegalStateException("Нет действительного расчёта Пробы");
        if (spec == null || spec.length() > 128) throw new IllegalArgumentException("Некорректный пробник");
        if (spec.trim().equalsIgnoreCase("E")) {
            double joules = 0;
            for (Element e : elements.values()) if (e.properties instanceof CapacitorProperties c) {
                joules += c.capacitance * c.lastVoltage * c.lastVoltage / 2;
            }
            return new ProbeSample("E", "Дж", joules, 0, 0);
        }
        var m = PROBE.matcher(spec.trim());
        if (!m.matches()) throw new IllegalArgumentException("Пробник: V(узел), V(узел,узел), U(элемент), I(элемент) или E");
        String kind = m.group(1).toUpperCase(Locale.ROOT), first = m.group(2).trim(), second = m.group(3);
        if (kind.equals("V")) {
            double v = nodeVoltage(first) - (second == null ? 0 : nodeVoltage(second.trim()));
            return new ProbeSample("V(" + first + (second == null ? "" : "," + second.trim()) + ")", "В", v, 0, 0);
        }
        Element e = elements.get(first);
        if (e == null || second != null) throw new IllegalArgumentException("Нет элемента: " + first);
        double voltage = volts[e.a] - volts[e.b];
        return new ProbeSample(kind + "(" + first + ")", kind.equals("I") ? "А" : "В", voltage, e.current, voltage * e.current);
    }

    private double nodeVoltage(String name) {
        Integer i = nodes.get(name);
        if (i == null) throw new IllegalArgumentException("Нет узла: " + name);
        return volts[i];
    }

    public long budgetRemaining() { return Math.max(0, limits.budgetOpsPerTick() - used); }
    public boolean timedOut() { return ticks >= limits.maxTicks(); }
    public boolean limited() { return limited; }
    public String failure() { return failure; }

    public void cleanup() {
        nodes.clear(); elements.clear(); bindings.clear(); ground = null; volts = null;
        built = limited = false; ticks = 0; used = 0; failure = null;
    }
    @Override public void close() { cleanup(); }
}
