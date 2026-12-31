package tfcstudio.goingnuclearextras;

import java.util.Map;

/** Stable non-ranked transport tokens for the existing localized cached game snapshot labels. */
final class DeskLabelTokens {
    private static final String PREFIX = "going_nuclear_extras.desk.";
    private static final String ID_PREFIX = "going_nuclear_extras:desk/";
    private static final Map<String,Integer> LABELS = Map.ofEntries(
        Map.entry(ID_PREFIX + "not_assembled", 17), Map.entry(ID_PREFIX + "game_stop", 41),
        Map.entry(ID_PREFIX + "cold", 23), Map.entry(ID_PREFIX + "heating", 11),
        Map.entry(ID_PREFIX + "critical", 37), Map.entry(ID_PREFIX + "power", 13),
        Map.entry(ID_PREFIX + "overheated", 29), Map.entry(ID_PREFIX + "fuel_damage", 19),
        Map.entry(ID_PREFIX + "meltdown", 31));
    private DeskLabelTokens() {}
    static Map<String,Integer> vocabulary() { return LABELS; }
    static String id(String translationKey) {
        if (translationKey == null || !translationKey.startsWith(PREFIX)) return null;
        String id = ID_PREFIX + translationKey.substring(PREFIX.length());
        return LABELS.containsKey(id) ? id : null;
    }
}
