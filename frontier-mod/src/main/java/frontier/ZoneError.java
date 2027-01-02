package frontier;

/** Причины отказа при разметке или изменении рыночной площади. */
public enum ZoneError {
    DIFFERENT_Y("frontier.zone.different_y"),
    SIZE("frontier.zone.size"),
    DISTANCE("frontier.zone.distance"),
    OUT_OF_WORLD("frontier.zone.out_of_world"),
    NOT_SOLID("frontier.zone.not_solid"),
    UNLOADED("frontier.post.pending"),
    UNFORMED("frontier.zone.unformed"),
    DENIED("frontier.zone.denied"),
    LAND("frontier.zone.land"),
    OVERLAP("frontier.zone.overlap");

    private final String translationKey;

    ZoneError(String translationKey) {
        this.translationKey = translationKey;
    }

    public String translationKey() {
        return translationKey;
    }
}
