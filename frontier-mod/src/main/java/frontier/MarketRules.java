package frontier;

/** Правила фактории и рыночной площади, общие для сервера, GUI и тестов. */
public final class MarketRules {
    public static final int MIN_SIDE = 4;
    public static final int MAX_SIDE = 24;
    public static final int MAX_CORNER_DISTANCE = 24;
    public static final int STRUCTURE_PARTS = 23;
    public static final int EMPTY_MIDDLE_CELLS = 4;
    public static final int MAX_ACTIVE_NPCS = 6;
    public static final long LEVEL_2_THRESHOLD = 512L;
    public static final long LEVEL_3_THRESHOLD = 2048L;

    private MarketRules() {}

    /** Уровни торговли пока являются только структурой: учёт оборота заблокирован #1052. */
    public static int tradeLevel(long turnover) {
        if (turnover < 0) throw new IllegalArgumentException("Оборот не может быть отрицательным");
        if (turnover < LEVEL_2_THRESHOLD) return 1;
        if (turnover < LEVEL_3_THRESHOLD) return 2;
        return 3;
    }
}
