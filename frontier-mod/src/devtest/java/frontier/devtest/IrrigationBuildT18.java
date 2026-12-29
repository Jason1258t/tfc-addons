package frontier.devtest;

import frontier.*;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable flat world. Fixture the post, calendar, tank placement stamp, bare earth and stock.
 * The two book orders must be carried out by the hired builder and the independent farmer. */
@EventBusSubscriber(modid="frontier_devtest")
public final class IrrigationBuildT18 {
    private static final String PREFIX="FRONTIER BUILD18 ",HOE="tfc:metal/hoe/copper";
    static final BlockPos WORK=BASE.offset(12,0,6),VALVE=BASE.offset(21,-1,6),TANK=VALVE.north(3);
    private static final BlockPos DIRT=VALVE.south();
    static final FieldLayout.Plan DESIGN=FieldLayout.place(1,VALVE);
    static final int MENU=61;
    private static String result;
    private static IrrigationDeliveryT18 delivery;
    private static NetworkBookF16 book;
    private static LandBook.Request signed;
    private static UUID grant;
    private static int installed,tilled,steps;
    private static Vec3 lastPos;
    private static double distance;
    private static boolean visited;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-irrigation-build18-test").requires(src->src.hasPermission(4));
        for (String mode:new String[]{"start","delivery","carry","resume"}) cmd.then(Commands.literal(mode).executes(c->{
            if (result!=null || ticks!=0) return 0;
            if (!mode.equals("start")) delivery=new IrrigationDeliveryT18(mode);
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(PREFIX+"START "+mode),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result+" ticks="+ticks),false);
            return result!=null && (result.startsWith("CARRYING ") || result.contains("PASS paid="))?1:0;
        })));
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow();
    }

    private static void payroll(int paid) {
        var a=SettlementPayroll.get(level).account(worker);
        require(a!=null && a.paidTotal()==paid && a.owed()==0
                && chest(CITY).countItem(item(SPUR).getItem())==128-paid,"payroll "+a);
    }

    private static void setup() throws Exception {
        start();
        var c=context();
        c.core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        for (int i=0;i<2;i++) chest(CITY).setItem(i,item(SPUR).copyWithCount(64));
        level.setBlock(WORK,Blocks.CHEST.defaultBlockState(),3);
        var job=SettlementService.vacancy(c,"builder",BED,WORK);
        worker=SettlementService.invite(c,job.id());
        SettlementService.hire(c,worker);
        payroll(0);
        // Keep one spare of each in the two excluded slots.
        chest(WORK).setItem(0,new ItemStack(Frontier.PIPE_ITEM.get()));
        chest(WORK).setItem(1,new ItemStack(Frontier.VALVE_ITEM.get()));
        chest(WORK).setItem(2,new ItemStack(Frontier.PIPE_ITEM.get(),delivery==null?2:1));
        if (delivery==null) chest(WORK).setItem(3,new ItemStack(Frontier.VALVE_ITEM.get()));
        for (var p:BlockPos.betweenClosed(TANK.offset(-2,-2,-1),DIRT.offset(2,-1,2)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        for (int i=0;i<3;i++) level.setBlock(VALVE.north(i),Blocks.AIR.defaultBlockState(),3);
        level.setBlock(TANK,block("create:fluid_tank").defaultBlockState(),3);
        level.setBlock(DIRT,block("tfc:dirt/mollisol").defaultBlockState(),3);
        require(DESIGN.design()==FieldLayout.Design.BED && DESIGN.beds().equals(java.util.List.of(DIRT))
                && DESIGN.paths().size()==7 && DESIGN.paths().stream().allMatch(p->DESIGN.ready(level,FieldLayout.Part.PATH,p)),
                "wrong footprint "+DESIGN);
    }

    // Require a continuous prefix from the tank. The stock must change on the same tick as each block.
    private static void line(int done) {
        for (int i=0;i<3;i++) {
            var p=TANK.south(i+1);
            var state=level.getBlockState(p);
            if (i>=done) require(level.isEmptyBlock(p) && level.getBlockEntity(p)==null,"unexpected block "+p+" "+state);
            else if (i<2) require(state.is(Frontier.IRRIGATION_PIPE.get())
                    && state.getValue(BlockStateProperties.HORIZONTAL_AXIS)==Direction.Axis.Z,"wrong pipe "+p+" "+state);
            else require(state.is(Frontier.IRRIGATION_VALVE.get())
                    && state.getValue(BlockStateProperties.HORIZONTAL_FACING)==Direction.SOUTH
                    && level.getBlockEntity(p) instanceof IrrigationValve v && !v.isRemoved(),"wrong valve "+state);
        }
        var box=chest(WORK);
        int delivered=delivery==null?2:delivery.delivered();
        int pipes=Math.max(0,(delivered<1?1:2)-done),valves=done==3 || delivered<2?0:1;
        require(ItemStack.matches(box.getItem(0),new ItemStack(Frontier.PIPE_ITEM.get()))
                && ItemStack.matches(box.getItem(1),new ItemStack(Frontier.VALVE_ITEM.get()))
                && box.countItem(Frontier.PIPE_ITEM.get())==1+pipes && box.countItem(Frontier.VALVE_ITEM.get())==1+valves
                && (delivery!=null || box.getItem(2).getCount()==pipes && box.getItem(3).getCount()==valves),
                "stock after "+done+" parts, delivered="+delivered);
    }

    private static void denied(LandBook.Request request,String reason) throws Exception {
        var reply=book.page(request,false);
        require(reply.getString("Action").equals(request.action().name()) && reply.getString("Error").contains(reason),
                "unexpected refusal "+request+" "+reply);
        System.out.println(PREFIX+"denied "+request.action()+" "+reply.getString("Error"));
    }

    private static void dispatch() throws Exception {
        LandSurvey.scan(context(),TANK,TANK,false);
        book.connect(TANK);
        var q=LandBook.buildQuote(MENU,DESIGN);
        if (delivery==null) denied(q,"Общий бак");
        book.designate(TANK,TANK);
        grant=StorageNetworks.irrigation(context(),TANK).id();
        require(grant!=null,"missing grant");
        if (delivery!=null) {
            line(0);
            signed=delivery.dispatch(book,q);
            line(0);
            return;
        }
        denied(q,"64");
        MunicipalAdvance.issue(context(),worker,64);
        payroll(64);
        var offer=book.page(q,true);
        var approval=LandBook.buildApproval(q,offer);
        require(approval!=null && approval.id().equals(worker) && offer.getLong("Tank")==TANK.asLong()
                && offer.getInt("Missing")==7 && offer.getInt("PipesAvailable")==2 && offer.getInt("ValvesAvailable")==1,
                "wrong preview "+offer);
        book.page(new LandBook.Request(MENU,BUILD_ASSIGN,q.center(),q.first(),q.last(),farmer,approval.revision(),q.choice()),false);
        book.page(approval,false);
        var stale=LandBook.buildApproval(q,book.page(q,true));
        chest(WORK).setItem(2,new ItemStack(Frontier.PIPE_ITEM.get(),3));
        denied(stale,"изменились");
        chest(WORK).setItem(2,new ItemStack(Frontier.PIPE_ITEM.get(),2));
        book.page(stale,false);
        require(IrrigationBuild.status(context()).isEmpty(),"changed terms started a job");
        line(0);
        signed=LandBook.buildApproval(q,book.page(q,true));
        var receipt=book.page(signed,true);
        require(LandBook.buildResult(q,receipt,true) && receipt.getUUID("Worker").equals(worker)
                && receipt.getLong("Tank")==TANK.asLong() && receipt.getInt("Missing")==7,"wrong receipt "+receipt);
        book.page(signed,false);
        book.page(q,false);
        require(IrrigationBuild.status(context()).startsWith("Монтаж полива · 0/3"),"missing builder order");
        line(0);
        lastPos=level.getEntity(worker).position();
        System.out.println(PREFIX+"signed worker="+worker+" tank="+TANK+" grant="+grant+" offer="+offer);
    }

    private static void walk(UUID who) {
        var npc=level.getEntity(who);
        require(npc!=null && npc.isAlive() && !npc.isPassenger(),"missing worker "+who);
        var pos=npc.position();
        double shift=pos.distanceTo(lastPos);
        require(shift<2,"jump "+lastPos+" to "+pos);
        if (shift>.001) {distance+=shift;steps++;}
        lastPos=pos;
        if (ticks%200==0) System.out.println(PREFIX+"ticks="+ticks+" worker="+who+" pos="+pos+" status="
                +(who.equals(worker)?IrrigationBuild.status(context()):Earthworks.status(owner,CORE,farmer,false)));
    }

    private static void build() throws Exception {
        walk(worker);
        visited|=lastPos.distanceToSqr(Vec3.atCenterOf(WORK))<=2.25;
        var pos=TANK.south(installed+1);
        var status=IrrigationBuild.status(context());
        require(!status.startsWith("Монтаж остановлен"),status+" npc="+lastPos);
        if (level.isEmptyBlock(pos)) {line(installed);return;}
        require(visited && distance>5 && steps>=10 && lastPos.distanceToSqr(Vec3.atCenterOf(pos))<=6,
                "missed work chest or site "+pos+" npc="+lastPos+" visited="+visited+" walked="+distance);
        line(++installed);
        System.out.println(PREFIX+"part="+installed+" site="+pos+" npc="+lastPos+" walked="+distance+" steps="+steps);
        visited=false;
        steps=0;
        distance=0;
        if (installed<3) return;
        require(status.startsWith("Поливная линия готова · 3/3") && grant.equals(StorageNetworks.irrigation(context(),TANK).id()),status);
        book.page(signed,false);
        if (delivery==null) denied(LandBook.buildQuote(MENU,DESIGN),"Линия собрана");
        payroll(64);
        require(level.getBlockState(DIRT).is(block("tfc:dirt/mollisol")) && Territory.get(level).at(DIRT)==null
                && Territory.get(level).at(VALVE)==null,"builder altered soil or assigned care");
        System.out.println(PREFIX+"INSTALLED "+(delivery==null?"paid=64 changed=blocked":"paid=128 shipped=1+1")
                +" replay=blocked pipes=2 valve=1 trips=3");
        care();
    }

    private static void care() throws Exception {
        var p=DESIGN;
        var list=book.page(new LandBook.Request(MENU,CARE_LIST,p.anchor(),p.first(),p.last(),LandBook.NONE,0,
                FieldLayout.pack(p.code(),0)),true);
        var workers=list.getList("Farmers",Tag.TAG_COMPOUND);
        var row=workers.getCompound(0);
        require(workers.size()==1 && row.getUUID("Id").equals(farmer) && row.getLong("Work")==FARM.asLong()
                && Arrays.equals(row.getLongArray("Valves"),new long[]{VALVE.asLong()}),"workers "+list);
        var q=new LandBook.Request(MENU,CARE_QUOTE,p.valve(),p.first(),p.last(),farmer,0,
                FieldLayout.pack(p.code(),new LandBook.Moisture(0,100).pack()));
        require(chest(FARM).isEmpty(),"unexpected tool");
        denied(q,"нужна мотыга");
        chest(FARM).setItem(2,item(HOE));
        var quote=book.page(q,true);
        require(p.matches(quote.getLongArray("CareBeds")) && quote.getInt("Layout")==p.code()
                && quote.getInt("Gaps")==8 && quote.getInt("Till")==1 && quote.getString("Estimate").contains("Вспахать · 1 из 1"),
                "wrong care "+quote);
        var approval=LandBook.careApproval(MENU,quote);
        book.page(approval,true);
        book.page(approval,false);
        require(level.getBlockState(DIRT).is(block("tfc:dirt/mollisol")) && ItemStack.matches(chest(FARM).getItem(2),item(HOE)),
                "soil or hoe changed on signature");
        lastPos=level.getEntity(farmer).position();
        System.out.println(PREFIX+"care farmer="+farmer+" npc="+lastPos+" quote="+quote);
    }

    private static void till() throws Exception {
        line(3);
        if (tilled==0) {
            walk(farmer);
            if (level.getBlockState(DIRT).is(block("tfc:dirt/mollisol"))) {
                require(ItemStack.matches(chest(FARM).getItem(2),item(HOE)),"early hoe wear");
                return;
            }
            require(distance>5 && steps>=10 && lastPos.distanceToSqr(Vec3.atCenterOf(DIRT))<=3.24,
                    "farmer missed site "+lastPos+" walked="+distance);
            tilled=ticks;
        }
        var hoe=item(HOE);
        hoe.setDamageValue(1);
        require(level.getBlockState(DIRT).is(block("tfc:farmland/mollisol")) && level.getBlockEntity(DIRT)!=null
                && level.isEmptyBlock(DIRT.above()) && level.getBlockState(DIRT.below()).is(Blocks.STONE)
                && ItemStack.matches(chest(FARM).getItem(2),hoe),"wrong till or wear "+chest(FARM).getItem(2));
        if (ticks-tilled<40) return;
        var land=Territory.get(level);
        var status=Earthworks.status(owner,CORE,farmer,false);
        require(status.contains("Готово") && book.fieldStatus(DIRT).equals("Автополив выключен")
                && grant.equals(StorageNetworks.irrigation(context(),TANK).id())
                && land.at(DIRT).operator().equals(farmer) && land.at(VALVE).kind()==Territory.Kind.WATER
                && land.at(VALVE.north())==null && land.at(VALVE.north(2))==null
                && DESIGN.paths().stream().allMatch(p->land.at(p)==null && DESIGN.ready(level,FieldLayout.Part.PATH,p)),
                "unexpected care or title "+status);
        payroll(64);
        result=(delivery==null?"PASS paid=64 changed=blocked":delivery.finish())
                +" replay=blocked pipes=2 valve=1 till=1 hoe=1 trips=3 farmerWalk="+distance;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(result)) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,TANK);
                book.force();
            }
            if (ticks<90) return;
            if (ticks==90) {
                if (delivery!=null && delivery.resume()) {
                    signed=delivery.restore(book);
                    grant=StorageNetworks.irrigation(context(),TANK).id();
                    delivery.verifyGrant(grant);
                    line(0);
                } else setup();
            }
            if (ticks<130 && signed==null) return;
            if (ticks>=(delivery==null?4200:6100))
                throw new AssertionError("timeout installed="+installed+" npc="+lastPos+" "+IrrigationBuild.status(context()));
            if (context().town().independent(farmer)==null) return;
            if (signed==null) {
                if (delivery==null || !delivery.started()) owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
                if (delivery==null || delivery.prepare(book)) dispatch();
            } else if (delivery!=null && !delivery.finished()) {
                delivery.watch(book);
                line(0);
                if (delivery.save(signed,grant)) result="CARRYING pipe=1 valve=0 trips=1";
                if (delivery.finished()) lastPos=level.getEntity(worker).position();
            } else if (installed<3) build();
            else till();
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
