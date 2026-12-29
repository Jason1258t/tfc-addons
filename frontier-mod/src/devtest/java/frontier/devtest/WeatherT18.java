package frontier.devtest;

import java.lang.reflect.Method;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Disposable TFC world, real calendar. No seed, weather edits, clock shifts or simulated growth. */
@EventBusSubscriber(modid="frontier_devtest")
public final class WeatherT18 {
    private static final String PREFIX="FRONTIER WEATHER18 ";
    private static final int[] LATITUDES={3608,1608,6200,-1192,808,8008};
    private static final int STEP=6000, MAX_STEPS=640;
    private static WeatherT18 run;
    private static String result="IDLE";

    private final ServerLevel level;
    private final Object clock,model;
    private final Method date,temperature,hydration,check,checkTemp,assess,days,idle,measure,suitable;
    private final Class<?> plot,crop,outlook;
    private final int month;
    private int index,trials;
    private String rejection,positive;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("frontier-weather18-test").requires(s->s.hasPermission(4))
                .then(Commands.literal("start").executes(c->{
                    if (run!=null) return 0;
                    try {
                        run=new WeatherT18(c.getSource().getServer().overworld());
                        result="RUNNING";
                    } catch (Exception | LinkageError error) { fail(error); }
                    c.getSource().sendSuccess(()->Component.literal(PREFIX+result),false);
                    return run!=null?1:0;
                }))
                .then(Commands.literal("report").executes(c->{
                    c.getSource().sendSuccess(()->Component.literal(PREFIX+result),false);
                    return result.startsWith("PASS")?1:0;
                })));
    }

    private static void fail(Throwable error) {
        error.printStackTrace();
        result="ASSERTFAIL "+error;
        System.out.println(PREFIX+result);
        run=null;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (run==null || event.getServer()!=run.level.getServer()) return;
        try {
            run.visit(LATITUDES[run.index++]);
            if (run.index<LATITUDES.length && (run.rejection==null || run.positive==null)) return;
            result=(run.rejection==null?"ASSERTFAIL NO_SITE":"PASS "+run.rejection)
                    +" control="+(run.positive==null?"none":run.positive)+" seed="+run.level.getSeed()
                    +" sites="+run.index+" trials="+run.trials;
            System.out.println(PREFIX+result);
            run=null;
        } catch (Exception | LinkageError | AssertionError error) { fail(error); }
    }

    private static Method method(Class<?> type,String name,Class<?>... params) throws Exception {
        var m=type.getDeclaredMethod(name,params);
        m.setAccessible(true);
        return m;
    }

    private WeatherT18(ServerLevel level) throws Exception {
        this.level=level;
        clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        var calendar=Class.forName("net.dries007.tfc.util.calendar.ICalendar");
        date=calendar.getMethod("getCalendarTicks");
        month=(int)calendar.getMethod("getCalendarDaysInMonth").invoke(clock);
        model=Class.forName("net.dries007.tfc.util.climate.Climate").getMethod("get",Level.class).invoke(null,level);
        if (!model.getClass().getName().equals("net.dries007.tfc.util.climate.OverworldClimateModel"))
            throw new IllegalStateException("need tfc:overworld, found "+model.getClass());
        temperature=model.getClass().getMethod("getInstantTemperature",LevelReader.class,BlockPos.class,long.class,int.class);
        hydration=Class.forName("net.dries007.tfc.common.blocks.soil.FarmlandBlock")
                .getMethod("getInstantHydration",Level.class,BlockPos.class,long.class);
        var range=Class.forName("net.dries007.tfc.util.climate.ClimateRange");
        check=range.getMethod("checkBoth",int.class,float.class,boolean.class);
        checkTemp=range.getMethod("checkTemperature",float.class,boolean.class);
        // Keep the separate devtest mod out of the production mod's package.
        plot=Class.forName("frontier.FieldAccess$Plot");
        crop=Class.forName("frontier.FieldCrop");
        outlook=Class.forName("frontier.CropOutlook");
        measure=method(crop,"measure",ServerLevel.class,BlockPos.class);
        suitable=method(crop,"suitable",ServerLevel.class,BlockPos.class,measure.getReturnType());
        assess=method(outlook,"assess",crop,float.class);
        days=method(Class.forName("frontier.CropGrowthTime"),"days",ServerLevel.class,BlockPos.class,crop,float.class);
        idle=method(Class.forName("frontier.CropGrowthTime"),"idleTicks",ServerLevel.class,BlockPos.class,crop);
        System.out.println(PREFIX+"seed="+level.getSeed()+" model="+model.getClass().getSimpleName()
                +" monthDays="+month+" now="+date.invoke(clock));
    }

    private float temp(BlockPos soil,long tick) throws Exception {
        return (float)temperature.invoke(model,level,soil.above(),tick,month);
    }

    private Object crop(String code) throws Exception {
        var field=crop.getDeclaredField(code);
        field.setAccessible(true);
        return field.get(null);
    }

    // One column per server tick. Up to four near-limit trials and one same-position control.
    private void visit(int z) throws Exception {
        int x=1608;
        boolean forced=level.setChunkForced(x>>4,z>>4,true);
        try {
            long now=(long)date.invoke(clock);
            int base=66;
            for (int dx=-1;dx<=2;dx++) for (int dz=-1;dz<=1;dz++)
                base=Math.max(base,level.getHeight(Heightmap.Types.WORLD_SURFACE,x+dx,z+dz)+2);
            var low=new BlockPos(x,base,z);
            int top=Math.max(base,174);
            float[] temps=new float[top-base+1];
            for (int i=0;i<temps.length;i++) temps[i]=temp(low.above(i),now);
            System.out.println(PREFIX+"survey="+low.toShortString()+" now="+now+" temperature="+temps[0]+".."+temps[temps.length-1]);
            for (var code:new String[]{"TOMATO","BARLEY","CARROT","CABBAGE"}) {
                var candidate=crop(code);
                var range=method(crop,"climateRange").invoke(candidate);
                boolean hot=code.equals("BARLEY") || code.equals("CARROT");
                for (int n=0;n<temps.length;n++) {
                    int i=hot?n:temps.length-1-n;
                    if (!checkTemp.invoke(range,temps[i],false).toString().equals("VALID")) continue;
                    boolean first=rejection==null;
                    probe(low.above(i),candidate,range,now);
                    if (first && rejection!=null && positive==null) {
                        var control=crop(code.equals("CARROT")?"TOMATO":"CARROT");
                        probe(low.above(i),control,method(crop,"climateRange").invoke(control),now);
                    }
                    break;
                }
                if (positive!=null && rejection!=null) return;
            }
        } finally {
            if (forced) level.setChunkForced(x>>4,z>>4,false);
        }
    }

    private void probe(BlockPos soil,Object candidate,Object range,long now) throws Exception {
        var from=soil.offset(-1,-2,-1);
        var to=soil.offset(2,0,1);
        for (var p:BlockPos.betweenClosed(from,to)) if (!level.isEmptyBlock(p)) return;
        var farmland=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:farmland/mollisol")).orElseThrow();
        trials++;
        try {
            for (var p:BlockPos.betweenClosed(from,to))
                if (!p.equals(soil) && !p.equals(soil.east())) level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
            level.setBlock(soil.below(),Blocks.GRAVEL.defaultBlockState(),2);
            level.setBlock(soil.east(),Blocks.WATER.defaultBlockState(),2);
            level.setBlockAndUpdate(soil,farmland.defaultBlockState());
            if (!level.canSeeSky(soil.above()) || level.getBlockEntity(soil)==null)
                throw new AssertionError("outdoor farmland "+soil);
            var weather=measure.invoke(null,level,soil);
            if (!(boolean)suitable.invoke(candidate,level,soil,weather)) return;
            int growing=(int)days.invoke(null,level,soil,candidate,0f);
            if (growing<=0 || growing>MAX_STEPS/4) throw new AssertionError("unsupported days "+growing+" "+candidate);
            var owner=FakePlayerFactory.getMinecraft(level);
            var bed=plot.getDeclaredConstructor(UUID.class,UUID.class,UUID.class,UUID.class,
                    BlockPos.class,BlockPos.class,BlockPos.class,boolean.class);
            bed.setAccessible(true);
            var plotData=bed.newInstance(new UUID(18,1),new UUID(18,2),owner.getUUID(),new UUID(18,3),
                    soil.west(),soil.north(),soil,false);
            var ctor=outlook.getDeclaredConstructor(ServerLevel.class,plot,ServerPlayer.class);
            ctor.setAccessible(true);
            var estimate=assess.invoke(ctor.newInstance(level,plotData,owner),candidate,0f);
            long due=(long)method(estimate.getClass(),"due").invoke(estimate);
            boolean risk=(boolean)method(estimate.getClass(),"risk").invoke(estimate);
            String note=(String)method(estimate.getClass(),"note").invoke(estimate);
            String context=candidate+" at="+soil.toShortString()+" now="+now+" days="+growing+" current="+weather;
            System.out.println(PREFIX+context+" due="+due+" risk="+risk+" "+note);
            // Independent path: full native hydration and TFC's own checkBoth, no Frontier range reconstruction.
            int budget=(int)idle.invoke(null,level,soil,candidate);
            int paused=0;
            boolean previous=true;
            for (int i=0;i<=growing*4;i++) {
                long t=now+(long)i*STEP;
                float c=temp(soil,t);
                int h=(int)hydration.invoke(null,level,soil,t);
                if (!Float.isFinite(c)) throw new AssertionError("invalid temperature");
                if (!(boolean)check.invoke(range,h,c,true)) {
                    String limit=checkTemp.invoke(range,c,true).toString();
                    if (i==0 || i>=growing*4 || limit.equals("VALID")) return;
                    String cause=(limit.equals("LOW")?"холод ":"жара ")+Math.round(c)+" °C через "+Math.ceilDiv(i,4)+" сут.";
                    if (!risk || due!=0 || !note.endsWith(cause)) throw new AssertionError("expected "+cause+" vs "+estimate);
                    if (rejection==null) rejection=context+" lethal="+t+" temp="+c+" hydration="+h+" step="+i+" paused="+paused;
                    return;
                }
                boolean good=(boolean)check.invoke(range,h,c,false);
                if (i==0 && !good) throw new AssertionError("current climate "+context);
                if (i>0 && (!previous || !good)) paused+=STEP;
                if (paused>=budget) return; // Expiry would be the first cause of rejection here.
                previous=good;
            }
            if (paused!=0) return; // Only a continuously suitable bed is a control with a known due tick.
            if (risk || due!=now+24000L*growing) throw new AssertionError("expected safe "+context+" vs "+estimate);
            positive=context+" due="+due;
        } finally {
            for (var p:BlockPos.betweenClosed(from,to)) level.setBlock(p,Blocks.AIR.defaultBlockState(),2);
        }
    }
}
