package frontier.devtest;

import frontier.Earthworks;
import frontier.FieldWork;
import frontier.HorseTeam;
import frontier.SowingJob;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** The installed seed drill must debit six seeds. The grower must collect the actual drops. */
@EventBusSubscriber(modid="frontier_devtest")
public final class BarleyDrillTest {
    private static final String PREFIX="FRONTIER BARLEY DRILL ";
    private static final String SEEDS="tfc:seeds/barley", HARVEST="tfc:food/barley";
    private static final UUID PASS=new UUID(18,6);
    private static final List<BlockPos> tickets=new ArrayList<>();
    private static String result;
    private static BlockPos first;
    private static AbstractHorse horse;
    private static Entity drill;
    private static Vec3 farmerStart;
    private static boolean adopted;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-barley-drill").requires(s->s.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (result!=null || ticks!=0) return 0;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result+" ticks="+ticks),false);
            return result!=null && result.startsWith("PASS")?1:0;
        })));
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow();
    }

    private static List<BlockPos> strip(BlockPos center) {
        return BlockPos.betweenClosedStream(center.west(),center.east().south()).map(BlockPos::immutable).toList();
    }

    private static boolean clear(BlockPos center) {
        for (var p:BlockPos.betweenClosed(center.offset(-2,0,-3),center.offset(2,0,5))) {
            if (!level.getBlockState(p).is(Blocks.STONE)) return false;
            for (int h=1;h<=3;h++) if (!level.isEmptyBlock(p.above(h))) return false;
        }
        return true;
    }

    private static Class<?> tfc(String suffix) throws ClassNotFoundException {
        return Class.forName("net.dries007.tfc."+suffix);
    }

    private static BlockPos chooseSite() throws Exception {
        var clock=tfc("util.calendar.Calendars").getField("SERVER").get(null);
        var temp=tfc("util.climate.Climate").getMethod("getInstantTemperature",Level.class,BlockPos.class,
                tfc("util.calendar.ICalendar"),long.class);
        var rain=tfc("common.blocks.soil.FarmlandBlock").getMethod("getInstantRainHydration",Level.class,
                BlockPos.class,long.class);
        var range=tfc("common.blocks.crop.CropBlock").getMethod("getClimateRange").invoke(block("tfc:crop/barley"));
        var fits=range.getClass().getMethod("checkBoth",int.class,float.class,boolean.class);
        var candidates=new ArrayList<BlockPos>();
        for (int x=28;x>=16;x--) for (int z=3;z<=10;z++) {
            var p=BASE.offset(x,-1,z);
            if (clear(p)) candidates.add(p);
        }
        long initial=IrrigationW17.now();
        for (int step=0;step<12;step++) {
            long date=initial+6000L*step;
            site: for (var center:candidates) {
                for (var p:strip(center)) {
                    int h=(int)rain.invoke(null,level,p,date);
                    float t=(float)temp.invoke(null,level,p.above(),clock,date);
                    if (!(boolean)fits.invoke(range,h,t,false)) continue site;
                }
                if (step>0) clock.getClass().getMethod("skipForwardBy",long.class).invoke(clock,date-initial);
                require(IrrigationW17.now()==date,"site date");
                System.out.println(PREFIX+"first="+center+" climate="+range+" date="+date);
                return center;
            }
        }
        throw new AssertionError("no suitable TFC climate on "+candidates.size()+" clear strips");
    }

    private static SowingJob.View assign() {
        return SowingJob.assign(owner,CORE,farmer,PASS,horse.getUUID(),drill.getUUID(),first,Direction.SOUTH,2);
    }

    private static void reject() {
        try {assign();}
        catch (IllegalArgumentException ex) {
            require(ex.getMessage().contains("семена") && !HorseTeam.attached(horse,drill),"unexpected refusal "+ex);
            return;
        }
        throw new AssertionError("bad drill contents accepted");
    }

    private static void harness() throws Exception {
        var clock=tfc("util.calendar.Calendars").getField("SERVER").get(null);
        long now=(long)clock.getClass().getMethod("getTicks").invoke(clock);
        horse=(AbstractHorse)BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfc:horse"))
                .orElseThrow().create(level);
        horse.getClass().getMethod("setBirthTick",long.class).invoke(horse,now-10000000L);
        horse.getClass().getMethod("setFamiliarity",float.class).invoke(horse,.5f);
        horse.setPos(Vec3.atBottomCenterOf(first.above()));
        drill=BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfcastikorcarts:seed_drill/maple"))
                .orElseThrow().create(level);
        drill.setPos(Vec3.atBottomCenterOf(first.above().north(2)));
        require(level.addFreshEntity(horse) && level.addFreshEntity(drill),"spawn");
        farmerStart=level.getEntity(farmer).position();
        var seeds=item(SEEDS);
        require(seeds.is(TagKey.create(Registries.ITEM,ResourceLocation.parse("astikorcartsredux:seed_drill_plantable"))),
                "seed not accepted by drill menu");
        var inv=(Container)drill;
        inv.setItem(0,seeds.copyWithCount(5));
        reject();
        inv.setItem(1,item(SEED));
        reject();
        inv.removeItemNoUpdate(1);
        inv.setItem(0,seeds.copyWithCount(6));
        var job=assign();
        require(job.equals(assign()) && job.remaining()==6 && job.crop().equals("barley")
                && HorseTeam.attached(horse,drill),"start "+job);
    }

    private static FieldWork.PlanView handover() {
        return FieldWork.adoptSowing(owner,CORE,farmer,PASS,true);
    }

    private static void sow() throws Exception {
        var job=SowingJob.view(level,farmer);
        if (ticks%100==0) System.out.println(PREFIX+job);
        require(job!=null && !job.phase().equals("HELD"),"disputed "+job);
        if (!job.phase().equals("DONE")) return;
        var beds=strip(first);
        require(job.planted()==6 && job.remaining()==0 && job.equals(assign()) && ((Container)drill).isEmpty()
                && !HorseTeam.attached(horse,drill) && !SowingJob.busy(level,farmer)
                && drill.getZ()-first.getZ()+1.5>2.5 && level.getEntity(farmer).position().distanceTo(farmerStart)>5,
                "pass "+job);
        for (var p:BlockPos.betweenClosed(first.offset(-2,0,-3),first.offset(2,0,5))) {
            var state=level.getBlockState(p.above());
            require(beds.contains(p)?state.is(block("tfc:crop/barley")):state.isAir(),"strip "+p+" "+state);
        }
        var plan=handover();
        require(plan.equals(handover()) && plan.plots().size()==6 && plan.completed()==0
                && plan.plots().stream().allMatch(v->v.phase().equals("GROW") && v.crop().equals("barley"))
                && chest(FARM).isEmpty(),"adoption "+plan);
        for (var p:beds) BarleyFieldTest.matureBarley(p);
        adopted=true;
        System.out.println(PREFIX+"planted=6 charged=6 outside=0 adopted=6 matureFixture=6");
    }

    private static void harvest() {
        var plan=FieldWork.planView(level,farmer);
        require(plan!=null && plan.order().equals(PASS) && plan.plots().stream()
                .noneMatch(v->v.phase().equals("HELD") || v.phase().equals("SKIPPED")),"harvest interrupted "+plan);
        if (ticks%300==0) System.out.println(PREFIX+plan);
        if (!plan.done()) return;
        int food=plan.plots().stream().mapToInt(FieldWork.View::food).sum();
        int seeds=plan.plots().stream().mapToInt(FieldWork.View::seeds).sum();
        var chest=chest(FARM);
        require(plan.completed()==6 && plan.equals(handover()) && plan.plots().stream()
                .allMatch(v->v.phase().equals("DONE") && v.food()>0 && level.isEmptyBlock(v.soil().above()))
                && seeds==6 && chest.countItem(item(SEEDS).getItem())==seeds && chest.countItem(item(HARVEST).getItem())==food
                && chest.getItem(0).isEmpty() && ((Container)drill).isEmpty(),"balance "+plan);
        for (var drop:level.getEntitiesOfClass(ItemEntity.class,new AABB(first).inflate(4,3,7)))
            require(!drop.getItem().is(item(SEEDS).getItem()) && !drop.getItem().is(item(HARVEST).getItem()),"lost drop");
        result="PASS planted=6 harvested=6 drill=0 seeds=6 food="+food+" market=0 outside=0 duplicate=blocked";
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (!"RUNNING".equals(result)) return;
        level=e.getServer().overworld();
        try {
            if (++ticks==1) for (int x=100;x<=102;x++) for (int z=99;z<=101;z++)
                if (level.setChunkForced(x,z,true)) tickets.add(new BlockPos(x,0,z));
            if (ticks<90) return;
            require(ticks<4800,"timeout");
            if (ticks==90) start();
            if (context().town().independent(farmer)==null) return;
            if (first==null) {
                first=chooseSite();
                for (var p:BlockPos.betweenClosed(first.offset(-2,-1,-3),first.offset(2,-1,5)))
                    level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
                for (var p:strip(first)) level.setBlockAndUpdate(p,block("tfc:farmland/mollisol").defaultBlockState());
                Earthworks.plan(owner,CORE,farmer,strip(first),10,70,null,true);
            } else if (drill==null) {
                if (Earthworks.status(owner,CORE,farmer,false).contains("Готово")) harness();
            } else if (!adopted) sow();
            else harvest();
            if ("RUNNING".equals(result)) return;
        } catch (Throwable ex) {
            result="ASSERTFAIL ticks="+ticks+" "+ex;
            ex.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        for (var p:tickets) level.setChunkForced(p.getX(),p.getZ(),false);
        System.out.println(PREFIX+result+" ticks="+ticks);
    }
}
