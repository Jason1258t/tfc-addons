package frontier.devtest;

import net.minecraft.server.level.ServerLevel;

/** TFC overwrites vanilla dayTime each tick. Freeze the actual calendar in this disposable overworld. */
final class StandCalendar {
    private StandCalendar() {}

    static void set(ServerLevel level, int desired) {
        if (level != level.getServer().overworld()) throw new IllegalStateException("calendar fixture requires isolated overworld");
        try {
            Class<?> calendars = Class.forName("net.dries007.tfc.util.calendar.Calendars");
            Object server = calendars.getField("SERVER").get(null);
            Class<?> type = server.getClass();
            type.getMethod("setCalendarTickRate", float.class).invoke(server, 0f);
            long current = (Long) type.getMethod("getCalendarTicks").invoke(server);
            long delta = Math.floorMod(desired - Math.floorMod(current + 18000L, 24000L), 24000L);
            type.getMethod("skipForwardBy", long.class).invoke(server, delta);
            if (Math.floorMod(level.getDayTime(), 24000L) != desired) {
                throw new IllegalStateException("actual calendar phase failed: " + level.getDayTime());
            }
            System.out.println("FRONTIER ROUTINE fixture actual TFC calendar dayTime=" + level.getDayTime() + " desired=" + desired);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("exact TFC calendar fixture API unavailable", e);
        }
    }
}
