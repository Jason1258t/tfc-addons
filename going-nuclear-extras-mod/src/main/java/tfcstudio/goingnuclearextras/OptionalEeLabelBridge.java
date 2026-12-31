package tfcstudio.goingnuclearextras;

import com.example.goingnuclear.desk.ControlDeskBlockEntity;
import ee.extras.api.ExternalGameLabels;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Loaded only if the optional, version-checked EE game label API is present. No writes or controls. */
final class OptionalEeLabelBridge {
    private OptionalEeLabelBridge() {}

    static void register() {
        if (ExternalGameLabels.protocolVersion() != 1) return;
        ExternalGameLabels.register(1, "going_nuclear_extras:cached_desk_label", "goingnuclear:control_desk",
            DeskLabelTokens.vocabulary(), OptionalEeLabelBridge::read);
    }

    private static String read(BlockEntity source) {
        if (!(source instanceof ControlDeskBlockEntity desk) || desk.isRemoved()
                || !(desk.getLevel() instanceof ServerLevel level) || !level.isLoaded(desk.getBlockPos())
                || level.getBlockEntity(desk.getBlockPos()) != desk) return null;
        // Existing cached UI state only. The API does not expose a controller or any command.
        var snapshot = desk.snapshot();
        if (snapshot == null) return null;
        var state = snapshot.state();
        return DeskLabelTokens.id(DeskStatus.label(true, snapshot.linked(), snapshot.assembled(), snapshot.scram(),
            state == null ? null : state.name()));
    }
}
