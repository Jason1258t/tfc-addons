package tfcstudio.goingnuclearextras;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Категории предметов только для интерфейса Minecraft: не числовая активность и не рейтинг опасности. */
public final class GameMaterialTable {
    public enum Label {
        ORE, POWDER, INGOT, OTHER;

        public String translationKey() {
            return "going_nuclear_extras.material." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    private static final Map<String, Label> LABELS = makeLabels();

    private GameMaterialTable() {}

    private static Map<String, Label> makeLabels() {
        Map<String, Label> labels = new LinkedHashMap<>();
        // Точные ID 68 предметов TFC + IE Crossover 2.1.3 из индекса сборки.
        List<String> rocks = List.of("andesite", "basalt", "chalk", "chert", "claystone", "conglomerate", "dacite",
            "diorite", "dolomite", "gabbro", "gneiss", "granite", "limestone", "marble", "phyllite", "quartzite",
            "rhyolite", "schist", "shale", "slate", "tuff");
        for (String grade : List.of("normal", "poor", "rich")) {
            String base = "tfc_ie_addon:ore/" + grade + "_uraninite";
            labels.put(base, Label.ORE);
            for (String rock : rocks) labels.put(base + "/" + rock, Label.ORE);
        }
        labels.put("tfc_ie_addon:ore/small_uraninite", Label.ORE);
        labels.put("tfc_ie_addon:powder/uraninite", Label.POWDER);
        // Точные 12 ID Immersive Engineering 12.4.2-194. Не вычислять категории по подстроке имени.
        for (String path : List.of("ore_uranium", "deepslate_ore_uranium", "raw_uranium", "raw_block_uranium"))
            labels.put("immersiveengineering:" + path, Label.ORE);
        labels.put("immersiveengineering:dust_uranium", Label.POWDER);
        labels.put("immersiveengineering:ingot_uranium", Label.INGOT);
        for (String path : List.of("nugget_uranium", "plate_uranium", "sheetmetal_uranium", "slab_sheetmetal_uranium",
                "slab_storage_uranium", "storage_uranium"))
            labels.put("immersiveengineering:" + path, Label.OTHER);
        return Map.copyOf(labels);
    }

    /** Отсутствие записи не означает отсутствие игровых эффектов. */
    public static Optional<Label> find(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(LABELS.get(id));
    }

    public static Map<String, Label> knownItems() { return LABELS; }
}
