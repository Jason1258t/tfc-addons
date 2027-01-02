package frontier;

import frontier.FieldAccess.Plot;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/** One read-only local forecast per visit. All candidate seeds share the same weather samples. */
final class CropOutlook {
    static final int STEP=6000, DAY=24000, LIMIT=4096;
    record Water(int min,int max) {}
    record Sample(float temperature,int moisture,int watered) {}
    record Range(float low,float high,int dry,int wet) {
        static Range read(Object range,boolean tolerance) throws ReflectiveOperationException {
            var c=range.getClass();
            return new Range((float)c.getMethod("getMinTemperature",boolean.class).invoke(range,tolerance),
                    (float)c.getMethod("getMaxTemperature",boolean.class).invoke(range,tolerance),
                    (int)c.getMethod("getMinHydration",boolean.class).invoke(range,tolerance),
                    (int)c.getMethod("getMaxHydration",boolean.class).invoke(range,tolerance));
        }
        boolean fits(float t,int h) {return t>=low && t<=high && h>=dry && h<=wet;}
    }

    record Estimate(long due,String note,boolean risk) {
        boolean possible() {return due>0;}
        static Estimate unknown() {return new Estimate(0,"Прогноз созревания недоступен",false);}
    }
    interface Weather { Sample at(int index) throws ReflectiveOperationException; }

    private final ServerLevel level;
    private final BlockPos soil;
    private final Object clock;
    private final Method temperature,rain;
    private final long now;
    private final WaterPlan.Layer layer;
    private final boolean source;
    private final Water water;
    private final List<Sample> samples=new ArrayList<>();

    CropOutlook(ServerLevel level,Plot plot,ServerPlayer owner) throws ReflectiveOperationException {
        this.level=level;
        soil=plot.soil();
        now=FieldMoisture.now();
        var farm=Class.forName("net.dries007.tfc.common.blocks.soil.FarmlandBlock");
        clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        temperature=Class.forName("net.dries007.tfc.util.climate.Climate").getMethod("getInstantTemperature",
                Level.class,BlockPos.class,Class.forName("net.dries007.tfc.util.calendar.ICalendar"),long.class);
        rain=farm.getMethod("getInstantRainHydration",Level.class,BlockPos.class,long.class);
        source=(boolean)farm.getMethod("isSourceBlockPresent",Level.class,BlockPos.class).invoke(null,level,soil);
        layer=FieldGround.layer(level.getBlockState(soil.below()));
        water=source?null:Earthworks.forecastWater(level,owner,plot);
    }

    private Sample sample(int index) throws ReflectiveOperationException {
        if (index==samples.size()) {
            long date=now+(long)index*STEP;
            float t=(float)temperature.invoke(null,level,soil.above(),clock,date);
            int r=(int)rain.invoke(null,level,soil,date);
            boolean paid=index==0 && FieldMoisture.paid(level,soil,date);
            samples.add(new Sample(t,layer.moisture(r,source || paid),layer.moisture(r,true)));
        }
        return samples.get(index);
    }

    Estimate assess(FieldCrop crop,float growth) throws ReflectiveOperationException {
        int days=CropGrowthTime.days(level,soil,crop,growth);
        if (days<1) return Estimate.unknown();
        int idle=CropGrowthTime.idleTicks(level,soil,crop);
        var range=crop.climateRange();
        return project(crop.label,now,days,idle,Range.read(range,false),Range.read(range,true),water,this::sample);
    }

    // As in CropHelpers, both ends must allow growth. Tolerated pauses spend the plant's expiry budget.
    static Estimate project(String name,long now,int days,int idle,Range growth,Range survival,Water water,Weather weather)
            throws ReflectiveOperationException {
        if (days<1 || days>LIMIT/4 || now<0 || now>Long.MAX_VALUE-(long)LIMIT*STEP || idle<0)
            return Estimate.unknown();
        int remaining=days*DAY,paused=0,wet=0;
        boolean previous=false;
        String start=name+" · нужно около "+days+" сут. роста";
        for (int i=0;i<=LIMIT;i++) {
            var s=weather.at(i);
            float t=s.temperature();
            int h=s.moisture();
            if (!Float.isFinite(t) || h<0 || h>100 || s.watered()<0 || s.watered()>100) return Estimate.unknown();
            if (i>0 && water!=null && (!growth.fits(t,h) || !WaterPlan.within(h,water.min,water.max))
                    && WaterPlan.within(s.watered(),water.min,water.max) && growth.fits(t,s.watered())) {
                h=s.watered();
                wet++;
            }
            String problem=null;
            if (!survival.fits(t,h)) {
                if (t<survival.low || t>survival.high)
                    problem=(t<survival.low?"холод ":"жара ")+Math.round(t)+" °C";
                else problem=(h<survival.dry?"сухо ":"переувлажнение ")+h+" %";
            }
            boolean good=growth.fits(t,h);
            if (i>0 && problem==null) {
                if (good && previous) remaining-=STEP;
                else if ((paused+=STEP)>=idle) problem="слишком долгая пауза роста";
            }
            if (problem!=null)
                return new Estimate(0,start+" · "+problem+" через "+Math.ceilDiv(i,4)+" сут.",true);
            if (remaining<=0) return new Estimate(now+(long)i*STEP,
                    name+" · до зрелости около "+Math.ceilDiv(i,4)+" сут."
                    +(paused>0?" · с паузами роста":"")+(wet>0?" · при регулярном поливе":""),false);
            previous=good;
        }
        return Estimate.unknown();
    }
}
