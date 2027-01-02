package frontier;

import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Чистый выбор клеток лавки, торговца и гостя внутри рыночной площади. */
public final class StallSiteRules {
    public interface Site {
        boolean solidFloor(BlockPos floor);

        boolean open(BlockPos cell);
    }

    private StallSiteRules() {}

    /** Детерминированно выбирает свободную клетку пола зоны под системную лавку. */
    public static Optional<BlockPos> chooseStall(MarketZone zone, BlockPos core, Set<BlockPos> occupied, Site site) {
        BlockPos best = null;
        long bestDistance = Long.MAX_VALUE;
        for (int x = zone.minX(); x <= zone.maxX(); x++) {
            for (int z = zone.minZ(); z <= zone.maxZ(); z++) {
                BlockPos cell = new BlockPos(x, zone.y() + 1, z);
                if (!validStallCell(zone, cell, occupied, site)) continue;
                long dx = (long) x - core.getX();
                long dz = (long) z - core.getZ();
                long distance = dx * dx + dz * dz;
                if (best == null || distance < bestDistance
                        || (distance == bestDistance && (x < best.getX() || (x == best.getX() && z < best.getZ())))) {
                    best = cell;
                    bestDistance = distance;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    public static boolean validStallCell(MarketZone zone, BlockPos cell, Set<BlockPos> occupied, Site site) {
        if (!inside(zone, cell) || occupied.contains(cell)) return false;
        return site.solidFloor(cell.below()) && site.open(cell) && site.open(cell.above());
    }

    /** Горизонтальное направление лица лавки от прилавка к ядру. */
    public static Direction facingToward(BlockPos stall, BlockPos core) {
        int dx = core.getX() - stall.getX();
        int dz = core.getZ() - stall.getZ();
        if (dx == 0 && dz == 0) return Direction.NORTH;
        if (Math.abs(dx) >= Math.abs(dz)) return dx > 0 ? Direction.EAST : Direction.WEST;
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    /** Свободная соседняя клетка рядом с лавкой для спавна торговца. */
    public static Optional<BlockPos> chooseTraderSpawn(MarketZone zone, BlockPos stall, Direction facing,
            Set<BlockPos> occupied, Site site) {
        Direction[] around = {facing, facing.getOpposite(), facing.getClockWise(), facing.getCounterClockWise()};
        for (Direction direction : around) {
            BlockPos cell = stall.relative(direction);
            if (standable(zone, cell, occupied, site)) return Optional.of(cell);
        }
        return Optional.empty();
    }

    /** Свободная клетка на кромке площади для спавна гостя. */
    public static Optional<BlockPos> chooseGuestSpawn(MarketZone zone, BlockPos core, Set<BlockPos> occupied, Site site) {
        BlockPos best = null;
        long bestDistance = Long.MAX_VALUE;
        for (int x = zone.minX(); x <= zone.maxX(); x++) {
            for (int z = zone.minZ(); z <= zone.maxZ(); z++) {
                if (x != zone.minX() && x != zone.maxX() && z != zone.minZ() && z != zone.maxZ()) continue;
                BlockPos cell = new BlockPos(x, zone.y() + 1, z);
                if (!standable(zone, cell, occupied, site)) continue;
                long dx = (long) x - core.getX();
                long dz = (long) z - core.getZ();
                long distance = dx * dx + dz * dz;
                if (best == null || distance < bestDistance
                        || (distance == bestDistance && (x < best.getX() || (x == best.getX() && z < best.getZ())))) {
                    best = cell;
                    bestDistance = distance;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    public static boolean inside(MarketZone zone, BlockPos cell) {
        return cell.getY() == zone.y() + 1 && cell.getX() >= zone.minX() && cell.getX() <= zone.maxX()
                && cell.getZ() >= zone.minZ() && cell.getZ() <= zone.maxZ();
    }

    private static boolean standable(MarketZone zone, BlockPos cell, Set<BlockPos> occupied, Site site) {
        if (!inside(zone, cell) || occupied.contains(cell)) return false;
        return site.solidFloor(cell.below()) && site.open(cell) && site.open(cell.above());
    }
}
