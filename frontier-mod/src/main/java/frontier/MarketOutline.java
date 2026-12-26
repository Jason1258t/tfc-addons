package frontier;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.AABB;

/** Независимая геометрия границы принятой зоны (координаты мира, включённые клетки пола). */
public final class MarketOutline {
    private MarketOutline() {}

    public static boolean visible(boolean formed, boolean zonePresent, boolean canManage, boolean holdingPlanner) {
        return formed && zonePresent && canManage && holdingPlanner;
    }

    /** Периметр в 1/4 блока над полом, четыре стойки на его углах. */
    public static List<AABB> boxes(MarketZone zone) {
        double minX = zone.minX(), maxX = (double) zone.maxX() + 1;
        double minZ = zone.minZ(), maxZ = (double) zone.maxZ() + 1;
        double y = zone.y() + 1.25;
        List<AABB> result = new ArrayList<>(5);
        // Два близких горизонтальных контура, не вырожденный AABB: у линий остаются корректные нормали.
        result.add(new AABB(minX, y, minZ, maxX, y + .04, maxZ));
        for (double x : new double[] { minX, maxX }) {
            for (double z : new double[] { minZ, maxZ }) {
                result.add(new AABB(x - .045, y, z - .045, x + .045, y + .65, z + .045));
            }
        }
        return List.copyOf(result);
    }

    public static AABB bounds(MarketZone zone) {
        return new AABB(zone.minX() - .05, zone.y() + 1.25, zone.minZ() - .05,
                (double) zone.maxX() + 1.05, zone.y() + 1.9, (double) zone.maxZ() + 1.05);
    }
}
