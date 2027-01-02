package frontier;

/** Правила фактории и рыночной площади, общие для сервера, GUI и тестов. */
public final class MarketRules {
    public static final int MIN_SIDE = 4;
    public static final int MAX_SIDE = 24;
    public static final int MAX_CORNER_DISTANCE = 24;
    public static final int STRUCTURE_PARTS = 23;
    public static final int EMPTY_MIDDLE_CELLS = 4;
    public static final int MAX_ACTIVE_NPCS = 6;
    public static final long LEVEL_2_THRESHOLD = 50L;
    public static final long LEVEL_3_THRESHOLD = 200L;

    private MarketRules() {}

    /** Уровень торговли по числу завершённых сделок (не монетам): пороги 0/50/200. */
    public static int tradeLevel(long completedDeals) {
        if (completedDeals < 0) throw new IllegalArgumentException("Число завершённых сделок не может быть отрицательным");
        if (completedDeals < LEVEL_2_THRESHOLD) return 1;
        if (completedDeals < LEVEL_3_THRESHOLD) return 2;
        return 3;
    }

    /** Следующее монотонное значение счётчика; переполнение насыщается, отрицательное отклоняется. */
    public static long nextCompletedDeals(long current) {
        if (current < 0) throw new IllegalArgumentException("Число завершённых сделок не может быть отрицательным");
        if (current == Long.MAX_VALUE) return Long.MAX_VALUE;
        return current + 1;
    }
}
