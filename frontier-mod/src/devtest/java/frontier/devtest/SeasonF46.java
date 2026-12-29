package frontier.devtest;

import frontier.Earthworks;
import frontier.FactoriaCoreMenu;
import frontier.FieldMoisture;
import frontier.Frontier;
import frontier.LandBook;
import frontier.Territory;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static frontier.devtest.IrrigationW17.*;
import static frontier.devtest.SupplyTest.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;

/** Disposable worlds. Three rows of the same cultivar. Only TFC updates the planted crops. */
@EventBusSubscriber(modid="frontier_devtest")
public final class SeasonF46 {
    private static final String PREFIX="FRONTIER F46 ";
    private static final BlockPos RAIN=SOIL.north(10), CHANNEL=RAIN.west(11), SOURCE_WATER=CHANNEL.north(6);
    private static final List<Bed> plots=new ArrayList<>();
    private static String mode,crop,result;
    private static NetworkBookF16 book;
    private static Clock clock;
    private static Object range;
    private static Method checkBoth,rain,waterCost,temperature;
    private static IntegerProperty age;
    private static int maxAge,prepared,stock,doses,steps,pipes,trailing,trialStart;
    private static BlockPos source;
    private static long planted,initialPlayer,end,previousPlayer,previousCalendar,waitingFor;
    private static boolean season;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-f46-test").requires(src->src.hasPermission(4));
        for (String action:new String[]{"baseline","day_carrot","day_cabbage","season_carrot","season_cabbage"})
            cmd.then(Commands.literal(action).executes(c->{
                if (mode!=null || ticks!=0) return 0;
                mode=action;
                season=mode.startsWith("season_");
                crop=mode.substring(mode.indexOf('_')+1);
                pipes=mode.equals("day_carrot")?0:2;
                source=TANK.south(pipes);
                result="RUNNING";
                c.getSource().sendSuccess(()->Component.literal(PREFIX+"START "+mode),false);
                return 1;
            }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result+" ticks="+ticks),false);
            return result!=null && result.startsWith("PASS")?1:0;
        })));
    }

    private static void trace(String s) {System.out.println(PREFIX+mode+" "+s);}

    private static Class<?> tfc(String suffix) throws ClassNotFoundException {
        return Class.forName("net.dries007.tfc."+suffix);
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow();
    }

    private static Object setting(Object config,String name) throws Exception {
        return ((Supplier<?>)config.getClass().getField(name).get(config)).get();
    }

    private static final class Clock {
        final Object server;
        final Method getTicks,offset,skip,rate,login;
        final int days;
        final float originalRate,trialRate;
        final boolean online;

        Clock() throws Exception {
            server=tfc("util.calendar.Calendars").getField("SERVER").get(null);
            var t=server.getClass();
            var tag=(CompoundTag)t.getMethod("write").invoke(server);
            require(tag.contains("calendarTickRate",CompoundTag.TAG_FLOAT),"missing clock rate");
            originalRate=tag.getFloat("calendarTickRate");
            // StandCalendar may have left a disposable template frozen. Use TFC's resetToDefault formula.
            if (originalRate==0) {
                var common=tfc("config.TFCConfig").getField("COMMON").get(null);
                int minutes=(int)setting(common,"defaultCalendarDayLength");
                require(minutes>0,"invalid calendar day duration "+minutes);
                trialRate=20f/minutes;
                trace("frozenSource=true defaultDayMinutes="+minutes+" trialRate="+trialRate);
            } else trialRate=originalRate;
            online=tag.getBoolean("arePlayersLoggedOn");
            days=(int)t.getMethod("getCalendarDaysInMonth").invoke(server);
            getTicks=t.getMethod("getTicks");
            offset=t.getMethod("getCalendarTickFromOffset",long.class);
            skip=t.getMethod("skipForwardBy",long.class);
            rate=t.getMethod("setCalendarTickRate",float.class);
            login=t.getMethod("setPlayersLoggedOn",boolean.class);
            var climate=tfc("util.climate.Climate");
            var model=climate.getMethod("get",Level.class).invoke(null,level).getClass().getName();
            var config=tfc("config.TFCConfig").getField("SERVER").get(null);
            trace("seed="+level.getSeed()+" model="+model+" clock="+tag+" growthModifier="+setting(config,"cropGrowthModifier")
                    +" expiryModifier="+setting(config,"cropExpiryModifier"));
            require(trialRate>0 && Float.isFinite(trialRate) && days>0,"invalid source clock");
            if (season || mode.equals("baseline"))
                require(model.equals("net.dries007.tfc.util.climate.OverworldClimateModel"),"need tfc:overworld");
            temperature=climate.getMethod("getInstantTemperature",Level.class,BlockPos.class,
                    tfc("util.calendar.ICalendar"),long.class);
            var farm=tfc("common.blocks.soil.FarmlandBlock");
            rain=farm.getMethod("getInstantRainHydration",Level.class,BlockPos.class,long.class);
            waterCost=farm.getMethod("findMinCostWater",LevelAccessor.class,BlockPos.class);
        }

        long player() throws Exception {return (long)getTicks.invoke(server);}
        long date(long relative) throws Exception {return (long)offset.invoke(server,relative);}

        void advance(long delta) throws Exception {
            long p=player(), t=now();
            skip.invoke(server,delta);
            require(now()==t+delta && player()>p,"clock did not advance");
            waitingFor=player();
        }

        void restore(boolean done) throws Exception {
            rate.invoke(server,done?originalRate:trialRate);
            login.invoke(server,done?online:true);
        }
    }

    private static int cost(BlockPos soil) throws Exception {return (int)waterCost.invoke(null,level,soil);}
    private static float temp(BlockPos soil,long time) throws Exception {
        return (float)temperature.invoke(null,level,soil.above(),clock.server,time);
    }

    private static void baseline() throws Exception {
        for (var p:new BlockPos[]{SOIL,RAIN,CHANNEL}) {
            require(level.isEmptyBlock(p.above()) && level.canSeeSky(p.above()),"roof or terrain at "+p);
            for (int d=0;d<3*clock.days;d++) {
                long t=now()+24000L*d;
                trace("survey="+p.toShortString()+" calendar="+t+" rain="+rain.invoke(null,level,p,t)
                        +" temp="+temp(p,t)+" later="+temp(p,t+12000));
            }
        }
        result="PASS baseline seed="+level.getSeed()+" days="+3*clock.days;
    }

    private static final class Bed {
        final String lane;
        final BlockPos soil;
        long lastDose=-1,lastGrowth;
        float peak;
        boolean dead;
        int valid,intervals,paidDoses;

        Bed(String lane,BlockPos soil) throws Exception {
            this.lane=lane;
            this.soil=soil;
            require(level.isEmptyBlock(soil.above()) && level.canSeeSky(soil.above()),"obstructed plot "+soil);
            // Put a full foundation under the drain layer before placing the TFC soil.
            for (var p:BlockPos.betweenClosed(soil.offset(-1,-2,-1),soil.offset(1,-2,1)))
                level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
            for (var p:BlockPos.betweenClosed(soil.offset(-1,-1,-1),soil.offset(1,-1,1)))
                if (level.isEmptyBlock(p)) level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
            level.setBlockAndUpdate(soil.below(),Blocks.GRAVEL.defaultBlockState());
            level.setBlockAndUpdate(soil,block("tfc:farmland/mollisol").defaultBlockState());
            require(cost(soil)==5,"ambient water at "+soil);
        }

        void sow() throws Exception {
            near(soil);
            owner.setItemInHand(InteractionHand.MAIN_HAND,item("tfc:seeds/"+crop));
            owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(soil).add(0,.4375,0),Direction.UP,soil,false));
            require(owner.getMainHandItem().isEmpty() && level.getBlockState(soil.above()).is(block("tfc:crop/"+crop)),
                    "failed sowing "+soil+" state="+level.getBlockState(soil.above()));
            var n=level.getBlockEntity(soil.above()).saveWithoutMetadata(level.registryAccess());
            require(n.contains("lastGrowthTick") && n.contains("growth") && n.getFloat("growth")==0,
                    "initial age "+n);
            lastGrowth=n.getLong("lastGrowthTick");
            var farm=level.getBlockEntity(soil).saveWithoutMetadata(level.registryAccess());
            for (String key:new String[]{"n","p","k"})
                require(farm.contains(key) && farm.getFloat(key)==0,"unmatched nutrients "+farm);
        }

        void balance(long t) throws Exception {
            var farm=level.getBlockEntity(soil);
            require(farm!=null && level.getBlockState(soil.below()).is(Blocks.GRAVEL),"lost plot "+soil);
            var current=farm.getPersistentData().getCompound("FrontierWater");
            var starts=current.getLongArray("Starts");
            if (starts.length==0) {
                require(lastDose<0,"lost water history "+soil);
                return;
            }
            require(lane.equals("valve") && starts.length<=16,"water credited to "+lane);
            long start=starts[starts.length-1];
            if (start==lastDose) return;
            var saved=farm.saveWithoutMetadata(level.registryAccess()).getCompound("FrontierWater");
            require(current.equals(saved) && starts.length==Math.min(paidDoses+1,16)
                    && (lastDose<0 || starts[starts.length-2]==lastDose),"lost saved water history "+soil+" "+saved);
            require(start>=planted && start<=t && (lastDose<0 || start-lastDose>=6000),"duplicate dose "+soil);
            require(FieldMoisture.paid(level,soil,start) && FieldMoisture.paid(level,soil,start+5999)
                    && !FieldMoisture.paid(level,soil,start+6000),"wrong paid window");
            lastDose=start;
            paidDoses++;
            if (start>=end) trailing++;
            doses++;
        }

        void measure(long time,long player,boolean daily) throws Exception {
            if (dead) return;
            var state=level.getBlockState(soil.above());
            if (!state.is(block("tfc:crop/"+crop))) {
                trace("lost="+lane+" "+soil+" state="+state+" date="+time+" peak="+peak);
                require(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals("tfc:dead_crop/"+crop),
                        "crop removed unexpectedly "+state);
                dead=true;
                return;
            }
            var n=level.getBlockEntity(soil.above()).saveWithoutMetadata(level.registryAccess());
            long growth=n.getLong("lastGrowthTick");
            float g=n.getFloat("growth");
            require(growth>=lastGrowth && growth<=player && growth>=waitingFor && Float.isFinite(g) && g>=peak && g<=1,
                    "stalled crop "+soil+" previous="+lastGrowth+" clock="+player+" skip="+waitingFor+" "+n);
            int h=hydration(soil,time);
            int natural=(int)rain.invoke(null,level,soil,time);
            boolean channel=lane.equals("aqueduct");
            boolean paid=FieldMoisture.paid(level,soil,time);
            require((cost(soil)<5)==channel && h==(natural+(paid || channel?40:0))/2,"water leak "+soil+" h="+h);
            // Endpoints reconstructed for the observed interval. Random ticks may split it.
            long a=clock.date(lastGrowth-player),b=clock.date(growth-player);
            int h0=hydration(soil,a),h1=hydration(soil,b);
            float t0=temp(soil,a),t1=temp(soil,b);
            boolean ok=(boolean)checkBoth.invoke(range,h0,t0,false) && (boolean)checkBoth.invoke(range,h1,t1,false);
            if (growth>lastGrowth) {
                intervals++;
                if (ok) valid++;
            }
            if (daily || steps<2 || g==1 && peak<1) {
                var farm=level.getBlockEntity(soil).saveWithoutMetadata(level.registryAccess());
                trace("row="+lane+" pos="+soil.toShortString()+" game="+level.getGameTime()+" date="+time+" player="+player
                        +" span="+a+"-"+b+" update="+n.getLong("tick")+" growthTick="+growth+" rain="+natural+" h="+h
                        +" endpoints="+h0+"/"+h1+" temp="+t0+"/"+t1+" climate="+ok+" growth="+g+" yield="+n.getFloat("yield")
                        +" expiry="+n.getFloat("expiry")+" age="+state.getValue(age)+"/"+maxAge+" soil="+npk(farm)+" absorbed="+npk(n));
            }
            if (g==1) require(state.getValue(age)==maxAge,"maturity mismatch "+soil);
            lastGrowth=growth;
            peak=g;
        }
    }

    private static String npk(CompoundTag n) {
        return n.getFloat("n")+"/"+n.getFloat("p")+"/"+n.getFloat("k");
    }

    private static void setup() throws Exception {
        prepared=ticks;
        for (int x=-1;x<=1;x++) {
            plots.add(new Bed("valve",SOIL.offset(x,0,0)));
            plots.add(new Bed("rain",RAIN.offset(x,0,0)));
            plots.add(new Bed("aqueduct",CHANNEL.offset(x,0,0)));
        }
        // The reservoir is outside the hydration radius. Fill all aqueduct cells by scheduled ticks.
        for (var p:BlockPos.betweenClosed(SOURCE_WATER.offset(-1,-1,-1),CHANNEL.offset(1,-1,-1)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        for (var p:new BlockPos[]{SOURCE_WATER.north(),SOURCE_WATER.west(),SOURCE_WATER.east(),CHANNEL.north()})
            level.setBlockAndUpdate(p,Blocks.STONE.defaultBlockState());
        var aqueduct=block("tfc:rock/aqueduct/andesite");
        for (int z=2;z<=5;z++) {
            var pos=CHANNEL.north(z);
            var state=aqueduct.defaultBlockState().setValue(BlockStateProperties.NORTH,true)
                    .setValue(BlockStateProperties.SOUTH,true);
            require(level.setBlockAndUpdate(pos,state) && level.getFluidState(pos).isEmpty(),"empty channel "+pos);
            level.scheduleTick(pos,aqueduct,20);
        }
        level.setBlockAndUpdate(SOURCE_WATER,Blocks.WATER.defaultBlockState());
        require(cost(CHANNEL)==5,"uncontained inlet");
        for (int i=0;i<=pipes+1;i++) level.setBlock(OUT.south(i).below(),Blocks.STONE.defaultBlockState(),2);
        for (int i=1;i<=pipes;i++) level.setBlockAndUpdate(OUT.south(i),
                Frontier.IRRIGATION_PIPE.get().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_AXIS,Direction.Axis.Z));
        level.setBlockAndUpdate(source,block("create:fluid_tank").defaultBlockState());
        level.setBlockAndUpdate(OUT,Frontier.IRRIGATION_VALVE.get().defaultBlockState());
    }

    private static IFluidHandler supply() {
        var fluid=level.getCapability(Capabilities.FluidHandler.BLOCK,source,Direction.NORTH);
        require(fluid!=null,"missing tank port at "+source);
        return fluid;
    }

    private static void startTrial() throws Exception {
        clock.restore(false);
        var type=tfc("common.blocks.crop.CropBlock");
        var plant=block("tfc:crop/"+crop);
        age=(IntegerProperty)type.getMethod("getAgeProperty").invoke(plant);
        maxAge=(int)type.getMethod("getMaxAge").invoke(plant);
        range=type.getMethod("getClimateRange").invoke(plant);
        checkBoth=range.getClass().getMethod("checkBoth",int.class,float.class,boolean.class);
        int high=0;
        for (var bed:plots) if (bed.lane.equals("valve")) high=Math.max(high,hydration(bed.soil,now()));
        int minimum=Math.max(high+1,15);
        var plan=Earthworks.plan(owner,CORE,farmer,SOIL.west(),SOIL.east(),minimum,65,OUT,true);
        require(plan.contains("вентиль"),plan);
        near(FARM);
        book.scan();
        book.connect(source);
        book.designate(source,source);
        stock=supply().fill(new FluidStack(Fluids.WATER,14000),EXECUTE);
        require(stock>=1000,"short fill "+stock);
        var field=Territory.get(level).at(SOIL);
        for (int choice=0;choice<2;choice++) {
            var page=book.page(new LandBook.Request(owner.containerMenu.containerId,LandBook.Action.FIELD_FORECAST,
                    SOIL,SOIL,SOIL,field.id(),field.version(),choice),true);
            trace("forecast="+page.getString("Forecast"));
        }
        planted=now();
        initialPlayer=clock.player();
        trialStart=ticks;
        end=planted+24000L*(season?clock.days*3:1);
        for (var bed:plots) bed.sow();
        owner.setItemInHand(InteractionHand.MAIN_HAND,item("tfc:seeds/"+crop));
        turn();
        owner.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
        require(owner.gameMode.useItemOn(owner,level,ItemStack.EMPTY,InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(OUT),Direction.UP,OUT,false)).consumesAction(),"empty hand");
        var order=valve().getCompound("IrrigationOrder");
        require(order.hasUUID("Port") && order.getInt("Pipes")==pipes,"missing order or mismatched pipe "+order);
        near(FARM);
        trace("planted="+planted+" end="+end+" range="+range+" ownerMinimum="+minimum+" initial="+stock+" pipe="+pipes+" maxSpend="+(300*((end-planted)/24000)));
    }

    private static CompoundTag valve() {
        return level.getBlockEntity(OUT).saveWithoutMetadata(level.registryAccess());
    }

    private static void observe() throws Exception {
        long t=now(), p=clock.player();
        require(t>previousCalendar && p>previousPlayer,"paused clock "+t+"/"+p);
        boolean daily=previousCalendar==0 || (t-planted)/24000!=(previousCalendar-planted)/24000 || t>=end;
        long delta=Math.min(1800,end-t);
        for (var bed:plots) {
            bed.balance(t);
            bed.measure(t,p,daily);
            if (bed.lastDose>=0 && bed.lastDose+6000>t) delta=Math.min(delta,bed.lastDose+6000-t-30);
        }
        var residual=FluidStack.parseOptional(level.registryAccess(),valve().getCompound("Water"));
        int remaining=supply().getFluidInTank(0).getAmount();
        require(remaining+residual.getAmount()+25*doses==stock,"balance "+remaining+"+"+residual+" doses="+doses+" input="+stock);
        if (daily) trace("days="+(t-planted)/24000+" doses="+doses+" tank="+remaining+" total="+stock);
        if (t>=end) {
            double wet=peak("valve"), rainPeak=peak("rain"), aqua=peak("aqueduct");
            for (var bed:plots) trace("end="+bed.lane+" "+bed.soil.toShortString()+" peak="+bed.peak
                    +" dead="+bed.dead+" doses="+bed.paidDoses+" suitable="+bed.valid+"/"+bed.intervals);
            require(steps>=12 && wet>0 && aqua>0 && doses>=3 && p>initialPlayer+1000,"inconclusive steps="+steps
                    +" valve="+wet+" rain="+rainPeak+" aqueduct="+aqua+" doses="+doses);
            require(trailing<=3 && doses-trailing<=12*((end-planted)/24000),"budget exceeded "+doses);
            if (!season) require(plots.stream().noneMatch(b->b.dead || b.peak<=0
                    || b.lane.equals("valve") && b.paidDoses<2),"failed daily growth or renewal");
            require(Territory.get(level).at(SOIL).kind()==Territory.Kind.FIELD,"field lost");
            result="PASS "+mode+" beds=9 doses="+doses+" used="+(25*doses)+" valve="+wet+" rain="+rainPeak
                    +" aqueduct="+aqua+" dates="+(t-planted)+" player="+(p-initialPlayer)+" steps="+steps
                    +" pipe="+pipes+" edgeCost="+(25*trailing)+" trialTicks="+(ticks-trialStart)+" month="+clock.days;
            return;
        }
        if (remaining<300) {
            int added=supply().fill(new FluidStack(Fluids.WATER,7000),EXECUTE);
            require(added>0,"tank refill");
            stock+=added;
            trace("refill="+added+" date="+t+" total="+stock);
        }
        previousCalendar=t;
        previousPlayer=p;
        waitingFor=0;
        if (delta>1) {
            clock.advance(delta);
            steps++;
        }
    }

    private static double peak(String lane) {
        return plots.stream().filter(b->b.lane.equals(lane)).mapToDouble(b->b.peak).average().orElseThrow();
    }

    private static void step() throws Exception {
        if (ticks==1) {
            book=new NetworkBookF16(level,source);
            book.force();
        }
        if (ticks<90) return;
        if (ticks==90) {
            clock=new Clock();
            if (mode.equals("baseline")) {baseline(); return;}
            start();
        }
        require(ticks<(season?1200L+3L*clock.days*650:1200),"timeout "+steps);
        if (prepared==0) {
            if (context().town().independent(farmer)!=null) setup();
            return;
        }
        if (ticks<prepared+130) return;
        if (planted==0) {
            for (int z=2;z<=5;z++) {
                var cell=CHANNEL.north(z);
                require(level.getBlockState(cell).is(block("tfc:rock/aqueduct/andesite"))
                        && Fluids.WATER.isSame(level.getFluidState(cell).getType())
                        && level.getBlockState(cell).getValue(BlockStateProperties.HORIZONTAL_FACING)==Direction.NORTH,
                        "aqueduct unfilled "+cell+" "+level.getBlockState(cell));
            }
            owner.containerMenu=new FactoriaCoreMenu(48,owner.getInventory(),CORE);
            startTrial();
            return;
        }
        if (ticks-trialStart>=20 && level.getGameTime()%20==0) observe();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (!"RUNNING".equals(result)) return;
        level=e.getServer().overworld();
        try {
            ticks++;
            step();
            if ("RUNNING".equals(result)) return;
        } catch (Throwable ex) {
            result="ASSERTFAIL "+mode+" "+ex;
            ex.printStackTrace();
        }
        try {
            if (clock!=null && !mode.equals("baseline")) clock.restore(true);
        } catch (Exception ex) {result="ASSERTFAIL clock cleanup "+ex;}
        if (owner!=null) level.players().remove(owner);
        if (book!=null) book.close();
        System.out.println(PREFIX+result+" ticks="+ticks);
    }
}
