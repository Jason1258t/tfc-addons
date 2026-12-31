package ee.extras.pcb;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import net.minecraft.nbt.CompoundTag;

/** Имена модулей на шине L3: хранятся отдельно от параметров, ключом служит индекс модуля в топологии. */
final class PcbModuleBusNames {
    static final String KEY = "ModuleBusNames";
    static final int MAX_LENGTH = 24;
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0," + (MAX_LENGTH - 1) + "}");

    private PcbModuleBusNames() {}

    static String get(CompoundTag topology, int index) {
        return topology.getCompound(KEY).getString(Integer.toString(index));
    }

    /** Пустое или недопустимое имя удаляет запись; имя длиннее лимита отклоняется молча не вызывается — только валидные. */
    static void put(CompoundTag topology, int index, String name) {
        CompoundTag names = topology.getCompound(KEY);
        if (name == null || name.isEmpty()) names.remove(Integer.toString(index));
        else if (valid(name)) names.putString(Integer.toString(index), name);
        else return;
        if (names.isEmpty()) topology.remove(KEY); else topology.put(KEY, names);
    }

    static boolean valid(String name) {
        return name != null && NAME.matcher(name).matches();
    }

    static boolean hasBusPin(CompoundTag tag, int index) {
        if (index < 0 || index >= PcbTopology.MAX_LAYERS * PcbTopology.CELLS) return false;
        int[] definitions = tag.getIntArray(PcbWiring.KEY);
        if (index >= definitions.length || !PcbWiring.valid(definitions[index])) return false;
        return PcbModules.get(definitions[index]).busPin() >= 0;
    }

    /** Базовое имя по типу модуля: латиница, как в примерах контракта (cpu, ram, …). */
    static String baseName(int type) {
        return switch (PcbModules.ALL[type].kind()) {
            case L3_CPU -> "cpu";
            case L3_RAM -> "ram";
            case L3_NVRAM -> "nvram";
            case L3_EXTERNAL_LABEL -> "snapshot";
            case L3_KEYBOARD -> "kbd";
            case L3_DISPLAY -> "display";
            case L3_TIMER -> "timer";
            case L3_EEPROM -> "eeprom";
            case L3_BUTTON -> "btn";
            case L3_KNOB -> "knob";
            case L3_TEMPERATURE_SENSOR -> "temperature";
            case L3_LIGHT_SENSOR -> "light";
            case L3_ROTATION_SENSOR -> "rotation";
            case L3_CC_PORT -> "cc";
            case L3_STRIP -> "strip";
            default -> "mod";
        };
    }

    private static boolean taken(CompoundTag tag, String name) {
        for (String key : tag.getCompound(KEY).getAllKeys()) {
            if (name.equals(tag.getCompound(KEY).getString(key))) return true;
        }
        return false;
    }

    /** Новое имя по умолчанию: базовое имя и первый свободный номер (cpu1, cpu2, …). */
    static String defaultName(CompoundTag tag, int index) {
        int[] definitions = tag.getIntArray(PcbWiring.KEY);
        if (index >= definitions.length || !PcbWiring.valid(definitions[index])) return "";
        String base = baseName(PcbWiring.type(definitions[index]));
        for (int n = 1; ; n++) {
            String candidate = base + n;
            if (!taken(tag, candidate)) return candidate;
        }
    }

    /** Присваивает имя по умолчанию, если модуль с выводом шины ещё не назван. */
    static void ensure(CompoundTag tag, int index) {
        if (!get(tag, index).isEmpty() || !hasBusPin(tag, index)) return;
        String name = defaultName(tag, index);
        if (!name.isEmpty()) put(tag, index, name);
    }

    /** Копирует имена для валидных определений с выводом шины; остальным записи снимает, модулям без имени выдаёт имя по умолчанию. */
    static void normalize(CompoundTag source, CompoundTag target) {
        int[] definitions = target.getIntArray(PcbWiring.KEY);
        for (int i = 0; i < definitions.length; i++) {
            if (!hasBusPin(target, i)) {
                put(target, i, "");
                continue;
            }
            String name = source.getCompound(KEY).getString(Integer.toString(i));
            put(target, i, valid(name) ? name : "");
        }
        for (int i = 0; i < definitions.length; i++) ensure(target, i);
    }

    /** Все имена шины на плате (для подсказок и проверки занятости). */
    static List<String> all(CompoundTag tag) {
        List<String> names = new ArrayList<>();
        for (String key : tag.getCompound(KEY).getAllKeys()) names.add(tag.getCompound(KEY).getString(key));
        return names;
    }
}
