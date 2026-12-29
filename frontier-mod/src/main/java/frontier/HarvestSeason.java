package frontier;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Fixed at planting. The fruit picked last never moves the deadline. */
final class HarvestSeason {
    private HarvestSeason() {}

    static long now() {
        try {
            long tick = FieldMoisture.now();
            return tick < 0 ? -1 : tick;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return -1;
        }
    }

    /** First tick outside the current TFC season, or zero when no deadline can be established. */
    static long end(ServerLevel level, BlockPos plant) {
        if (level == null || plant == null) return 0;
        try {
            // TFC's common OverworldClimateModel also uses this solar helper on the server.
            boolean north = (boolean) Class.forName("net.dries007.tfc.client.overworld.SolarCalculator")
                    .getMethod("getInNorthernHemisphere",BlockPos.class,Level.class).invoke(null,plant,level);
            var clock = Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
            return boundary(clock,north);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return 0;
        }
    }

    static long boundary(Object clock, boolean north) {
        try {
            var calendar = Class.forName("net.dries007.tfc.util.calendar.ICalendar");
            long tick = (long) calendar.getMethod("getCalendarTicks").invoke(clock);
            long length = (long) calendar.getMethod("getCalendarTicksInMonth").invoke(clock);
            if (tick < 0 || length <= 0) return 0;
            var month = calendar.getMethod("getHemispheralCalendarMonthOfYear",boolean.class).invoke(clock,north);
            var next = month.getClass().getMethod("next");
            var season = month.getClass().getMethod("getSeason");
            var current = season.invoke(month);
            long start = tick - tick % length;
            for (int i = 0; i < 3; i++) {
                start = Math.addExact(start,length);
                month = next.invoke(month);
                if (season.invoke(month) != current) return start;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return 0;
        }
        return 0;
    }
}
