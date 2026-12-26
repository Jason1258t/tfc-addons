package ee.extras.pcb;

import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.PcbCircuitDevice.Part;
import ee.extras.pcb.lang.ModuleContract;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Контракт программного доступа к проверяемому подмножеству модулей одной связной шины CPU. */
final class PcbCpuBus {
    record Entry(int partIndex, int anchor, Kind kind, ModuleContract.ModuleDef definition) {}
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final ModuleContract contract = new ModuleContract();

    PcbCpuBus(List<Part> parts, List<PcbWiring.BusBinding> bindings, int cpuAnchor) {
        // Сохраняем прежний общий RAM namespace до отдельной переработки физического ОЗУ/NVRAM.
        var ram = new ModuleContract.ModuleDef("ram");
        ram.addRegister("[]", ModuleContract.Access.READ_WRITE, true);
        contract.addModule(ram);
        Part cpu = parts.stream().filter(p -> p.kind() == Kind.L3_CPU && p.moduleIndex() == cpuAnchor).findFirst().orElse(null);
        if (cpu == null || cpu.a() < 0) return;
        int cpuIndex = parts.indexOf(cpu);
        if (bindings.stream().noneMatch(b -> b.moduleIndex() == cpuIndex && b.address() >= 0)) return;
        int cpuNode = cpu.a(); // compileAll: шина CPU = первый вывод
        Set<String> ambiguous = new HashSet<>();
        for (PcbWiring.BusBinding binding : bindings) {
            int i = binding.moduleIndex();
            String name = binding.name();
            if (i < 0 || i >= parts.size() || binding.address() < 0 || !PcbModuleBusNames.valid(name) || name.equals("ram")) continue;
            Part p = parts.get(i);
            // У сенсоров compileAll переносит вывод Ш в coilA для электрической модели.
            int busNode = p.kind().l3Sensor() ? p.coilA() : p.a();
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
    private static ModuleContract.ModuleDef definition(String name, Kind kind) {
        var def = new ModuleContract.ModuleDef(name);
        switch (kind) {
            case L3_KNOB, L3_BUTTON, L3_TEMPERATURE_SENSOR, L3_LIGHT_SENSOR, L3_ROTATION_SENSOR ->
                    def.addRegister("value", ModuleContract.Access.READ, false);
            case L3_KEYBOARD -> {
                def.addRegister("code", ModuleContract.Access.READ, false);
                def.addRegister("pressed", ModuleContract.Access.READ, false);
            }
            case L3_TIMER -> {
                def.addRegister("period", ModuleContract.Access.READ_WRITE, false);
                def.addRegister("left", ModuleContract.Access.READ, false);
                def.addRegister("done", ModuleContract.Access.READ, false);
            }
            case L3_STRIP -> def.addRegister("[]", ModuleContract.Access.READ_WRITE, true);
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
        if (reg.indexed ? index < 0 || index >= 5 : index != -1) {
            throw new IllegalArgumentException("Неверный адрес регистра: " + name + "[" + index + "]");
        }
        return entry;
    }
}
