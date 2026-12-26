package frontier;

/** Чистые правила визитов рынка: интервалы, сроки, ночь, лимиты и ручной вызов. */
public final class VisitorRules {
    public static final int DAY_TICKS = 24000;
    public static final int TRADER_INTERVAL_MIN = 24000;
    public static final int TRADER_INTERVAL_MAX = 48000;
    public static final int TRADER_DURATION_MIN = 24000;
    public static final int TRADER_DURATION_MAX = 36000;
    public static final int GUEST_INTERVAL_MIN = 9600;
    public static final int GUEST_INTERVAL_MAX = 24000;
    public static final int GUEST_DURATION_MIN = 24000;
    public static final int GUEST_DURATION_MAX = 48000;
    public static final int GUEST_IDLE_TICKS = 6000;
    public static final int MANUAL_COOLDOWN_TICKS = 24000;
    public static final int TICK_INTERVAL = 20;
    public static final int PLAYER_RADIUS = 64;
    public static final int NIGHT_DAY_TIME = 11000;

    public static final String ROLE_TRADER_SUPPLIER = "trader_supplier";
    public static final String ROLE_TRADER_BROKER = "trader_broker";
    public static final String ROLE_GUEST = "guest_traveler";

    public enum Role { TRADER, GUEST }

    private VisitorRules() {}

    public static boolean isTrader(String role) {
        return ROLE_TRADER_SUPPLIER.equals(role) || ROLE_TRADER_BROKER.equals(role);
    }

    public static boolean isGuest(String role) {
        return ROLE_GUEST.equals(role);
    }

    public static Role roleKind(String role) {
        if (isTrader(role)) return Role.TRADER;
        if (isGuest(role)) return Role.GUEST;
        throw new IllegalArgumentException("Неизвестная роль посетителя: " + role);
    }

    /** Точная DATA resource location Easy NPC 7.20.0; базовые визиты без товарных лотов, #1189 добавляет ассортимент. */
    public static String presetId(String role) {
        roleKind(role);
        return Frontier.MOD_ID + ":easy_npc/preset/" + role + ".npc.snbt";
    }

    /** Ночной уход: dayTime внутри игровых суток строго больше 11000. */
    public static boolean isNight(long dayTime) {
        return Math.floorMod(dayTime, DAY_TICKS) > NIGHT_DAY_TIME;
    }

    public static boolean manualReady(long now, long readyAt) {
        return now >= readyAt;
    }

    public static int maxTraders(int tradeLevel) {
        return clampLevel(tradeLevel);
    }

    public static int maxGuests(int tradeLevel) {
        return clampLevel(tradeLevel) + 1;
    }

    public static int maxTotal(int tradeLevel) {
        return Math.min(MarketRules.MAX_ACTIVE_NPCS, maxTraders(tradeLevel) + maxGuests(tradeLevel));
    }

    /** Проверяет лимит роли и общий лимит ≤6 до спавна нового посетителя. */
    public static boolean canSpawn(int tradeLevel, int activeTraders, int activeGuests, Role role) {
        if (activeTraders < 0 || activeGuests < 0 || role == null) return false;
        int total = activeTraders + activeGuests;
        if (total >= MarketRules.MAX_ACTIVE_NPCS || total >= maxTotal(tradeLevel)) return false;
        return role == Role.TRADER ? activeTraders < maxTraders(tradeLevel) : activeGuests < maxGuests(tradeLevel);
    }

    public static int interval(Role role, long seed, long visitIndex) {
        return switch (role) {
            case TRADER -> TRADER_INTERVAL_MIN + roll(seed, visitIndex, 0x545241444552L,
                    TRADER_INTERVAL_MAX - TRADER_INTERVAL_MIN + 1);
            case GUEST -> GUEST_INTERVAL_MIN + roll(seed, visitIndex, 0x4755455354L,
                    GUEST_INTERVAL_MAX - GUEST_INTERVAL_MIN + 1);
        };
    }

    public static int duration(Role role, long seed, long visitIndex) {
        return switch (role) {
            case TRADER -> TRADER_DURATION_MIN + roll(seed, visitIndex, 0x44555254L,
                    TRADER_DURATION_MAX - TRADER_DURATION_MIN + 1);
            case GUEST -> GUEST_DURATION_MIN + roll(seed, visitIndex, 0x5354415947L,
                    GUEST_DURATION_MAX - GUEST_DURATION_MIN + 1);
        };
    }

    /** Детерминированная роль торговца на рыночный день: снабженец или скупщик. */
    public static String traderRole(long seed, long day) {
        return (mix(seed ^ 0x524F4C45L, day) & 1L) == 0L ? ROLE_TRADER_SUPPLIER : ROLE_TRADER_BROKER;
    }

    /**
     * Следующий срок после now без накопления просроченных слотов.
     * previous ≤ 0 означает, что срок ещё не назначался.
     */
    public static long nextSlot(long now, long previous, int interval) {
        if (interval <= 0) throw new IllegalArgumentException("Интервал должен быть положительным");
        if (previous <= 0) return safeAdd(now, interval);
        if (previous > now) return previous;
        long steps = (now - previous) / interval + 1;
        if (steps > (Long.MAX_VALUE - previous) / interval) return Long.MAX_VALUE;
        return previous + steps * interval;
    }

    public static long leaveAt(long since, int duration) {
        if (since < 0 || duration < 0) throw new IllegalArgumentException("Срок не может быть отрицательным");
        return safeAdd(since, duration);
    }

    private static int clampLevel(int tradeLevel) {
        if (tradeLevel < 1) return 1;
        return Math.min(3, tradeLevel);
    }

    private static int roll(long seed, long index, long salt, int range) {
        return (int) Math.floorMod(mix(seed ^ salt, index), (long) range);
    }

    private static long mix(long seed, long index) {
        return splitmix(seed + 0x9E3779B97F4A7C15L * (index + 1));
    }

    private static long splitmix(long value) {
        long z = value + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static long safeAdd(long base, long delta) {
        return delta > 0 && base > Long.MAX_VALUE - delta ? Long.MAX_VALUE : base + delta;
    }
}
