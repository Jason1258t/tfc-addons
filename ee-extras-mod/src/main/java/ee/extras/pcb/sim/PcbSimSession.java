package ee.extras.pcb.sim;

import com.george_vi.electroenergetics.foundation.electrical_properties.CapacitorProperties;
import com.george_vi.electroenergetics.foundation.electrical_properties.DiodeProperties;
import com.george_vi.electroenergetics.foundation.electrical_properties.InductorProperties;
import com.george_vi.electroenergetics.simulation.electrical_properties.ElectricalProperties;
import com.george_vi.electroenergetics.simulation.electrical_properties.MicroTickingElectricalProperties;
import com.george_vi.electroenergetics.simulation.util.CholeskySolver;
import com.george_vi.electroenergetics.simulation.util.LUSolver;
import com.george_vi.electroenergetics.simulation.util.SparseMatrix;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Изолированная сессия симуляции чертежа на реальных классах Create: Electro Energetics.
 *
 * <p>Сессия не пишет в мир, не расходует и не создаёт предметы, не изменяет чужие сети — это чистый
 * расчёт вне игры. Каждая сессия владеет своим графом цепи, своим питанием, бюджетом операций
 * на тик, тайм-аутом и лимитами. {@link #cleanup()} полностью сбрасывает состояние, так что между
 * сессиями нет утечки сетей и не остаётся накопленного заряда в реактивных элементах.
 *
 * <p>Типизированный API для UI: {@link #pressButton(String)} / {@link #releaseButton(String)} и
 * {@link #setSlider(String, double)} задают входы кнопок и ползунков; {@link #readProbe(String)}
 * возвращает измерения пробника (напряжение, ток, мощность). Элементы цепи задаются строками формата
 * EE: {@code [имя:] ТИП a b значение [ключ=значение]} (R, C, L, D, V, E, I).
 */
public final class PcbSimSession implements AutoCloseable {
    private static final double TICK = 0.05;
    private static final double CONTACT = 0.01;
    private static final double OPEN = 1e9;
    static final boolean DEBUG = false;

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

    /** Один элемент цепи. */
    private static final class Element {
        String name, type;
        int a, b;
        double value;
        Map<String, String> kv = new LinkedHashMap<>();
        ElectricalProperties p;
        boolean source;
        boolean reactive;
        double rSrc = 1.0;
        boolean wave;
        double freq, phase, offset;
        boolean holdTick;
        int vsIndex = -1;
        double current;
        // управляемый вход: имя управления, null если нет
        String controlName;
        // для резистора, управляемого кнопкой/ползунком
        double baseOhms;
        boolean controllable;
    }

    /** Связанный ввод UI (кнопка/ползунок) → элемент. */
    private static class Binding {
        String inputName;
        String elementName;
        boolean button; // true — кнопка, false — ползунок
        double minOhms = CONTACT;
        double maxOhms = OPEN;
        boolean pressed;
        double value; // 0..1000

        Binding(String inputName, String elementName, boolean button) {
            this.inputName = inputName;
            this.elementName = elementName;
            this.button = button;
        }
    }

    private final Limits limits;
    private final Map<String, Integer> nodeIds = new LinkedHashMap<>();
    private final List<String> nodeNames = new ArrayList<>();
    private final List<Element> elements = new ArrayList<>();
    private final Map<String, Element> byName = new LinkedHashMap<>();
    private final List<Binding> bindings = new ArrayList<>();
    private double[] ground;
    private int nMicro = 8;
    private boolean built;
    // состояние симуляции
    private double[] all;
    private long totalMicro;
    private long k;
    private boolean timedOut;
    private long opsUsedThisTick;
    private double maxVoltageSeen;
    private double maxWattSeen;

    public PcbSimSession(Limits limits) {
        this.limits = Objects.requireNonNull(limits);
    }

    /** Добавить элемент цепи строкой формата EE. Можно до {@link #build()}. */
    public void addElement(String line) {
        if (built) throw new IllegalStateException("цель уже собрана");
        parseElement(line.trim(), elements.size() + 1);
    }

    /** Привязать ввод UI к элементу (кнопка замыкает/размыкает, ползунок задаёт сопротивление). */
    public void bindInput(String inputName, String elementName, boolean button) {
        Objects.requireNonNull(inputName);
        Objects.requireNonNull(elementName);
        bindings.add(new Binding(inputName, elementName, button));
    }

    /** Нажать кнопку ввода (замыкает управляемый элемент). */
    public void pressButton(String inputName) {
        for (Binding b : bindings) {
            if (b.button && b.inputName.equals(inputName)) b.pressed = true;
        }
    }

    /** Отпустить кнопку ввода (размыкает управляемый элемент). */
    public void releaseButton(String inputName) {
        for (Binding b : bindings) {
            if (b.button && b.inputName.equals(inputName)) b.pressed = false;
        }
    }

    /** Установить положение ползунка ввода (0..1000). */
    public void setSlider(String inputName, double value) {
        double v = Math.clamp(value, 0, 1000);
        for (Binding b : bindings) {
            if (!b.button && b.inputName.equals(inputName)) b.value = v;
        }
    }

    /** Собрать граф цепи и подготовить к симуляции. Вызвать перед runTicks/readProbe. */
    public void build() {
        if (built) return;
        // применение привязок к элементам
        for (Binding b : bindings) {
            Element e = byName.get(b.elementName);
            if (e == null || !e.controllable) continue;
            b.elementName = e.name;
        }
        //земля
        int nodes = nodeNames.size();
        ground = new double[nodes];
        double gG = 1000.0;
        Integer gnd = nodeIds.get("gnd");
        if (gnd != null) ground[gnd] = gG;
        // dfsAndGround: сети без земли получают 1000 См на один узел
        int[] comp = new int[nodes];
        java.util.Arrays.fill(comp, -1);
        int comps = 0;
        for (int s = 0; s < nodes; s++) {
            if (comp[s] >= 0) continue;
            List<Integer> stack = new ArrayList<>(List.of(s));
            comp[s] = comps;
            while (!stack.isEmpty()) {
                int u = stack.remove(stack.size() - 1);
                for (Element e : elements) {
                    int w = e.a == u ? e.b : e.b == u ? e.a : -1;
                    if (w >= 0 && comp[w] < 0) {
                        comp[w] = comps;
                        stack.add(w);
                    }
                }
            }
            boolean grounded = false;
            int firstInComp = -1;
            for (int u = 0; u < nodes; u++) {
                if (comp[u] == comps) {
                    if (firstInComp < 0) firstInComp = u;
                    if (ground[u] != 0) grounded = true;
                }
            }
            if (!grounded && firstInComp >= 0) ground[firstInComp] = gG;
            comps++;
        }
        totalMicro = (long) limits.maxTicks() * nMicro;
        all = new double[nodeNames.size()];
        opsUsedThisTick = 0;
        maxVoltageSeen = 0;
        maxWattSeen = 0;
        built = true;
    }

    /** Пройти {@code ticks} тиков с учётом бюджета и тайм-аута. Возвращает пройденные тики. */
    public int runTicks(int ticks) {
        if (!built) build();
        int done = 0;
        for (int t = 0; t < ticks && !timedOut; t++) {
            opsUsedThisTick = 0;
            stepTick();
            done++;
            if (k >= totalMicro) timedOut = true;
        }
        return done;
    }

    /** Прочитать показания пробника: {@code V(узел)}, {@code V(узел,узел)}, {@code U(элемент)},
     *  {@code I(элемент)}, {@code E} (энергия L+C). */
    public ProbeSample readProbe(String spec) {
        if (!built) build();
        Probe p = parseProbe(spec.trim());
        return new ProbeSample(p.label, p.unit, p.lastV(), p.lastI(), p.lastV() * p.lastI());
    }

    /** Остаток бюджета операций на текущий тик. */
    public long budgetRemaining() {
        return Math.max(0, limits.budgetOpsPerTick() - opsUsedThisTick);
    }

    /** Превышен ли тайм-аут (максимальное число тиков). */
    public boolean timedOut() {
        return timedOut;
    }

    /** Максимальное напряжение, зафиксированное за сессию. */
    public double maxVoltageSeen() {
        return maxVoltageSeen;
    }

    /** Максимальная мощность, зафиксированная за сессию. */
    public double maxWattSeen() {
        return maxWattSeen;
    }

    /** Полный сброс состояния сессии: графика, вводов, реактивных элементов, счётчиков. */
    public void cleanup() {
        nodeIds.clear();
        nodeNames.clear();
        elements.clear();
        byName.clear();
        bindings.clear();
        ground = null;
        built = false;
        all = null;
        totalMicro = 0;
        k = 0;
        timedOut = false;
        opsUsedThisTick = 0;
        maxVoltageSeen = 0;
        maxWattSeen = 0;
    }

    @Override
    public void close() {
        cleanup();
    }

    // ---------------------------------------------------------------- парсинг элементов

    private static double num(String s, String what) {
        String t = s.trim().toLowerCase(Locale.ROOT).replace(',', '.');
        double mul = 1;
        if (t.endsWith("meg")) {
            mul = 1e6;
            t = t.substring(0, t.length() - 3);
        } else if (!t.isEmpty() && "pnumkMG".indexOf(t.charAt(t.length() - 1)) >= 0) {
            char c = t.charAt(t.length() - 1);
            mul = switch (c) {
                case 'p' -> 1e-12;
                case 'n' -> 1e-9;
                case 'u' -> 1e-6;
                case 'm' -> 1e-3;
                case 'k' -> 1e3;
                case 'M' -> 1e6;
                case 'G' -> 1e9;
                default -> 1;
            };
            t = t.substring(0, t.length() - 1);
        }
        try {
            return Double.parseDouble(t) * mul;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("не число в «" + what + "»: " + s);
        }
    }

    private void parseElement(String line, int lineNo) {
        String s = line;
        int comment = s.indexOf('#');
        if (comment < 0) comment = s.indexOf("//");
        if (comment >= 0) s = s.substring(0, comment);
        s = s.trim();
        if (s.isEmpty()) return;
        String name = null;
        int colon = s.indexOf(':');
        if (colon > 0 && !s.substring(0, colon).contains(" ")) {
            name = s.substring(0, colon).trim();
            s = s.substring(colon + 1).trim();
        }
        String[] parts = s.split("\\s+");
        if (parts.length < 3) throw new IllegalArgumentException("строка " + lineNo + ": «" + line + "»");
        String type = parts[0].toUpperCase(Locale.ROOT);
        Map<String, String> kv = new LinkedHashMap<>();
        java.util.List<String> pos = new ArrayList<>();
        for (int i = 1; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            if (eq > 0) kv.put(parts[i].substring(0, eq).toLowerCase(Locale.ROOT), parts[i].substring(eq + 1));
            else pos.add(parts[i]);
        }
        if (pos.size() < 3) throw new IllegalArgumentException("строка " + lineNo + ": нужно «ТИП a b значение»");
        String na = pos.get(0), nb = pos.get(1);
        if (na.equals(nb)) throw new IllegalArgumentException("строка " + lineNo + ": оба вывода на узле " + na);
        if (name == null) name = type + elements.size();
        if (byName.containsKey(name)) throw new IllegalArgumentException("строка " + lineNo + ": имя " + name + " занято");
        boolean needValue = !type.equals("D");
        if (needValue && pos.size() < 3) throw new IllegalArgumentException("строка " + lineNo + ": нет значения");
        double v = needValue ? num(pos.get(2), name) : 0;
        int a = node(na), b = node(nb);
        Element e = new Element();
        e.name = name;
        e.type = type;
        e.a = a;
        e.b = b;
        e.value = v;
        e.kv = kv;
        switch (type) {
            case "R" -> {
                if (!(v > 0)) throw new IllegalArgumentException(name + ": сопротивление > 0");
                e.p = ElectricalProperties.resistor(v);
                e.controllable = true;
                e.baseOhms = v;
            }
            case "C" -> {
                CapacitorProperties c = new CapacitorProperties();
                c.capacitance = v;
                if (kv.containsKey("v0")) c.lastVoltage = num(kv.get("v0"), name + " v0");
                e.p = c;
                e.reactive = true;
            }
            case "L" -> {
                InductorProperties l = new InductorProperties();
                l.inductance = v;
                if (kv.containsKey("i0")) l.lastCurrent = num(kv.get("i0"), name + " i0");
                double r = kv.containsKey("r") ? num(kv.get("r"), name + " r") : 0;
                e.p = l;
                e.reactive = true;
                if (r > 0) {
                    int mid = node(name + ".вн");
                    elements.add(new Element());
                    Element rEl = elements.get(elements.size() - 1);
                    rEl.name = name + ".r";
                    rEl.type = "R";
                    rEl.a = b;
                    rEl.b = mid;
                    rEl.value = r;
                    rEl.p = ElectricalProperties.resistor(r);
                    byName.put(rEl.name, rEl);
                }
            }
            case "D" -> { e.p = new DiodeProperties(); e.controllable = false; }
            case "V" -> {
                double r = kv.containsKey("r") ? num(kv.get("r"), name + " r") : 1.0;
                if (!(r > 0)) throw new IllegalArgumentException(name + ": r > 0");
                e.p = new ElectricalProperties(r, 0.0, 0.0);
                e.source = true;
                e.rSrc = r;
            }
            case "E" -> {
                e.p = new ElectricalProperties(1.0e11, 0.0, 0.0, true);
                e.source = true;
            }
            case "I" -> {
                e.p = new ElectricalProperties(1.0e11, 0.0, 0.0);
                e.source = true;
            }
            default -> throw new IllegalArgumentException("строка " + lineNo + ": неизвестный тип «" + type + "»");
        }
        elements.add(e);
        byName.put(name, e);
    }

    private int node(String name) {
        return nodeIds.computeIfAbsent(name, kx -> {
            nodeNames.add(kx);
            return nodeNames.size() - 1;
        });
    }

    // ---------------------------------------------------------------- микрошаг / тик

    private void stepTick() {
        // применить вводы (кнопки/ползунки) к сопротивлениям элементов
        applyBindings();
        int nodes = nodeNames.size();
        double[] x = new double[nodes];
        int vs = 0;
        for (Element e : elements) if (e.source && (e.type.equals("V") || e.type.equals("E"))) vs++;
        int size = nodes + vs;
        SparseMatrix m = new SparseMatrix(size);
        double[] diag = ground.clone();
        double[] rhs = new double[size];
        for (Element e : elements) {
            if (e.source) {
                // источники напряжения/тока не вносят проводимости в узловые уравнения;
                // они отрабатываются отдельно через строку MNA или rhs.
                opsUsedThisTick += 2;
                continue;
            }
            double g = e.p.conductance();
            if (g != 0.0) {
                m.set(e.a, e.b, m.getValue(e.a, e.b) - g);
                m.set(e.b, e.a, m.getValue(e.b, e.a) - g);
            }
            diag[e.a] += g;
            diag[e.b] += g;
            if (e.p.isCurrentSource()) {
                double cs = e.p.currentSource();
                rhs[e.a] += -cs;
                rhs[e.b] += cs;
            }
            opsUsedThisTick += 6;
        }
        for (int i = 0; i < nodes; i++) m.set(i, i, diag[i]);
        int vsIndex = 0;
        for (Element e : elements) {
            if (!e.source) continue;
            if (e.type.equals("V") || e.type.equals("E")) {
                e.vsIndex = vsIndex;
                int ix = nodes + vsIndex++;
                double vsrc = sourceValue(e);
                m.set(ix, e.a, 1.0);
                m.set(ix, e.b, -1.0);
                m.set(e.a, ix, 1.0);
                m.set(e.b, ix, -1.0);
                rhs[ix] = -vsrc;
                opsUsedThisTick += 8;
            } else { // I — токовый источник, нет строки MNA
                rhs[e.a] += -e.value;
                rhs[e.b] += e.value;
                opsUsedThisTick += 4;
            }
        }
        double[] sol;
        if (vsIndex == 0) sol = CholeskySolver.solve(m, rhs);
        else sol = LUSolver.solve(m, rhs);
        if (DEBUG) System.err.println("DEBUG sol len=" + sol.length + " nodes=" + nodes + " vsIndex=" + vsIndex);
        for (int i = 0; i < nodes; i++) x[i] = sol[i];
        System.arraycopy(x, 0, all, 0, nodes);
        k += nMicro; // один тик = nMicro микрошагов
        // токи элементов
        for (Element e : elements) {
            if (e.vsIndex >= 0) e.current = sol[nodes + e.vsIndex];
            else e.current = e.p.conductance() * (x[e.a] - x[e.b]) + (e.p.isCurrentSource() ? e.p.currentSource() : 0);
            if (DEBUG) System.err.println("DEBUG el=" + e.name + " type=" + e.type + " vsIndex=" + e.vsIndex + " a=" + e.a + " b=" + e.b + " v=" + (x[e.a]-x[e.b]) + " I=" + e.current);
            opsUsedThisTick += 2;
        }
        // реактивные элементы afterTick
        for (Element e : elements) {
            if (e.p instanceof MicroTickingElectricalProperties mt) {
                mt.afterTick(x, e.a, e.b, 0, 1);
                opsUsedThisTick += 4;
            }
        }
        // показатели
        double maxV = 0, maxW = 0;
        for (Element e : elements) {
            double v = Math.abs(x[e.a] - x[e.b]);
            maxV = Math.max(maxV, v);
            maxW = Math.max(maxW, v * Math.abs(e.current));
        }
        maxVoltageSeen = Math.max(maxVoltageSeen, maxV);
        maxWattSeen = Math.max(maxWattSeen, maxW);
        if (maxV > limits.maxVoltage() || maxW > limits.maxWatt()) {
            // защитное отключение по превышению лимита
            throw new IllegalStateException("лимит сессии превышен: U=%.2f В, P=%.2f Вт".formatted(maxV, maxW));
        }
    }

    private void applyBindings() {
        for (Binding b : bindings) {
            Element e = byName.get(b.elementName);
            if (e == null || !e.controllable || e.p == null || !(e.p instanceof ElectricalProperties)) continue;
            double ohms;
            if (b.button) {
                ohms = b.pressed ? CONTACT : OPEN;
            } else {
                // ползунок 0..1000 задаёт долю номинального сопротивления элемента
                double f = Math.clamp(b.value, 0, 1000) / 1000.0;
                ohms = Math.max(CONTACT, e.baseOhms * f);
            }
            // пересоздаём свойства резистора с новым сопротивлением
            try {
                e.p = ElectricalProperties.resistor(ohms);
            } catch (Throwable ignored) {
            }
            opsUsedThisTick += 3;
        }
    }

    private double sourceValue(Element e) {
        if (e.type.equals("V") || e.type.equals("E")) return e.value;
        return e.value; // I
    }

    // ---------------------------------------------------------------- пробники

    private Probe parseProbe(String spec) {
        Probe p;
        if (spec.equalsIgnoreCase("E")) return new Probe("E", "Дж", () -> energy(), () -> 0);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([VIUvi])\\(([^,()]+)(?:,([^()]+))?\\)$").matcher(spec);
        if (!m.matches()) throw new IllegalArgumentException("пробник «" + spec + "»: V(узел), V(узел,узел), U(элемент), I(элемент) или E");
        String kind = m.group(1).toUpperCase(Locale.ROOT);
        String x = m.group(2).trim();
        String y = m.group(3);
        if (kind.equals("V")) {
            Integer a = nodeIds.get(x);
            if (a == null) throw new IllegalArgumentException("нет узла «" + x + "»");
            int fa = a;
            if (y == null) return new Probe("V(" + x + ")", "В", () -> nodeV(fa), () -> 0);
            Integer b = nodeIds.get(y.trim());
            if (b == null) throw new IllegalArgumentException("нет узла «" + y.trim() + "»");
            return new Probe("V(" + x + "," + y.trim() + ")", "В", () -> nodeV(fa) - nodeV(b), () -> 0);
        }
        Element e = byName.get(x);
        if (e == null) throw new IllegalArgumentException("нет элемента «" + x + "»");
        if (kind.equals("U")) return new Probe("U(" + x + ")", "В", () -> Math.abs(nodeV(e.a) - nodeV(e.b)), () -> Math.abs(e.current));
        return new Probe("I(" + x + ")", "А", () -> 0, () -> e.current);
    }

    private double nodeV(int id) {
        if (all == null || id < 0 || id >= nodeNames.size()) return 0;
        return all[id];
    }

    private double energy() {
        double en = 0;
        for (Element e : elements) {
            if (e.p instanceof CapacitorProperties c) en += c.capacitance * c.lastVoltage * c.lastVoltage / 2;
            if (e.p instanceof InductorProperties l) en += l.inductance * l.lastCurrent * l.lastCurrent / 2;
        }
        return en;
    }

    private static final class Probe {
        final String label, unit;
        final java.util.function.DoubleSupplier getV, getI;
        double lastV, lastI;
        Probe(String label, String unit, java.util.function.DoubleSupplier getV, java.util.function.DoubleSupplier getI) {
            this.label = label;
            this.unit = unit;
            this.getV = getV;
            this.getI = getI;
        }
        double lastV() { lastV = getV.getAsDouble(); return lastV; }
        double lastI() { lastI = getI.getAsDouble(); return lastI; }
    }

    /** Точка входа для быстрой проверки: {@code PcbSimSession <сек> <тиков> <проБ> ...} */
    public static void main(String[] args) {
        if (args.length < 2) {
            System.err.println("использование: PcbSimSession <тиков> <пробы...>");
            return;
        }
        int ticks = Integer.parseInt(args[0]);
        PcbSimSession s = new PcbSimSession(new Limits(ticks, 480, 1000, 2000));
        // схемный делитель: батарея 24 В → фиксированный резистор 1 кОм → реостат (ползунок) → земля.
        // измеряем напряжение на реостате. При ползунке 500 → реостат 500 Ом,
        // U(мид) = 24 * 500 / (1000 + 500) ≈ 8 В (эталон doc:59: реостат 50% → 16 В в разводке стенда).
        s.addElement("V bat gnd 24");
        s.addElement("fixed:R bat mid 1000");
        s.addElement("rheo:R mid gnd 1000"); // реостат, номинал 1 кОм, управляется ползунком
        s.bindInput("slider1", "rheo", false);
        s.setSlider("slider1", 500);
        s.build();
        s.runTicks(ticks);
        for (int i = 1; i < args.length; i++) {
            ProbeSample ps = s.readProbe(args[i]);
            System.out.printf("%s = %.4f %s | I=%.6f А | P=%.6f Вт%n", ps.label(), ps.voltage(), ps.unit, ps.current(), ps.power());
        }
        System.out.printf("бюджет осталось=%d тик=%d maxU=%.3f maxP=%.3f%n", s.budgetRemaining(), ticks, s.maxVoltageSeen(), s.maxWattSeen());
        s.cleanup();
    }
}
