package ee.extras.pcb;

import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.PcbCircuitDevice.Part;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.nbt.CompoundTag;

/** Электрические компоненты редактора и преобразование дорожек в узлы EE. */
final class PcbWiring {
    static final String KEY = "ElectricalParts";
    static final double[] OHMS = {10, 47, 100, 220, 470, 1000, 2200, 4700, 10000};
    static final int[] TIMER_TICKS = {20, 40, 100, 200, 400, 1200, 2400, 6000, 12000};
    static final int[] CLOCK_TICKS = {2, 4, 10, 20, 40, 100, 200, 1200, 12000};
    static final double[] VOLTS = {3, 5, 12, 24, 48, 96, 128, 230};
    static final Kind[] KINDS = Arrays.stream(PcbModules.ALL).map(PcbModules.Module::kind).toArray(Kind[]::new);
    static final String ERROR = "Проверьте выводы и контакты";
    static final String BUS_DUPLICATE = "Шина L3: повторяется имя модуля";
    static final String BUS_UNNAMED = "Шина L3: у модуля не задано имя";
    static final String BUS_OFF_BUS = "Шина L3: модуль не подключён к шине (вывод Ш)";
    private static final int CELLS = PcbTopology.CELLS;
    private static final int SIZE = PcbTopology.SIZE;

    /** moduleIndex — индекс детали в Compiled.parts, address — номер модуля внутри сети шины. */
    record BusBinding(int moduleIndex, String name, int address) {}
    private record BusComponent(int cell, int network, int partIndex) {}

    /** Результат разбора платы: детали для EE-симуляции, адреса модулей на шине или текст ошибки. */
    record Compiled(List<Part> parts, List<BusBinding> bus, String error) {}

    private PcbWiring() {}

    static int component(int type, int rotation, int resistance, int threshold, boolean normallyClosed) {
        return 1 + type + ((rotation & 3) << 8) + (resistance << 10) + (threshold << 14)
                + (normallyClosed ? 1 << 17 : 0);
    }

    static int type(int definition) { return (definition - 1) & 255; }
    static int rotation(int definition) { return ((definition - 1) >>> 8) & 3; }
    static boolean vertical(int definition) { return (rotation(definition) & 1) != 0; }
    static int resistance(int definition) { return ((definition - 1) >>> 10) & 15; }
    static int threshold(int definition) { return ((definition - 1) >>> 14) & 7; }
    static boolean normallyClosed(int definition) { return ((definition - 1) & (1 << 17)) != 0; }
    static boolean mirrored(int definition) { return ((definition - 1) & (1 << 18)) != 0; }
    static int mirror(int definition) { return 1 + ((definition - 1) ^ (1 << 18)); }
    static boolean valid(int definition) {
        return definition > 0 && definition <= 1 << 19 && type(definition) < KINDS.length
                && resistance(definition) < OHMS.length;
    }

    static int minimumLevel(int type) { return PcbModules.ALL[type].level(); }

    static int period(int type, int setting) {
        return (KINDS[type] == Kind.MECHANICAL_TIMER ? TIMER_TICKS : CLOCK_TICKS)[setting];
    }

    static int pinCell(int cell, int definition, int pin) {
        return PcbFootprint.pinCell(cell, definition, pin);
    }

    static boolean active(CompoundTag tag) {
        for (int value : tag.getIntArray(KEY)) if (value != 0) return true;
        return false;
    }

    static List<Part> compile(CompoundTag tag) {
        Compiled result = compileAll(tag);
        return result.error() == null ? result.parts() : null;
    }

    static Compiled compileAll(CompoundTag tag) {
        if (tag.getInt("Version") != PcbTopology.VERSION || !PcbFootprint.validate(tag) || !PcbParameters.valid(tag))
            return new Compiled(null, List.of(), ERROR);
        int[] definitions = Arrays.copyOf(tag.getIntArray(KEY), PcbTopology.MAX_LAYERS * CELLS);
        byte[] cells = tag.getByteArray("Cells");
        int size = PcbTopology.level(tag) * CELLS;
        if (cells.length < size) return new Compiled(null, List.of(), ERROR);
        int[] groups = new int[size];
        Arrays.fill(groups, -1);
        for (int i = 0; i < size; i++) {
            if (conductor(cells[i])) groups[i] = i;
        }
        for (int i = 0; i < size; i++) {
            if (groups[i] < 0) continue;
            int x = i % SIZE;
            int y = i % CELLS / SIZE;
            if (x > 0 && groups[i - 1] >= 0 && PcbTopology.connected(tag, i / CELLS, i % CELLS, i % CELLS - 1)) join(groups, i, i - 1);
            if (y > 0 && groups[i - SIZE] >= 0 && PcbTopology.connected(tag, i / CELLS, i % CELLS, i % CELLS - SIZE)) join(groups, i, i - SIZE);
            if (cells[i] == PcbTopology.VIA) {
                for (int j = i % CELLS; j < size; j += CELLS) {
                    if (groups[j] >= 0) join(groups, i, j);
                }
            }
        }
        // Сети шины L3: компоненты связности BUS-ячеек внутри слоя (переходы между слоями шине недоступны).
        int[] busGroups = busGroups(tag);
        List<Part> parts = new ArrayList<>();
        int[] nodes = new int[size];
        Arrays.fill(nodes, -1);
        boolean positioned = PcbTopology.positionedContacts(tag);
        int terminals = 0;
        for (int i = 0; i < size; i++) {
            if (cells[i] != PcbTopology.TERMINAL) continue;
            if ((!positioned && terminals == 4) || i >= CELLS || !edge(i)) return new Compiled(null, List.of(), ERROR);
            int group = root(groups, i);
            if (nodes[group] < 0) nodes[group] = terminals;
            else parts.add(new Part(Kind.TRACE, nodes[group], terminals, 1, 0, 0, 1));
            terminals++;
        }
        if (!positioned && terminals < 2) return new Compiled(null, List.of(), ERROR);
        int nextNode = positioned ? terminals : 4;
        java.util.Map<Integer, Integer> busNodes = new java.util.HashMap<>();
        List<BusComponent> busComponents = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            if (cells[i] != PcbTopology.COMPONENT) continue;
            int definition = definitions[i];
            int type = type(definition);
            int resistance = resistance(definition);
            int threshold = threshold(definition);
            if (!valid(definition))
                return new Compiled(null, List.of(), ERROR);
            Kind kind = KINDS[type];
            var module = PcbModules.get(definition);
            int busPin = module.busPin();
            int busNet = -1;
            int[] pins = new int[Math.max(4, module.pins())];
            for (int pin = 0; pin < module.pins(); pin++) {
                int neighbor = pinCell(i, definition, pin);
                if (busPin >= 0 && pin == busPin) {
                    if (neighbor < 0 || cells[neighbor] != PcbTopology.BUS) return new Compiled(null, List.of(), BUS_OFF_BUS);
                    int net = root(busGroups, neighbor);
                    Integer node = busNodes.get(net);
                    if (node == null) {
                        node = nextNode++;
                        busNodes.put(net, node);
                    }
                    pins[pin] = node;
                    busNet = net;
                    continue;
                }
                if (neighbor < 0 || groups[neighbor] < 0) return new Compiled(null, List.of(), ERROR);
                int group = root(groups, neighbor);
                if (nodes[group] < 0) nodes[group] = nextNode++;
                pins[pin] = nodes[group];
            }
            if (busPin >= 0) busComponents.add(new BusComponent(i, busNet, parts.size()));
            var parameters = PcbParameters.get(tag, i);
            double nominal = PcbParameters.nominal(definition, parameters);
            double limit = PcbParameters.threshold(definition, parameters) * (PcbParameters.amps(module) ? 100 : 1);
            boolean normallyClosed = false;
            // Адресуемая полоса L3 — один электротехнический узел (Ш/П/З), её 5 секций управляются программно.
            int sectionCount = kind == Kind.L3_STRIP ? 1 : module.sections();
            for (int section = 0; section < sectionCount; section++) {
                int first = kind == Kind.SEVEN_SEGMENT ? section : module.sections() > 1 && kind != Kind.L3_STRIP ? section * 2 : 0;
                int a = pins[first], b = pins[kind == Kind.SEVEN_SEGMENT ? 7 : first + 1];
                int inputA = module.sections() > 1 ? 0 : pins[2];
                int inputB = module.sections() > 1 ? 0 : switch (kind) {
                    case MECHANICAL_TIMER -> pins[0];
                    case TRANSISTOR -> pins[1];
                    case LATCHING_RELAY -> pins[4];
                    default -> pins[3];
                };
                int alternate = switch (kind) {
                    case RELAY -> pins[4];
                    case LATCHING_RELAY -> pins[3];
                    default -> -1;
                };
                double ohms = module.timed() ? OHMS[resistance] : nominal;
            if (busPin >= 0) ohms = 1e9; // OPEN: модуль L3 без электрики, ветка не потребляет ток
                if (kind == Kind.COMPARATOR || kind == Kind.CLOCK || kind == Kind.CREATE_INTERFACE) {
                    a = pins[kind == Kind.COMPARATOR ? 3 : kind == Kind.CREATE_INTERFACE ? 3 : 2];
                    b = pins[kind == Kind.COMPARATOR ? 4 : kind == Kind.CREATE_INTERFACE ? 4 : 3];
                    inputA = pins[kind == Kind.CREATE_INTERFACE ? 1 : 0];
                    inputB = pins[kind == Kind.CREATE_INTERFACE ? 2 : 1];
                    alternate = kind == Kind.COMPARATOR ? pins[2] : -1;
                    ohms = 10000;
                }
                if (kind == Kind.BUZZER) { ohms=1000; limit=3; }
                if (kind == Kind.CONNECTOR_8) { a=pins[0]; b=pins[8]; ohms=.01; }
                if (kind == Kind.OPTOCOUPLER) { alternate=pins[4]; ohms=1000; }
                if (kind.sensor()) { a=pins[1]; b=pins[2]; inputA=pins[0]; ohms=10000; }
                if (PcbLogic.chip(kind)) { a=pins[module.pins()-2]; b=pins[module.pins()-1]; ohms=10000; }
                Part part = new Part(kind, a, b, ohms, inputA, inputB,
                        module.timed() ? Math.round(nominal * 20) : limit, normallyClosed, i, type, alternate,(PcbLogic.chip(kind) || kind == Kind.CONNECTOR_8) ? java.util.Arrays.copyOf(pins,module.pins()) : kind == Kind.CREATE_INTERFACE ? new int[]{pins[0]} : new int[0]);
                if (!part.valid() || parts.size() == 64) return new Compiled(null, List.of(), ERROR);
                parts.add(part);
            }
        }
        List<BusBinding> bus = new ArrayList<>();
        if (!busComponents.isEmpty()) {
            java.util.Map<Integer, Integer> counters = new java.util.HashMap<>();
            java.util.Map<Integer, java.util.Set<String>> seen = new java.util.HashMap<>();
            for (BusComponent component : busComponents) {
                int net = component.network();
                String name = PcbModuleBusNames.get(tag, component.cell());
                if (name.isEmpty()) return new Compiled(null, List.of(), BUS_UNNAMED);
                var names = seen.computeIfAbsent(net, key -> new java.util.HashSet<>());
                if (!names.add(name)) return new Compiled(null, List.of(), BUS_DUPLICATE);
                int address = counters.getOrDefault(net, 0);
                counters.put(net, address + 1);
                bus.add(new BusBinding(component.partIndex(), name, address));
            }
        }
        return parts.isEmpty() || parts.size() > 64 ? new Compiled(null, List.of(), ERROR)
                : new Compiled(List.copyOf(parts), List.copyOf(bus), null);
    }

    static int componentOrdinal(int[] definitions, int index) {
        int ordinal = 0;
        for (int i = 0; i < index; i++) if (definitions[i] != 0) ordinal += PcbModules.get(definitions[i]).sections();
        return ordinal;
    }

    private static int[] busGroups(CompoundTag tag) {
        byte[] cells = tag.getByteArray("Cells");
        int size = PcbTopology.level(tag) * CELLS;
        if (cells.length < size) return null;
        int[] busGroups = new int[size];
        Arrays.fill(busGroups, -1);
        for (int i = 0; i < size; i++) if (cells[i] == PcbTopology.BUS) busGroups[i] = i;
        for (int i = 0; i < size; i++) {
            if (busGroups[i] < 0) continue;
            int x = i % SIZE;
            int y = i % CELLS / SIZE;
            if (x > 0 && busGroups[i - 1] >= 0 && PcbTopology.connected(tag, i / CELLS, i % CELLS, i % CELLS - 1)) join(busGroups, i, i - 1);
            if (y > 0 && busGroups[i - SIZE] >= 0 && PcbTopology.connected(tag, i / CELLS, i % CELLS, i % CELLS - SIZE)) join(busGroups, i, i - SIZE);
        }
        return busGroups;
    }

    /** Занято ли имя другим модулем на той же сети шины (для проверки при переименовании). */
    static boolean busNameTaken(CompoundTag tag, int index, String name) {
        if (name.isEmpty()) return false;
        int[] definitions = tag.getIntArray(KEY);
        if (index < 0 || index >= definitions.length || !valid(definitions[index])) return false;
        int busPin = PcbModules.get(definitions[index]).busPin();
        if (busPin < 0) return false;
        int pinCell = pinCell(index, definitions[index], busPin);
        int[] groups = busGroups(tag);
        if (groups == null || pinCell < 0 || pinCell >= groups.length || groups[pinCell] < 0) return false;
        int net = root(groups, pinCell);
        for (int i = 0; i < definitions.length; i++) {
            if (i == index || definitions[i] == 0 || !valid(definitions[i])) continue;
            int otherBus = PcbModules.get(definitions[i]).busPin();
            if (otherBus < 0) continue;
            int otherCell = pinCell(i, definitions[i], otherBus);
            if (otherCell < 0 || otherCell >= groups.length || groups[otherCell] < 0) continue;
            if (root(groups, otherCell) != net) continue;
            if (name.equals(PcbModuleBusNames.get(tag, i))) return true;
        }
        return false;
    }

    static boolean conductor(int cell) {
        return cell == PcbTopology.TRACE || cell == PcbTopology.VIA || cell == PcbTopology.TERMINAL;
    }

    private static boolean edge(int i) {
        return neighbor(i, false, -1) < 0 || neighbor(i, false, 1) < 0
                || neighbor(i, true, -1) < 0 || neighbor(i, true, 1) < 0;
    }

    private static int neighbor(int i, boolean vertical, int sign) {
        int axis = vertical ? i % CELLS / SIZE : i % SIZE;
        int next = axis + sign;
        return next >= 0 && next < SIZE ? i + sign * (vertical ? SIZE : 1) : -1;
    }

    private static int root(int[] groups, int i) {
        while (i != groups[i]) {
            groups[i] = groups[groups[i]];
            i = groups[i];
        }
        return i;
    }

    private static void join(int[] groups, int a, int b) {
        groups[root(groups, a)] = root(groups, b);
    }
}
