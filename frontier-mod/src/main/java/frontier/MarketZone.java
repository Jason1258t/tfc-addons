package frontier;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Прямоугольник рыночной площади на одном уровне Y; включает обе крайние клетки пола. */
public record MarketZone(int minX, int y, int minZ, int maxX, int maxZ) {
    public MarketZone {
        long width = (long) maxX - minX + 1;
        long depth = (long) maxZ - minZ + 1;
        if (width < MarketRules.MIN_SIDE || width > MarketRules.MAX_SIDE
                || depth < MarketRules.MIN_SIDE || depth > MarketRules.MAX_SIDE) {
            throw new IllegalArgumentException("Стороны площади должны быть от 4 до 24 блоков");
        }
    }

    public int width() {
        return maxX - minX + 1;
    }

    public int depth() {
        return maxZ - minZ + 1;
    }

    /** Все четыре угла в пределах 24 блоков по XZ (евклидово) и |dy| ≤ 24 от ядра. */
    public boolean isNear(BlockPos core) {
        return cornerIsNear(minX, y, minZ, core)
                && cornerIsNear(maxX, y, minZ, core)
                && cornerIsNear(minX, y, maxZ, core)
                && cornerIsNear(maxX, y, maxZ, core);
    }

    public boolean intersects(MarketZone other) {
        if (other == null || y != other.y) return false;
        return minX <= other.maxX && maxX >= other.minX && minZ <= other.maxZ && maxZ >= other.minZ;
    }

    public static MarketZone fromCorners(BlockPos first, BlockPos second, BlockPos core) {
        return fromCorners(first.getX(), first.getY(), first.getZ(), second.getX(), second.getY(), second.getZ(),
                core.getX(), core.getY(), core.getZ());
    }

    public static MarketZone fromCorners(int x1, int y1, int z1, int x2, int y2, int z2,
            int coreX, int coreY, int coreZ) {
        if (y1 != y2) throw new ZoneRejectedException(ZoneError.DIFFERENT_Y);
        int minX = Math.min(x1, x2);
        int maxX = Math.max(x1, x2);
        int minZ = Math.min(z1, z2);
        int maxZ = Math.max(z1, z2);
        long width = (long) maxX - minX + 1;
        long depth = (long) maxZ - minZ + 1;
        if (width < MarketRules.MIN_SIDE || width > MarketRules.MAX_SIDE
                || depth < MarketRules.MIN_SIDE || depth > MarketRules.MAX_SIDE) {
            throw new ZoneRejectedException(ZoneError.SIZE);
        }
        if (Math.abs((long) y1 - coreY) > MarketRules.MAX_CORNER_DISTANCE
                || Math.abs((long) coreX - minX) > MarketRules.MAX_CORNER_DISTANCE
                || Math.abs((long) coreX - maxX) > MarketRules.MAX_CORNER_DISTANCE
                || Math.abs((long) coreZ - minZ) > MarketRules.MAX_CORNER_DISTANCE
                || Math.abs((long) coreZ - maxZ) > MarketRules.MAX_CORNER_DISTANCE
                || square((long) minX - coreX) + square((long) minZ - coreZ) > square(MarketRules.MAX_CORNER_DISTANCE)
                || square((long) maxX - coreX) + square((long) minZ - coreZ) > square(MarketRules.MAX_CORNER_DISTANCE)
                || square((long) minX - coreX) + square((long) maxZ - coreZ) > square(MarketRules.MAX_CORNER_DISTANCE)
                || square((long) maxX - coreX) + square((long) maxZ - coreZ) > square(MarketRules.MAX_CORNER_DISTANCE)) {
            throw new ZoneRejectedException(ZoneError.DISTANCE);
        }
        return new MarketZone(minX, y1, minZ, maxX, maxZ);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("MinX", minX);
        tag.putInt("Y", y);
        tag.putInt("MinZ", minZ);
        tag.putInt("MaxX", maxX);
        tag.putInt("MaxZ", maxZ);
        return tag;
    }

    public static MarketZone load(CompoundTag tag) {
        for (String key : new String[] {"MinX", "Y", "MinZ", "MaxX", "MaxZ"}) {
            if (!tag.contains(key, Tag.TAG_INT)) throw new IllegalArgumentException("Неполная площадь");
        }
        return new MarketZone(tag.getInt("MinX"), tag.getInt("Y"), tag.getInt("MinZ"),
                tag.getInt("MaxX"), tag.getInt("MaxZ"));
    }

    private static boolean cornerIsNear(int x, int y, int z, BlockPos core) {
        long dx = (long) x - core.getX();
        long dz = (long) z - core.getZ();
        return Math.abs((long) y - core.getY()) <= MarketRules.MAX_CORNER_DISTANCE
                && Math.abs(dx) <= MarketRules.MAX_CORNER_DISTANCE
                && Math.abs(dz) <= MarketRules.MAX_CORNER_DISTANCE
                && dx * dx + dz * dz <= (long) MarketRules.MAX_CORNER_DISTANCE * MarketRules.MAX_CORNER_DISTANCE;
    }

    private static long square(long value) {
        return value * value;
    }
}
