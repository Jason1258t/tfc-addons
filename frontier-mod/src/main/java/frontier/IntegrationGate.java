package frontier;

import org.jetbrains.annotations.Nullable;

/** Явная проверка наличия и закреплённых версий необязательных интеграций (S10). */
public final class IntegrationGate {
    public static final String EASY_NPC_MOD_ID = "easy_npc";
    public static final String EASY_NPC_VERSION = "7.20.0";
    public static final String NUMISMATICS_MOD_ID = "numismatics";
    public static final String NUMISMATICS_VERSION = "1.1.0+neoforge-mc1.21.1";

    public record Availability(boolean available, boolean easyNpcPresent, @Nullable String easyNpcVersion,
            boolean numismaticsPresent, @Nullable String numismaticsVersion, String reason) {}

    private IntegrationGate() {}

    public static Availability evaluate(@Nullable String easyNpcVersion, @Nullable String numismaticsVersion) {
        boolean easyPresent = easyNpcVersion != null && !easyNpcVersion.isEmpty();
        boolean numismaticsPresent = numismaticsVersion != null && !numismaticsVersion.isEmpty();
        if (!easyPresent && !numismaticsPresent) {
            return new Availability(false, false, easyNpcVersion, false, numismaticsVersion, "missing_easy_npc_and_numismatics");
        }
        if (!easyPresent) {
            return new Availability(false, false, null, true, numismaticsVersion, "missing_easy_npc");
        }
        if (!EASY_NPC_VERSION.equals(easyNpcVersion)) {
            return new Availability(false, true, easyNpcVersion, numismaticsPresent, numismaticsVersion, "unsupported_easy_npc");
        }
        if (!numismaticsPresent) {
            return new Availability(false, true, easyNpcVersion, false, null, "missing_numismatics");
        }
        if (!NUMISMATICS_VERSION.equals(numismaticsVersion)) {
            return new Availability(false, true, easyNpcVersion, true, numismaticsVersion, "unsupported_numismatics");
        }
        return new Availability(true, true, easyNpcVersion, true, numismaticsVersion, "ok");
    }
}
