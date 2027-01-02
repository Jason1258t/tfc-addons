package tfcstudio.goingnuclearextras;

import com.example.goingnuclear.desk.ControlDeskBlockEntity;
import com.simibubi.create.content.redstone.displayLink.DisplayLinkContext;
import com.simibubi.create.content.redstone.displayLink.source.SingleLineDisplaySource;
import com.simibubi.create.content.redstone.displayLink.target.DisplayTargetStats;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;

/** Читает исключительно публичный кешированный снимок уже загруженного игрового пульта. */
final class DeskDisplaySource extends SingleLineDisplaySource {
    @Override public Component getName() {
        return Component.translatable("going_nuclear_extras.desk.source");
    }

    @Override protected MutableComponent provideLine(DisplayLinkContext context, DisplayTargetStats stats) {
        if (!(context.level() instanceof ServerLevel level) || !level.isLoaded(context.getSourcePos()))
            return Component.translatable(DeskStatus.label(false, false, false, false, null));
        if (!(level.getBlockEntity(context.getSourcePos()) instanceof ControlDeskBlockEntity desk) || desk.isRemoved())
            return Component.translatable(DeskStatus.label(false, false, false, false, null));
        var snapshot = desk.snapshot(); // Не обращаться к контроллеру и не догружать его чанк.
        if (snapshot == null) return Component.translatable(DeskStatus.label(false, false, false, false, null));
        var state = snapshot.state();
        return Component.translatable(DeskStatus.label(true, snapshot.linked(), snapshot.assembled(), snapshot.scram(),
            state == null ? null : state.name()));
    }

    @Override public int getPassiveRefreshTicks() { return 20; }
    @Override protected boolean allowsLabeling(DisplayLinkContext context) { return false; }
}
