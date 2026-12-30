package ee.extras.pcb;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;

/** Проверка индекса шины использует тот же компилятор платы, что и игровой блок. */
public final class PcbBusBindingIndexCheck {
    private static final int ANCHOR = 85;

    private PcbBusBindingIndexCheck() {}

    public static void main(String[] args) {
        checkBinding(false);
        checkBinding(true);
        // Неведомое имя не должно выглядеть как законное нулевое значение.
        var device = new PcbCircuitDevice(null, BlockPos.ZERO, null, null);
        if (device.readBusReg(0, "nope", null, 0) != -1) {
            throw new AssertionError("Неизвестный модуль должен возвращать -1");
        }
        System.out.println("PCB bus binding/unknown module: 3/3");
    }

    private static void checkBinding(boolean leadingTrace) {
        CompoundTag tag = PcbTopology.create(3);
        if (leadingTrace) {
            // Соединённые контакты на левом крае добавляют TRACE до деталей модулей.
            PcbTopology.set(tag, 0, 0, PcbTopology.TERMINAL);
            PcbTopology.set(tag, 0, PcbTopology.SIZE, PcbTopology.TERMINAL);
        }

        int type = java.util.Arrays.asList(PcbWiring.KINDS).indexOf(PcbCircuitDevice.Kind.L3_STRIP);
        if (type < 0) throw new AssertionError("Нет типа полосы L3");
        int definition = PcbWiring.component(type, 0, 5, 3, false);
        PcbTopology.set(tag, 0, ANCHOR, PcbTopology.COMPONENT);
        PcbTopology.setPart(tag, 0, ANCHOR, definition);
        PcbTopology.set(tag, 0, PcbWiring.pinCell(ANCHOR, definition, 0), PcbTopology.BUS);
        for (int pin = 1; pin <= 2; pin++) {
            PcbTopology.set(tag, 0, PcbWiring.pinCell(ANCHOR, definition, pin), PcbTopology.TRACE);
        }
        PcbModuleBusNames.put(tag, ANCHOR, "strip");
        PcbModuleIds.ensure(tag, ANCHOR);

        PcbWiring.Compiled compiled = PcbWiring.compileAll(tag);
        if (compiled.error() != null) throw new AssertionError(compiled.error());
        int expected = leadingTrace ? 1 : 0;
        if (!compiled.bus().equals(List.of(new PcbWiring.BusBinding(expected, "strip", 0)))) {
            throw new AssertionError("Неверная привязка шины: " + compiled.bus());
        }
        var part = compiled.parts().get(expected);
        if (part.kind() != PcbCircuitDevice.Kind.L3_STRIP || part.moduleIndex() != ANCHOR) {
            throw new AssertionError("Привязка не указывает на полосу с исходным якорем");
        }
        if (leadingTrace && compiled.parts().getFirst().kind() != PcbCircuitDevice.Kind.TRACE) {
            throw new AssertionError("Нет контрольной детали перед полосой");
        }
    }
}
