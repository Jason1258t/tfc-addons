package frontier;

/** Отказ валидации рыночной площади с машиночитаемой причиной и ключом локализации. */
public class ZoneRejectedException extends IllegalArgumentException {
    private final ZoneError error;

    public ZoneRejectedException(ZoneError error) {
        super(error.translationKey());
        this.error = error;
    }

    public ZoneError error() {
        return error;
    }
}
