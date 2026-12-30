package ee.extras.devtest;

import ee.extras.pcb.PcbCircuitDevice;
import ee.extras.pcb.PcbTopology;
import ee.extras.pcb.sim.PcbSimSession;
import java.util.Arrays;
import net.minecraft.nbt.CompoundTag;

/** Два реально скомпилированных модуля 1 кОм + 1 кОм между t0/t1; один — реостат. */
public final class PcbSimEditorFixture {
    static final int RESISTOR = 7 * 16 + 5, RHEOSTAT = 6 * 16 + 10;
    static final int NONLINEAR = 7 * 16 + 10;
    static final String VOLTAGE = "U(m" + RHEOSTAT + ")", CURRENT = "I(m" + RHEOSTAT + ")";
    private PcbSimEditorFixture() {}

    static CompoundTag design() {
        var tag = PcbTopology.create(1);
        for (int x = 0; x <= 4; x++) PcbTopology.set(tag, 0, 7 * 16 + x, x == 0 ? PcbTopology.TERMINAL : PcbTopology.TRACE);
        for (int x = 6; x <= 9; x++) PcbTopology.set(tag, 0, 7 * 16 + x, PcbTopology.TRACE);
        for (int x = 12; x <= 15; x++) PcbTopology.set(tag, 0, 7 * 16 + x, x == 15 ? PcbTopology.TERMINAL : PcbTopology.TRACE);
        add(tag, RESISTOR, PcbCircuitDevice.Kind.RESISTOR);
        add(tag, RHEOSTAT, PcbCircuitDevice.Kind.RHEOSTAT);
        return tag;
    }

    /** Два реально скомпилированных модуля 1 кОм + нелинейный (DIODE/LED) между t0/t1. */
    static CompoundTag nonlinear(boolean led) {
        var tag = PcbTopology.create(2);
        for (int x = 0; x <= 15; x++) {
            PcbTopology.set(tag, 0, 7 * 16 + x, x == 0 || x == 15 ? PcbTopology.TERMINAL : PcbTopology.TRACE);
        }
        add(tag, RESISTOR, PcbCircuitDevice.Kind.RESISTOR);
        add(tag, NONLINEAR, led ? PcbCircuitDevice.Kind.LED : PcbCircuitDevice.Kind.DIODE);
        return tag;
    }

    /** Независимый расчёт для всей цепи m122: {напряжение, ток, мощность}. */
    static double[] expected(boolean led) {
        double g = 1e-9 / .05 * Math.exp(16) + 1e-11 / (.05 / 8);
        double cs = g * .8 - 1e-9 * (Math.exp(16) - 1) - 1e-11 / (.05 / 8) * .8;
        double i = (24 * g - cs) / (1 + (1000 + (led ? 1000 : .01)) * g);
        double u = 24 - 1000 * i;
        return new double[]{u, i, u * i};
    }
    private static void add(CompoundTag tag, int anchor, PcbCircuitDevice.Kind kind) {
        try {
            Class<?> wiring = Class.forName("ee.extras.pcb.PcbWiring");
            var kinds = wiring.getDeclaredField("KINDS"); kinds.setAccessible(true);
            int type = Arrays.asList((PcbCircuitDevice.Kind[]) kinds.get(null)).indexOf(kind);
            if (type < 0) throw new IllegalStateException("Нет компонента " + kind);
            int def = (int) call(wiring, "component", new Class<?>[]{int.class,int.class,int.class,int.class,boolean.class}, type,0,5,3,false);
            PcbTopology.set(tag, 0, anchor, PcbTopology.COMPONENT);
            call(PcbTopology.class,"setPart",new Class<?>[]{CompoundTag.class,int.class,int.class,int.class},tag,0,anchor,def);
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }
    private static Object call(Class<?> type, String name, Class<?>[] signature, Object... args) throws ReflectiveOperationException {
        var method = type.getDeclaredMethod(name, signature); method.setAccessible(true);
        return method.invoke(null, args);
    }
    public static void main(String[] args) throws ReflectiveOperationException {
        CompoundTag tag = design();
        Class<?> wiring = Class.forName("ee.extras.pcb.PcbWiring");
        Object compiled = call(wiring,"compileAll",new Class<?>[]{CompoundTag.class},tag);
        Class<?> adapter = Class.forName("ee.extras.pcb.PcbEditorSimulation");
        try (var sim = (PcbSimSession) call(adapter,"from",new Class<?>[]{compiled.getClass()},compiled)) {
            if (sim.runTicks(20) != 20) throw new AssertionError("Fixture не решилась: " + sim.failure());
            near(sim.readProbe(VOLTAGE).voltage(),12); near(sim.readProbe(CURRENT).current(),.012);
            sim.setSlider("knob" + RHEOSTAT,500);
            if (sim.runTicks(20) != 20) throw new AssertionError("Fixture не решилась после ввода: " + sim.failure());
            near(sim.readProbe(VOLTAGE).voltage(),8); near(sim.readProbe(CURRENT).current(),.016);
        }
        System.out.println("PCB actual editor fixture: 12V/0.012A -> 8V/0.016A");
    }
    private static void near(double actual, double expected) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > 1e-6) throw new AssertionError("Ожидалось " + expected + ", получено " + actual);
    }
}
