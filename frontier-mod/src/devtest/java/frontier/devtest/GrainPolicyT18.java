package frontier.devtest;

import frontier.Earthworks;
import frontier.FactoriaCoreMenu;
import frontier.FieldLayout;
import frontier.FieldWork;
import frontier.LandBook;
import frontier.Territory;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.devtest.IrrigationW17.hydration;
import static frontier.devtest.IrrigationW17.now;
import static frontier.devtest.SupplyTest.*;

/** Disposable flat world. Only the site, clock and initial inventory are fixtures.
 * The grower must carry two real seeds and plant them on different beds, with no change of weather. */
@EventBusSubscriber(modid="frontier_devtest")
public final class GrainPolicyT18 {
    private static final String PREFIX="FRONTIER GRAIN18 ",HOE="tfc:metal/hoe/copper",BARLEY="tfc:seeds/barley";
    private static final FieldLayout.Plan FIELD_PLAN=FieldLayout.place(
            FieldLayout.code(FieldLayout.Design.GRAIN,0,true),SOIL.south());
    private static final int MENU=58;
    private static String result;
    private static NetworkBookF16 book;
    private static int prepared,planted;
    private static long date;
    private static UUID order;
    private static BlockPos carrying,barley;
    private static Vec3 previousStep;
    private static double distance;
    private static Object grainRange,cabbageRange;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-grain18-test").requires(src->src.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (result!=null || ticks!=0) return 0;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(PREFIX+"START"),false);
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

    private static boolean both(int h,float t) throws Exception {
        var fits=grainRange.getClass().getMethod("checkBoth",int.class,float.class,boolean.class);
        return (boolean)fits.invoke(grainRange,h,t,false) && (boolean)fits.invoke(cabbageRange,h,t,false);
    }

    // Select a real calendar date from the active model. The same conditions must also suit
    // cabbage, which would win an ordinary tie on an empty produce shelf.
    private static void climate() throws Exception {
        var crop=Class.forName("net.dries007.tfc.common.blocks.crop.CropBlock").getMethod("getClimateRange");
        grainRange=crop.invoke(block("tfc:crop/barley"));
        cabbageRange=crop.invoke(block("tfc:crop/cabbage"));
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        var temp=Class.forName("net.dries007.tfc.util.climate.Climate").getMethod("getInstantTemperature",
                Level.class,BlockPos.class,Class.forName("net.dries007.tfc.util.calendar.ICalendar"),long.class);
        long initial=now();
        dates: for (int step=0;step<12;step++) {
            long candidate=initial+6000L*step;
            for (var p:FIELD_PLAN.beds()) {
                float t=(float)temp.invoke(null,level,p.above(),calendar,candidate);
                if (!both(hydration(p,candidate),t)) continue dates;
            }
            if (step>0) calendar.getClass().getMethod("skipForwardBy",long.class).invoke(calendar,candidate-initial);
            date=now();
            require(date==candidate,"wrong date "+date);
            System.out.println(PREFIX+"date="+date+" quarterDays="+step+" suitable=barley,cabbage beds=24");
            return;
        }
        throw new AssertionError("no shared TFC climate for barley and cabbage near "+SOIL+" tick="+initial);
    }

    private static void prepare() throws Exception {
        var p=FIELD_PLAN;
        for (var soil:p.beds()) {
            level.setBlock(soil.below(2),Blocks.STONE.defaultBlockState(),2);
            level.setBlock(soil.below(),Blocks.GRAVEL.defaultBlockState(),2);
            level.setBlock(soil,block("tfc:farmland/mollisol").defaultBlockState(),3);
            require(level.canSeeSky(soil.above()) && block("tfc:crop/cabbage").defaultBlockState().canSurvive(level,soil.above())
                    && block("tfc:crop/barley").defaultBlockState().canSurvive(level,soil.above()),"bad bed "+soil);
        }
        climate();
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
        require(chest(FARM).isEmpty(),"unexpected inventory");
        chest(FARM).setItem(1,item(SEED));
        chest(FARM).setItem(2,item(HOE));
        chest(FARM).setItem(3,item(BARLEY));
        var list=book.page(new LandBook.Request(MENU,CARE_LIST,p.anchor(),p.first(),p.last(),LandBook.NONE,0,
                FieldLayout.pack(p.code(),0)),true);
        var workers=list.getList("Farmers",Tag.TAG_COMPOUND);
        var worker=workers.getCompound(0);
        require(workers.size()==1 && worker.getUUID("Id").equals(farmer) && worker.getLong("Work")==FARM.asLong()
                && Arrays.equals(worker.getLongArray("Valves"),new long[]{LandBook.DRY_FIELD.asLong()}),"workers "+list);
        var quote=book.page(new LandBook.Request(MENU,CARE_QUOTE,p.valve(),p.first(),p.last(),farmer,0,
                FieldLayout.pack(p.code(),new LandBook.Moisture(0,100).pack())),true);
        require(p.matches(quote.getLongArray("CareBeds")) && quote.getInt("Layout")==p.code()
                && quote.getInt("Gaps")==39 && quote.getInt("Outside")==0,"wrong care "+quote);
        book.page(LandBook.careApproval(MENU,quote),true);
        require(p.paths().stream().allMatch(tile->Territory.get(level).at(tile)==null),"aisle claimed");
        prepared=ticks;
    }

    private static CompoundTag inspect(BlockPos soil) throws Exception {
        return book.page(new LandBook.Request(MENU,INSPECT,SOIL,soil,soil,LandBook.NONE,0,0),true);
    }

    private static int seeds(String id) {return chest(FARM).countItem(item(id).getItem());}

    private static void assign() throws Exception {
        require(Earthworks.status(owner,CORE,farmer,false).contains("Готово"),"unprepared care");
        var page=inspect(FIELD_PLAN.beds().getFirst());
        var care=page.getCompound("FieldCare");
        require(care.getBoolean("GrainField") && care.getBoolean("Dry") && care.getInt("Layout")==FIELD_PLAN.code()
                && care.getInt("Beds")==24 && !care.contains("Outlet") && care.getString("Load").contains("посев до 36"),
                "grain option missing "+care);
        var quote=LandBook.plantQuote(MENU,SOIL,page,1,true);
        var free=LandBook.plantQuote(MENU,SOIL,page,1,false);
        var preview=book.page(quote,true);
        var signature=LandBook.plantApproval(quote,preview);
        require(signature!=null && preview.getBoolean("PreferGrain") && preview.getInt("Fields")==1
                && preview.getInt("Beds")==24 && preview.getString("Estimate").contains("сначала ячмень")
                && LandBook.plantApproval(free,preview)==null,"policy preview "+preview);
        book.page(new LandBook.Request(MENU,PLANT_ASSIGN,signature.center(),signature.first(),signature.last(),
                signature.id(),signature.revision(),free.choice()),false);
        book.page(signature,false);
        require(FieldWork.planView(level,farmer)==null && !chest(FARM).getPersistentData().contains("FrontierFieldOrder"),
                "changed policy started a job");
        var approval=LandBook.plantApproval(quote,book.page(quote,true));
        var receipt=book.page(approval,true);
        require(LandBook.plantResult(quote,receipt,true) && receipt.getInt("Beds")==24,"receipt "+receipt);
        order=receipt.getUUID("Order");
        book.page(approval,false);
        var plan=FieldWork.planView(level,farmer);
        require(plan.order().equals(order) && plan.cycles()==1 && plan.plots().size()==24
                && FIELD_PLAN.matches(plan.plots().stream().mapToLong(plot->plot.soil().asLong()).toArray())
                && seeds(BARLEY)==1 && seeds(SEED)==1 && chest(FARM).getPersistentData().getString("FrontierFieldStep").startsWith("G/"),
                "order or stock changed on signature");
    }

    private static void watch() throws Exception {
        var npc=level.getEntity(farmer);
        require(npc!=null && npc.isAlive(),"farmer missing");
        var pos=npc.position();
        if (carrying!=null) {
            double step=previousStep.distanceTo(pos);
            require(step<2,"position jumped "+step);
            distance+=step;
        }
        previousStep=pos;
        if (level.getGameTime()%20!=0) return;
        var plan=FieldWork.planView(level,farmer);
        require(plan!=null && plan.order().equals(order) && !plan.done() && plan.completed()==0 && date==now()
                && ItemStack.matches(chest(FARM).getItem(2),item(HOE)),"order, clock or hoe changed");
        if (ticks%200<20) System.out.println(PREFIX+"ticks="+ticks+" npc="+pos+" active="+plan.plots().stream()
                .filter(p->p.status().equals("MOVING") || p.phase().equals("HELD") || p.status().equals("UNREACHABLE")).toList());
        require(plan.plots().stream().noneMatch(p->p.phase().equals("HELD")),"held "+plan);
        if (carrying==null) {
            var next=plan.plots().stream().filter(p->p.phase().equals("PLANT")).findFirst().orElse(null);
            if (next==null) return;
            carrying=next.soil();
            distance=0;
            require(npc.distanceToSqr(Vec3.atCenterOf(FARM))<=3.24 && seeds(BARLEY)==0 && seeds(SEED)==1-planted
                    && next.crop().equals(planted==0?"barley":"cabbage") && both(next.hydration(),next.temperature())
                    && level.isEmptyBlock(carrying.above()) && !carrying.equals(barley),"wrong pickup "+next+" npc="+pos);
            System.out.println(PREFIX+"pickup="+next+" npc="+pos+" barley=0 cabbage="+seeds(SEED));
            return;
        }
        var plot=plan.plots().stream().filter(p->p.soil().equals(carrying)).findFirst().orElseThrow();
        if (plot.phase().equals("PLANT")) return;
        var expected=planted==0?"barley":"cabbage";
        require(plot.phase().equals("GROW") && plot.crop().equals(expected) && plot.age()==0
                && both(plot.hydration(),plot.temperature()) && distance>4 && npc.distanceToSqr(Vec3.atCenterOf(carrying))<=3.24
                && level.getBlockState(carrying.above()).is(block("tfc:crop/"+expected))
                && level.getBlockEntity(carrying.above())!=null && seeds(BARLEY)==0 && seeds(SEED)==1-planted,
                "wrong sowing "+plot+" npc="+pos+" distance="+distance);
        var card=inspect(carrying).getCompound("FieldCare");
        require(card.getBoolean("PreferGrain") && card.getString("Planting").contains("сначала злаки"),"missing policy "+card);
        System.out.println(PREFIX+"planted="+plot+" walked="+distance+" npc="+pos);
        if (++planted==1) {
            barley=carrying;
            carrying=null;
            return;
        }
        require(level.getBlockState(barley.above()).is(block("tfc:crop/barley"))
                && FIELD_PLAN.beds().stream().filter(p->!level.isEmptyBlock(p.above())).count()==2,"first planting lost");
        result="PASS dry=24 hoe=copper policy=grain changed=blocked replay=blocked first=barley second=cabbage walked=2";
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(result)) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,SOIL);
                book.force();
            }
            if (ticks<90) return;
            if (ticks>=4800) throw new AssertionError("farmer timeout "+FieldWork.planView(level,farmer));
            if (ticks==90) start();
            if (context().town().independent(farmer)==null) return;
            if (prepared==0) prepare();
            if (ticks-prepared<40) return;
            if (order==null) assign();
            watch();
            if ("RUNNING".equals(result)) return;
        } catch (Throwable ex) {
            result="ASSERTFAIL ticks="+ticks+" "+ex;
            ex.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        if (book!=null) book.close();
        System.out.println(PREFIX+result+" ticks="+ticks);
    }
}
