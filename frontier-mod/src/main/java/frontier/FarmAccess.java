package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

/** C3 supplies independent residence, ownership, access, source provenance and farmer consent. */
@FunctionalInterface
public interface FarmAccess {
    @Nullable Site authorize(ServerLevel level, @Nullable ServerPlayer player, FarmMarket.Request request);

    record Site(UUID town, Entity farmer, BlockPos work, @Nullable BlockPos treasury,
                long period, int rateBps, @Nullable Terms terms) {}

    /** promised is provisioned outside F2 and must not include reservations held by this book. */
    record Terms(int personal, int promised, int limit, long unitSpur) {
        public Terms {
            if (personal < 0 || promised < 0 || limit < 0 || unitSpur <= 0)
                throw new IllegalArgumentException("invalid farm terms");
        }

        int available(int free) {
            return (int) Math.max(0L, Math.min(limit, (long) free - personal - promised));
        }
    }
}
