package tfcstudio.goingnuclearextras;

import java.util.List;

/** Проверка представления данных без Minecraft, сетей, симулятора или сторонних JAR. */
public final class GameReadContractTest {
    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }

    public static void main(String[] args) {
        var all = GameMaterialTable.knownItems();
        equal(80, all.size());
        equal(67L, all.keySet().stream().filter(k -> k.startsWith("tfc_ie_addon:ore/")).count());
        equal(GameMaterialTable.Label.ORE, GameMaterialTable.find("tfc_ie_addon:ore/poor_uraninite/tuff").orElseThrow());
        equal(GameMaterialTable.Label.POWDER, GameMaterialTable.find("tfc_ie_addon:powder/uraninite").orElseThrow());
        equal(GameMaterialTable.Label.INGOT, GameMaterialTable.find("immersiveengineering:ingot_uranium").orElseThrow());
        equal(GameMaterialTable.Label.OTHER, GameMaterialTable.find("immersiveengineering:storage_uranium").orElseThrow());
        for (String id : List.of("minecraft:stone", "other:uranium", "tfc_ie_addon:ore/poor_uraninite/unknown",
                "tfc_ie_addon:metal/ingot/uranium", "immersiveengineering:ingot_uranium_fake"))
            equal(java.util.Optional.empty(), GameMaterialTable.find(id));
        equal(java.util.Optional.empty(), GameMaterialTable.find(null));
        try { all.clear(); throw new AssertionError("table was mutable"); }
        catch (UnsupportedOperationException expected) { /* Сборка не может изменить таблицу незаметно. */ }

        String p = "going_nuclear_extras.desk.";
        equal(p + "no_data", DeskStatus.label(false, true, true, true, "POWER"));
        equal(p + "no_data", DeskStatus.label(true, false, true, true, "POWER"));
        equal(p + "not_assembled", DeskStatus.label(true, true, false, false, "COLD"));
        equal(p + "no_data", DeskStatus.label(true, true, true, false, null));
        equal(p + "no_data", DeskStatus.label(true, true, true, true, "FUTURE_UNKNOWN"));
        equal(p + "game_stop", DeskStatus.label(true, true, true, true, "POWER"));
        for (String state : List.of("COLD", "HEATING", "CRITICAL", "POWER", "OVERHEATED", "FUEL_DAMAGE", "MELTDOWN"))
            equal(p + state.toLowerCase(java.util.Locale.ROOT), DeskStatus.label(true, true, true, false, state));
        // Повторное чтение с потерянной связью не возвращает предыдущее показание.
        equal(p + "power", DeskStatus.label(true, true, true, false, "POWER"));
        equal(p + "no_data", DeskStatus.label(true, false, true, false, "POWER"));

        if (args.length == 1 && args[0].equals("--list-ids")) all.keySet().stream().sorted().forEach(System.out::println);
        else System.out.println("PASS: 80 immutable exact game-item labels; snapshot status and unavailable states");
    }
}
