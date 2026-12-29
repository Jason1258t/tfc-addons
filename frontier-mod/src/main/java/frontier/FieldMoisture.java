package frontier;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

/** A paid dose belongs to the actual farmland, not its crop. TFC samples both ends of a growth interval. */
public final class FieldMoisture {
    static final int DOSE=25, PERIOD=6000, HISTORY=16;
    static final String KEY="FrontierWater";
    private static boolean hooked;
    private FieldMoisture() {}

    static long now() throws ReflectiveOperationException {
        var clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        return (long)Class.forName("net.dries007.tfc.util.calendar.ICalendar").getMethod("getCalendarTicks").invoke(clock);
    }

    static boolean valid(long[] starts) {
        if (starts.length>HISTORY) return false;
        long end=0;
        for (long t:starts) {
            if (t<end || t>Long.MAX_VALUE-PERIOD) return false;
            end=t+PERIOD;
        }
        return true;
    }

    static boolean covers(long[] starts,long tick) {
        if (!valid(starts)) return false;
        for (int i=starts.length-1;i>=0;i--)
            if (starts[i]<=tick) return tick<starts[i]+PERIOD;
        return false;
    }

    static long[] append(long[] starts,long now) {
        if (!valid(starts) || now<0 || now>Long.MAX_VALUE-PERIOD
                || starts.length>0 && now<starts[starts.length-1]+PERIOD)
            throw new IllegalStateException("Проверьте срок предыдущего полива");
        var result=Arrays.copyOfRange(starts,Math.max(0,starts.length-HISTORY+1),starts.length+1);
        result[result.length-1]=now;
        return result;
    }

    public static void writeHistory(CompoundTag data,CompoundTag saved) {
        if (data.contains(KEY,CompoundTag.TAG_COMPOUND)) saved.put(KEY,data.getCompound(KEY).copy());
    }

    public static void readHistory(CompoundTag saved,CompoundTag data) {
        data.remove(KEY);
        var record=saved.getCompound(KEY);
        var starts=record.getLongArray("Starts");
        if (record.contains("Pos",CompoundTag.TAG_LONG) && !record.getString("Dimension").isEmpty()
                && starts.length!=0 && valid(starts)) data.put(KEY,record.copy());
    }

    private static long[] history(BlockEntity bed) {
        var n=bed.getPersistentData().getCompound(KEY);
        if (!n.contains("Pos") || n.getLong("Pos")!=bed.getBlockPos().asLong()
                || !n.getString("Dimension").equals(bed.getLevel().dimension().location().toString()))
            return new long[0];
        return n.getLongArray("Starts");
    }

    static CompoundTag prepare(BlockEntity bed,long tick) {
        if (!hooked) throw new IllegalStateException("Нет связи с расчётом влажности TFC");
        var tag=new CompoundTag();
        tag.putLong("Pos",bed.getBlockPos().asLong());
        tag.putString("Dimension",bed.getLevel().dimension().location().toString());
        tag.putLongArray("Starts",append(history(bed),tick));
        return tag;
    }

    // Only the server thread observes irrigation. Never load a chunk to answer a climate lookup.
    public static boolean paid(ServerLevel level,BlockPos soil,long tick) {
        if (!level.getServer().isSameThread()) return false;
        var chunk=level.getChunkSource().getChunkNow(soil.getX()>>4,soil.getZ()>>4);
        var bed=chunk==null?null:chunk.getBlockEntities().get(soil);
        return bed!=null && !bed.isRemoved() && bed.getPersistentData().contains(KEY)
                && covers(history(bed),tick);
    }

    public static boolean sample(ServerLevel level,BlockPos soil,long tick) {
        hooked=true;
        return paid(level,soil,tick);
    }

    public static int irrigated(ServerLevel level,BlockPos soil,int rain,int natural) {
        return Math.max(natural,FieldGround.layer(level.getBlockState(soil.below())).moisture(rain,true));
    }
}
