package ee.extras.pcb;

import java.util.Arrays;

/** Production topology mutations at board edges; no Minecraft world required. */
public final class PcbL1L2FootprintCheck {
    private PcbL1L2FootprintCheck() {}

    public static void main(String[] args) {
        int checked = 0;
        for (int type = 0; type < PcbModules.ALL.length; type++) {
            var module = PcbModules.ALL[type];
            if (module.level() > 2) continue;
            for (int rotation = 0; rotation < 4; rotation++) for (boolean mirror : new boolean[]{false, true}) {
                int definition = PcbWiring.component(type, rotation, 5, 3, false);
                if (mirror) definition = PcbWiring.mirror(definition);
                int maxX = PcbTopology.SIZE - PcbFootprint.width(definition);
                int maxY = PcbTopology.SIZE - PcbFootprint.height(definition);
                for (int x : new int[]{0, maxX / 2, maxX}) for (int y : new int[]{0, maxY / 2, maxY}) {
                    int anchor = y * PcbTopology.SIZE + x;
                    var tag = PcbTopology.create(module.level());
                    if (!PcbFootprint.canPlace(tag, 0, anchor, definition, -1)) throw new AssertionError("Cannot place empty board: " + module.kind());
                    PcbTopology.set(tag, 0, anchor, PcbTopology.COMPONENT);
                    PcbTopology.setPart(tag, 0, anchor, definition);
                    if (!PcbFootprint.validate(tag)) throw new AssertionError("Invalid footprint: " + module.kind());
                    if (PcbFootprint.canPlace(tag, 0, anchor, definition, -1)) throw new AssertionError("Overlapping placement accepted: " + module.kind());
                    if (maxX < PcbTopology.SIZE - 1 && PcbFootprint.canPlace(tag, 0, maxX + 1, definition, -1)) throw new AssertionError("Out-of-board body accepted: " + module.kind());
                    byte[] expected = new byte[PcbTopology.CELLS * PcbTopology.MAX_LAYERS];
                    for (int a = 0; a < module.pins(); a++) for (int b = a + 1; b < module.pins(); b++) {
                        if (module.kind() != PcbCircuitDevice.Kind.SEVEN_SEGMENT && module.sections() > 1 && a / 2 == b / 2) continue;
                        int first = PcbFootprint.pinCell(anchor, definition, a), second = PcbFootprint.pinCell(anchor, definition, b);
                        if (first < 0 || second < 0) continue;
                        for (int direction = 0; direction < 4; direction++) if (PcbTopology.neighbor(first, direction) == second) {
                            if (PcbTopology.connected(tag, 0, first, second)) throw new AssertionError("Adjacent independent pins shorted: " + module.kind());
                            expected[first] |= (byte)(1 << direction);
                            expected[second] |= (byte)(1 << (direction ^ 1));
                        }
                    }
                    if (!Arrays.equals(expected, tag.getByteArray(PcbTopology.PIN_EDGES))) throw new AssertionError("Wrong pin cuts: " + module.kind());
                    if (!Arrays.equals(expected, PcbTopology.normalize(tag, module.level()).getByteArray(PcbTopology.PIN_EDGES))) throw new AssertionError("Wrong reloaded pin cuts: " + module.kind());
                    PcbTopology.set(tag, 0, anchor, PcbTopology.EMPTY);
                    if (!Arrays.equals(new byte[expected.length], tag.getByteArray(PcbTopology.PIN_EDGES))) throw new AssertionError("Stale cut: " + module.kind());
                    checked++;
                }
            }
        }
        // The same terminal/part topology used by the editor's CHECK/BUILD path.
        int resistor = PcbWiring.component(0, 0, 5, 3, false);
        var edge = PcbTopology.create(1);
        PcbTopology.set(edge, 0, 14, PcbTopology.TERMINAL);
        PcbTopology.set(edge, 0, 240, PcbTopology.TERMINAL);
        PcbTopology.set(edge, 0, 15, PcbTopology.COMPONENT);
        PcbTopology.setPart(edge, 0, 15, resistor);
        if (PcbWiring.compileAll(edge).error() == null) throw new AssertionError("Missing off-board pin compiled");
        var center = PcbTopology.create(1);
        PcbTopology.set(center, 0, 0, PcbTopology.TERMINAL);
        PcbTopology.set(center, 0, 1, PcbTopology.COMPONENT);
        PcbTopology.setPart(center, 0, 1, resistor);
        PcbTopology.set(center, 0, 2, PcbTopology.TERMINAL);
        // Both terminals are on the top edge; the resistor must be compiled, not shorted.
        var compiled = PcbWiring.compileAll(center);
        if (compiled.error() != null || compiled.parts().size() != 1 || compiled.parts().getFirst().kind() != PcbCircuitDevice.Kind.RESISTOR || compiled.parts().getFirst().a() == compiled.parts().getFirst().b()) throw new AssertionError("Valid resistor with two separate terminals did not compile");
        System.out.println("PCB compile: off-board rejection and separate valid terminals 2/2");
        System.out.println("PCB L1/L2 edge placement, rotation, mirror, pin cuts, normalize and removal: " + checked + "/" + checked);
    }
}
