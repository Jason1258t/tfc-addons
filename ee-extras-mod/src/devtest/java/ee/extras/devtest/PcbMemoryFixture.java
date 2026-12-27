package ee.extras.devtest;

import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.PcbTopology;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;

/**
 * Действительный чертёж L3 для проверок памяти: процессор, физический клок, два ОЗУ и две
 * энергонезависимые памяти. Шина — слой 0; питание П — слой 1; земля З — слой 2; обе сети
 * выходят на настоящие краевые клеммы (0 — «+» и разрешение клока, 1 — «−»).
 * Один и тот же чертёж используется offline-проверкой и живым сценарием.
 */
public final class PcbMemoryFixture {
    public static final int CPU = 34, CLOCK = 108, RAM1 = 145, RAM2 = 150, NVRAM1 = 155, NVRAM2 = 193;
    /** Клеммы платы: 0 — плюс питания и разрешение клока, 1 — земля. */
    public static final int PLUS_TERMINAL = 249, MINUS_TERMINAL = 255;
    /** Два дисплея L3 (необязательные, для проверки именованной записи «без чужого эффекта»). */
    public static final int DISPLAY1 = 40, DISPLAY2 = 202;
    private static final int SIZE = 16, LAYER_BUS = 0, LAYER_PLUS = 1, LAYER_MINUS = 2;

    private static Class<?> internal(String s) {
        try { return Class.forName("ee.extras.pcb." + s); }
        catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
    }
    private static final Class<?> WIRING = internal("PcbWiring"), MODULES = internal("PcbModules"), NAMES = internal("PcbModuleBusNames"), FOOTPRINT = internal("PcbFootprint");
    private static void check(boolean ok, String message) { if (!ok) throw new IllegalStateException("memory fixture: " + message); }

    /** Модуль чертежа: якорь, тип, имя на шине (пусто — без шины). */
    private record Module(int anchor, Kind kind, String name, String[] pinNets) {}
    private record Part(Module module, int pin, int cell, String net) {}

    private static Kind[] kinds() {
        try {
            var f = WIRING.getDeclaredField("KINDS"); f.setAccessible(true);
            return (Kind[]) f.get(null);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static int[] neighbors(int p) {
        return new int[] {p % 16 > 0 ? p - 1 : -1, p % 16 < 15 ? p + 1 : -1, p >= 16 ? p - 16 : -1, p < 240 ? p + 16 : -1};
    }

    /** Чертёж с памятью (процессор, клок, 2 ОЗУ, 2 NVRAM). */
    public static CompoundTag topology() { return topology(false); }

    /** Собрать чертёж; проверяет компиляцию и реальные узлы питания/шины. {@code displays} добавляет два дисплея d1/d2. */
    public static CompoundTag topology(boolean displays) {
        // Сети выводов: Ш — шина, П — плюс, З — земля; нерасписанные выводы остаются свободными.
        List<Module> modules = List.of(
                new Module(CPU, Kind.L3_CPU, "cpu", new String[] {"bus", "free", "free", "free", "free", "free", "free"}),
                new Module(CLOCK, Kind.CLOCK, "", new String[] {"plus", "free", "plus", "minus"}),
                new Module(RAM1, Kind.L3_RAM, "ram1", new String[] {"bus", "plus", "minus"}),
                new Module(RAM2, Kind.L3_RAM, "ram2", new String[] {"bus", "plus", "minus"}),
                new Module(NVRAM1, Kind.L3_NVRAM, "nvram1", new String[] {"bus", "plus", "minus"}),
                new Module(NVRAM2, Kind.L3_NVRAM, "nvram2", new String[] {"bus", "plus", "minus"}));
        if (displays) {
            modules = new ArrayList<>(modules);
            modules.add(new Module(DISPLAY1, Kind.L3_DISPLAY, "d1", new String[] {"bus", "free", "free"}));
            modules.add(new Module(DISPLAY2, Kind.L3_DISPLAY, "d2", new String[] {"bus", "free", "free"}));
        }
        return topology(modules, displays ? 7 : 5);
    }

    public static final int INPUT_DISPLAY1 = 193, INPUT_DISPLAY2 = 202;
    /** Независимая схема проверки настоящих событий клавиатуры и кнопок через CPU. */
    public static CompoundTag inputTopology() {
        return topology(List.of(
                new Module(CPU, Kind.L3_CPU, "cpu", new String[] {"bus", "free", "free", "free", "free", "free", "free"}),
                new Module(CLOCK, Kind.CLOCK, "", new String[] {"plus", "free", "plus", "minus"}),
                new Module(RAM1, Kind.L3_RAM, "ram1", new String[] {"bus", "plus", "minus"}),
                new Module(40, Kind.L3_KEYBOARD, "kbd", new String[] {"bus", "plus", "minus"}),
                new Module(150, Kind.L3_BUTTON, "btn", new String[] {"bus", "plus", "minus"}),
                new Module(155, Kind.L3_BUTTON, "other", new String[] {"bus", "plus", "minus"}),
                new Module(INPUT_DISPLAY1, Kind.L3_DISPLAY, "d1", new String[] {"bus", "free", "free"}),
                new Module(INPUT_DISPLAY2, Kind.L3_DISPLAY, "d2", new String[] {"bus", "free", "free"})), 7);
    }

    /** Три L3 сенсора на одной именованной шине, физический клок и ОЗУ для результата VM. */
    public static CompoundTag sensorTopology() {
        return topology(List.of(
                new Module(CPU, Kind.L3_CPU, "cpu", new String[] {"bus", "free", "free", "free", "free", "free", "free"}),
                new Module(CLOCK, Kind.CLOCK, "", new String[] {"plus", "free", "plus", "minus"}),
                new Module(RAM1, Kind.L3_RAM, "ram1", new String[] {"bus", "plus", "minus"}),
                new Module(RAM2, Kind.L3_TEMPERATURE_SENSOR, "temp", new String[] {"bus", "plus", "minus"}),
                new Module(NVRAM1, Kind.L3_LIGHT_SENSOR, "light", new String[] {"bus", "plus", "minus"}),
                new Module(NVRAM2, Kind.L3_ROTATION_SENSOR, "rpm", new String[] {"bus", "plus", "minus"}),
                new Module(DISPLAY1, Kind.L3_DISPLAY, "d1", new String[] {"bus", "free", "free"}),
                new Module(DISPLAY2, Kind.L3_DISPLAY, "d2", new String[] {"bus", "free", "free"})), 7);
    }

    private static CompoundTag topology(List<Module> modules, int busSize) {
        CompoundTag tag = PcbTopology.create(3);
        Set<Integer> bodies = new HashSet<>();
        List<Part> parts = new ArrayList<>();
        Kind[] kinds = kinds();
        for (Module module : modules) {
            int type = List.of(kinds).indexOf(module.kind());
            int definition = PcbModulesTest.call(WIRING, null, "component", type, 0, 5, 3, false);
            Object model = PcbModulesTest.call(MODULES, null, "get", definition);
            int width = PcbModulesTest.call(model.getClass(), model, "width"), height = PcbModulesTest.call(model.getClass(), model, "height");
            int bus = PcbModulesTest.call(model.getClass(), model, "busPin"), count = PcbModulesTest.call(model.getClass(), model, "pins");
            check(module.pinNets().length == count, "pin nets of " + module.kind());
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++)
                check(bodies.add(module.anchor() + 16 * y + x), "body overlap at " + module.kind());
            PcbTopology.set(tag, 0, module.anchor(), PcbTopology.COMPONENT);
            PcbModulesTest.call(PcbTopology.class, null, "setPart", tag, 0, module.anchor(), definition);
            if (bus >= 0) check(module.pinNets()[bus].equals("bus"), "bus pin of " + module.kind());
            if (!module.name().isEmpty()) PcbModulesTest.call(NAMES, null, "put", tag, module.anchor(), module.name());
            for (int pin = 0; pin < count; pin++) {
                int cell = PcbModulesTest.call(WIRING, null, "pinCell", module.anchor(), definition, pin);
                check(cell >= 0, "pin cell of " + module.kind() + " pin " + pin);
                parts.add(new Part(module, pin, cell, module.pinNets()[pin]));
            }
        }
        Set<Integer> terminals = Set.of(PLUS_TERMINAL, MINUS_TERMINAL);
        Set<Integer> pins = new HashSet<>();
        Map<String, List<Integer>> nets = new HashMap<>();
        for (Part part : parts) {
            pins.add(part.cell());
            if (part.net().equals("free")) PcbTopology.set(tag, 0, part.cell(), PcbTopology.TRACE); // свободный вывод
            else nets.computeIfAbsent(part.net(), k -> new ArrayList<>()).add(part.cell());
        }
        check(nets.get("bus").size() == busSize && nets.get("plus").size() == 6 && nets.get("minus").size() == 5, "net sizes " + nets);
        // Клеммы и входы слоёв питания.
        PcbTopology.set(tag, 0, PLUS_TERMINAL, PcbTopology.TERMINAL);
        PcbTopology.set(tag, 0, MINUS_TERMINAL, PcbTopology.TERMINAL);
        int plusEntry = PLUS_TERMINAL + 1, minusEntry = MINUS_TERMINAL - 1;
        Set<Integer> obstacles = new HashSet<>(pins);
        obstacles.addAll(terminals);
        Set<Integer> busObstacles = new HashSet<>(obstacles);
        busObstacles.addAll(bodies);
        route(tag, LAYER_BUS, "bus", -1, nets.get("bus"), busObstacles, Set.of());
        route(tag, LAYER_PLUS, "plus", plusEntry, nets.get("plus"), obstacles, Set.of(minusEntry));
        route(tag, LAYER_MINUS, "minus", minusEntry, nets.get("minus"), obstacles, Set.of(plusEntry));
        PcbModulesTest.call(FOOTPRINT, null, "rebuildPinCuts", tag);
        Object result = PcbModulesTest.call(WIRING, null, "compileAll", tag);
        String error = PcbModulesTest.call(result.getClass(), result, "error");
        check(error == null, "compile: " + error);
        return tag;
    }

    /**
     * Провести сеть: BFS по слою от входа (для шины вход — первый её вывод) до всех выводов сети.
     * Непроходимы занятые клетки этого слоя, чужие выводы и клеммы (для шины — также корпуса)
     * и вход другого слоя питания.
     */
    private static void route(CompoundTag tag, int layer, String kind, int entry, List<Integer> targets, Set<Integer> obstacles, Set<Integer> otherEntries) {
        Set<Integer> used = new HashSet<>();
        int[] prev = new int[256];
        var queue = new ArrayDeque<Integer>();
        java.util.Arrays.fill(prev, -2);
        int start = entry >= 0 ? entry : targets.get(0);
        prev[start] = -1;
        used.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            int p = queue.remove();
            for (int n : neighbors(p)) {
                if (n < 0 || prev[n] != -2 || used.contains(n) || otherEntries.contains(n)) continue;
                // Свои выводы проходимы, прочие препятствия — нет.
                if (obstacles.contains(n) && !targets.contains(n)) continue;
                prev[n] = p;
                queue.add(n);
            }
        }
        for (int target : targets) {
            check(prev[target] != -2, "no path to " + kind + " pin " + target);
            for (int p = target; p != -1 && !used.contains(p); p = prev[p]) used.add(p);
        }
        for (int cell : used) PcbTopology.set(tag, layer, cell, layer == LAYER_BUS ? PcbTopology.BUS : PcbTopology.TRACE);
        if (layer != LAYER_BUS) {
            // Выводы и вход сети соединяют слой 0 (VIA) со своим слоем питания.
            for (int cell : targets) PcbTopology.set(tag, 0, cell, PcbTopology.VIA);
            PcbTopology.set(tag, 0, start, PcbTopology.VIA);
        }
    }
}
