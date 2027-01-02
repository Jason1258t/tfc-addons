package ee.extras.api;

import java.util.ArrayList;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Versioned read-only categorical gameplay snapshot providers for the opt-in L3 reader.
 * Tokens identify labels, not measurements or ranks. Register during common setup; no write/control API.
 */
public final class ExternalGameLabels {
    public static final int UNAVAILABLE = GameLabelRegistry.UNAVAILABLE;
    private static final GameLabelRegistry<BlockEntity> REGISTRY = new GameLabelRegistry<>();
    private ExternalGameLabels() {}

    /** Query at runtime so an optional integration can reject an unsupported protocol. */
    public static int protocolVersion() { return GameLabelRegistry.VERSION; }

    /** The function reads an already loaded/current entity only and returns one declared label ID or null. */
    public static boolean register(int protocol, String providerId, String blockId,
                                   Map<String,Integer> labels, Function<BlockEntity,String> read) {
        return REGISTRY.register(protocol, providerId, blockId, labels, read);
    }

    /** Called by an active L3 module on the logical server thread, never from rendering or a client. */
    public static int readAdjacent(ServerLevel level, BlockPos reader) {
        if (level == null || reader == null || !level.getServer().isSameThread() || !level.isLoaded(reader)) return UNAVAILABLE;
        REGISTRY.freeze();
        var positions = new ArrayList<BlockPos>(6);
        for (Direction side : Direction.values()) {
            BlockPos pos = reader.relative(side);
            // Require all candidate positions loaded before inspecting any source. Never load a chunk.
            if (!level.isLoaded(pos)) return UNAVAILABLE;
            positions.add(pos);
        }
        var sources = new ArrayList<GameLabelRegistry.Source<BlockEntity>>(6);
        for (BlockPos pos : positions) {
            var id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock());
            if (id == null) return UNAVAILABLE;
            // Ignore unrelated block entities; conflicted claims still count as candidates and fail closed.
            if (!REGISTRY.claims(id.toString())) continue;
            var source = level.getBlockEntity(pos);
            if (source != null && (source.isRemoved() || source.getLevel() != level || !source.getBlockPos().equals(pos)))
                source = null;
            sources.add(new GameLabelRegistry.Source<>(id.toString(), source));
        }
        return REGISTRY.readUnique(true, sources);
    }
}
