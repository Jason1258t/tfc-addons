package ee.extras.pcb;

import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.BridgeCollector;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.PcbCircuitDevice.Part;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/**
 * Физическая память L3 — отдельный экземпляр на каждый модуль платы (изоляция модулей).
 * <p>
 * ОЗУ: 256 слов int16, чтение и запись мгновенные; без питания на П/З (3–6 В постоянного)
 * стирается в нули. Энергонезависимая память (NVRAM данных, не ПЗУ программы): 64 слова,
 * чтение мгновенное, запись — цикл фиксированной длительности с повышенным потреблением;
 * значение появляется и закрепляется только по завершении цикла, потеря питания в цикле
 * отбрасывает запись (остаётся прежнее значение), данные хранятся в NBT платы.
 * <p>
 * Обращение к обесточенному модулю или вне диапазона — IllegalArgumentException (VM
 * останавливает программу со строкой). Питание — только реальные узлы П и З в схеме EE.
 */
final class PcbMemory {
    static final int RAM_WORDS = 256;
    static final int NVRAM_WORDS = 64;
    /** Длительность цикла записи NVRAM в тиках платы; столько же процессор держит шина. */
    static final int NVRAM_WRITE_TICKS = 20;
    /** Рабочее питание П–З, как у остальной логики плат. */
    static final double MIN_SUPPLY = 3, MAX_SUPPLY = 6;
    /** Нагрузка П–З при 5 В: ОЗУ 0,25 Вт; NVRAM 0,05 Вт в покое и 0,5 Вт в цикле записи. */
    static final double RAM_OHMS = 100, NVRAM_OHMS = 500, NVRAM_WRITE_OHMS = 50;

    private final boolean nonvolatile;
    private final int[] words;
    /** Питание на П–З по последнему шагу EE. */
    private boolean supplied;
    /** Модуль под напряжением: после потери питания возвращается следующим измерением. */
    private boolean powered;
    /** Оставшиеся тики цикла записи NVRAM. */
    private int cycle;
    private int pendingIndex = -1, pendingValue;
    private double watts, amps, supply, volts;

    private PcbMemory(boolean nonvolatile) {
        this.nonvolatile = nonvolatile;
        this.words = new int[nonvolatile ? NVRAM_WORDS : RAM_WORDS];
    }

    static boolean supports(Kind kind) {
        return kind == Kind.L3_RAM || kind == Kind.L3_NVRAM;
    }

    static PcbMemory create(Kind kind) {
        return kind == Kind.L3_RAM ? new PcbMemory(false) : kind == Kind.L3_NVRAM ? new PcbMemory(true) : null;
    }

    boolean nonvolatile() {
        return nonvolatile;
    }

    int size() {
        return words.length;
    }

    /** Копия всех слов (журнал/проверки); питание на неё не влияет. */
    int[] snapshot() {
        return words.clone();
    }

    /** Сопротивление нагрузки между П и З для матрицы EE: в цикле записи NVRAM потребляет больше. */
    double ohms() {
        if (nonvolatile) return cycle > 0 ? NVRAM_WRITE_OHMS : NVRAM_OHMS;
        return RAM_OHMS;
    }

    /** Нагрузка модуля в матрице: П — второй вывод (part.b), З — третий (part.coilA). */
    void preTick(BridgeCollector collector, Part part, BlockPos pos) {
        collector.builder(pos).resistor(part.b(), part.coilA(), ohms());
    }

    /** Мощность и питание по П–З за шаг EE; {@link #update} вызывается после измерения. */
    PcbBridgeRectifier.Measurement measure(SimulationResults results, Part part, BlockPos pos) {
        double[] plus = results.getVoltages(new InWorldNode(part.b(), pos));
        double[] minus = results.getVoltages(new InWorldNode(part.coilA(), pos));
        watts = amps = supply = volts = 0;
        boolean valid = plus.length > 0;
        for (int i = 0; i < plus.length; i++) {
            double voltage = plus[i] - minus[i];
            valid &= Double.isFinite(voltage) && voltage >= MIN_SUPPLY && voltage <= MAX_SUPPLY;
            double current = voltage / ohms();
            watts += voltage * current;
            amps = Math.max(amps, Math.abs(current));
            supply += voltage;
            volts = Math.max(volts, Math.abs(voltage));
        }
        if (plus.length > 0) {
            watts /= plus.length;
            supply /= plus.length;
        }
        supplied = valid;
        return new PcbBridgeRectifier.Measurement(watts, Double.isFinite(watts) ? volts : Double.POSITIVE_INFINITY, amps);
    }

    /** Питание последнего измерения; {@link #update} вызывается с ним раз за тик платы. */
    boolean supplied() {
        return supplied;
    }

    /** Применить питание и продвинуть цикл записи; один раз за тик платы до исполнения CPU. */
    void update(boolean supplied) {
        if (!supplied) {
            if (powered) lostPower();
            return;
        }
        powered = true;
        if (cycle > 0 && --cycle == 0) {
            words[pendingIndex] = pendingValue;
            pendingIndex = -1;
        }
    }

    private void lostPower() {
        powered = false;
        cycle = 0;
        pendingIndex = -1;
        if (!nonvolatile) java.util.Arrays.fill(words, 0);
    }

    /** Стирание без питания (сгоревшая плата). */
    void wipe() {
        powered = false;
        lostPower();
    }

    boolean busy() {
        return cycle > 0;
    }

    int read(String name, int index) {
        check(name, index);
        return words[index];
    }

    /** Запись; возвращает число тиков, которое шина держит процессор (цикл записи NVRAM). */
    int write(String name, int index, int value) {
        check(name, index);
        int word = value << 16 >> 16;
        if (!nonvolatile) {
            words[index] = word;
            return 0;
        }
        if (cycle > 0) {
            throw new IllegalArgumentException(name + " занята записью: " + cycle + " тиков");
        }
        pendingIndex = index;
        pendingValue = word;
        cycle = NVRAM_WRITE_TICKS;
        return NVRAM_WRITE_TICKS;
    }

    private void check(String name, int index) {
        if (!powered) {
            throw new IllegalArgumentException((nonvolatile ? "Энергонезависимая память " : "ОЗУ ") + name + " без питания");
        }
        if (index < 0 || index >= words.length) {
            throw new IllegalArgumentException("Неверный адрес регистра: " + name + "[" + index + "], доступно 0.." + (words.length - 1));
        }
    }

    /** Принять слова старого общего массива платы (миграция сохранения): без питания они и так нули. */
    void adopt(int[] legacy) {
        System.arraycopy(legacy, 0, words, 0, Math.min(legacy.length, words.length));
    }

    void write(CompoundTag tag) {
        tag.putIntArray("Words", words);
        tag.putBoolean("Powered", powered);
        tag.putInt("Cycle", cycle);
        tag.putInt("PendingIndex", pendingIndex);
        tag.putInt("PendingValue", pendingValue);
        tag.putDouble("Watts", watts);
        tag.putDouble("Supply", supply);
        tag.putDouble("Amps", amps);
    }

    void read(CompoundTag tag) {
        java.util.Arrays.fill(words, 0);
        int[] saved = tag.getIntArray("Words");
        System.arraycopy(saved, 0, words, 0, Math.min(saved.length, words.length));
        powered = tag.getBoolean("Powered");
        watts = tag.getDouble("Watts");
        supply = tag.getDouble("Supply");
        amps = tag.getDouble("Amps");
        cycle = 0;
        pendingIndex = -1;
        pendingValue = 0;
        // Незавершённый цикл записи продолжается только с корректным адресом и сроком.
        int savedCycle = tag.getInt("Cycle"), savedIndex = tag.getInt("PendingIndex");
        if (nonvolatile && powered && savedIndex >= 0 && savedIndex < words.length && savedCycle > 0 && savedCycle <= NVRAM_WRITE_TICKS) {
            cycle = savedCycle;
            pendingIndex = savedIndex;
            pendingValue = tag.getInt("PendingValue") << 16 >> 16;
        }
    }

    String status() {
        String title = nonvolatile ? "NVRAM " + NVRAM_WORDS + " слов" : "ОЗУ " + RAM_WORDS + " слов";
        return String.format(java.util.Locale.ROOT, "%s · П %.3f В · %.3f Вт%s", title, supply, watts,
                powered ? nonvolatile && busy() ? " · запись " + cycle + " тиков" : "" : " · отключена");
    }
}
