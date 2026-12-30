package ee.extras.pcb;

import ee.extras.pcb.sim.PcbSimSession;

/** Изолированный перевод скомпилированной схемы редактора в поддерживаемые модели EE. */
final class PcbEditorSimulation {
    private PcbEditorSimulation() {}

    static PcbSimSession from(PcbWiring.Compiled compiled) {
        if (compiled.error() != null) throw new IllegalArgumentException(compiled.error());
        // Виртуальный источник подключён к первым двум внешним контактам, не к выдуманной сети.
        for (int terminal = 0; terminal < 2; terminal++) {
            int node = terminal;
            if (compiled.parts().stream().noneMatch(p -> p.a() == node || p.b() == node)) {
                throw new IllegalArgumentException("Проба: подключите цепь к двум первым контактам t0 и t1");
            }
        }
        var sim = new PcbSimSession(new PcbSimSession.Limits(100, 480, 1000, 50_000));
        try {
            int ordinal = 0;
            for (var part : compiled.parts()) {
                String a = name(part.a()), b = name(part.b());
                // TRACE не имеет moduleIndex; каждый скомпилированный участок получает отдельное имя.
                String base = part.kind() == PcbCircuitDevice.Kind.TRACE ? "trace" + ordinal : "m" + part.moduleIndex();
                ordinal++;
                switch (part.kind()) {
                    case RESISTOR -> sim.addElement(base + ":R " + a + " " + b + " " + part.ohms());
                    case TRACE -> sim.addElement(base + ":R " + a + " " + b + " 0.01");
                    case LAMP -> sim.addElement(base + ":R " + a + " " + b + " " + PcbCircuitDevice.indicatorResistance(part.ohms()));
                    case DIODE -> addDiode(sim, base, a, b, 0.01, ordinal);
                    // Только одиночный светодиод; LED_PANEL/LED_STRIP/SEVEN_SEGMENT/L3_STRIP не подменяем.
                    case LED -> addDiode(sim, base, a, b, PcbCircuitDevice.indicatorResistance(part.ohms()), ordinal);
                    case CAPACITOR -> sim.addElement(base + ":C " + a + " " + b + " " + (part.ohms() / 1000.0));
                    case BUTTON -> {
                        sim.addElement(base + ":R " + a + " " + b + " " + part.ohms());
                        sim.bindInput("btn" + part.moduleIndex(), base, true);
                    }
                    case RHEOSTAT -> {
                        sim.addElement(base + ":R " + a + " " + b + " " + part.ohms());
                        sim.bindInput("knob" + part.moduleIndex(), base, false);
                    }
                    // Никакого подменного резистора вместо диодов, реле, логики, шины и защит.
                    default -> throw new IllegalArgumentException("Проба: модель «" + part.kind() + "» пока не поддерживается");
                }
            }
            sim.addElement("src:V t0 t1 24");
            sim.build();
            return sim;
        } catch (RuntimeException error) {
            sim.cleanup();
            throw error;
        }
    }

    private static void addDiode(PcbSimSession sim, String base, String anode, String cathode, double sense, int ordinal) {
        // Как в PcbCircuitDevice: анод -> DiodeProperties -> ветвь -> sense/балласт -> катод.
        String branch = "bd" + ordinal;
        String diode = base + "_d", senseResistor = base + "_s";
        sim.addElement(diode + ":D " + anode + " " + branch);
        sim.addElement(senseResistor + ":R " + branch + " " + cathode + " " + sense);
        sim.addSeriesGroup(base, anode, cathode, senseResistor, diode, senseResistor);
    }

    private static String name(int node) { return node < 4 ? "t" + node : "n" + node; }
}
