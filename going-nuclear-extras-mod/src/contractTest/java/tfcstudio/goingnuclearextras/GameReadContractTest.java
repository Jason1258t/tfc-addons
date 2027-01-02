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

        // Proposal-only gate for a future public L3 snapshot provider: wrong identity is never a numeric zero.
        String ee = ProposedL3SnapshotView.CHECKED_EE_VERSION;
        String source = ProposedL3SnapshotView.CHECKED_SOURCE_VERSION;
        String desk = ProposedL3SnapshotView.SOURCE_BLOCK_ID;
        var good = new ProposedL3SnapshotView.Context(ee, source, desk, true, true, true);
        var cached = new ProposedL3SnapshotView.Snapshot(true, true, false, "POWER");
        equal(p + "power", ProposedL3SnapshotView.label(good, cached));
        for (String version : java.util.Arrays.asList(null, "", "2.30.0", "2.31.0", "2.32.0-label-candidate", "2.32.1", "2.33.0"))
            equal(p + "no_data", ProposedL3SnapshotView.label(new ProposedL3SnapshotView.Context(version, source, desk, true, true, true), cached));
        for (String version : java.util.Arrays.asList(null, "", "future", "0.512-5-1-dev"))
            equal(p + "no_data", ProposedL3SnapshotView.label(new ProposedL3SnapshotView.Context(ee, version, desk, true, true, true), cached));
        for (String id : java.util.Arrays.asList(null, "", "minecraft:air", "other:control_desk", "goingnuclear:control_desk_fake"))
            equal(p + "no_data", ProposedL3SnapshotView.label(new ProposedL3SnapshotView.Context(ee, source, id, true, true, true), cached));
        equal(p + "no_data", ProposedL3SnapshotView.label(new ProposedL3SnapshotView.Context(ee, source, desk, false, true, true), cached));
        equal(p + "no_data", ProposedL3SnapshotView.label(new ProposedL3SnapshotView.Context(ee, source, desk, true, false, true), cached));
        equal(p + "no_data", ProposedL3SnapshotView.label(new ProposedL3SnapshotView.Context(ee, source, desk, true, true, false), cached));
        equal(p + "no_data", ProposedL3SnapshotView.label(null, cached));
        equal(p + "no_data", ProposedL3SnapshotView.label(good, null));
        equal(p + "no_data", ProposedL3SnapshotView.label(good, new ProposedL3SnapshotView.Snapshot(false, true, false, "POWER")));
        equal(p + "not_assembled", ProposedL3SnapshotView.label(good, new ProposedL3SnapshotView.Snapshot(true, false, false, "COLD")));
        equal(p + "no_data", ProposedL3SnapshotView.label(good, new ProposedL3SnapshotView.Snapshot(true, true, false, "FUTURE_UNKNOWN")));
        equal(p + "game_stop", ProposedL3SnapshotView.label(good, new ProposedL3SnapshotView.Snapshot(true, true, true, "POWER")));
        // A valid previous observation must not be retained after the source disappears.
        equal(p + "power", ProposedL3SnapshotView.label(good, cached));
        equal(p + "no_data", ProposedL3SnapshotView.label(good, null));

        var tokens = DeskLabelTokens.vocabulary();
        equal(9, tokens.size());
        equal(9L, tokens.values().stream().distinct().count());
        equal("going_nuclear_extras:desk/power", DeskLabelTokens.id(p + "power"));
        equal(null, DeskLabelTokens.id(p + "no_data"));
        equal(null, DeskLabelTokens.id(p + "unknown"));
        equal(null, DeskLabelTokens.id(null));
        try { tokens.clear(); throw new AssertionError("mutable label tokens"); }
        catch (UnsupportedOperationException expected) { }

        if (args.length == 1 && args[0].equals("--list-ids")) all.keySet().stream().sorted().forEach(System.out::println);
        else System.out.println("PASS: 80 immutable exact game-item labels; snapshot status, unavailable states and unregistered L3 view gate");
    }
}
