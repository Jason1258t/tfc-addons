package ee.extras.pcb;

import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.PcbCircuitDevice.Part;
import ee.extras.pcb.lang.ModuleContract;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Контракт программного доступа к модулям одной связной шины CPU: имена берутся из
 * сохранённой таблицы привязок, тип — из реальной детали. Память данных (ОЗУ,
 * энергонезависимая) доступна только как именованный модуль на этой шине.
 */
final class PcbCpuBus {
    record Entry(int partIndex, int anchor, Kind kind, ModuleContract.ModuleDef definition) {}
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final ModuleContract contract = new ModuleContract();

    PcbCpuBus(List<Part> parts, List<PcbWiring.BusBinding> bindings, int cpuAnchor) {
        this(parts, bindings, cpuAnchor, Kind.L3_CPU);
    }

    PcbCpuBus(List<Part> parts, List<PcbWiring.BusBinding> bindings, int cpuAnchor, Kind master) {
        if (master != Kind.L3_CPU && master != Kind.L3_CC_PORT) throw new IllegalArgumentException("Мастер шины CPU: только L3_CPU или L3_CC_PORT");
        Part cpu = parts.stream().filter(p -> p.kind() == master && p.moduleIndex() == cpuAnchor).findFirst().orElse(null);
        if (cpu == null || cpu.a() < 0) return;
        int cpuIndex = parts.indexOf(cpu);
        if (bindings.stream().noneMatch(b -> b.moduleIndex() == cpuIndex && b.address() >= 0)) return;
        int cpuNode = cpu.a(); // compileAll: шина CPU = первый вывод
        Set<String> ambiguous = new HashSet<>();
        for (PcbWiring.BusBinding binding : bindings) {
            int i = binding.moduleIndex();
            String name = binding.name();
            if (i < 0 || i >= parts.size() || binding.address() < 0 || !PcbModuleBusNames.valid(name)) continue;
            Part p = parts.get(i);
            // У сенсоров compileAll переносит вывод Ш в coilA для электрической модели.
            int busNode;
            if (p.kind() == Kind.CREATE_INTERFACE) {
                int[] pins = p.pins();
                if (pins.length != 1) continue;
                busNode = pins[0];
            } else {
                busNode = p.kind().l3Sensor() ? p.coilA() : p.a();
            }
            if (busNode != cpuNode || p.moduleIndex() < 0 || p.moduleIndex() >= PcbTopology.CELLS * PcbTopology.MAX_LAYERS) continue;
            ModuleContract.ModuleDef def = definition(name, p.kind());
            if (def == null) continue;
            if (entries.putIfAbsent(name, new Entry(i,p.moduleIndex(),p.kind(),def)) != null) ambiguous.add(name);
        }
        // Невалидная/испорченная привязка никогда не выбирает произвольный первый модуль.
        ambiguous.forEach(entries::remove);
        entries.values().forEach(e -> contract.addModule(e.definition()));
    }

    ModuleContract contract() { return contract; }
    boolean has(String name) { return entries.containsKey(name); }

    /** Регистры модуля по его типу; null — модуль недоступен программе (например, ПЗУ программы). */
    private static ModuleContract.ModuleDef definition(String name, Kind kind) {
        var def = new ModuleContract.ModuleDef(name);
        switch (kind) {
            case L3_KNOB, L3_BUTTON, L3_TEMPERATURE_SENSOR, L3_LIGHT_SENSOR, L3_ROTATION_SENSOR ->
                    def.addRegister("value", ModuleContract.Access.READ, false);
            case L3_EXTERNAL_LABEL -> def.addRegister("token", ModuleContract.Access.READ, false);
            case L3_KEYBOARD -> {
                def.addRegister("code", ModuleContract.Access.READ, false);
                def.addRegister("pressed", ModuleContract.Access.READ, false);
            }
            case L3_TIMER -> {
                def.addRegister("period", ModuleContract.Access.READ_WRITE, false);
                def.addRegister("left", ModuleContract.Access.READ, false);
                def.addRegister("done", ModuleContract.Access.READ, false);
            }
            case L3_STRIP -> def.addRegister("[]", ModuleContract.Access.READ_WRITE, true, PcbCircuitDevice.STRIP_SECTIONS);
            case L3_RAM -> def.addRegister("[]", ModuleContract.Access.READ_WRITE, true, PcbMemory.RAM_WORDS);
            case L3_NVRAM -> {
                def.addRegister("[]", ModuleContract.Access.READ_WRITE, true, PcbMemory.NVRAM_WORDS);
                def.addRegister("busy", ModuleContract.Access.READ, false);
            }
            case L3_DISPLAY -> {
                // display.cursor(row, col): строка приходит в value, столбец — в index.
                def.addRegister("print", ModuleContract.Access.WRITE, false);
                def.addRegister("clear", ModuleContract.Access.WRITE, false);
                def.addRegister("cursor", ModuleContract.Access.WRITE, false);
            }
            case CREATE_INTERFACE -> {
                def.addRegister("value", ModuleContract.Access.READ_WRITE, false);
                def.addRegister("text", ModuleContract.Access.WRITE, false);
            }
            default -> { return null; }
        }
        return def;
    }

    Entry resolve(String name, String register, int index, boolean write) {
        Entry entry = entries.get(name);
        if (entry == null) throw new IllegalArgumentException("Модуль недоступен на шине CPU: " + name);
        ModuleContract.Register reg = entry.definition().registers.get(register == null ? "[]" : register);
        if (reg == null || (write ? reg.access == ModuleContract.Access.READ : reg.access == ModuleContract.Access.WRITE)) {
            throw new IllegalArgumentException("Недоступный регистр: " + name + "." + register);
        }
        // Скалярный регистр получает index = -1, кроме display.cursor, где index несёт столбец.
        if (reg.indexed ? index < 0 || index >= reg.size : index != -1 && entry.kind() != Kind.L3_DISPLAY) {
            throw new IllegalArgumentException("Неверный адрес регистра: " + name + "[" + index + "]");
        }
        return entry;
    }
}
