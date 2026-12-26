package ee.extras.pcb;

import ee.extras.pcb.sim.PcbSimSession;
import java.util.List;

/** Реальный EE solver, независимые сессии, защита бюджета и изолированный редакторский перевод. */
public final class PcbSimSessionCheck {
    private static PcbSimSession session(int ticks, double maxV, double maxW, long budget) {
        return new PcbSimSession(new PcbSimSession.Limits(ticks, maxV, maxW, budget));
    }
    public static void main(String[] args) {
        divider(); controls(); capacitor(); limits(); isolation(); invalid(); compiledAdapter();
        System.out.println("PCB isolated EE sim: 7/7 suites");
    }
    private static void divider() {
        try (var sim = session(4, 480, 1000, 50_000)) {
            sim.addElement("src:V bat gnd 24");
            sim.addElement("r1:R bat mid 1k"); sim.addElement("r2:R mid gnd 1000");
            sim.build(); reject(IllegalStateException.class, () -> sim.readProbe("V(mid,gnd)"));
            check(sim.runTicks(1) == 1, "Один тик");
            near(sim.readProbe("V(mid,gnd)").voltage(), 12, 0.001);
            near(sim.readProbe("V(bat,gnd)").voltage(), 24, 0.001);
            near(sim.readProbe("I(r2)").current(), 0.012, 0.000001);
            near(sim.readProbe("U(r2)").power(), 0.144, 0.000001);
            check(sim.budgetRemaining() > 0 && sim.budgetRemaining() < 50_000, "Бюджет реально расходуется");
            check(sim.runTicks(Integer.MAX_VALUE) == 3 && sim.timedOut() && sim.runTicks(1) == 0, "Тайм-аут всей сессии");
        }
    }
    private static void controls() {
        try (var sim = session(4, 480, 1000, 50_000)) {
            sim.addElement("src:V bat gnd 24"); sim.addElement("r1:R bat mid 1k");
            sim.addElement("r2:R mid gnd 1k"); sim.addElement("button:R bat out 1"); sim.addElement("load:R out gnd 1k");
            sim.bindInput("knob", "r2", false); sim.bindInput("btn", "button", true);
            sim.build(); sim.runTicks(1);
            near(sim.readProbe("V(mid,gnd)").voltage(), 12, 0.001);
            near(sim.readProbe("V(out,gnd)").voltage(), 0, 0.001);
            sim.setSlider("knob", 500); sim.pressButton("btn"); sim.runTicks(1);
            near(sim.readProbe("V(mid,gnd)").voltage(), 8, 0.001);
            near(sim.readProbe("V(out,gnd)").voltage(), 24, 0.001);
            sim.releaseButton("btn"); sim.runTicks(1);
            near(sim.readProbe("V(out,gnd)").voltage(), 0, 0.001);
            reject(IllegalArgumentException.class, () -> sim.setSlider("knob", Double.NaN));
        }
    }
    private static void capacitor() {
        try (var sim = session(4, 480, 1000, 50_000)) {
            sim.addElement("src:V bat gnd 24"); sim.addElement("r:R bat mid 1k");
            sim.addElement("c:C mid gnd 1000uF"); sim.build();
            check(sim.runTicks(1) == 1, "Тик RC: " + sim.failure());
            double v = 24 * (1 - Math.pow(1 + 0.05 / 8, -8)); // EE backward Euler, τ=1с
            near(sim.readProbe("V(mid,gnd)").voltage(), v, 0.0001);
            near(sim.readProbe("E").voltage(), 0.001 * v * v / 2, 0.000001);
            check(sim.runTicks(1) == 1, "Второй тик RC");
            near(sim.readProbe("V(mid,gnd)").voltage(), 24 * (1 - Math.pow(1 + 0.05 / 8, -16)), 0.0001);
            sim.cleanup(); sim.addElement("src:V bat gnd 24"); sim.addElement("r:R bat mid 1k"); sim.addElement("c:C mid gnd 1000uF");
            check(sim.runTicks(1) == 1, "Незаряженный RC после очистки");
            near(sim.readProbe("V(mid,gnd)").voltage(), v, 0.0001);
        }
    }
    private static void limits() {
        try (var sim = session(4, 480, 1000, 1)) {
            sim.addElement("V a gnd 24"); sim.addElement("R a gnd 1000"); sim.build();
            check(sim.runTicks(100) == 0 && sim.limited() && sim.failure().contains("операций") && sim.runTicks(1) == 0, "Бюджет до solver");
            reject(IllegalStateException.class, () -> sim.readProbe("V(a,gnd)"));
        }
        try (var sim = session(4, 10, 1000, 50_000)) {
            sim.addElement("V a gnd 24"); sim.addElement("R a gnd 1000"); sim.build();
            check(sim.runTicks(1) == 0 && sim.limited(), "Лимит напряжения");
        }
        try (var sim = session(4, 480, 0.1, 50_000)) {
            sim.addElement("V a gnd 24"); sim.addElement("R a gnd 1000"); sim.build();
            check(sim.runTicks(1) == 0 && sim.limited(), "Лимит мощности");
        }
    }
    private static void isolation() {
        try (var a = session(4, 480, 1000, 50_000); var b = session(4, 480, 1000, 50_000)) {
            a.addElement("V a gnd 24"); a.addElement("R a gnd 1000"); a.runTicks(1);
            b.addElement("V b gnd 3"); b.addElement("R b gnd 1000"); b.runTicks(1);
            near(a.readProbe("V(a,gnd)").voltage(),24,0.001); near(b.readProbe("V(b,gnd)").voltage(),3,0.001);
            reject(IllegalArgumentException.class, () -> b.readProbe("V(a)"));
            a.cleanup(); reject(IllegalStateException.class, () -> a.readProbe("V(a)"));
            a.addElement("V a gnd 5"); a.addElement("R a gnd 1000"); a.runTicks(1);
            near(a.readProbe("V(a,gnd)").voltage(),5,0.001);
            near(b.readProbe("V(b,gnd)").voltage(),3,0.001);
        }
    }
    private static void invalid() {
        reject(IllegalArgumentException.class, () -> session(1, Double.NaN, 1, 1));
        try (var sim = session(4, 480, 1000, 50_000)) {
            reject(IllegalArgumentException.class, () -> sim.addElement("D a b"));
            reject(IllegalArgumentException.class, () -> sim.addElement("R a b Infinity"));
            sim.addElement("src:V a b 24"); sim.addElement("load:R a b 1000");
            reject(IllegalArgumentException.class, () -> sim.addElement("load:R a b 1000"));
            reject(IllegalArgumentException.class, () -> sim.bindInput("bad", "src", true));
            sim.build(); reject(IllegalArgumentException.class, () -> sim.runTicks(-1));
            sim.runTicks(1);
            reject(IllegalArgumentException.class, () -> sim.readProbe("I(load,x)"));
            near(sim.readProbe("V(a,b)").voltage(),24,0.001);
        }
        try (var sim = session(4, 480, 1000, 50_000)) {
            sim.addElement("s1:V a b 24"); sim.addElement("s2:V a b 12"); sim.addElement("R a b 1000");
            check(sim.runTicks(1) == 0 && sim.failure() != null, "Противоречивый источник не считается решением");
        }
    }
    private static void compiledAdapter() {
        var parts = List.of(
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.TRACE, 0, 4, .01, 0, 0, 0),
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.TRACE, 5, 1, .01, 0, 0, 0),
                new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.RESISTOR, 4, 5, 1000, 0, 0, 0, false, 85, 0));
        try (var sim = PcbEditorSimulation.from(new PcbWiring.Compiled(parts, List.of(), null))) {
            check(sim.runTicks(1) == 1, "Перевод частей редактора: " + sim.failure());
            near(sim.readProbe("U(m85)").voltage(), 24 * 1000 / 1000.02, .001);
            near(sim.readProbe("I(trace0)").current(), sim.readProbe("I(trace1)").current(), 0.000001);
        }
        var unsupported = new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.L3_CPU, 0, 1, 1000, 0, 0, 0);
        reject(IllegalArgumentException.class, () -> PcbEditorSimulation.from(new PcbWiring.Compiled(List.of(unsupported), List.of(), null)));
        var floating = new PcbCircuitDevice.Part(PcbCircuitDevice.Kind.RESISTOR, 4, 5, 1000, 0, 0, 0);
        reject(IllegalArgumentException.class, () -> PcbEditorSimulation.from(new PcbWiring.Compiled(List.of(floating), List.of(), null)));
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static void reject(Class<? extends RuntimeException> expected, Runnable action) {
        try { action.run(); } catch (RuntimeException error) { if (expected.isInstance(error)) return; throw error; }
        throw new AssertionError("Ожидался отказ " + expected.getSimpleName());
    }
    private static void near(double actual, double expected, double tolerance) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > tolerance) {
            throw new AssertionError("Ожидалось " + expected + ", получено " + actual);
        }
    }
}
