package ee.extras.pcb;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.SimpleElectricalDevice;
import com.george_vi.electroenergetics.foundation.electrical_properties.CapacitorProperties;
import com.george_vi.electroenergetics.foundation.electrical_properties.DiodeProperties;
import com.george_vi.electroenergetics.simulation.electrical_properties.ElectricalProperties;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.BridgeCollector;
import com.george_vi.electroenergetics.simulation.CircuitBuilder;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ee.extras.pcb.lang.Token;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import ee.extras.pcb.lang.Bytecode;
import ee.extras.pcb.lang.Compiler;
import ee.extras.pcb.lang.CompilerError;
import ee.extras.pcb.lang.LangError;
import ee.extras.pcb.lang.Lexer;
import ee.extras.pcb.lang.ModuleContract;
import ee.extras.pcb.lang.Parser;
import ee.extras.pcb.lang.Program;

/** Схема платы в общей матрице EE. Внешние узлы нумеруются в порядке контактов на плате. */
public final class PcbCircuitDevice extends SimpleElectricalDevice {
    private static final int LEGACY_TERMINALS = 4;
    static final int MAX_TERMINALS = 4 * (PcbTopology.SIZE - 1);
    private static final int MAX_PARTS = 64;
    private static final int MAX_NODES = MAX_TERMINALS + PcbTopology.CELLS * PcbTopology.MAX_LAYERS + MAX_PARTS; // +узлы сетей шины L3
    private static final double CONTACT = 0.01;
    private static final double OPEN = 1e9;
    private static final double CAPACITOR_ESR = 0.1;
    private static final double DIODE_SENSE = 0.01;
    private static final double OVERLOAD_TICKS = 40;
    private static final double INDICATOR_MIN_OHMS = 220;
    private static final int L3_TIMER_MAX_PERIOD = 12000;
    static final int DISPLAY_ROWS = 4;
    static final int DISPLAY_MAX_COLS = 20;

    static double indicatorResistance(double ohms) {
        return Math.max(INDICATOR_MIN_OHMS, ohms);
    }

    public enum Rating {
        L1(48, 12, 0.5), L2(128, 48, 1), L3(230, 120, 2);

        public final double volts;
        public final double watts;
        public final double amps;

        Rating(double volts, double watts, double amps) {
            this.volts = volts;
            this.watts = watts;
            this.amps = amps;
        }
    }

    private record Circuit(List<Part> parts, int terminals, int[] groups, int[] highVoltageGroups, ElectricalProperties[] reactive, boolean hasCapacitor) {
        Circuit(List<Part> parts, int terminals) {
            this(List.copyOf(parts), terminals, terminalGroups(parts), highVoltageGroups(parts), reactiveParts(parts),
                    parts.stream().anyMatch(part -> part.kind == Kind.CAPACITOR));
        }

        private static ElectricalProperties[] reactiveParts(List<Part> parts) {
            ElectricalProperties[] properties = new ElectricalProperties[parts.size()];
            for (int i = 0; i < parts.size(); i++) {
                Part part = parts.get(i);
                if (part.kind == Kind.CAPACITOR) {
                    var capacitor = new CapacitorProperties();
                    capacitor.capacitance = part.ohms / 1000;
                    properties[i] = capacitor;
                } else if (part.kind == Kind.DIODE || part.kind.led()) {
                    properties[i] = new DiodeProperties();
                }
            }
            return properties;
        }

        private static int[] terminalGroups(List<Part> parts) {
            int[] group = new int[MAX_NODES];
            for (int i = 0; i < group.length; i++) group[i] = i;
            for (Part part : parts) {
                if (part.kind != Kind.CONNECTOR_8) join(group, part.a, part.b);
                // ВВ-вторичка изолирована внутри корпуса. Её полюса не объединяются в общий
                // низковольтный контур; подключённая обычная деталь проверяется по прежнему пределу.
                if (part.kind == Kind.BRIDGE_RECTIFIER || part.kind == Kind.VOLTAGE_REGULATOR) { join(group,part.a,part.coilA); join(group,part.a,part.coilB); }
                if(part.kind == Kind.OPTOCOUPLER) { join(group,part.coilA,part.coilB); join(group,part.coilA,part.alternate); }
                if(part.kind.sensor()) join(group,part.a,part.coilA);
                if (part.kind == Kind.CREATE_INTERFACE) {
                    join(group, part.a, part.coilA);
                    join(group, part.a, part.coilB);
                }
                if (part.kind.controlled()) join(group, part.coilA, part.coilB);
                if (part.windingInput()) join(group, part.a, part.coilA);
                if (part.kind == Kind.LATCHING_RELAY) { join(group, part.coilA, part.alternate); join(group, part.coilB, part.alternate); }
                if (PcbLogic.chip(part.kind)) for (int pin : part.pins) join(group,part.a,pin);
                if (part.poweredLogic()) { join(group,part.a,part.coilA); join(group,part.a,part.logicOutput()); if (part.kind == Kind.COMPARATOR) join(group,part.a,part.coilB); }
                if (part.kind.potentiometer()) join(group, part.a, part.coilA);
                if (part.changeover()) join(group, part.a, part.alternateNode());
            }
            return group;
        }

        private static int[] highVoltageGroups(List<Part> parts) {
            int[] groups=terminalGroups(parts);
            for (Part part:parts) if (part.kind == Kind.STEP_UP_TRANSFORMER) join(groups,part.coilA,part.coilB);
            return groups;
        }

        private static void join(int[] group, int a, int b) {
            int old = group[b];
            int replacement = group[a];
            for (int i = 0; i < group.length; i++) if (group[i] == old) group[i] = replacement;
        }
    }

    private final PcbOnboardTransformer onboardPower;
    private PcbCreateInterface[] createInterfaces = new PcbCreateInterface[MAX_PARTS];
    private PcbOptocoupler[] optos = new PcbOptocoupler[MAX_PARTS];
    private PcbSensor[] sensors = new PcbSensor[MAX_PARTS];
    private PcbVoltageRegulator[] regulators = new PcbVoltageRegulator[MAX_PARTS];
    private PcbBridgeRectifier[] bridges = new PcbBridgeRectifier[MAX_PARTS];
    private PcbStepUpTransformer[] stepUps = new PcbStepUpTransformer[MAX_PARTS];
    private Circuit collectedCircuit;
    private CircuitBuilder collectedBuilder;
    private volatile Circuit circuit = new Circuit(List.of(), LEGACY_TERMINALS);
    private static int[] defaultPositions() {
        int[] values = new int[MAX_PARTS];
        java.util.Arrays.fill(values, 50);
        return values;
    }

    private volatile int[] logicWords = new int[MAX_PARTS], logicInputs = new int[MAX_PARTS];
    private volatile java.util.List<PcbWiring.BusBinding> busBindings = java.util.List.of();
    private boolean legacyBindingsMissing;
    private boolean legacyBindingRecoveryTried;
    private volatile java.util.Map<Integer, PcbCpuDevice> cpus = new java.util.HashMap<>();
    private volatile long logicHigh, logicPowered;
    private static final double LOGIC_DRIVER_OHMS = 100;
    private volatile long windingHigh;
    private volatile long[] timerDue = new long[MAX_PARTS];
    private long pausedClocks;
    private volatile int[] positions = defaultPositions();
    private long buttonUntil;
    private volatile boolean switched;
    private volatile long switches;
    private volatile long pressedComponents;
    private final long[] buttonExpiries = new long[MAX_PARTS];
    private volatile boolean powered;
    private volatile long closedMask;
    private volatile long latchedMask;
    private volatile double[] controlVoltages = new double[0];
    private volatile long blownFuses;
    private volatile boolean pressed;
    private boolean toggleRequested;
    private double indicatorVoltage;
    private volatile boolean burnt;
    private Rating rating = Rating.L1;
    private double overload;
    private double measuredWatts;
    private Kind meterKind;
    private double meterValue;
    /** Адресуемая память данных по индексу детали: ОЗУ и энергонезависимая, отдельный экземпляр на модуль. */
    private volatile PcbMemory[] memories = new PcbMemory[MAX_PARTS];
    /** Нажатие адресуемой кнопки L3 по индексу модуля: читается в текущем тике. */
    private volatile boolean[] l3ButtonPressed = new boolean[PcbTopology.CELLS * PcbTopology.MAX_LAYERS];
    /** Последнее измеренное значение адресуемого датчика L3 по индексу модуля: 0..1000, только чтение. */
    private volatile int[] l3SensorValue = new int[PcbTopology.CELLS * PcbTopology.MAX_LAYERS];
    /** Программируемый таймер L3: период и остаток в тиках, флаг завершения 0/1 по индексу модуля. */
    private volatile int[] l3TimerPeriod = new int[PcbTopology.CELLS * PcbTopology.MAX_LAYERS];
    private volatile int[] l3TimerLeft = new int[PcbTopology.CELLS * PcbTopology.MAX_LAYERS];
    private volatile int[] l3TimerDone = new int[PcbTopology.CELLS * PcbTopology.MAX_LAYERS];
    /** Буфер дисплея L3: четыре строки по 20 символов и курсор для каждого модуля топологии. */
    private volatile String[][] l3DisplayText = emptyDisplayText();
    private volatile int[] l3DisplayCursorRow = new int[PcbTopology.CELLS * PcbTopology.MAX_LAYERS];
    private volatile int[] l3DisplayCursorCol = new int[PcbTopology.CELLS * PcbTopology.MAX_LAYERS];
    /** Код последней нажатой клавиши адресуемой клавиатуры L3 по индексу модуля: 0 — ninguna (отпущена), 1..16 — клавиша. */
    private volatile int[] l3KeyboardCode = new int[PcbTopology.CELLS * PcbTopology.MAX_LAYERS];
    /** Клавиатура нажата в текущем тике: используется для сброса кода при отпускании клавиши. */
    private volatile boolean[] l3KeyboardPressedThisTick = new boolean[PcbTopology.CELLS * PcbTopology.MAX_LAYERS];
    /** Значения секций адресуемой полосы L3 по модулю: strip[0..4], 0 — выключена, 1..1000 — уровень яркости. */
    private volatile int[][] l3Strip = new int[MAX_PARTS][STRIP_SECTIONS];
    /** Число секций у адресуемой полосы 2×5. */
    static final int STRIP_SECTIONS = 5;
    /** Код последней ошибки шины полосы: 0 — ок, 1 — модуль не найден/не полоса, 2 — секция вне 0..4. */
    private volatile int stripError = 0;
    /** Программное число, записанное процессором L3 в адаптер Create (.value) по индексу детали. */
    private volatile int[] l3CreateValue = new int[MAX_PARTS];
    /** Программный текст, записанный процессором L3 в адаптер Create (.text) по индексу детали. */
    private volatile String[] l3CreateText = new String[MAX_PARTS];

    private static String[][] emptyDisplayText() {
        String[][] text = new String[PcbTopology.CELLS * PcbTopology.MAX_LAYERS][DISPLAY_ROWS];
        for (String[] lines : text) java.util.Arrays.fill(lines, "");
        return text;
    }

    private static String[] emptyDisplayLines() {
        String[] lines = new String[DISPLAY_ROWS];
        java.util.Arrays.fill(lines, "");
        return lines;
    }

    private void resetL3Displays() {
        l3DisplayText = emptyDisplayText();
        java.util.Arrays.fill(l3DisplayCursorRow, 0);
        java.util.Arrays.fill(l3DisplayCursorCol, 0);
    }

    public PcbCircuitDevice(Level level, BlockPos pos, DevicesSavedData devices, SimulatedDeviceType<?> type) {
        super(level, pos, devices, type);
        onboardPower = new PcbOnboardTransformer(pos);
    }

    public enum Kind {
        TRACE, RESISTOR, RELAY, BUTTON, SWITCH, LAMP, REDSTONE_IN, REDSTONE_OUT,
        CAPACITOR, DIODE, FUSE, VOLTMETER, AMMETER, TRANSISTOR, LED, RHEOSTAT, POTENTIOMETER, MECHANICAL_TIMER, CLOCK, LED_PANEL, LED_STRIP, LATCHING_RELAY, THREE_POSITION_SWITCH, COMPARATOR, D_FLIP_FLOP, COUNTER, REGISTER, DECODER, ONBOARD_TRANSFORMER, STEP_UP_TRANSFORMER, BRIDGE_RECTIFIER, VOLTAGE_REGULATOR, TEMPERATURE_SENSOR, LIGHT_SENSOR, ROTATION_SENSOR, OPTOCOUPLER, CONNECTOR_8, ROTARY_KNOB, BUZZER, SEVEN_SEGMENT, LOGIC_GATES, CREATE_INTERFACE, L3_CPU, L3_RAM, L3_KEYBOARD, L3_DISPLAY, L3_TIMER, L3_EEPROM, L3_BUTTON, L3_KNOB, L3_TEMPERATURE_SENSOR, L3_LIGHT_SENSOR, L3_ROTATION_SENSOR, L3_CC_PORT, L3_STRIP, L3_NVRAM, L3_EXTERNAL_LABEL;

        boolean busModule() { return this == L3_CPU || this == L3_RAM || this == L3_KEYBOARD || this == L3_DISPLAY || this == L3_TIMER || this == L3_EEPROM || this == L3_BUTTON || this == L3_KNOB || this == L3_TEMPERATURE_SENSOR || this == L3_LIGHT_SENSOR || this == L3_ROTATION_SENSOR || this == L3_CC_PORT || this == L3_STRIP || this == L3_NVRAM || this == L3_EXTERNAL_LABEL; }

        /** Адресуемая память данных: ОЗУ либо энергонезависимая (не ПЗУ программы). */
        boolean memory() { return this == L3_RAM || this == L3_NVRAM; }

        boolean potentiometer() { return this == POTENTIOMETER || this == ROTARY_KNOB; }

        boolean l3Sensor() { return this == L3_TEMPERATURE_SENSOR || this == L3_LIGHT_SENSOR || this == L3_ROTATION_SENSOR; }

        boolean sensor() { return this == TEMPERATURE_SENSOR || this == LIGHT_SENSOR || this == ROTATION_SENSOR || l3Sensor(); }

        boolean supply() { return this == ONBOARD_TRANSFORMER; }

        boolean led() { return this == LED || this == LED_PANEL || this == LED_STRIP || this == SEVEN_SEGMENT || this == L3_STRIP; }

        boolean controlled() {
            return this == RELAY || this == TRANSISTOR;
        }
    }

    public record Part(Kind kind, int a, int b, double ohms, int coilA, int coilB, double threshold,
                       boolean normallyClosed, int moduleIndex, int moduleType, int alternate, int[] pins) {
        public Part { pins = pins == null ? new int[0] : pins.clone(); }
        @Override public int[] pins() { return pins.clone(); }
        public Part(Kind kind,int a,int b,double ohms,int coilA,int coilB,double threshold,boolean normallyClosed,int moduleIndex,int moduleType,int alternate) {
            this(kind,a,b,ohms,coilA,coilB,threshold,normallyClosed,moduleIndex,moduleType,alternate,new int[0]);
        }
        public Part(Kind kind, int a, int b, double ohms, int coilA, int coilB, double threshold, boolean normallyClosed, int moduleIndex, int moduleType) {
            this(kind, a, b, ohms, coilA, coilB, threshold, normallyClosed, moduleIndex, moduleType, -1);
        }

        public Part(Kind kind, int a, int b, double ohms, int coilA, int coilB, double threshold, boolean normallyClosed) {
            this(kind, a, b, ohms, coilA, coilB, threshold, normallyClosed, -1, -1);
        }

        public Part(Kind kind, int a, int b, double ohms, int coilA, int coilB, double threshold) {
            this(kind, a, b, ohms, coilA, coilB, threshold, false);
        }

        boolean poweredLogic() { return kind == Kind.COMPARATOR || kind == Kind.CLOCK; }
        int logicOutput() { return kind == Kind.COMPARATOR ? alternate : coilB; }
        boolean windingInput() { return kind == Kind.MECHANICAL_TIMER && moduleIndex >= 0; }
        boolean changeover() { return moduleIndex >= 0 && (kind == Kind.SWITCH || kind == Kind.THREE_POSITION_SWITCH || kind == Kind.RELAY && alternate >= 0); }
        int alternateNode() { return kind == Kind.SWITCH || kind == Kind.THREE_POSITION_SWITCH ? coilA : alternate; }

        boolean valid() {
            return kind != null
                    && (moduleIndex == -1 && moduleType == -1 || moduleIndex >= 0 && moduleIndex < PcbTopology.CELLS * PcbTopology.MAX_LAYERS
                            && moduleType >= 0 && moduleType < PcbModules.ALL.length && PcbModules.ALL[moduleType].kind() == kind)
                    && node(a) && node(b) && (a != b || kind == Kind.CONNECTOR_8)
                    && (!PcbLogic.chip(kind) || pins.length == PcbLogic.pins(kind) && java.util.Arrays.stream(pins).allMatch(Part::node) && a == pins[pins.length-2] && b == pins[pins.length-1])
                    && (kind != Kind.CONNECTOR_8 || pins.length == 9 && java.util.Arrays.stream(pins).allMatch(Part::node) && moduleIndex >= 0 && moduleIndex < PcbTopology.CELLS && a == pins[0] && b == pins[8])
                    && Double.isFinite(ohms) && ohms >= CONTACT && ohms <= OPEN
                    && (!kind.supply() || threshold >= 1 && threshold <= 48)
                    && Double.isFinite(threshold) && threshold > 0 && threshold <= (kind == Kind.MECHANICAL_TIMER || kind == Kind.CLOCK ? 12000 : 10000)
                    && (kind != Kind.CLOCK && kind != Kind.MECHANICAL_TIMER || threshold >= 2 && threshold == Math.rint(threshold))
                    && (!windingInput() || node(coilA) && coilA != a && coilB == a)
                    && (!changeover() || node(alternateNode()) && alternateNode() != a && alternateNode() != b)
                    && (alternate == -1 || (kind == Kind.RELAY || kind == Kind.LATCHING_RELAY || kind == Kind.COMPARATOR || kind == Kind.OPTOCOUPLER) && node(alternate))
                    && (!poweredLogic() || node(coilA) && node(coilB) && node(logicOutput()))
                    && (kind != Kind.LATCHING_RELAY || node(coilA) && node(coilB) && node(alternate) && coilA != alternate && coilB != alternate)
                    && (kind != Kind.OPTOCOUPLER || node(coilA) && node(coilB) && node(alternate) && a != coilA && a != coilB && a != alternate && b != coilA && b != coilB && b != alternate)
                    && (kind != Kind.CREATE_INTERFACE || node(coilA) && node(coilB))
                    && (!kind.sensor() || node(coilA))
                    && (!kind.potentiometer() || node(coilA) && coilA != a && coilA != b)
                    && (kind != Kind.BRIDGE_RECTIFIER && kind != Kind.VOLTAGE_REGULATOR || node(coilA) && node(coilB))
                    && (kind != Kind.STEP_UP_TRANSFORMER || node(coilA) && node(coilB) && coilA != coilB
                            && coilA != a && coilA != b && coilB != a && coilB != b)
                    && (!kind.controlled() || node(coilA) && node(coilB) && coilA != coilB);
        }

        private static boolean node(int index) {
            return index >= 0 && index < MAX_NODES;
        }
    }

    public void setCircuit(List<Part> parts) {
        setCircuit(parts, Rating.L1, LEGACY_TERMINALS, List.of());
    }

    public void setCircuit(List<Part> parts, Rating rating) {
        setCircuit(parts, rating, LEGACY_TERMINALS, List.of());
    }

    void setCircuit(List<Part> parts, Rating rating, int terminals) {
        setCircuit(parts, rating, terminals, List.of());
    }

    /** Адреса модулей на шине L3 после последней сборки (индекс модуля, имя, адрес в сети шины). */
    java.util.List<PcbWiring.BusBinding> busBindings() {
        return busBindings;
    }

    void setCircuit(List<Part> parts, Rating rating, List<PcbWiring.BusBinding> bus) {
        setCircuit(parts, rating, LEGACY_TERMINALS, bus);
    }

    void setCircuit(List<Part> parts, Rating rating, int terminals, List<PcbWiring.BusBinding> bus) {
        busBindings = bus == null ? List.of() : List.copyOf(bus);
        legacyBindingsMissing = false;
        legacyBindingRecoveryTried = false;
        if (parts.size() > MAX_PARTS || parts.stream().anyMatch(part -> !part.valid()) || parts.stream().filter(part -> part.kind.supply()).count() > 1) {
            throw new IllegalArgumentException("Недопустимая схема платы");
        }
        onboardPower.reset();
        resetStepUps(parts);
        positions = defaultPositions();
        timerDue = new long[MAX_PARTS];
        windingHigh = 0;
        logicHigh = logicPowered = 0;
        logicWords = new int[MAX_PARTS]; logicInputs = new int[MAX_PARTS];
        pausedClocks = 0;
        closedMask = 0;
        latchedMask = 0;
        blownFuses = 0;
        switches = 0;
        pressedComponents = 0;
        java.util.Arrays.fill(buttonExpiries, 0);
        java.util.Arrays.fill(l3ButtonPressed, false);
        java.util.Arrays.fill(l3SensorValue, 0);
        java.util.Arrays.fill(l3TimerPeriod, 0);
        java.util.Arrays.fill(l3TimerLeft, 0);
        java.util.Arrays.fill(l3TimerDone, 0);
        resetL3Displays();
        java.util.Arrays.fill(l3KeyboardCode, 0);
        java.util.Arrays.fill(l3KeyboardPressedThisTick, false);
        for (int i = 0; i < l3Strip.length; i++) java.util.Arrays.fill(l3Strip[i], 0);
        stripError = 0;
        java.util.Arrays.fill(l3CreateValue, 0);
        java.util.Arrays.fill(l3CreateText, null);
        this.rating = rating;
        circuit = new Circuit(parts, terminals);
        rebuildCpus(parts);
        registerCircuitNodes(parts);
        deviceSD.setDirty();
    }

    /** Зарегистрировать все узлы схемы в InfrastructureSavedData, чтобы DevTest.wire видел части платы после setCircuit. */
    private void registerCircuitNodes(List<Part> parts) {
        Set<Integer> nodes = new LinkedHashSet<>();
        for (Part part : parts) {
            nodes.add(part.a);
            nodes.add(part.b);
            if (part.coilA >= 0) nodes.add(part.coilA);
            if (part.coilB >= 0) nodes.add(part.coilB);
            if (part.alternate >= 0) nodes.add(part.alternate);
            for (int pin : part.pins) if (pin >= 0) nodes.add(pin);
            if (part.poweredLogic()) nodes.add(part.logicOutput());
        }
        InfrastructureSavedData.load((ServerLevel) level).registerOrUpdateNodes(pos, new java.util.ArrayList<>(nodes));
    }

    /** (Пере)создать устройства процессора для всех частей L3_CPU на плате. */
    private void rebuildCpus(List<Part> parts) {
        var next = new java.util.HashMap<Integer, PcbCpuDevice>();
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            if (part.kind == Kind.L3_CPU && part.moduleIndex >= 0) {
                PcbCpuDevice existing = cpus.get(part.moduleIndex);
                if (existing == null) existing = new PcbCpuDevice(part.moduleIndex, pos, level, this);
                existing.refreshModules();
                next.put(part.moduleIndex, existing);
            }
        }
        cpus = next;
    }

    private void resetStepUps(List<Part> parts) {
        stepUps = new PcbStepUpTransformer[MAX_PARTS];
        bridges = new PcbBridgeRectifier[MAX_PARTS];
        createInterfaces = new PcbCreateInterface[MAX_PARTS];
        memories = new PcbMemory[MAX_PARTS];
        for (int i = 0; i < parts.size(); i++) if (parts.get(i).kind.memory()) memories[i] = PcbMemory.create(parts.get(i).kind);
        for (int i = 0; i < parts.size(); i++) {
            if (parts.get(i).kind == Kind.CREATE_INTERFACE) createInterfaces[i] = new PcbCreateInterface(pos, i);
        }
        optos = new PcbOptocoupler[MAX_PARTS];
        for(int i=0;i<parts.size();i++) if(parts.get(i).kind == Kind.OPTOCOUPLER) optos[i]=new PcbOptocoupler(pos,i);
        sensors = new PcbSensor[MAX_PARTS];
        for(int i=0;i<parts.size();i++) if(parts.get(i).kind.sensor()) sensors[i]=new PcbSensor(level,pos,i);
        regulators = new PcbVoltageRegulator[MAX_PARTS];
        for (int i=0;i<parts.size();i++) if(parts.get(i).kind == Kind.VOLTAGE_REGULATOR) regulators[i]=new PcbVoltageRegulator(pos,i);
        for (int i=0;i<parts.size();i++) if (parts.get(i).kind == Kind.BRIDGE_RECTIFIER) bridges[i] = new PcbBridgeRectifier(pos,MAX_NODES + MAX_PARTS * 3 + i * 4);
        for (int i=0;i<parts.size();i++) if (parts.get(i).kind == Kind.STEP_UP_TRANSFORMER) stepUps[i] = new PcbStepUpTransformer(pos,i);
    }

    public void interact(boolean toggle, long now) {
        if (burnt) return;
        if (toggle) {
            toggleRequested = !toggleRequested;
        } else {
            buttonUntil = now + 20;
        }
    }

    void interactComponent(int ordinal, long now) { interactComponent(ordinal, now, false, -1); }

    String interactComponent(int ordinal, long now, boolean reset) { interactComponent(ordinal, now, reset, -1); return null; }

    String interactComponent(int ordinal, long now, boolean reset, int keyCode) {
        if (burnt) return null;
        for (int i = 0; i < circuit.parts.size(); i++) {
            Kind kind = circuit.parts.get(i).kind;
            if (kind == Kind.TRACE || ordinal-- != 0) continue;
            if (kind == Kind.CREATE_INTERFACE) return createInterfaces[i].status();
            if (kind == Kind.OPTOCOUPLER) return optos[i].status();
            if (kind.sensor()) return sensors[i].status();
            if (kind == Kind.VOLTAGE_REGULATOR) return regulators[i].status();
            if (kind == Kind.STEP_UP_TRANSFORMER) return stepUps[i].status();
            if (kind.supply()) return onboardPower.status(circuit.parts.get(i).threshold);
            if (kind == Kind.SWITCH) {
                switches ^= 1L << i;
                deviceSD.setDirty();
            } else if (kind == Kind.BUTTON || kind == Kind.L3_BUTTON) {
                buttonExpiries[i] = now + 20;
            } else if (kind == Kind.L3_KEYBOARD && keyCode >= 1) {
                // Нажатие клавиши клавиатуры L3: фиксирует код нажатой клавиши до следующего тика.
                int mi = circuit.parts.get(i).moduleIndex;
                l3KeyboardPressedThisTick[mi] = true;
                l3KeyboardCode[mi] = keyCode;
                deviceSD.setDirty();
            } else if (kind == Kind.MECHANICAL_TIMER || kind == Kind.CLOCK) {
                long[] copy = timerDue.clone();
                copy[i] = kind == Kind.MECHANICAL_TIMER ? (reset ? 0 : now + (long) circuit.parts.get(i).threshold) : 0;
                timerDue = copy;
                if (kind == Kind.CLOCK) {
                    if (reset) pausedClocks &= ~(1L << i);
                    else pausedClocks ^= 1L << i;
                }
                deviceSD.setDirty();
                if (kind == Kind.MECHANICAL_TIMER) return reset ? "Таймер отменён" : "Таймер заведён";
                return (pausedClocks & (1L << i)) != 0 ? "Клок остановлен" : reset ? "Фаза клока сброшена" : "Клок запущен";
            }
            return null;
        }
        return null;
    }

    boolean adjustComponent(int ordinal, int value) {
        if (burnt || value < 0 || value > 100) return false;
        for (int i = 0; i < circuit.parts.size(); i++) {
            Kind kind = circuit.parts.get(i).kind;
            if (kind == Kind.TRACE || ordinal-- != 0) continue;
            if (kind != Kind.RHEOSTAT && !kind.potentiometer() && kind != Kind.THREE_POSITION_SWITCH && kind != Kind.L3_KNOB) return false;
            int[] copy = positions.clone();
            copy[i] = kind == Kind.THREE_POSITION_SWITCH ? selectorPosition(value) : value;
            positions = copy;
            deviceSD.setDirty();
            return true;
        }
        return false;
    }

    static int selectorPosition(int value) { return value < 34 ? 0 : value > 66 ? 100 : 50; }

    private double segmentResistance(Part part, int index, boolean upper) {
        double fraction = positions[index] / 100.0;
        return Math.max(CONTACT, part.ohms * (upper ? 1 - fraction : fraction));
    }

    @Override
    public void preTick(BridgeCollector collector) {
        if (burnt) return;
        Circuit current = circuit;
        collectedCircuit = current;
        collectedBuilder = collector.getCircuitBuilder();
        var builder = collector.builder(pos);
        List<Part> parts = current.parts;
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            if (part.kind == Kind.CONNECTOR_8) { PcbConnector.preTick(collector,part,pos); continue; }
            if (part.kind.supply()) { onboardPower.preTick(collector, part); continue; }
            if (part.kind == Kind.STEP_UP_TRANSFORMER) { stepUps[i].preTick(collector,part); continue; }
            if (part.kind == Kind.CREATE_INTERFACE) {
                createInterfaces[i].preTick(collector, part);
                continue;
            }
            if (part.kind == Kind.OPTOCOUPLER) { optos[i].preTick(collector,part); continue; }
            if (part.kind.sensor()) { sensors[i].preTick(collector,part); continue; }
            if (part.kind == Kind.VOLTAGE_REGULATOR) { regulators[i].preTick(collector,part); continue; }
            if (part.kind == Kind.BRIDGE_RECTIFIER) { bridges[i].preTick(collector,part); continue; }
            if (part.kind.memory()) { memories[i].preTick(collector, part, pos); continue; } // память данных: нагрузка между П и З
            if (part.kind.busModule() && !part.kind.l3Sensor()) continue; // L3: пассивен, без электрики до отдельной задачи; датчики L3 измеряют реальное значение
            int branch = MAX_NODES + i;
            double sense = senseResistance(part);
            int returnNode = part.kind.potentiometer() ? part.coilA : part.b;
            builder.node(branch).resistor(branch, returnNode, sense);
            if (current.reactive[i] != null) {
                boolean diode = part.kind == Kind.DIODE || part.kind.led();
                // DiodeProperties EE считает прямым напряжение n2−n1: анод — второй узел.
                builder.connect(diode ? branch : part.a, diode ? part.a : branch, current.reactive[i]);
            } else {
                builder.resistor(part.a, branch, resistance(part, i) - sense);
            }
            if (PcbLogic.chip(part.kind)) {
                int inputs=PcbLogic.inputs(part.kind);
                // EE хранит одно ребро на пару узлов: каждый вход имеет собственную ветвь.
                for (int input=0;input<inputs;input++) {
                    int inputNode=15000+8*i+input;
                    builder.node(inputNode).resistor(part.pins[input],inputNode,OPEN/2)
                            .resistor(inputNode,part.b,OPEN/2);
                }
                for (int output=0;output<PcbLogic.outputs(part.kind);output++)
                    builder.resistor(part.pins[inputs+output],chipRail(part,i,output),logicResistance(i));
            }
            if (part.poweredLogic()) {
                // Прямое ребро вход—земля затирает нижнюю ветвь внешнего потенциометра.
                int inputNode=14000+2*i;
                builder.node(inputNode).resistor(part.coilA,inputNode,OPEN/2).resistor(inputNode,part.b,OPEN/2);
                if (part.kind == Kind.COMPARATOR) builder.node(inputNode+1).resistor(part.coilB,inputNode+1,OPEN/2).resistor(inputNode+1,part.b,OPEN/2);
                builder.resistor(part.logicOutput(),logicRail(part,i),logicResistance(i));
            }
            if (part.windingInput()) builder.resistor(part.coilA, part.a, part.ohms);
            if (part.kind.potentiometer()) {
                builder.resistor(part.coilA, part.b, segmentResistance(part, i, true));
            }
            if (part.changeover()) {
                int alternate = MAX_NODES + MAX_PARTS * 2 + i;
                double ohms = part.kind == Kind.THREE_POSITION_SWITCH ? (positions[i] == 100 ? CONTACT : OPEN)
                        : resistance(part, i) == CONTACT ? OPEN : CONTACT;
                builder.node(alternate).resistor(part.a, alternate, ohms - CONTACT / 2).resistor(alternate, part.alternateNode(), CONTACT / 2);
            }
            if (part.kind == Kind.LATCHING_RELAY) {
                builder.resistor(part.coilA, part.alternate, part.ohms).resistor(part.coilB, part.alternate, part.ohms);
            }
            if (part.kind.controlled()) {
                int coil = MAX_NODES + MAX_PARTS + i;
                double half = coilResistance(part) / 2;
                builder.node(coil).resistor(part.coilA, coil, half).resistor(coil, part.coilB, half);
            }
        }
    }

    private int chipRail(Part part,int index,int output) {
        return (logicPowered & (1L<<index))!=0 && PcbLogic.output(part.kind,logicWords[index],output) ? part.a : part.b;
    }

    private int logicRail(Part part,int index) {
        long bit=1L<<index;
        return (logicPowered & logicHigh & bit)!=0 ? part.a : part.b;
    }

    private double logicResistance(int index) { return (logicPowered & (1L<<index))!=0 ? LOGIC_DRIVER_OHMS : OPEN; }

    private static double coilResistance(Part part) {
        return part.kind == Kind.RELAY ? part.ohms : OPEN;
    }

    private static double senseResistance(Part part) {
        return switch (part.kind) {
            case CAPACITOR -> CAPACITOR_ESR;
            case DIODE -> DIODE_SENSE;
            case LED, LED_PANEL, LED_STRIP, SEVEN_SEGMENT -> indicatorResistance(part.ohms);
            default -> CONTACT / 2;
        };
    }

    private boolean switchActive(int index) { return switched != ((switches & (1L << index)) != 0); }

    private double resistance(Part part, int index) {
        long bit = 1L << index;
        return switch (part.kind) {
            case TRACE, AMMETER -> CONTACT;
            case RHEOSTAT, POTENTIOMETER, ROTARY_KNOB -> segmentResistance(part, index, false);
            // У индикатора есть встроенный балласт, в том числе на уже установленных платах.
            case LAMP -> indicatorResistance(part.ohms);
            case VOLTMETER, REDSTONE_OUT -> OPEN;
            case BUTTON -> pressed || (pressedComponents & bit) != 0 ? CONTACT : OPEN;
            case SWITCH -> switchActive(index) ? CONTACT : OPEN;
            case THREE_POSITION_SWITCH -> positions[index] == 0 ? CONTACT : OPEN;
            case REDSTONE_IN -> powered ? CONTACT : OPEN;
            case MECHANICAL_TIMER -> (closedMask & bit) != 0 ? CONTACT : OPEN;
            case LATCHING_RELAY -> (latchedMask & bit) != 0 ? CONTACT : OPEN;
            case RELAY, TRANSISTOR -> ((closedMask & bit) != 0) != part.normallyClosed ? CONTACT : OPEN;
            case FUSE -> (blownFuses & bit) == 0 ? CONTACT : OPEN;
            default -> part.ohms;
        };
    }

    @Override
    public void postTick(SimulationResults results) {
        if (!level.isLoaded(pos)) return;
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof PcbCircuitBlock)) return;
        if (burnt || collectedBuilder != results.circuitBuilder || collectedCircuit != circuit) return;
        // BlockEntity NBT may have loaded before its Level was set. Retry legacy routing once
        // when the actual board is available, before any CPU tick, without replacing the circuit.
        if (legacyBindingsMissing && !legacyBindingRecoveryTried
                && level.getBlockEntity(pos) instanceof PcbCircuitBlockEntity board) {
            var topology=board.board().get(PcbItems.PCB_TOPOLOGY.get());
            if (topology!=null && !topology.isEmpty()) {
                legacyBindingRecoveryTried=true;
                restoreLegacyBusBindings(topology);
            }
        }
        collectedBuilder = null;
        double watts = 0;
        double maxVoltage = 0, maxInsulationVoltage = 0;
        Circuit current = circuit;
        int[] groups = current.groups;
        for (int a = 0; a < current.terminals; a++) {
            for (int b = a + 1; b < current.terminals; b++) {
                if (current.highVoltageGroups[a] == current.highVoltageGroups[b])
                    maxInsulationVoltage = Math.max(maxInsulationVoltage,Math.sqrt(results.getVoltageAtSqr(pos,a,b)));
                if (groups[a] == groups[b]) {
                    maxVoltage = Math.max(maxVoltage, Math.sqrt(results.getVoltageAtSqr(pos, a, b)));
                }
            }
        }
        double maxCurrent = 0;
        boolean invalidBridge = false;
        long nextFuses = blownFuses;
        for (int i = 0; i < current.parts.size(); i++) {
            Part part = current.parts.get(i);
            if (part.kind.memory()) {
                var measurement = memories[i].measure(results, part, pos);
                invalidBridge |= !Double.isFinite(measurement.watts()) || !Double.isFinite(measurement.volts()) || !Double.isFinite(measurement.amps());
                watts += measurement.watts();
                maxVoltage = Math.max(maxVoltage, measurement.volts());
                maxCurrent = Math.max(maxCurrent, measurement.amps());
                continue;
            }
            if (part.kind.busModule() && !part.kind.l3Sensor()) continue; // L3: пассивен, без электрики до отдельной задачи; датчики L3 измеряют реальное значение
            if (part.kind.supply()) {
                onboardPower.postTick(results, part);
                deviceSD.setDirty();
                watts += onboardPower.losses();
                maxVoltage = Math.max(maxVoltage, onboardPower.output());
                maxCurrent = Math.max(maxCurrent, onboardPower.current());
                continue;
            }
            if (part.kind == Kind.STEP_UP_TRANSFORMER) {
                stepUps[i].postTick(results,part);
                watts += stepUps[i].losses();
                maxVoltage = Math.max(maxVoltage,stepUps[i].input());
                maxInsulationVoltage = Math.max(maxInsulationVoltage,stepUps[i].output());
                maxCurrent = Math.max(maxCurrent,stepUps[i].current());
                deviceSD.setDirty();
                continue;
            }
            if (part.kind == Kind.CREATE_INTERFACE) {
                boolean wasHigh = createInterfaces[i].high();
                var measurement = createInterfaces[i].measure(results, part);
                if (wasHigh != createInterfaces[i].high()) deviceSD.setDirty();
                invalidBridge |= !Double.isFinite(measurement.volts()) || !Double.isFinite(measurement.watts())
                        || !Double.isFinite(measurement.amps());
                watts += measurement.watts();
                maxVoltage = Math.max(maxVoltage, measurement.volts());
                maxCurrent = Math.max(maxCurrent, measurement.amps());
                continue;
            }
            if (part.kind == Kind.OPTOCOUPLER) { var m=optos[i].measure(results,part); watts+=m.watts(); maxVoltage=Math.max(maxVoltage,m.volts()); maxCurrent=Math.max(maxCurrent,m.amps()); deviceSD.setDirty(); continue; }
            if (part.kind.sensor()) {
                var m=sensors[i].measure(results,part); watts+=m.watts(); maxVoltage=Math.max(maxVoltage,m.volts()); maxCurrent=Math.max(maxCurrent,m.amps()); deviceSD.setDirty();
                if (part.kind.l3Sensor()) {
                    // Адресуемый датчик L3 — потребитель питания на шине; измеренное значение сохраняется для чтения по шине (.value).
                    watts += 0.1;
                    maxCurrent = Math.max(maxCurrent, 0.02);
                    l3SensorValue[part.moduleIndex] = sensors[i].busValue();
                }
                continue;
            }
            if (part.kind == Kind.BRIDGE_RECTIFIER || part.kind == Kind.VOLTAGE_REGULATOR) {
                var measurement=part.kind == Kind.BRIDGE_RECTIFIER ? bridges[i].measure(results,part) : regulators[i].measure(results,part);
                deviceSD.setDirty();
                invalidBridge |= !Double.isFinite(measurement.volts()) || !Double.isFinite(measurement.watts()) || !Double.isFinite(measurement.amps());
                watts += measurement.watts();
                maxVoltage=Math.max(maxVoltage,measurement.volts());
                maxCurrent=Math.max(maxCurrent,measurement.amps());
                continue;
            }
            if (part.kind == Kind.CONNECTOR_8) {
                var m=PcbConnector.measure(results,part,pos);
                invalidBridge |= !Double.isFinite(m[0]) || !Double.isFinite(m[1]) || !Double.isFinite(m[2]);
                watts+=m[0]; maxVoltage=Math.max(maxVoltage,m[1]*rating.volts/6);
                maxCurrent=Math.max(maxCurrent,m[2]*rating.amps);
                continue;
            }
            double squared = results.getVoltageAtSqr(pos, part.a, part.b);
            maxVoltage = Math.max(maxVoltage, Math.sqrt(squared));
            double sense = senseResistance(part);
            int returnNode = part.kind.potentiometer() ? part.coilA : part.b;
            double sensedSquared = results.getVoltageAtSqr(pos, MAX_NODES + i, returnNode);
            double amps = Math.sqrt(sensedSquared) / sense;
            if (part.kind.potentiometer()) {
                double upperSquared = results.getVoltageAtSqr(pos, part.coilA, part.b);
                double upperOhms = segmentResistance(part, i, true);
                watts += Math.sqrt(results.getVoltageAtSqr(pos, part.a, part.coilA)) * amps + upperSquared / upperOhms;
                maxCurrent = Math.max(maxCurrent, Math.sqrt(upperSquared) / upperOhms);
            } else if (part.kind == Kind.CAPACITOR) {
                watts += sensedSquared / sense;
                maxVoltage = Math.max(maxVoltage, voltage(results, part.a, MAX_NODES + i));
            } else {
                watts += Math.sqrt(squared) * amps;
            }
            maxCurrent = Math.max(maxCurrent, amps);
            if (part.changeover()) {
                double alternateSquared = results.getVoltageAtSqr(pos, part.a, part.alternateNode());
                double alternateSense = results.getVoltageAtSqr(pos, MAX_NODES + MAX_PARTS * 2 + i, part.alternateNode());
                double alternateAmps = Math.sqrt(alternateSense) / (CONTACT / 2);
                watts += Math.sqrt(alternateSquared) * alternateAmps;
                maxVoltage = Math.max(maxVoltage, Math.sqrt(alternateSquared));
                maxCurrent = Math.max(maxCurrent, alternateAmps);
            }
            if (PcbLogic.chip(part.kind)) {
                int inputs=PcbLogic.inputs(part.kind);
                for (int pin=0;pin<inputs;pin++) {
                    double v2=results.getVoltageAtSqr(pos,part.pins[pin],part.b);
                    watts+=v2/OPEN; maxVoltage=Math.max(maxVoltage,Math.sqrt(v2));
                }
                for (int output=0;output<PcbLogic.outputs(part.kind);output++) {
                    int pin=part.pins[inputs+output];
                    double v2=results.getVoltageAtSqr(pos,pin,chipRail(part,i,output)), ohms=logicResistance(i);
                    watts+=v2/ohms; maxCurrent=Math.max(maxCurrent,Math.sqrt(v2)/ohms);
                    maxVoltage=Math.max(maxVoltage,voltage(results,pin,part.b));
                }
            }
            if (part.poweredLogic()) {
                double driver = results.getVoltageAtSqr(pos,part.logicOutput(),logicRail(part,i));
                double driverOhms=logicResistance(i);
                double inputA=results.getVoltageAtSqr(pos,part.coilA,part.b), inputB=part.kind == Kind.COMPARATOR ? results.getVoltageAtSqr(pos,part.coilB,part.b) : 0;
                watts += driver/driverOhms + (inputA+inputB)/OPEN;
                maxCurrent=Math.max(maxCurrent,Math.sqrt(driver)/driverOhms);
                maxVoltage=Math.max(maxVoltage,Math.sqrt(Math.max(inputA,Math.max(inputB,results.getVoltageAtSqr(pos,part.logicOutput(),part.b)))));
            }
            if (part.windingInput()) {
                double windSquared = results.getVoltageAtSqr(pos, part.coilA, part.a);
                watts += windSquared / part.ohms;
                maxVoltage = Math.max(maxVoltage, Math.sqrt(windSquared));
                maxCurrent = Math.max(maxCurrent, Math.sqrt(windSquared) / part.ohms);
            }
            if (part.kind == Kind.FUSE && amps > part.threshold / 100) nextFuses |= 1L << i;
            if (part.kind == Kind.LATCHING_RELAY) {
                double setSquared = results.getVoltageAtSqr(pos, part.coilA, part.alternate);
                double resetSquared = results.getVoltageAtSqr(pos, part.coilB, part.alternate);
                watts += (setSquared + resetSquared) / part.ohms;
                maxVoltage = Math.max(maxVoltage, Math.sqrt(Math.max(setSquared, resetSquared)));
                maxCurrent = Math.max(maxCurrent, (Math.sqrt(setSquared) + Math.sqrt(resetSquared)) / part.ohms);
            }
            if (part.kind.controlled()) {
                double coilSquared = results.getVoltageAtSqr(pos, part.coilA, part.coilB);
                watts += coilSquared / coilResistance(part);
                maxVoltage = Math.max(maxVoltage, Math.sqrt(coilSquared));
                maxCurrent = Math.max(maxCurrent, Math.sqrt(coilSquared) / coilResistance(part));
            }
        }
        if (nextFuses != blownFuses) {
            blownFuses = nextFuses;
            deviceSD.setDirty();
            if (level.getBlockEntity(pos) instanceof PcbCircuitBlockEntity entity) entity.setBlownFuses(nextFuses);
        }
        measuredWatts = watts;
        double currentRatio = maxCurrent / rating.amps;
        double load = Math.max(watts / rating.watts, currentRatio * currentRatio);
        double nextOverload = Math.max(0, overload + load - 1);
        if (nextOverload != overload || current.hasCapacitor) deviceSD.setDirty();
        overload = nextOverload;
        if (invalidBridge || maxVoltage > rating.volts + 1e-6 || maxInsulationVoltage > 480 + 1e-6 || overload >= OVERLOAD_TICKS) {
            burnt = true;
            for (PcbMemory memory : memories) if (memory != null) memory.wipe();
            deviceSD.setDirty();
            level.setBlockAndUpdate(pos, state.setValue(PcbCircuitBlock.BURNT, true)
                    .setValue(PcbCircuitBlock.LIT, false).setValue(PcbCircuitBlock.OUTPUT, 0));
            return;
        }
        long now = level.getGameTime();
        pressed = now < buttonUntil;
        long pressedMask = 0;
        for (int i = 0; i < current.parts.size(); i++) {
            if (now < buttonExpiries[i]) pressedMask |= 1L << i;
        }
        pressedComponents = pressedMask;
        if (toggleRequested) {
            switched = !switched;
            toggleRequested = false;
            deviceSD.setDirty();
        }
        Direction input = PcbCircuitBlock.mountedDirection(Direction.NORTH, state.getValue(PcbCircuitBlock.FACING));
        BlockPos neighbor = pos.relative(input);
        powered = level.isLoaded(neighbor) && level.getSignal(neighbor, input) > 0;
        boolean lit = false;
        double maxIndicatorVoltage = 0;
        int output = 0;
        long closed = 0;
        long nextLatched = latchedMask;
        long litIndicators = 0;
        long controlStates = 0;
        int[] controlPositions = new int[current.parts.size()];
        long[] nextTimers = timerDue.clone();
        long nextWinding = windingHigh;
        long nextLogicHigh=0, nextLogicPowered=0;
        int[] nextWords=logicWords.clone(), nextInputs=logicInputs.clone();
        double[] nextControls = new double[current.parts.size()];
        int component = -1;
        meterKind = null;
        meterValue = 0;
        for (int i = 0; i < current.parts.size(); i++) {
            Part part = current.parts.get(i);
            if (part.kind != Kind.TRACE) {
                component++;
                controlPositions[component] = positions[i];
            }
            if (part.kind.busModule()) {
                // Нагрузка модулей L3 шины; память данных учитывается отдельно по своим П/З.
                if (part.kind == Kind.L3_BUTTON) {
                    // Фиксация нажатия в текущем тике (buttonExpiries[i] установлен interactComponent).
                    boolean pressed = now < buttonExpiries[i];
                    l3ButtonPressed[part.moduleIndex] = pressed;
                    // Кнопка — потребитель питания на шине.
                    watts += 0.1;
                    maxCurrent = Math.max(maxCurrent, 0.02);
                    if (pressed) controlStates |= 1L << component;
                    deviceSD.setDirty();
                }
                if (part.kind == Kind.L3_KNOB) {
                    // Ползунок — потребитель питания на шине; положение читается через HostApi readReg ("knob.value").
                    watts += 0.1;
                    maxCurrent = Math.max(maxCurrent, 0.02);
                    controlStates |= 1L << component;
                    deviceSD.setDirty();
                }
                if (part.kind == Kind.L3_DISPLAY && powered) {
                    // Дисплей потребляет только при питании; буфер при отключении сохраняется, но не обновляется.
                    watts += 0.1;
                    measuredWatts += 0.1;
                    maxCurrent = Math.max(maxCurrent, 0.02);
                }
                if (part.kind == Kind.L3_TIMER) {
                    // Таймер потребляет питание на шине и отсчитывает только реальные тики работы платы.
                    watts += 0.1;
                    maxCurrent = Math.max(maxCurrent, 0.02);
                    int moduleIndex = part.moduleIndex;
                    if (moduleIndex >= 0 && moduleIndex < l3TimerLeft.length) {
                        if (powered) {
                            if (l3TimerLeft[moduleIndex] > 0) {
                                l3TimerLeft[moduleIndex]--;
                                if (l3TimerLeft[moduleIndex] == 0) l3TimerDone[moduleIndex] = 1;
                            }
                        } else {
                            // Безопасное состояние при потере питания; остаток сохраняется, очередь событий не накапливается.
                            l3TimerDone[moduleIndex] = 0;
                        }
                    }
                    deviceSD.setDirty();
                }
                if (part.kind == Kind.L3_KEYBOARD) {
                    // Клавиатура — потребитель питания на шине; код сбрасывается при отпускании клавиши (next tick).
                    watts += 0.1;
                    maxCurrent = Math.max(maxCurrent, 0.02);
                    if (!l3KeyboardPressedThisTick[part.moduleIndex]) {
                        l3KeyboardCode[part.moduleIndex] = 0;
                    }
                    // Флаг события нужен CPU в этом же тике; погасим его только после tickCpus.
                    deviceSD.setDirty();
                }
                if (part.kind == Kind.L3_STRIP) {
                    // Состояние полосы хранится по индексу детали, а не по координате её якоря на плате.
                    int[] vals = l3Strip[i];
                    int litCount = 0;
                    for (int s = 0; s < STRIP_SECTIONS; s++) {
                        if (vals[s] > 0) {
                            litCount++;
                            litIndicators |= 1L << (component + s);
                        }
                    }
                    watts += 0.05 * litCount;
                    maxCurrent = Math.max(maxCurrent, 0.01 * litCount);
                    if (!powered) {
                        // Безопасное выключение без питания: все секции гаснут.
                        if (litCount > 0) { java.util.Arrays.fill(vals, 0); deviceSD.setDirty(); }
                    }
                    if (litCount > 0) controlStates |= 1L << component;
                }
                continue;
            }
            if (part.kind == Kind.BUTTON && (pressed || (pressedComponents & (1L << i)) != 0)
                    || part.kind == Kind.THREE_POSITION_SWITCH && positions[i] != 50
                    || part.kind == Kind.SWITCH && (switched != ((switches & (1L << i)) != 0)))
                controlStates |= 1L << component;
            switch (part.kind) {
                case D_FLIP_FLOP, COUNTER, REGISTER, DECODER, LOGIC_GATES -> {
                    long bit=1L<<i;
                    double supply=signedVoltage(results,part.a,part.b);
                    boolean hasPower=supply>=3 && voltage(results,part.a,part.b)<=6;
                    if (!hasPower) { nextWords[i]=0; nextInputs[i]=0; }
                    else {
                        nextLogicPowered |= bit;
                        int inputs=logicInputs[i];
                        for (int pin=0;pin<PcbLogic.inputs(part.kind);pin++) {
                            double v=signedVoltage(results,part.pins[pin],part.b);
                            if (v>=supply*.6) inputs |= 1<<pin;
                            else if (v<=supply*.4) inputs &= ~(1<<pin);
                        }
                        int previous=(logicPowered & bit)==0 ? inputs : logicInputs[i];
                        nextWords[i]=PcbLogic.next(part.kind,logicWords[i],inputs,previous);
                        nextInputs[i]=inputs;
                        if (nextWords[i]!=0) controlStates |= 1L<<component;
                    }
                    controlPositions[component]=nextWords[i];
                }
                case COMPARATOR -> {
                    long bit=1L<<i;
                    double supply=signedVoltage(results,part.a,part.b);
                    boolean enabled=supply>=3 && voltage(results,part.a,part.b)<=6;
                    if (enabled) {
                        nextLogicPowered |= bit;
                        double difference=signedVoltage(results,part.coilA,part.b)-signedVoltage(results,part.coilB,part.b);
                        nextControls[i]=difference;
                        if (difference>0.001) { nextLogicHigh |= bit; controlStates |= 1L<<component; }
                    }
                }
                case MECHANICAL_TIMER -> {
                    long bit = 1L << i;
                    if (part.windingInput()) {
                        boolean high = voltage(results, part.coilA, part.a) >= 3;
                        if (high && (windingHigh & bit) == 0) nextTimers[i] = now + (long) part.threshold;
                        if (high) nextWinding |= bit; else nextWinding &= ~bit;
                    }
                    if (nextTimers[i] > 0 && now >= nextTimers[i]) {
                        closed |= 1L << i;
                        controlStates |= 1L << component;
                    }
                    controlPositions[component] = nextTimers[i] == 0 ? 0 : (int) Math.clamp(
                            Math.ceil(100.0 * (nextTimers[i] - now) / part.threshold), 0, 100);
                }
                case CLOCK -> {
                    long bit=1L<<i;
                    controlPositions[component]=0;
                    double supply=signedVoltage(results,part.a,part.b);
                    boolean hasPower=supply>=3 && voltage(results,part.a,part.b)<=6;
                    if (hasPower) nextLogicPowered |= bit;
                    boolean enabled=hasPower && (pausedClocks & bit)==0 && signedVoltage(results,part.coilA,part.b)>=supply*.6;
                    if (!enabled) nextTimers[i]=0;
                    else {
                        if (nextTimers[i]==0) nextTimers[i]=now;
                        long phase=Math.floorMod(now-nextTimers[i],(long)part.threshold);
                        if (phase<part.threshold/2) { nextLogicHigh |= bit; controlStates |= 1L<<component; }
                        controlPositions[component]=(int)(100*phase/part.threshold);
                    }
                }
                case LED, LED_PANEL, LED_STRIP, SEVEN_SEGMENT -> {
                    double volts = voltage(results, part.a, part.b);
                    double ballastVoltage = voltage(results, MAX_NODES + i, part.b);
                    if (volts >= part.threshold && ballastVoltage / senseResistance(part) >= 0.001) {
                        lit = true;
                        litIndicators |= 1L << component;
                    }
                }
                case LATCHING_RELAY -> {
                    long bit = 1L << i;
                    double set = voltage(results, part.coilA, part.alternate), reset = voltage(results, part.coilB, part.alternate);
                    nextControls[i] = set;
                    // Механическая фиксация переживает снятие питания; одновременная запись сбрасывает флаг.
                    if (reset >= part.threshold) nextLatched &= ~bit;
                    else if (set >= part.threshold) nextLatched |= bit;
                    if ((nextLatched & bit) != 0) controlStates |= 1L << component;
                }
                case RELAY, TRANSISTOR -> {
                    long bit = 1L << i;
                    double threshold = part.kind == Kind.RELAY && (closedMask & bit) != 0 ? part.threshold * 0.8 : part.threshold;
                    double control = part.kind == Kind.RELAY ? voltage(results, part.coilA, part.coilB)
                            : signedVoltage(results, part.coilA, part.coilB);
                    nextControls[i] = control;
                    if (control >= threshold) closed |= bit;
                }
                case LAMP -> {
                    double volts = voltage(results, part.a, part.b);
                    maxIndicatorVoltage = Math.max(maxIndicatorVoltage, volts);
                    if (volts >= part.threshold) {
                        lit = true;
                        litIndicators |= 1L << component;
                    }
                }
                case BUZZER -> {
                    double v=signedVoltage(results,part.a,part.b);
                    if(v>=2.99 && v<=6.01) {
                        controlStates |= 1L<<component;
                        if(now%20==0) level.playSound(null,pos,net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BELL.value(),
                                net.minecraft.sounds.SoundSource.BLOCKS,.35f,1.4f);
                    }
                }
                case CREATE_INTERFACE -> {
                    if (createInterfaces[i].high()) output = 15;
                    if (createInterfaces[i].powered()) controlStates |= 1L << component;
                }
                case REDSTONE_OUT -> {
                    if (voltage(results, part.a, part.b) >= part.threshold) output = 15;
                }
                case VOLTMETER, AMMETER -> {
                    boolean currentMeter = part.kind == Kind.AMMETER;
                    double value = voltage(results, part.a, part.b) / (currentMeter ? CONTACT : 1);
                    double scale = part.threshold / (currentMeter ? 100 : 1);
                    output = Math.max(output, (int) Math.clamp(Math.floor(15 * value / scale), 0, 15));
                    if (meterKind == null) {
                        meterKind = part.kind;
                        meterValue = value;
                    }
                }
                default -> { }
            }
        }
        // Память данных: питание и циклы записи продвигаются до исполнения CPU этого тика.
        for (int i = 0; i < current.parts.size(); i++) {
            if (memories[i] != null) memories[i].update(memories[i].supplied());
        }
        // L3 CPU: исполнение с клоком/питанием, публикация выходов P0..P3 (задержка 1 тик).
        int cpuWatts = tickCpus(results, current);
        // Все CPU связной платы прочитали одно и то же событие; в следующем тике старый код сбросится.
        for (Part part : current.parts) {
            if (part.kind == Kind.L3_KEYBOARD) l3KeyboardPressedThisTick[part.moduleIndex] = false;
        }
        watts += cpuWatts;
        if (level.getBlockEntity(pos) instanceof PcbCircuitBlockEntity board) {
            board.setVisualStates(litIndicators, controlStates, controlPositions);
            board.setDisplayState(displayLines(), displayCursor());
        }
        if (nextWinding != windingHigh) { windingHigh = nextWinding; deviceSD.setDirty(); }
        if (!java.util.Arrays.equals(timerDue, nextTimers)) deviceSD.setDirty();
        timerDue = nextTimers;
        closedMask = closed;
        logicHigh=nextLogicHigh; logicPowered=nextLogicPowered;
        if (!java.util.Arrays.equals(logicWords,nextWords) || !java.util.Arrays.equals(logicInputs,nextInputs)) deviceSD.setDirty();
        logicWords=nextWords; logicInputs=nextInputs;
        if (latchedMask != nextLatched) { latchedMask = nextLatched; deviceSD.setDirty(); }
        controlVoltages = nextControls;
        indicatorVoltage = maxIndicatorVoltage;
        BlockState updated = state.setValue(PcbCircuitBlock.LIT, lit).setValue(PcbCircuitBlock.OUTPUT, output);
        if (updated != state) level.setBlockAndUpdate(pos, updated);
    }

    /** Исполнить тик всех процессоров L3 с бюджетом от активных клоков. Возвращает нагрузку процессоров (ватт). */
    private int tickCpus(SimulationResults results, Circuit current) {
        int cpuWatts = 0;
        if (cpus.isEmpty()) return 0;
        // Общий бюджет от всех активных клоков на плате (doc:59 §6.1: 10/50/200 оп/тик).
        int totalBudget = 0;
        for (int i = 0; i < current.parts.size(); i++) {
            Part part = current.parts.get(i);
            if (part.kind != Kind.CLOCK) continue;
            long bit = 1L << i;
            double supply = signedVoltage(results, part.a, part.b);
            boolean hasPower = supply >= 3 && voltage(results, part.a, part.b) <= 6;
            boolean enabled = hasPower && (pausedClocks & bit) == 0 && signedVoltage(results, part.coilA, part.b) >= supply * 0.6;
            if (!enabled) continue;
            int ticks = (int) part.threshold;
            totalBudget += ticks <= 20 ? 200 : ticks <= 100 ? 50 : 10;
        }
        for (PcbCpuDevice cpu : cpus.values()) {
            cpu.setPowered(powered); // питание платы
            cpu.tick(totalBudget);
            cpuWatts += cpu.watts();
        }
        return cpuWatts;
    }

    // Новый CPU-путь: по реальной привязке данной сети и Kind. Прямые readBusReg/writeBusReg ниже
    // сохраняют прежний внешний контракт и ранее принятые devtest; это отдельный адресный API VM.
    private long ccCallTime;
    private int ccCallCount;

    public int ccRead(String module, String reg, int index) {
        if (index == 0 && !"[]".equals(reg) && !"cursor".equals(reg)) index = -1;
        PcbCpuBus.Entry entry = ccBus().resolve(module, reg, index, false);
        return readResolved(entry, module, reg, index);
    }

    public void ccWrite(String module, String reg, int index, int value) {
        if (index == 0 && !"[]".equals(reg) && !"cursor".equals(reg)) index = -1;
        PcbCpuBus.Entry entry = ccBus().resolve(module, reg, index, true);
        writeResolved(entry, module, reg, index, value);
    }

    private PcbCpuBus ccBus() {
        if (!powered || burnt) throw new IllegalStateException("CC bus unavailable");
        long time = level.getGameTime();
        if (ccCallTime != time) {
            ccCallTime = time;
            ccCallCount = 0;
        }
        if (++ccCallCount > 64) throw new IllegalStateException("CC bus call limit exceeded");
        int portCount = 0;
        PcbCpuBus bus = null;
        for (Part p : circuit.parts) {
            if (p.kind() == Kind.L3_CC_PORT) {
                portCount++;
                bus = new PcbCpuBus(circuit.parts, busBindings, p.moduleIndex(), Kind.L3_CC_PORT);
            }
        }
        if (portCount != 1) throw new IllegalStateException("Expected exactly one L3_CC_PORT");
        return bus;
    }

    PcbCpuBus cpuBus(int cpuAnchor) { return new PcbCpuBus(circuit.parts, busBindings, cpuAnchor); }

    int readCpuBusReg(int cpuAnchor, String module, String reg, int index) {
        PcbCpuBus.Entry entry = cpuBus(cpuAnchor).resolve(module, reg, index, false);
        return readResolved(entry, module, reg, index);
    }

    private int readResolved(PcbCpuBus.Entry entry, String module, String reg, int index) {
        // Эти массивы заполняются по якорю топологии; позиции и полоса — по индексу части.
        int anchor = entry.anchor(), part = entry.partIndex();
        return switch (entry.kind()) {
            case L3_KNOB -> positions[part] * 10; // физическое положение 0..100 -> контракт шины 0..1000
            case L3_BUTTON -> l3ButtonPressed[anchor] ? 1000 : 0;
            case L3_TEMPERATURE_SENSOR, L3_LIGHT_SENSOR, L3_ROTATION_SENSOR -> l3SensorValue[anchor];
            case L3_EXTERNAL_LABEL -> readExternalLabel();
            case L3_KEYBOARD -> "code".equals(reg) ? l3KeyboardCode[anchor] : l3KeyboardPressedThisTick[anchor] ? 1 : 0;
            case L3_TIMER -> switch (reg) {
                case "period" -> l3TimerPeriod[anchor];
                case "left" -> l3TimerLeft[anchor];
                case "done" -> l3TimerDone[anchor];
                default -> throw new IllegalArgumentException("Нет регистра таймера: " + reg);
            };
            case L3_STRIP -> l3Strip[part][index];
            case L3_RAM, L3_NVRAM -> "busy".equals(reg) ? (memories[part].busy() ? 1 : 0) : memories[part].read(module, index);
            case CREATE_INTERFACE -> createInterfaces[part].programmaticValue();
            default -> throw new IllegalArgumentException("Модель модуля не поддерживается CPU: " + entry.kind());
        };
    }

    private long externalLabelReadTick = Long.MIN_VALUE;
    private int externalLabelReadCount;

    private int readExternalLabel() {
        if (!powered || burnt || !(level instanceof ServerLevel server) || !server.getServer().isSameThread() || !server.isLoaded(pos)
                || !(server.getBlockEntity(pos) instanceof PcbCircuitBlockEntity board) || board.isRemoved()
                || board.getLevel() != server || !board.getBlockPos().equals(pos)
                || DevicesSavedData.load(server).getDevice(pos, PcbCircuitDevice.class) != this)
            return ee.extras.api.ExternalGameLabels.UNAVAILABLE;
        // Bound optional provider work independently from existing VM/CC limits; no cached label.
        long now = server.getGameTime();
        if (externalLabelReadTick != now) { externalLabelReadTick = now; externalLabelReadCount = 0; }
        if (++externalLabelReadCount > 16) return ee.extras.api.ExternalGameLabels.UNAVAILABLE;
        return ee.extras.api.ExternalGameLabels.readAdjacent(server, pos);
    }

    // Legacy compatibility access is unscoped. An explicit new binding must fail closed here,
    // even if its user-given name happens to match a legacy writable register name.
    private boolean externalLabelBinding(String name) {
        for (PcbWiring.BusBinding binding : busBindings) {
            int i = binding.moduleIndex();
            if (binding.name().equals(name) && i >= 0 && i < circuit.parts.size()
                    && circuit.parts.get(i).kind == Kind.L3_EXTERNAL_LABEL) return true;
        }
        return false;
    }

    /** Возвращает число тиков, которое шина держит процессор после записи (цикл записи NVRAM). */
    int writeCpuBusReg(int cpuAnchor, String module, String reg, int index, int value) {
        PcbCpuBus.Entry entry = cpuBus(cpuAnchor).resolve(module, reg, index, true);
        return writeResolved(entry, module, reg, index, value);
    }

    private int writeResolved(PcbCpuBus.Entry entry, String module, String reg, int index, int value) {
        int stall = 0;
        switch (entry.kind()) {
            case L3_TIMER -> {
                if (value < 1 || value > L3_TIMER_MAX_PERIOD) throw new IllegalArgumentException("Период таймера: 1..12000");
                int anchor = entry.anchor();
                l3TimerPeriod[anchor] = value;
                l3TimerLeft[anchor] = value;
                l3TimerDone[anchor] = 0;
            }
            case L3_STRIP -> l3Strip[entry.partIndex()][index] = Math.clamp(value,0,1000);
            case L3_RAM, L3_NVRAM -> {
                int part = entry.partIndex();
                stall = memories[part].write(module, index, value);
                if (memories[part].nonvolatile() && stall > 0) deviceSD.setDirty();
            }
            case L3_DISPLAY -> {
                int display = entry.anchor();
                switch (reg) {
                    case "print" -> setDisplayPrint(display, Integer.toString(value));
                    case "clear" -> clearDisplay(display);
                    case "cursor" -> setDisplayCursor(display, value, index);
                    default -> throw new IllegalArgumentException("Нет метода дисплея: " + reg);
                }
            }
            case CREATE_INTERFACE -> {
                if (!"value".equals(reg)) throw new IllegalArgumentException("Create интерфейс поддерживает только регистр value: " + module);
                var adapter = createInterfaces[entry.partIndex()];
                if (!adapter.powered()) throw new IllegalStateException("Create интерфейс не питется: " + module);
                adapter.setProgrammaticValue(value);
            }
            default -> throw new IllegalArgumentException("Модуль только для чтения: " + module);
        }
        deviceSD.setDirty();
        return stall;
    }

    void writeCpuCreateText(int cpuAnchor, String module, String text) {
        PcbCpuBus.Entry entry = cpuBus(cpuAnchor).resolve(module, "text", -1, true);
        if (entry.kind() != Kind.CREATE_INTERFACE) throw new IllegalArgumentException("Не Create интерфейс: " + module);
        var adapter = createInterfaces[entry.partIndex()];
        if (!adapter.powered()) throw new IllegalStateException("Create интерфейс не питется: " + module);
        adapter.setProgrammaticText(text);
    }

    /** Строковый литерал проходит тот же scoped binding и write-only контракт, что число. */
    void printCpuDisplayText(int cpuAnchor, String module, String text) {
        PcbCpuBus.Entry entry = cpuBus(cpuAnchor).resolve(module, "print", -1, true);
        if (entry.kind() != Kind.L3_DISPLAY) throw new IllegalArgumentException("Не дисплей: " + module);
        setDisplayPrint(entry.anchor(), text);
    }

    /** Чтение шинного регистра модуля через busBindings (для HostApi CPU и периферии CC). */
    public int readBusReg(int moduleIndex, String module, String reg, int index) {
        if (externalLabelBinding(module)) return ee.extras.api.ExternalGameLabels.UNAVAILABLE;
        // Память данных — только именованный модуль под питанием; общего массива платы больше нет.
        for (PcbWiring.BusBinding b : busBindings) {
            if (!b.name().equals(module) || b.moduleIndex() != moduleIndex || b.moduleIndex() >= circuit.parts.size()) continue;
            if (!circuit.parts.get(b.moduleIndex()).kind.memory()) break;
            try {
                return memories[moduleIndex].read(module, index);
            } catch (IllegalArgumentException e) {
                return -1;
            }
        }
        if ("btn".equals(module) && "value".equals(reg)) {
            for (PcbWiring.BusBinding b : busBindings) {
                if (b.name().equals("btn")) {
                    int mi = b.moduleIndex();
                    if (mi >= 0 && mi < l3ButtonPressed.length
                            && mi < circuit.parts.size()
                            && circuit.parts.get(mi).kind == Kind.L3_BUTTON) {
                        return l3ButtonPressed[mi] ? 1000 : 0;
                    }
                }
            }
            return 0;
        }
        if ("knob".equals(module) && "value".equals(reg)) {
            for (PcbWiring.BusBinding b : busBindings) {
                if (b.name().equals("knob")) {
                    int mi = b.moduleIndex();
                    if (mi >= 0 && mi < positions.length && mi < circuit.parts.size()
                            && circuit.parts.get(mi).kind == Kind.L3_KNOB) {
                        return positions[mi]; // 0..1000, read-only
                    }
                }
            }
            return 0;
        }
        if ("timer".equals(module)) {
            int timer = l3TimerModuleIndex();
            if (timer >= 0) {
                return switch (reg) {
                    case "period" -> l3TimerPeriod[timer];
                    case "left" -> l3TimerLeft[timer];
                    case "done" -> l3TimerDone[timer];
                    default -> 0;
                };
            }
            return 0;
        }
        // Адресуемые датчики L3: .value — только чтение, 0..1000, реальное измерение.
        if (("temperature".equals(module) || "light".equals(module) || "rotation".equals(module)) && "value".equals(reg)) {
            Kind kind = switch (module) {
                case "temperature" -> Kind.L3_TEMPERATURE_SENSOR;
                case "light" -> Kind.L3_LIGHT_SENSOR;
                case "rotation" -> Kind.L3_ROTATION_SENSOR;
                default -> null;
            };
            if (kind != null) {
                for (PcbWiring.BusBinding b : busBindings) {
                    if (b.name().equals(module)) {
                        int mi = b.moduleIndex();
                        if (mi >= 0 && mi < l3SensorValue.length && mi < circuit.parts.size()
                                && circuit.parts.get(mi).kind == kind) {
                            return l3SensorValue[mi];
                        }
                    }
                }
            }
            return 0;
        }

        if ("strip".equals(module)) {
            // strip[i] — значение секции i (0..4), 0 — выключена, 1..1000 — яркость.
            for (PcbWiring.BusBinding b : busBindings) {
                if (b.name().equals("strip")) {
                    int mi = b.moduleIndex();
                    if (mi >= 0 && mi < l3Strip.length && mi < circuit.parts.size()
                            && circuit.parts.get(mi).kind == Kind.L3_STRIP) {
                        if (reg == null) {
                            if (index < 0 || index >= STRIP_SECTIONS) { stripError = 2; return -2; }
                            stripError = 0;
                            return l3Strip[mi][index];
                        }
                    }
                }
            }
            stripError = 1;
            return -1;
        }

        // Адресуемая клавиатура L3: .code — код нажатой клавиши (1..16, 0 — ninguna/отпущена),
        // .pressed — флаг нажатия в текущем тике (0/1).
        if ("kbd".equals(module)) {
            int key = l3KeyboardModuleIndex();
            if (key >= 0) {
                return switch (reg) {
                    case "code" -> l3KeyboardCode[key];
                    case "pressed" -> l3KeyboardPressedThisTick[key] ? 1 : 0;
                    default -> 0;
                };
            }
            return 0;
        }
        // Адаптер Create: .value — программное число, записанное процессором L3.
        if ("create".equals(module) && "value".equals(reg)) {
            for (PcbWiring.BusBinding b : busBindings) {
                if (!b.name().equals(module)) continue;
                int mi = b.moduleIndex();
                if (mi >= 0 && mi < l3CreateValue.length && mi < circuit.parts.size()
                        && circuit.parts.get(mi).kind == Kind.CREATE_INTERFACE) {
                    return l3CreateValue[mi];
                }
            }
            return 0;
        }
        // Неизвестный модуль — ошибка имени, а не корректное нулевое значение регистра.
        for (PcbWiring.BusBinding binding : busBindings) {
            if (binding.name().equals(module)) return 0;
        }
        stripError = 1;
        return -1;
    }

    /** Чтение шинного регистра модуля по имени (без moduleIndex) — для периферии порта CC.
     * Порт — отдельный блок в мире, не часть circuit.parts платы, у него нет moduleIndex,
     * поэтому ищет первую привязку busBindings только по имени модуля. */
    public int readBusRegByName(String module, String reg, int index) {
        if (externalLabelBinding(module)) return ee.extras.api.ExternalGameLabels.UNAVAILABLE;
        // Найти привязку по имени модуля (без проверки moduleIndex).
        PcbWiring.BusBinding binding = null;
        for (PcbWiring.BusBinding b : busBindings) {
            if (b.name().equals(module)) { binding = b; break; }
        }
        if (binding == null) return 0;
        // Память данных доступна только по имени привязанного модуля и только под питанием.
        if (binding.moduleIndex() < circuit.parts.size() && circuit.parts.get(binding.moduleIndex()).kind.memory()) {
            PcbMemory memory = memories[binding.moduleIndex()];
            try { return memory.read(module, index); } catch (IllegalArgumentException e) { return -1; }
        }
        int mi = binding.moduleIndex();
        if ("btn".equals(module) && "value".equals(reg)) {
            if (mi >= 0 && mi < l3ButtonPressed.length && mi < circuit.parts.size()
                    && circuit.parts.get(mi).kind == Kind.L3_BUTTON) {
                return l3ButtonPressed[mi] ? 1000 : 0;
            }
            return 0;
        }
        if ("knob".equals(module) && "value".equals(reg)) {
            if (mi >= 0 && mi < positions.length && mi < circuit.parts.size()
                    && circuit.parts.get(mi).kind == Kind.L3_KNOB) {
                return positions[mi]; // 0..1000, read-only
            }
            return 0;
        }
        if ("timer".equals(module)) {
            int timer = l3TimerModuleIndex();
            if (timer >= 0) {
                return switch (reg) {
                    case "period" -> l3TimerPeriod[timer];
                    case "left" -> l3TimerLeft[timer];
                    case "done" -> l3TimerDone[timer];
                    default -> 0;
                };
            }
            return 0;
        }
        // Адресуемые датчики L3: .value — только чтение, 0..1000, реальное измерение.
        if (("temperature".equals(module) || "light".equals(module) || "rotation".equals(module)) && "value".equals(reg)) {
            Kind kind = switch (module) {
                case "temperature" -> Kind.L3_TEMPERATURE_SENSOR;
                case "light" -> Kind.L3_LIGHT_SENSOR;
                case "rotation" -> Kind.L3_ROTATION_SENSOR;
                default -> null;
            };
            if (kind != null && mi >= 0 && mi < l3SensorValue.length && mi < circuit.parts.size()
                    && circuit.parts.get(mi).kind == kind) {
                return l3SensorValue[mi];
            }
            return 0;
        }
        // Адресуемая клавиатура L3: .code — код нажатой клавиши (1..16, 0 — ninguna/отпущена),
        // .pressed — флаг нажатия в текущем тике (0/1).
        if ("kbd".equals(module)) {
            int key = l3KeyboardModuleIndex();
            if (key >= 0) {
                return switch (reg) {
                    case "code" -> l3KeyboardCode[key];
                    case "pressed" -> l3KeyboardPressedThisTick[key] ? 1 : 0;
                    default -> 0;
                };
            }
            return 0;
        }
        // Адаптер Create: .value — программное число, записанное процессором L3.
        if ("create".equals(module) && "value".equals(reg)) {
            if (mi >= 0 && mi < l3CreateValue.length && mi < circuit.parts.size()
                    && circuit.parts.get(mi).kind == Kind.CREATE_INTERFACE) {
                return l3CreateValue[mi];
            }
            return 0;
        }
        return 0;
    }

    /** Найти индекс модуля таймера L3 на плате. */
    private int l3TimerModuleIndex() {
        for (int i = 0; i < circuit.parts.size(); i++) {
            if (circuit.parts.get(i).kind == Kind.L3_TIMER) return i;
        }
        return -1;
    }

    /** Найти индекс модуля клавиатуры L3 на плате. */
    private int l3KeyboardModuleIndex() {
        for (int i = 0; i < circuit.parts.size(); i++) {
            if (circuit.parts.get(i).kind == Kind.L3_KEYBOARD) return i;
        }
        return -1;
    }

    @Override
    public void read(CompoundTag tag) {
        super.read(tag);
        busBindings = List.of();
        legacyBindingsMissing = !tag.contains(PcbBusBindingsNbt.KEY);
        legacyBindingRecoveryTried = false;
        onboardPower.read(tag.getCompound("OnboardPower"));
        circuit = new Circuit(List.of(), LEGACY_TERMINALS);
        memories = new PcbMemory[MAX_PARTS];
        timerDue = new long[MAX_PARTS];
        windingHigh = 0;
        logicHigh = logicPowered = 0;
        logicWords = new int[MAX_PARTS]; logicInputs = new int[MAX_PARTS];
        long[] savedTimers = tag.getLongArray("TimerDue");
        for (int i = 0; i < Math.min(savedTimers.length, timerDue.length); i++) timerDue[i] = Math.max(0, savedTimers[i]);
        int[] savedWords = tag.getIntArray("LogicWords"), savedInputs = tag.getIntArray("LogicInputs");
        for (int i = 0; i < Math.min(savedWords.length, MAX_PARTS); i++) logicWords[i] = savedWords[i] & 15;
        for (int i = 0; i < Math.min(savedInputs.length, MAX_PARTS); i++) logicInputs[i] = savedInputs[i] & 31;
        windingHigh = tag.getLong("WindingHigh");
        pausedClocks = tag.getLong("PausedClocks");
        positions = defaultPositions();
        int[] savedPositions = tag.getIntArray("Positions");
        for (int i = 0; i < Math.min(savedPositions.length, positions.length); i++)
            positions[i] = Math.clamp(savedPositions[i], 0, 100);
        switched = tag.getBoolean("Switch");
        switches = tag.getLong("Switches");
        latchedMask = tag.getLong("Latched");
        burnt = tag.getBoolean("Burnt");
        blownFuses = tag.getLong("BlownFuses");
        overload = Math.clamp(tag.getDouble("Overload"), 0, OVERLOAD_TICKS);
        try {
            rating = Rating.valueOf(tag.getString("Rating"));
        } catch (IllegalArgumentException ignored) {
            rating = Rating.L1;
        }
        // L3 модули; память данных читается после разбора Circuit (ниже)
        var savedStrip = tag.getIntArray("L3Strip");
        int stripLen = Math.min(savedStrip.length, MAX_PARTS * STRIP_SECTIONS);
        for (int i = 0; i < stripLen; i++) l3Strip[i / STRIP_SECTIONS][i % STRIP_SECTIONS] = toInt16(savedStrip[i]);
        stripError = tag.getInt("StripError");
        ListTag savedBtn = tag.getList("L3ButtonPressed", Tag.TAG_BYTE);
        for (int i = 0; i < Math.min(savedBtn.size(), l3ButtonPressed.length); i++)
            l3ButtonPressed[i] = ((net.minecraft.nbt.ByteTag) savedBtn.get(i)).getAsByte() != 0;
        int[] savedSens = tag.getIntArray("L3SensorValue");
        for (int i = 0; i < Math.min(savedSens.length, l3SensorValue.length); i++) l3SensorValue[i] = savedSens[i];
        int[] savedTp = tag.getIntArray("L3TimerPeriod");
        for (int i = 0; i < Math.min(savedTp.length, l3TimerPeriod.length); i++) l3TimerPeriod[i] = savedTp[i];
        int[] savedTl = tag.getIntArray("L3TimerLeft");
        for (int i = 0; i < Math.min(savedTl.length, l3TimerLeft.length); i++) l3TimerLeft[i] = savedTl[i];
        int[] savedTd = tag.getIntArray("L3TimerDone");
        for (int i = 0; i < Math.min(savedTd.length, l3TimerDone.length); i++) l3TimerDone[i] = savedTd[i];
        resetL3Displays();
        int[] savedCr = tag.getIntArray("L3DisplayCursorRow");
        for (int i = 0; i < Math.min(savedCr.length, l3DisplayCursorRow.length); i++) l3DisplayCursorRow[i] = savedCr[i];
        int[] savedCc = tag.getIntArray("L3DisplayCursorCol");
        for (int i = 0; i < Math.min(savedCc.length, l3DisplayCursorCol.length); i++) l3DisplayCursorCol[i] = savedCc[i];
        int[] savedKc = tag.getIntArray("L3KeyboardCode");
        for (int i = 0; i < Math.min(savedKc.length, l3KeyboardCode.length); i++) l3KeyboardCode[i] = savedKc[i];
        ListTag savedKp = tag.getList("L3KeyboardPressedThisTick", Tag.TAG_BYTE);
        for (int i = 0; i < Math.min(savedKp.size(), l3KeyboardPressedThisTick.length); i++)
            l3KeyboardPressedThisTick[i] = ((net.minecraft.nbt.ByteTag) savedKp.get(i)).getAsByte() != 0;
        int[] savedCv = tag.getIntArray("L3CreateValue");
        for (int i = 0; i < Math.min(savedCv.length, l3CreateValue.length); i++) l3CreateValue[i] = savedCv[i];
        java.util.Arrays.fill(l3CreateText, null);
        java.util.List<Tag> savedCt = tag.getList("L3CreateText", net.minecraft.nbt.Tag.TAG_STRING);
        for (int i = 0; i < Math.min(savedCt.size(), l3CreateText.length); i++) l3CreateText[i] = savedCt.get(i).getAsString();
        ListTag serialized = tag.getList("Circuit", Tag.TAG_COMPOUND);
        if (serialized.size() > MAX_PARTS) return;
        List<Part> parts = new ArrayList<>();
        for (Tag entry : serialized) {
            CompoundTag item = (CompoundTag) entry;
            try {
                Part part = new Part(Kind.valueOf(item.getString("Kind")), item.getInt("A"), item.getInt("B"),
                        item.getDouble("Ohms"), item.getInt("CoilA"), item.getInt("CoilB"), item.getDouble("Threshold"),
                        item.getBoolean("NormallyClosed"), item.contains("ModuleIndex") ? item.getInt("ModuleIndex") : -1,
                        item.contains("ModuleType") ? item.getInt("ModuleType") : -1,
                        item.contains("Alternate") ? item.getInt("Alternate") : -1, item.getIntArray("Pins"));
                if (!part.valid() || part.moduleIndex >= 0 && tag.getInt("CircuitVersion") != PcbTopology.VERSION) return;
                parts.add(part);
            } catch (IllegalArgumentException ignored) {
                return;
            }
        }
        if (parts.stream().filter(part -> part.kind.supply()).count() > 1) return;
        int terminals = tag.contains("Terminals") ? Math.clamp(tag.getInt("Terminals"), 0, MAX_TERMINALS) : LEGACY_TERMINALS;
        circuit = new Circuit(parts, terminals);
        resetStepUps(parts);
        // Память данных — по индексу детали. Старое сохранение хранило один общий массив Ram
        // на плату: он переходит в первый модуль ОЗУ, остальных модулей памяти не существовало.
        CompoundTag savedMemories = tag.getCompound("Memories");
        int[] legacyRam = tag.getIntArray("Ram");
        boolean adopted = false;
        for (int i = 0; i < parts.size(); i++) {
            PcbMemory memory = memories[i];
            if (memory == null) continue;
            if (savedMemories.contains(Integer.toString(i))) memory.read(savedMemories.getCompound(Integer.toString(i)));
            else if (!adopted && legacyRam.length > 0) {
                memory.adopt(legacyRam);
                adopted = true;
            }
        }
        for (int i = 0; i < parts.size(); i++) {
            if (createInterfaces[i] != null) createInterfaces[i].read(tag.getCompound("CreateInterfaces").getCompound(Integer.toString(i)));
        }
        for (int i = 0; i < parts.size(); i++) if (optos[i] != null) optos[i].read(tag.getCompound("Optocouplers").getCompound(Integer.toString(i)));
        for (int i = 0; i < parts.size(); i++) if (regulators[i] != null) regulators[i].read(tag.getCompound("RegulatorPower").getCompound(Integer.toString(i)));
        var savedStepUps = tag.getCompound("StepUpPower");
        for (int i = 0; i < parts.size(); i++) if (stepUps[i] != null) stepUps[i].read(savedStepUps.getCompound(Integer.toString(i)));
        ListTag charges = tag.getList("Charge", Tag.TAG_DOUBLE);
        for (int i = 0; i < Math.min(charges.size(), circuit.reactive.length); i++) {
            if (circuit.reactive[i] instanceof CapacitorProperties capacitor && charges.get(i) instanceof net.minecraft.nbt.DoubleTag charge)
                capacitor.lastVoltage = Math.clamp(charge.getAsDouble(), -rating.volts, rating.volts);
        }
        // Restore names before creating/re-registering CPU modules.
        busBindings = PcbBusBindingsNbt.read(tag, parts);
        // Восстановить устройства процессора L3 после загрузки мира (иначе карта cpus пуста).
        rebuildCpus(parts);
    }

    @Override
    public void write(CompoundTag tag) {
        var supply = new CompoundTag();
        onboardPower.write(supply);
        tag.put("OnboardPower", supply);
        var highVoltage = new CompoundTag();
        for (int i = 0; i < circuit.parts.size(); i++) if (stepUps[i] != null) {
            var saved = new CompoundTag(); stepUps[i].write(saved); highVoltage.put(Integer.toString(i), saved);
        }
        tag.put("StepUpPower", highVoltage);
        var bridgeMeasurements = new CompoundTag();
        for (int i = 0; i < circuit.parts.size(); i++) if (bridges[i] != null) {
            var saved = new CompoundTag(); bridges[i].write(saved); bridgeMeasurements.put(Integer.toString(i), saved);
        }
        tag.put("BridgeMeasurements", bridgeMeasurements);
        var regulatorPower = new CompoundTag();
        for (int i = 0; i < circuit.parts.size(); i++) if (regulators[i] != null) {
            var saved = new CompoundTag(); regulators[i].write(saved); regulatorPower.put(Integer.toString(i), saved);
        }
        tag.put("RegulatorPower", regulatorPower);
        var optoData = new CompoundTag();
        for (int i = 0; i < circuit.parts.size(); i++) if (optos[i] != null) {
            var saved = new CompoundTag(); optos[i].write(saved); optoData.put(Integer.toString(i), saved);
        }
        tag.put("Optocouplers", optoData);
        var sensorData = new CompoundTag();
        for (int i = 0; i < circuit.parts.size(); i++) if (sensors[i] != null) {
            var saved = new CompoundTag(); sensors[i].write(saved); sensorData.put(Integer.toString(i), saved);
        }
        tag.put("Sensors", sensorData);
        var createData = new CompoundTag();
        for (int i = 0; i < circuit.parts.size(); i++) {
            if (createInterfaces[i] == null) continue;
            var saved = new CompoundTag();
            createInterfaces[i].write(saved);
            createData.put(Integer.toString(i), saved);
        }
        tag.put("CreateInterfaces", createData);
        tag.putInt("CircuitVersion", PcbTopology.VERSION);
        tag.putInt("Terminals", circuit.terminals);
        tag.putLongArray("TimerDue", timerDue);
        CompoundTag savedMemories = new CompoundTag();
        for (int i = 0; i < circuit.parts.size(); i++) {
            if (memories[i] == null) continue;
            CompoundTag memory = new CompoundTag();
            memories[i].write(memory);
            savedMemories.put(Integer.toString(i), memory);
        }
        tag.put("Memories", savedMemories);
        var stripTag = new int[MAX_PARTS * STRIP_SECTIONS];
        for (int i = 0; i < MAX_PARTS; i++)
            for (int s = 0; s < STRIP_SECTIONS; s++)
                stripTag[i * STRIP_SECTIONS + s] = l3Strip[i][s];
        tag.putIntArray("L3Strip", stripTag);
        tag.putInt("StripError", stripError);
        ListTag savedBtn = new ListTag();
        for (boolean b : l3ButtonPressed) savedBtn.add(net.minecraft.nbt.ByteTag.valueOf((byte) (b ? 1 : 0)));
        tag.put("L3ButtonPressed", savedBtn);
        tag.putIntArray("L3SensorValue", l3SensorValue);
        tag.putIntArray("L3TimerPeriod", l3TimerPeriod);
        tag.putIntArray("L3TimerLeft", l3TimerLeft);
        tag.putIntArray("L3TimerDone", l3TimerDone);
        for (int i = 0; i < l3DisplayText.length; i++) {
            net.minecraft.nbt.ListTag lines = new net.minecraft.nbt.ListTag();
            for (String s : l3DisplayText[i]) lines.add(net.minecraft.nbt.StringTag.valueOf(s));
            tag.put("L3Display" + i, lines);
        }
        tag.putIntArray("L3DisplayCursorRow", l3DisplayCursorRow);
        tag.putIntArray("L3DisplayCursorCol", l3DisplayCursorCol);
        tag.putIntArray("L3KeyboardCode", l3KeyboardCode);
        ListTag savedKp = new ListTag();
        for (boolean b : l3KeyboardPressedThisTick) savedKp.add(net.minecraft.nbt.ByteTag.valueOf((byte) (b ? 1 : 0)));
        tag.put("L3KeyboardPressedThisTick", savedKp);
        tag.putIntArray("L3CreateValue", l3CreateValue);
        net.minecraft.nbt.ListTag createText = new net.minecraft.nbt.ListTag();
        for (String s : l3CreateText) createText.add(net.minecraft.nbt.StringTag.valueOf(s == null ? "" : s));
        tag.put("L3CreateText", createText);
        tag.putLong("WindingHigh", windingHigh);
        tag.putIntArray("LogicWords", logicWords); tag.putIntArray("LogicInputs", logicInputs);
        tag.putLong("PausedClocks", pausedClocks);
        tag.putIntArray("Positions", positions);
        tag.putBoolean("Switch", switched);
        tag.putLong("Switches", switches);
        tag.putLong("Latched", latchedMask);
        tag.putBoolean("Burnt", burnt);
        tag.putLong("BlownFuses", blownFuses);
        tag.putDouble("Meter", meterValue);
        ListTag charges = new ListTag();
        for (ElectricalProperties reactive : circuit.reactive) {
            charges.add(net.minecraft.nbt.DoubleTag.valueOf(reactive instanceof CapacitorProperties capacitor
                    ? capacitor.lastVoltage : 0));
        }
        tag.put("Charge", charges);
        tag.putDouble("Overload", overload);
        tag.putString("Rating", rating.name());
        tag.putDouble("Watts", measuredWatts);
        tag.putDouble("IndicatorVoltage", indicatorVoltage);
        ListTag partsSerialized = new ListTag();
        for (Part part : circuit.parts) {
            CompoundTag item = new CompoundTag();
            item.putString("Kind", part.kind.name());
            if (part.pins.length > 0) item.putIntArray("Pins", part.pins);
            item.putInt("A", part.a);
            item.putInt("B", part.b);
            item.putDouble("Ohms", part.ohms);
            item.putInt("CoilA", part.coilA);
            item.putInt("CoilB", part.coilB);
            item.putDouble("Threshold", part.threshold);
            if (part.moduleIndex >= 0) { item.putInt("ModuleIndex", part.moduleIndex); item.putInt("ModuleType", part.moduleType); }
            if (part.alternate >= 0) item.putInt("Alternate", part.alternate);
            if (part.normallyClosed) item.putBoolean("NormallyClosed", true);
            partsSerialized.add(item);
        }
        tag.put("Circuit", partsSerialized);
        // Preserve the absence marker until old topology has been authoritatively recovered.
        if (!legacyBindingsMissing) PcbBusBindingsNbt.write(tag,busBindings);
        else tag.remove(PcbBusBindingsNbt.KEY);
    }

    private static int toInt16(int value) {
        return value << 16 >> 16;
    }

    private double signedVoltage(SimulationResults results, int a, int b) {
        double[] first = results.getVoltages(new InWorldNode(a, pos));
        double[] second = results.getVoltages(new InWorldNode(b, pos));
        if (first.length == 0 || second.length == 0) return 0;
        return first[first.length - 1] - second[second.length - 1];
    }

    private double voltage(SimulationResults results, int a, int b) {
        return Math.sqrt(results.getVoltageAtSqr(pos, a, b));
    }

    void restoreFuses(long mask) {
        blownFuses = mask;
        deviceSD.setDirty();
    }

    Kind meterKind() {
        return burnt ? null : meterKind;
    }

    double meterValue() {
        return meterValue;
    }

    PcbCreateInterface createInterface(int ordinal) {
        if (burnt || ordinal < 0) return null;
        for (PcbCreateInterface adapter : createInterfaces) {
            if (adapter != null && ordinal-- == 0) return adapter;
        }
        return null;
    }

    /** Индекс модуля дисплея с указанным именем на шине или -1, если привязка не найдена. */
    int findDisplayModuleIndex(String name) {
        for (PcbWiring.BusBinding binding : busBindings) {
            if (binding.name().equals(name) && isDisplayModule(binding.moduleIndex())) return binding.moduleIndex();
        }
        return -1;
    }

    private boolean isDisplayModule(int moduleIndex) {
        if (moduleIndex < 0 || moduleIndex >= l3DisplayText.length) return false;
        for (Part part : circuit.parts) {
            if (part.moduleIndex == moduleIndex) return part.kind == Kind.L3_DISPLAY;
        }
        return false;
    }

    private boolean displayWritable(int moduleIndex) {
        return powered && !burnt && isDisplayModule(moduleIndex);
    }

    /** Текст для мирового рендера: без питания дисплей погашен, но сохранённый буфер не очищается. */
    String[] displayLines(int moduleIndex) {
        if (!displayWritable(moduleIndex)) return emptyDisplayLines();
        return l3DisplayText[moduleIndex].clone();
    }

    /** Строки первого дисплея платы для синхронизации с клиентом. */
    String[] displayLines() {
        return displayLines(firstDisplayModule());
    }

    /** Позиция курсора первого дисплея: строка и колонка; у погашенного дисплея — начало буфера. */
    int[] displayCursor() {
        int moduleIndex = firstDisplayModule();
        if (!displayWritable(moduleIndex)) return new int[] { 0, 0 };
        return new int[] { l3DisplayCursorRow[moduleIndex], l3DisplayCursorCol[moduleIndex] };
    }

    private int firstDisplayModule() {
        for (Part part : circuit.parts) {
            if (part.kind == Kind.L3_DISPLAY) return part.moduleIndex;
        }
        return -1;
    }

    void clearDisplay(int moduleIndex) {
        if (!displayWritable(moduleIndex)) return;
        java.util.Arrays.fill(l3DisplayText[moduleIndex], "");
        l3DisplayCursorRow[moduleIndex] = 0;
        l3DisplayCursorCol[moduleIndex] = 0;
        deviceSD.setDirty();
    }

    void setDisplayCursor(int moduleIndex, int row, int col) {
        if (!displayWritable(moduleIndex) || row < 0 || row >= DISPLAY_ROWS || col < 0 || col >= DISPLAY_MAX_COLS)
            return;
        l3DisplayCursorRow[moduleIndex] = row;
        l3DisplayCursorCol[moduleIndex] = col;
        deviceSD.setDirty();
    }

    /** Печать в текущей позиции с переносом строк и прокруткой; допустимые символы BMP, включая кириллицу. */
    void setDisplayPrint(int moduleIndex, String text) {
        if (!displayWritable(moduleIndex) || text == null || text.isEmpty()) return;
        String[] lines = l3DisplayText[moduleIndex];
        int row = Math.clamp(l3DisplayCursorRow[moduleIndex], 0, DISPLAY_ROWS - 1);
        int col = Math.clamp(l3DisplayCursorCol[moduleIndex], 0, DISPLAY_MAX_COLS);
        for (int offset = 0; offset < text.length();) {
            int codePoint = text.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (!displayable(codePoint)) continue;
            if (col >= DISPLAY_MAX_COLS) {
                row++;
                col = 0;
            }
            if (row >= DISPLAY_ROWS) {
                // Прокрутка: строки уходят вверх, нижняя начинается заново.
                System.arraycopy(lines, 1, lines, 0, DISPLAY_ROWS - 1);
                lines[DISPLAY_ROWS - 1] = "";
                row = DISPLAY_ROWS - 1;
            }
            // Короткая строка дополняется пробелами до курсора: печать в пустую строку допустима.
            String line = lines[row];
            if (line.length() < col) line += " ".repeat(col - line.length());
            lines[row] = line.substring(0, col) + new String(Character.toChars(codePoint))
                    + (line.length() > col + 1 ? line.substring(col + 1) : "");
            col++;
        }
        l3DisplayCursorRow[moduleIndex] = row;
        l3DisplayCursorCol[moduleIndex] = col;
        deviceSD.setDirty();
    }

    private boolean displayable(int codePoint) {
        return codePoint >= 0x20 && codePoint <= 0x7E || codePoint >= 0xA0 && codePoint <= 0xFFFF;
    }

    /** Запись в шинный регистр модуля через busBindings (для HostApi CPU и периферии CC). */
    public void writeBusReg(String module, String reg, int index, int value) {
        if (externalLabelBinding(module)) throw new IllegalArgumentException("External game label is read-only");
        if ("create".equals(module) && "value".equals(reg)) {
            for (PcbWiring.BusBinding b : busBindings) {
                if (!b.name().equals(module)) continue;
                int mi = b.moduleIndex();
                if (mi < 0 || mi >= circuit.parts.size()) continue;
                if (circuit.parts.get(mi).kind != Kind.CREATE_INTERFACE) continue;
                var adapter = createInterfaces[mi];
                if (adapter == null) {
                    adapter = new PcbCreateInterface(pos, mi);
                    createInterfaces[mi] = adapter;
                }
                adapter.setProgrammaticValue(value);
                return;
            }
        }
        if ("timer".equals(module) && "period".equals(reg)) {
            for (int i = 0; i < circuit.parts.size(); i++) {
                if (circuit.parts.get(i).kind == Kind.L3_TIMER) {
                    if (i >= 0 && i < l3TimerPeriod.length) l3TimerPeriod[i] = value;
                    return;
                }
            }
        }
        if ("strip".equals(module)) {
            for (PcbWiring.BusBinding b : busBindings) {
                if (b.name().equals("strip")) {
                    int mi = b.moduleIndex();
                    if (mi >= 0 && mi < l3Strip.length && mi < circuit.parts.size()
                            && circuit.parts.get(mi).kind == Kind.L3_STRIP && reg == null) {
                        if (index < 0 || index >= STRIP_SECTIONS) { stripError = 2; return; }
                        stripError = 0;
                        l3Strip[mi][index] = Math.clamp(value, 0, 1000);
                        deviceSD.setDirty();
                        return;
                    }
                }
            }
            stripError = 1;
        }
    }

    /** Запись в шинный регистр модуля по имени (без moduleIndex) — для периферии порта CC.
     * Порт — отдельный блок в мире, не часть circuit.parts платы, у него нет moduleIndex,
     * поэтому ищет первую привязку busBindings только по имени модуля. */
    public void writeBusRegByName(String module, String reg, int index, int value) {
        if (externalLabelBinding(module)) throw new IllegalArgumentException("External game label is read-only");
        // Найти привязку по имени модуля (без проверки moduleIndex).
        PcbWiring.BusBinding binding = null;
        for (PcbWiring.BusBinding b : busBindings) {
            if (b.name().equals(module)) { binding = b; break; }
        }
        if (binding == null) return;
        if (binding.moduleIndex() < circuit.parts.size() && circuit.parts.get(binding.moduleIndex()).kind.memory()) {
            // Внешняя запись в память данных: только под питанием и вне цикла записи NVRAM.
            // Цикл записи NVRAM идёт своими тиками вместе с нагрузкой модуля.
            try {
                memories[binding.moduleIndex()].write(module, index, value);
            } catch (IllegalArgumentException ignored) {
            }
            return;
        }
        int mi = binding.moduleIndex();
        if ("create".equals(module) && "value".equals(reg)) {
            if (mi < 0 || mi >= circuit.parts.size()) return;
            if (circuit.parts.get(mi).kind != Kind.CREATE_INTERFACE) return;
            var adapter = createInterfaces[mi];
            if (adapter == null) {
                adapter = new PcbCreateInterface(pos, mi);
                createInterfaces[mi] = adapter;
            }
            adapter.setProgrammaticValue(value);
            return;
        }
        if ("timer".equals(module) && "period".equals(reg)) {
            for (int i = 0; i < circuit.parts.size(); i++) {
                if (circuit.parts.get(i).kind == Kind.L3_TIMER) {
                    if (i >= 0 && i < l3TimerPeriod.length) l3TimerPeriod[i] = value;
                    return;
                }
            }
        }
    }

    /** Запись текстового значения в шинный регистр модуля (для HostApi CPU create.text). */
    void writeBusText(String module, String text) {
        if (externalLabelBinding(module)) throw new IllegalArgumentException("External game label is read-only");
        if ("create".equals(module) && text != null && !text.isEmpty()) {
            for (PcbWiring.BusBinding b : busBindings) {
                if (!b.name().equals(module)) continue;
                int mi = b.moduleIndex();
                if (mi < 0 || mi >= circuit.parts.size()) continue;
                if (circuit.parts.get(mi).kind != Kind.CREATE_INTERFACE) continue;
                var adapter = createInterfaces[mi];
                if (adapter == null) {
                    adapter = new PcbCreateInterface(pos, mi);
                    createInterfaces[mi] = adapter;
                }
                adapter.setProgrammaticText(text);
                return;
            }
        }
    }

    /** Сохранить состояние всех процессоров L3 в NBT платы. */
    void saveAllCpuNbt(CompoundTag tag) {
        for (PcbCpuDevice cpu : cpus.values()) {
            cpu.saveNbt(tag);
        }
    }

    /** Восстановить имена шины старого сохранения из точной топологии платы; true — таблица восстановлена. */
    boolean restoreLegacyBusBindings(CompoundTag topology) {
        if (!legacyBindingsMissing) return false;
        var recovered = PcbBusBindingsNbt.fromTopology(topology, circuit.parts);
        if (recovered.isEmpty()) return false;
        busBindings = recovered;
        legacyBindingsMissing = false;
        for (PcbCpuDevice cpu : cpus.values()) cpu.refreshModules();
        deviceSD.setDirty();
        return true;
    }

    /** Загрузить состояние всех процессоров L3 из NBT платы; блок платы передаётся явно — при загрузке чанка он ещё не зарегистрирован в уровне. */
    void loadAllCpuNbt(CompoundTag tag, PcbCircuitBlockEntity board) {
        if (board != null && legacyBindingsMissing)
            restoreLegacyBusBindings(board.board().get(PcbItems.PCB_TOPOLOGY.get()));
        ItemStack eeprom = board != null ? board.eeprom() : ItemStack.EMPTY;
        for (PcbCpuDevice cpu : cpus.values()) {
            if (cpu.program() == null) {
                cpu.loadEepromProgram(eeprom, tag);
            }
            cpu.loadNbt(tag, cpu.program());
        }
    }

    /** Якорь (индекс модуля топологии) первого процессора платы; -1, если процессора нет. */
    private int cpuModuleAnchor() {
        for (Part part : circuit.parts) {
            if (part.kind == Kind.L3_CPU) return part.moduleIndex;
        }
        return -1;
    }

    void startCpu(int moduleIndex) {
        PcbCpuDevice cpu = cpus.get(moduleIndex);
        if (cpu != null) cpu.start();
    }

    void stopCpu(int moduleIndex) {
        PcbCpuDevice cpu = cpus.get(moduleIndex);
        if (cpu != null) cpu.stop();
    }

    void resetCpu(int moduleIndex) {
        PcbCpuDevice cpu = cpus.get(moduleIndex);
        if (cpu != null) cpu.reset();
    }

    /** Скомпилировать исходный код в байткод. Бросает CompilerError с номером строки. */
    Bytecode compileSource(String source) throws CompilerError {
        try {
            Lexer lexer = new Lexer(source);
            List<Token> tokens = lexer.tokenize();
            Parser parser = new Parser(tokens);
            Program program = parser.parse();
            // Одно ПЗУ устанавливается всем CPU платы. Проверяем контракт каждого,
            // чтобы общий исходник не был принят только по первой доступной сети.
            Bytecode result = null;
            for (PcbCpuDevice cpu : cpus.values()) {
                Bytecode compiled = Compiler.compile(program, cpuBus(cpu.moduleIndex()).contract());
                if (result == null) result = compiled;
            }
            // Без процессора на плате программа не имеет ни одной шины: любое обращение к модулю — ошибка.
            return result == null ? Compiler.compile(program, new ModuleContract()) : result;
        } catch (LangError e) {
            throw new CompilerError(e.getMessage(), e.line);
        }
    }

    /** Записать уже скомпилированную программу в чип ПЗУ на плате и загрузить в CPU (новая программа начинается с начала). */
    private boolean writeEepromProgram(Bytecode compiled, String source) {
        var board = level != null && level.getBlockEntity(pos) instanceof PcbCircuitBlockEntity be ? be : null;
        if (board == null || cpus.isEmpty()) return false;
        ItemStack eeprom = board.eeprom();
        // Уже установленные платы старых версий содержат оплаченный модуль без предмета в NBT.
        if (eeprom.isEmpty() && circuit.parts.stream().anyMatch(part -> part.kind == Kind.L3_EEPROM)) {
            eeprom = new ItemStack(PcbItems.L3_EEPROM_ITEM.get());
        }
        if (eeprom.isEmpty() || eeprom.getItem() != PcbItems.L3_EEPROM_ITEM.get()) return false;
        ItemStack updatedEeprom = eeprom.copy();
        updatedEeprom.set(PcbItems.EEPROM_SOURCE.get(), source);
        board.setEeprom(updatedEeprom);
        for (PcbCpuDevice cpu : cpus.values()) {
            cpu.setProgram(compiled);
            cpu.start();
        }
        board.setProgramSource(source);
        return true;
    }

    /** То же для проверки без пакета: ошибка компиляции или отсутствие ПЗУ даёт false. */
    boolean writeEepromProgram(String source) {
        try {
            return writeEepromProgram(compileSource(source), source);
        } catch (CompilerError e) {
            return false;
        }
    }

    /** Результат запроса к программе платы: успех либо русское сообщение со строкой. */
    record ProgramResult(boolean ok, String error, int line) {
        static final ProgramResult OK = new ProgramResult(true, null, -1);
    }

    /** Скомпилировать и записать программу; ошибка компиляции видна отправителю с номером строки. */
    ProgramResult installProgram(String source) {
        Bytecode compiled;
        try {
            compiled = compileSource(source);
        } catch (CompilerError e) {
            return new ProgramResult(false, e.getMessage(), e.line);
        }
        return writeEepromProgram(compiled, source) ? ProgramResult.OK
                : new ProgramResult(false, "В слоте процессора нет чипа ПЗУ или на плате нет процессора", -1);
    }

    /** Модуль памяти по индексу детали; null, если деталь не память (проверкам без игрового мира). */
    PcbMemory memory(int partIndex) {
        return partIndex >= 0 && partIndex < memories.length ? memories[partIndex] : null;
    }

    /** Состояние модуля памяти по индексу детали (для журнала стенда); null, если это не память. */
    public String memoryStatus(int partIndex) {
        PcbMemory memory = memory(partIndex);
        return memory == null ? null : memory.status();
    }

    /** Слова модуля памяти по индексу детали (только чтение, для журнала/проверок); null, если это не память. */
    public int[] memoryWords(int partIndex) {
        PcbMemory memory = memory(partIndex);
        return memory == null ? null : memory.snapshot();
    }

    /** Только компилировать: ПЗУ и состояние процессора не меняются. */
    ProgramResult checkProgram(String source) {
        try {
            compileSource(source);
            return ProgramResult.OK;
        } catch (CompilerError e) {
            return new ProgramResult(false, e.getMessage(), e.line);
        }
    }

    /** Команда процессору первого CPU платы (пуск/стоп/сброс). */
    ProgramResult cpuControl(int action) {
        int anchor = cpuModuleAnchor();
        if (anchor < 0) return new ProgramResult(false, "На плате нет процессора", -1);
        switch (action) {
            case PcbProgramPackets.CPU_START -> startCpu(anchor);
            case PcbProgramPackets.CPU_STOP -> stopCpu(anchor);
            case PcbProgramPackets.CPU_RESET -> resetCpu(anchor);
            default -> {
                return new ProgramResult(false, "Неизвестная команда процессора: " + action, -1);
            }
        }
        return ProgramResult.OK;
    }

    /** Состояние первого CPU платы для экрана программы; ошибка исполнения видна со строкой. */
    PcbProgramPackets.CpuStatus cpuStatus(int container) {
        int anchor = cpuModuleAnchor();
        PcbCpuDevice cpu = cpus.get(anchor);
        if (cpu == null) return new PcbProgramPackets.CpuStatus(container, false, false, false, 0, 0, 0, "На плате нет процессора", -1, null, -1);
        return new PcbProgramPackets.CpuStatus(container, cpu.running(), cpu.halted(), cpu.errored(), cpu.pc(), cpu.lastBudget(),
                cpu.waitTicks(), cpu.errorMessage(), cpu.errorLine(), cpu.loadError(), cpu.loadErrorLine());
    }
}
