package frontier.devtest;

import frontier.Earthworks;
import frontier.FactoriaCoreMenu;
import frontier.FieldWork;
import frontier.Frontier;
import frontier.Territory;
import java.util.List;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;

import static frontier.devtest.IrrigationW17.*;
import static frontier.devtest.SupplyTest.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

/** One farmer, one real seed and one harvested crop. Only maturity is accelerated. */
@EventBusSubscriber(modid="frontier_devtest")
public final class BarleyFieldTest {
    private static final String PREFIX="FRONTIER BARLEY ";
    private static final String GRAIN_SEED="tfc:seeds/barley", PRODUCE="tfc:food/barley";
    private static String mode,result;
    private static NetworkBookF16 book;
    private static boolean watered,accelerated;
    private static BlockPos bed;
    private static Object calendar;
    private static int revisit;
    private static long first,second;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-barley-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"plain","irrigated"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null || ticks!=0) return 0;
            mode=action;
            watered=mode.equals("irrigated");
            c.getSource().sendSuccess(()->Component.literal(PREFIX+"START "+mode),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result+" ticks="+ticks),false);
            return result!=null && result.startsWith("PASS")?1:0;
        })));
    }

    private static Class<?> tfc(String suffix) throws ClassNotFoundException {
        return Class.forName("net.dries007.tfc."+suffix);
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow();
    }

    private static void forward(long target) throws Exception {
        long delta=target-now();
        require(delta>=0,"date regression");
        if (delta>0) calendar.getClass().getMethod("skipForwardBy",long.class).invoke(calendar,delta);
        require(now()==target,"wrong TFC date");
    }

    // The W18 reference plot can exceed the barley limit of 23 C. Find a suitable place and date
    // using the active TFC model. Both paid visits must be possible with the same moisture order.
    private static void select() throws Exception {
        calendar=tfc("util.calendar.Calendars").getField("SERVER").get(null);
        var temp=tfc("util.climate.Climate").getMethod("getInstantTemperature",Level.class,BlockPos.class,
                tfc("util.calendar.ICalendar"),long.class);
        var rain=tfc("common.blocks.soil.FarmlandBlock").getMethod("getInstantRainHydration",Level.class,
                BlockPos.class,long.class);
        var range=tfc("common.blocks.crop.CropBlock").getMethod("getClimateRange").invoke(block("tfc:crop/barley"));
        var fits=range.getClass().getMethod("checkBoth",int.class,float.class,boolean.class);
        long initial=now();
        for (int step=0;step<8;step++) {
            long a=initial+6000L*step;
            for (var p:BlockPos.betweenClosed(SOIL.west(3),SOIL.east(4).south(3))) {
                if (!level.isEmptyBlock(p.above()) || !level.canSeeSky(p.above())) continue;
                float t=(float)temp.invoke(null,level,p.above(),calendar,a);
                int h=(int)rain.invoke(null,level,p,a)/2;
                if (h<10 || !(boolean)fits.invoke(range,h,t,false)
                        || watered && !(boolean)fits.invoke(range,h+20,t,false)) continue;
                for (int visit=1;visit<=4;visit++) {
                    long b=a+6000L*visit;
                    float later=(float)temp.invoke(null,level,p.above(),calendar,b);
                    if (watered && ((int)rain.invoke(null,level,p,b)/2!=h
                            || !(boolean)fits.invoke(range,h+20,later,false))) continue;
                    bed=p.immutable();
                    first=a;
                    second=b;
                    dry=h;
                    wet=h+20;
                    forward(a);
                    System.out.println(PREFIX+"site="+bed+" temp="+t+" later="+later+" dry="+h+" date="+a+" next="+b);
                    return;
                }
            }
        }
        throw new AssertionError("no suitable TFC climate near "+SOIL+" date="+initial+" range="+range);
    }

    private static void prepareBed() throws Exception {
        select();
        plot(bed);
        level.setBlock(bed.below(2),Blocks.STONE.defaultBlockState(),2);
        level.setBlockAndUpdate(bed.below(),Blocks.GRAVEL.defaultBlockState());
        require(hydration(bed,now())==dry,"unexpected natural source");
        if (watered) {
            for (var p:List.of(OUT,TANK)) level.setBlock(p.below(),Blocks.STONE.defaultBlockState(),2);
            level.setBlockAndUpdate(TANK,block("create:fluid_tank").defaultBlockState());
            level.setBlockAndUpdate(OUT,Frontier.IRRIGATION_VALVE.get().defaultBlockState());
        }
        ready=ticks+40;
    }

    private static void authorize() throws Exception {
        near(FARM);
        if (!watered) {
            Earthworks.plan(owner,CORE,farmer,bed,bed,dry,dry,null,true);
            return;
        }
        owner.containerMenu=new FactoriaCoreMenu(48,owner.getInventory(),CORE);
        book.scan();
        book.connect(TANK);
        book.designate(TANK,TANK);
        require(tank().fill(new FluidStack(Fluids.WATER,1000),EXECUTE)==1000,"short fill");
        Earthworks.plan(owner,CORE,farmer,List.of(bed),wet,wet,OUT,true);
        owner.setItemInHand(InteractionHand.MAIN_HAND,item(GRAIN_SEED));
        turn();
        owner.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
        require(owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(OUT),Direction.UP,OUT,false)).consumesAction(),"empty hand");
        near(FARM);
        var order=level.getBlockEntity(OUT).saveWithoutMetadata(level.registryAccess()).getCompound("IrrigationOrder");
        require(order.getString("Crop").equals("barley") && order.getBoolean("BeforeSowing")
                && remaining()==1000,"wrong pre-sowing order "+order);
    }

    private static void balance(int round) throws Exception {
        var n=level.getBlockEntity(bed).saveWithoutMetadata(level.registryAccess()).getCompound("FrontierWater");
        int h=hydration(bed,now());
        var dates=n.getLongArray("Starts");
        if (!watered) {
            require(dates.length==0 && h==dry && !level.getBlockState(OUT).is(Frontier.IRRIGATION_VALVE.get()),
                    "unexpected irrigation "+h+" "+n);
            return;
        }
        require(dates.length==round && dates[0]==first && (round==1 || dates[1]==second)
                && h==wet && remaining()==1000-25*round,"water "+remaining()+" h="+h+" "+n);
    }

    static void matureBarley(BlockPos bed) throws Exception {
        var pos=bed.above();
        var state=level.getBlockState(pos);
        var entity=level.getBlockEntity(pos);
        require(state.is(block("tfc:crop/barley")) && entity!=null,"missing plant");
        var type=tfc("common.blocks.crop.CropBlock");
        var age=(IntegerProperty)type.getMethod("getAgeProperty").invoke(state.getBlock());
        require((int)type.getMethod("getMaxAge").invoke(state.getBlock())==7 && state.getValue(age)<7,"age");
        var crop=tfc("common.blockentities.CropBlockEntity");
        crop.getMethod("setGrowth",float.class).invoke(entity,1f);
        crop.getMethod("setYield",float.class).invoke(entity,1f);
        entity.setChanged();
        level.setBlockAndUpdate(pos,state.setValue(age,7));
        require(level.getBlockEntity(pos)==entity,"crop replaced");
        System.out.println(PREFIX+"maturity fixture growth=1 yield=1 age=7 sameBE=true");
    }

    private static int count(String id) {return chest(FARM).countItem(item(id).getItem());}

    private static void run(int elapsed) throws Exception {
        if (elapsed==0) authorize();
        if (elapsed<60) return;
        if (elapsed==60) {
            balance(1);
            require(chest(FARM).isEmpty() && level.isEmptyBlock(bed.above()),"occupied");
            chest(FARM).setItem(1,item(GRAIN_SEED));
            FieldWork.assignForMarket(owner,CORE,farmer,bed,FIELD);
        }
        var job=FieldWork.view(level,farmer);
        require(job!=null && !job.phase().equals("HELD"),"field "+job);
        if (ticks%180==0) System.out.println(PREFIX+job);
        if (job.phase().equals("GROW") && !accelerated) {
            require(job.crop().equals("barley") && count(GRAIN_SEED)==0 && count(PRODUCE)==0
                    && level.getBlockState(bed.above()).is(block("tfc:crop/barley")),"not sown "+job);
            if (watered && revisit==0) {
                balance(1);
                forward(second);
                require(hydration(bed,now())==dry,"pre-sowing interval did not end");
                revisit=ticks+60;
                return;
            }
            if (ticks<revisit) return;
            balance(2);
            matureBarley(bed);
            accelerated=true;
        }
        if (!job.phase().equals("DONE")) return;
        balance(2);
        require(accelerated && job.seeds()==1 && job.food()>0 && count(GRAIN_SEED)==1 && count(PRODUCE)==job.food()
                && chest(FARM).getItem(0).isEmpty() && count("tfc:food/barley_grain")==0
                && level.isEmptyBlock(bed.above()) && Territory.get(level).at(bed).kind()==Territory.Kind.FIELD,
                "harvest, storage or market "+job+" chest="+chest(FARM).saveCustomOnly(level.registryAccess()));
        result="PASS "+mode+" seed=1-0-1 crop=barley ageFixture=7 food="+job.food()+" market=0 processed=0 water="
                +(watered?"1000-975-950":"none")+" h="+(watered?wet:dry);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (mode==null || result!=null) return;
        level=e.getServer().overworld();
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,TANK);
                book.force();
            }
            if (ticks<90) return;
            require(ticks<3000,"timeout");
            if (ticks==90) start();
            if (context().town().independent(farmer)==null) return;
            if (ready==0) prepareBed();
            if (ticks>=ready) run(ticks-ready);
            if (result==null) return;
        } catch (Throwable ex) {
            result="ASSERTFAIL "+mode+" ticks="+ticks+" "+ex;
            ex.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        if (book!=null) book.close();
        System.out.println(PREFIX+result+" ticks="+ticks);
    }
}
