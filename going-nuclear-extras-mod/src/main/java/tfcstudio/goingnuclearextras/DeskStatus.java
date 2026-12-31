package tfcstudio.goingnuclearextras;

import java.util.Set;

/** Только представление уже имеющегося состояния игрового интерфейса. Не команда и не измерение. */
public final class DeskStatus {
    private static final String PREFIX = "going_nuclear_extras.desk.";
    private static final Set<String> STATES = Set.of("COLD", "HEATING", "CRITICAL", "POWER", "OVERHEATED", "FUEL_DAMAGE", "MELTDOWN");

    private DeskStatus() {}

    public static String label(boolean sourceLoaded, boolean linked, boolean assembled, boolean scram, String state) {
        if (!sourceLoaded || !linked) return PREFIX + "no_data";
        if (!assembled) return PREFIX + "not_assembled";
        if (state == null || !STATES.contains(state)) return PREFIX + "no_data";
        if (scram) return PREFIX + "game_stop";
        return PREFIX + state.toLowerCase(java.util.Locale.ROOT);
    }
}
