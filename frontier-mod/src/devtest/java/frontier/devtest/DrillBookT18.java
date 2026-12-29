package frontier.devtest;

import frontier.Earthworks;
import frontier.FactoriaCoreMenu;
import frontier.FieldLayout;
import frontier.FieldWork;
import frontier.HorseTeam;
import frontier.LandBook;
import frontier.SowingJob;
import frontier.Territory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** The fake owner selects a bed. Only the server book may start the team or hand over the planted strip. */
@EventBusSubscriber(modid="frontier_devtest")
public final class DrillBookT18 {
    private static final String PREFIX="FRONTIER DRILL BOOK18 ",SEEDS="tfc:seeds/barley",FOOD_ID="tfc:food/barley";
    private static final int MENU=59;
    private static final ArrayList<BlockPos> tickets=new ArrayList<>();
    private static String result;
    private static FieldLayout.Plan strip;
    private static NetworkBookF16 book;
    private static AbstractHorse horse;
    private static Entity drill;
    private static Vec3 farmerStart,drillStart;
    private static UUID order;
    private static boolean adopted;
    private static int prepared;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-drill-book18-test").requires(src->src.hasPermission(4));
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

    private static Class<?> tfc(String suffix) throws ClassNotFoundException {
        return Class.forName("net.dries007.tfc."+suffix);
    }

    // Same prepared floor and TFC climate probe as BarleyDrillTest, deriving every bed from the book layout.
    private static FieldLayout.Plan site() throws Exception {
        var clock=tfc("util.calendar.Calendars").getField("SERVER").get(null);
        var temp=tfc("util.climate.Climate").getMethod("getInstantTemperature",Level.class,BlockPos.class,
                tfc("util.calendar.ICalendar"),long.class);
        var rain=tfc("common.blocks.soil.FarmlandBlock").getMethod("getInstantRainHydration",Level.class,
                BlockPos.class,long.class);
        var range=tfc("common.blocks.crop.CropBlock").getMethod("getClimateRange").invoke(block("tfc:crop/barley"));
        var fits=range.getClass().getMethod("checkBoth",int.class,float.class,boolean.class);
        int code=FieldLayout.code(FieldLayout.Design.DRILL,0,true);
        require(code==35,"dry south layout");
        var candidates=new ArrayList<FieldLayout.Plan>();
        for (int x=28;x>=16;x--) for (int z=3;z<=10;z++) {
            var start=BASE.offset(x,-1,z);
            var p=FieldLayout.place(code,start.south(2));
            require(p.heading()==Direction.SOUTH && p.drillStart().equals(start),"wrong hitch");
            if (BlockPos.betweenClosedStream(p.first(),p.last()).allMatch(tile->level.getBlockState(tile).is(Blocks.STONE)
                    && level.isEmptyBlock(tile.above()) && level.isEmptyBlock(tile.above(2))
                    && level.isEmptyBlock(tile.above(3)))) candidates.add(p);
        }
        long initial=IrrigationW17.now();
        for (int step=0;step<12;step++) {
            long date=initial+6000L*step;
            site: for (var candidate:candidates) {
                for (var p:candidate.beds()) {
                    int h=(int)rain.invoke(null,level,p,date);
                    float t=(float)temp.invoke(null,level,p.above(),clock,date);
                    if (!(boolean)fits.invoke(range,h,t,false)) continue site;
                }
                if (step>0) clock.getClass().getMethod("skipForwardBy",long.class).invoke(clock,date-initial);
                require(IrrigationW17.now()==date,"site date");
                System.out.println(PREFIX+"first="+candidate.drillStart()+" date="+date+" climate="+range);
                return candidate;
            }
        }
        throw new AssertionError("no suitable TFC climate on "+candidates.size()+" clear strips");
    }

    private static void prepare() throws Exception {
        strip=site();
        for (var p:BlockPos.betweenClosed(strip.first().below(),strip.last().below()))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        for (var p:strip.beds()) level.setBlockAndUpdate(p,block("tfc:farmland/mollisol").defaultBlockState());
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
        book=new NetworkBookF16(level,strip.anchor());
        var list=book.page(new LandBook.Request(MENU,CARE_LIST,strip.anchor(),strip.first(),strip.last(),LandBook.NONE,0,
                FieldLayout.pack(strip.code(),0)),true);
        var workers=list.getList("Farmers",Tag.TAG_COMPOUND);
        var person=workers.getCompound(0);
        require(workers.size()==1 && farmer.equals(person.getUUID("Id")) && person.getLong("Work")==FARM.asLong()
                && Arrays.equals(person.getLongArray("Valves"),new long[]{LandBook.DRY_FIELD.asLong()}),"workers "+list);
        var quote=book.page(new LandBook.Request(MENU,CARE_QUOTE,strip.valve(),strip.first(),strip.last(),farmer,0,
                FieldLayout.pack(strip.code(),new LandBook.Moisture(10,70).pack())),true);
        require(quote.getInt("Layout")==35 && quote.getInt("Gaps")==39
                && strip.matches(quote.getLongArray("CareBeds")),"care "+quote);
        book.page(LandBook.careApproval(MENU,quote),true);
        require(strip.paths().stream().allMatch(p->Territory.get(level).at(p)==null),"passage claimed");
        prepared=ticks;
    }

    private static LandBook.Request request(boolean harvest) throws Exception {
        var point=strip.beds().getLast(); // Never the central hitch.
        var field=book.page(new LandBook.Request(MENU,INSPECT,strip.anchor(),point,point,LandBook.NONE,0,0),true);
        var care=field.getCompound("FieldCare");
        var q=LandBook.drillQuote(MENU,strip.anchor(),field,harvest);
        require(q!=null && care.getBoolean("Dry") && care.getInt("Layout")==35
                && q.first().equals(point) && q.id().equals(field.getUUID("Parcel")),"no strip in book "+field);
        return q;
    }

    private static LandBook.Request review(LandBook.Request q) throws Exception {
        CompoundTag page=book.page(q,true);
        var approval=LandBook.drillApproval(q,page);
        var first=strip.drillStart();
        require(approval!=null && page.getLong("Work")==FARM.asLong() && page.getLong("First")==first.asLong()
                && page.getLong("HorsePos")==first.above().asLong() && page.getLong("DrillPos")==first.above().north(2).asLong()
                && "south".equals(page.getString("Heading")) && "barley".equals(page.getString("Crop"))
                && FieldWork.planView(level,farmer)==null && !HorseTeam.attached(horse,drill),"preview "+page);
        return approval;
    }

    private static UUID sign(LandBook.Request q) throws Exception {
        var stale=review(q);
        book.page(new LandBook.Request(MENU,DRILL_ASSIGN,stale.center(),stale.first(),stale.last(),stale.id(),
                stale.revision(),1-stale.choice()),false);
        book.page(stale,false);
        var approval=review(q);
        var receipt=book.page(approval,true);
        require(LandBook.drillResult(q,receipt,true),"receipt "+receipt);
        book.page(approval,false);
        return receipt.getUUID("Order");
    }

    private static void team() throws Exception {
        book.page(request(true),false);
        var q=request(false);
        book.page(q,false); // No team.
        var clock=tfc("util.calendar.Calendars").getField("SERVER").get(null);
        long now=(long)clock.getClass().getMethod("getTicks").invoke(clock);
        horse=(AbstractHorse)BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfc:horse"))
                .orElseThrow().create(level);
        horse.getClass().getMethod("setBirthTick",long.class).invoke(horse,now-10000000L);
        horse.getClass().getMethod("setFamiliarity",float.class).invoke(horse,.5f);
        horse.setPos(Vec3.atBottomCenterOf(strip.drillStart().above()));
        drill=BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfcastikorcarts:seed_drill/maple"))
                .orElseThrow().create(level);
        drill.setPos(Vec3.atBottomCenterOf(strip.drillStart().above().north(2)));
        require(level.addFreshEntity(horse) && level.addFreshEntity(drill),"spawn");
        farmerStart=level.getEntity(farmer).position();
        drillStart=drill.position();
        var seeds=item(SEEDS);
        require(seeds.is(TagKey.create(Registries.ITEM,ResourceLocation.parse("astikorcartsredux:seed_drill_plantable"))),
                "seed not accepted by drill menu");
        var inv=(Container)drill;
        inv.setItem(0,seeds.copyWithCount(6));
        var stale=review(q);
        inv.removeItem(0,1);
        book.page(stale,false);
        require(inv.getItem(0).getCount()==5 && !HorseTeam.attached(horse,drill)
                && SowingJob.view(level,farmer)==null,"stale load issued a pass");
        inv.setItem(0,seeds.copyWithCount(6));
        book.page(stale,false);
        order=sign(q);
        var job=SowingJob.view(level,farmer);
        require(job!=null && order.equals(job.order()) && job.remaining()==6 && job.planted()==0
                && job.crop().equals("barley") && HorseTeam.attached(horse,drill),"start "+job);
    }

    private static void sow() throws Exception {
        var job=SowingJob.view(level,farmer);
        if (ticks%200==0) System.out.println(PREFIX+job);
        require(job!=null && order.equals(job.order()) && !job.phase().equals("HELD"),"disputed "+job);
        if (!job.phase().equals("DONE")) return;
        require(job.planted()==6 && job.remaining()==0 && ((Container)drill).isEmpty()
                && !HorseTeam.attached(horse,drill) && !SowingJob.busy(level,farmer)
                && drill.getZ()-drillStart.z>2.5 && level.getEntity(farmer).position().distanceTo(farmerStart)>5,
                "pass "+job);
        for (var p:strip.paths()) require(level.isEmptyBlock(p.above()),"sown outside strip "+p);
        for (var p:strip.beds()) {
            var plant=level.getBlockEntity(p.above());
            require(plant!=null && plant.getBlockState().is(block("tfc:crop/barley"))
                    && order.equals(plant.components().getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY)
                            .copyTag().getUUID("FrontierDrillOrder")),"wrong planting "+p);
        }
        var harvest=request(true);
        require(order.equals(sign(harvest)),"harvest order changed");
        book.page(harvest,false);
        var plan=FieldWork.planView(level,farmer);
        require(plan.order().equals(order) && plan.plots().size()==6 && plan.completed()==0
                && plan.plots().stream().allMatch(v->v.phase().equals("GROW") && v.crop().equals("barley"))
                && chest(FARM).isEmpty(),"adoption "+plan);
        for (var p:strip.beds()) BarleyFieldTest.matureBarley(p);
        adopted=true;
        System.out.println(PREFIX+"planted=6 charged=6 outside=0 adopted=6 matureFixture=6");
    }

    private static void harvest() {
        var plan=FieldWork.planView(level,farmer);
        require(plan!=null && plan.order().equals(order) && plan.plots().stream()
                .noneMatch(v->v.phase().equals("HELD") || v.phase().equals("SKIPPED")),"harvest interrupted "+plan);
        if (ticks%300==0) System.out.println(PREFIX+plan);
        if (!plan.done()) return;
        int food=plan.plots().stream().mapToInt(FieldWork.View::food).sum();
        int seeds=plan.plots().stream().mapToInt(FieldWork.View::seeds).sum();
        var chest=chest(FARM);
        require(plan.completed()==6 && plan.plots().stream()
                .allMatch(v->v.phase().equals("DONE") && v.food()>0 && level.isEmptyBlock(v.soil().above()))
                && seeds==6 && chest.countItem(item(SEEDS).getItem())==seeds && chest.countItem(item(FOOD_ID).getItem())==food
                && chest.getItem(0).isEmpty() && ((Container)drill).isEmpty(),"balance "+plan);
        for (var drop:level.getEntitiesOfClass(ItemEntity.class,new AABB(strip.drillStart()).inflate(4,3,7)))
            require(!drop.getItem().is(item(SEEDS).getItem()) && !drop.getItem().is(item(FOOD_ID).getItem()),"lost drop");
        result="PASS layout=35 changed=blocked replay=blocked planted=6 harvested=6 drill=0 seeds=6 food="+food+" market=0";
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (!"RUNNING".equals(result)) return;
        level=e.getServer().overworld();
        try {
            if (++ticks==1) for (int x=100;x<=102;x++) for (int z=99;z<=101;z++)
                if (level.setChunkForced(x,z,true)) tickets.add(new BlockPos(x,0,z));
            if (ticks<90) return;
            require(ticks<5400,"timeout");
            if (ticks==90) start();
            if (context().town().independent(farmer)==null) return;
            if (strip==null) prepare();
            else if (drill==null) {
                if (ticks-prepared>=25 && Earthworks.status(owner,CORE,farmer,false).contains("Готово")) team();
            } else if (!adopted) sow();
            else harvest();
            if ("RUNNING".equals(result)) return;
        } catch (Throwable ex) {
            result="ASSERTFAIL ticks="+ticks+" "+ex;
            ex.printStackTrace();
        }
        if (owner!=null) {
            owner.containerMenu=owner.inventoryMenu;
            level.players().remove(owner);
        }
        for (var p:tickets) level.setChunkForced(p.getX(),p.getZ(),false);
        System.out.println(PREFIX+result+" ticks="+ticks);
    }
}
