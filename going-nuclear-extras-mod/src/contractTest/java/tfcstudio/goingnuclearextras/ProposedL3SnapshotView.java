package tfcstudio.goingnuclearextras;

/**
 * Pure, unregistered view contract to review before any EE Extras L3 integration.
 * Nothing here is an EE API or a runtime registration: EE 2.31.0 has no confirmed public
 * external snapshot-provider registry. The result is a qualitative cached game label only.
 */
final class ProposedL3SnapshotView {
    static final String CHECKED_EE_VERSION = "2.31.0";
    static final String CHECKED_SOURCE_VERSION = "0.512-5-1";
    static final String SOURCE_BLOCK_ID = "goingnuclear:control_desk";
    private static final String NO_DATA = "going_nuclear_extras.desk.no_data";

    /** Values must eventually come from an actual server-side loaded-position and identity check. */
    record Context(String eeVersion, String sourceModVersion, String blockId,
                   boolean serverSide, boolean chunkLoaded, boolean entityCurrent) {}

    /** Already-existing cached game snapshot; never a direct controller read, command or live measurement. */
    record Snapshot(boolean linked, boolean assembled, boolean gameStop, String state) {}

    private ProposedL3SnapshotView() {}

    static String label(Context context, Snapshot snapshot) {
        if (context == null || snapshot == null || !context.serverSide() || !context.chunkLoaded()
                || !context.entityCurrent() || !CHECKED_EE_VERSION.equals(context.eeVersion())
                || !CHECKED_SOURCE_VERSION.equals(context.sourceModVersion())
                || !SOURCE_BLOCK_ID.equals(context.blockId())) return NO_DATA;
        return DeskStatus.label(true, snapshot.linked(), snapshot.assembled(), snapshot.gameStop(), snapshot.state());
    }
}
