package frontier;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/** Better Fluids has linked sections, not a unique controller. Never call networkParts: it writes snapshots. */
final class IronSections {
    private static final String IRON="tfcstudio.betterfluids.IronTankEntity";

    private IronSections() {}

    private static boolean iron(StorageController.Part part) {
        if (part==null || !IRON.equals(part.entity().getClass().getName())) return false;
        return switch (part.id()) {
            case "better_fluids:iron_tank", "better_fluids:iron_tank_plate",
                 "better_fluids:iron_tank_quarter", "better_fluids:iron_tank_bevel" -> true;
            default -> false;
        };
    }

    private static Field legacy(BlockEntity be) throws ReflectiveOperationException {
        return StorageController.field(be.getClass(),"legacy");
    }

    static Optional<StorageController.Root> port(ServerLevel level,BlockPos pos) {
        try {
            var part=StorageController.loaded(level,pos);
            if (!iron(part) || legacy(part.entity()).getBoolean(part.entity())) return Optional.empty();
            return Optional.of(part.root("Секция сети Better Fluids",-1));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException incompatible) {
            return Optional.empty();
        }
    }

    static Set<BlockPos> linked(ServerLevel level,BlockPos origin,int limit) {
        try {
            var first=StorageController.loaded(level,origin);
            if (!iron(first)) return Set.of();
            var legacy=legacy(first.entity());
            if (legacy.getBoolean(first.entity())) return Set.of();
            var connected=first.entity().getClass().getMethod("connected",BlockGetter.class,BlockPos.class,Direction.class);
            var found=new HashSet<BlockPos>();
            var queue=new ArrayDeque<StorageController.Part>();
            var directions=Direction.values();
            found.add(first.pos().immutable());
            queue.add(first);
            while (!queue.isEmpty()) {
                var part=queue.remove();
                for (var direction:directions) {
                    var pos=part.pos().relative(direction);
                    if (found.contains(pos)) continue;
                    var other=StorageController.loaded(level,pos);
                    if (!iron(other) || legacy.getBoolean(other.entity())) continue;
                    var pair=new Pair(part.entity(),other.entity());
                    // The native predicate checks BOTH faces. A cut here may still allow
                    // a path to 'other' by another face, so never mark a failed edge visited.
                    if (!(boolean)connected.invoke(null,pair,part.pos(),direction)) continue;
                    if (found.size()>=limit) return Set.of();
                    found.add(pos);
                    queue.add(other);
                }
            }
            return Set.copyOf(found);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException incompatible) {
            return Set.of();
        }
    }

    /** Give the native edge predicate exactly two already-loaded entities, never the level. */
    private record Pair(BlockEntity a,BlockEntity b) implements BlockGetter {
        @Override public BlockEntity getBlockEntity(BlockPos pos) {
            if (a.getBlockPos().equals(pos)) return a;
            if (b.getBlockPos().equals(pos)) return b;
            throw new UnsupportedOperationException();
        }
        @Override public BlockState getBlockState(BlockPos pos) { throw new UnsupportedOperationException(); }
        @Override public FluidState getFluidState(BlockPos pos) { throw new UnsupportedOperationException(); }
        @Override public int getHeight() { throw new UnsupportedOperationException(); }
        @Override public int getMinBuildHeight() { throw new UnsupportedOperationException(); }
    }
}
