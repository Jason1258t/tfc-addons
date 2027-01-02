package ie.extras.basin;

/**
 * Evidence of a successful CLF burn, not a reconstruction from a burner state. No fuel/heat mutation.
 * CLF subtracts one remaining tick per Create tick and extends it only after consuming fluid.
 */
public final class LiquidHeatProvenance {
    public static final int SCHEMA = 1;
    public static final int NONE = 0, NORMAL = 1, SUPER = 2;
    private static final int MAX_BURN = 10000; // exact Create6.0.10 / CLF3.0.0 cap
    private int mode = NONE;
    private int ceiling;
    private boolean equalOnce;

    private static boolean validMode(int mode) { return mode == NORMAL || mode == SUPER; }
    private static boolean validRemaining(int remaining) { return remaining > 0 && remaining <= MAX_BURN; }

    /** Called only by the exact CLF successful shrink hook (after the existing mod changes burn/consumes). */
    public boolean consumed(int observedMode, int remaining, boolean liquidOnly) {
        if (!liquidOnly || !validMode(observedMode) || !validRemaining(remaining)) return clear();
        boolean changed = mode != observedMode || ceiling != remaining;
        mode = observedMode;
        ceiling = remaining;
        equalOnce = true; // next tick starts from actual post-consumption state
        return changed;
    }

    public int markedMode() { return mode; }

    /** Read path: the marker is never inferred from a visible heat state. */
    public int validHeat(int observedMode, int remaining, boolean liquidOnly) {
        return liquidOnly && validMode(mode) && observedMode == mode && validRemaining(remaining) && remaining <= ceiling
                ? mode : NONE;
    }

    /** Every server tick before Create's normal countdown. A stalled or extended burn without a hook is stale. */
    public boolean tickStart(int observedMode, int remaining, boolean liquidOnly) {
        if (mode == NONE) return false;
        if (validHeat(observedMode, remaining, liquidOnly) == NONE || (!equalOnce && remaining >= ceiling))
            return clear();
        ceiling = remaining;
        equalOnce = false;
        return false;
    }

    public boolean invalidateIfNeeded(int observedMode, int remaining, boolean liquidOnly) {
        return mode != NONE && validHeat(observedMode, remaining, liquidOnly) == NONE && clear();
    }

    public boolean clear() {
        boolean changed = mode != NONE;
        mode = NONE;
        ceiling = 0;
        equalOnce = false;
        return changed;
    }

    /** Save only a current valid marker; use exact current burn count for cold restore, not old ceiling. */
    public record Saved(int schema, int mode, int remaining) {}
    public Saved save(int observedMode, int remaining, boolean liquidOnly) {
        int heat = validHeat(observedMode, remaining, liquidOnly);
        return heat == NONE ? null : new Saved(SCHEMA, heat, remaining);
    }

    /** Unknown schema, corrupt marker, unrelated heat, missing proof or changed countdown all fail closed. */
    public void restore(Saved saved, int observedMode, int remaining, boolean liquidOnly) {
        clear();
        if (saved != null && saved.schema == SCHEMA && saved.mode == observedMode && saved.remaining == remaining
                && liquidOnly && validMode(saved.mode) && validRemaining(remaining)) {
            mode = saved.mode;
            ceiling = remaining;
            equalOnce = true;
        }
    }
}
