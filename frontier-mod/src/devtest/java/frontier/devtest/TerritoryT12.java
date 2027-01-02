package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.MunicipalAdvance;
import frontier.SettlementPayroll;
import frontier.SettlementRoster;
import frontier.SettlementService;
import frontier.Territory;
import frontier.WarehousePlan;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable stand. One real book session, a fixture canopy, and a live municipal inspector. */
@EventBusSubscriber(modid="frontier_devtest")
public final class TerritoryT12 {
    private static final BlockPos SITE=BASE.offset(20,0,4),WORK=BASE.offset(12,0,6),TILL=KitchenK4Test.TILL;
    private static final BlockPos ENTRANCE=SITE.offset(2,0,-1),GOAL=SITE.offset(2,0,2);
    private static int clock,steps,entryTick;
    private static boolean running;
    private static String outcome="T12 idle";
    private static FactoriaCoreMenu menu;
    private static UUID booking;
    private static long ticket;
    private static Vec3 origin,lastPos;
    private static double distance,maxStep;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-t12-test").requires(src->src.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (running || clock!=0) return 0;
            level=c.getSource().getServer().overworld();
            if (!SettlementRoster.get(level).towns().isEmpty()) return 0;
            running=true;
            outcome="T12 START";
            c.getSource().sendSuccess(()->Component.literal(outcome),false);
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(outcome+" ticks="+clock),false);
            return outcome.contains("PASS")?1:0;
        }));
        event.getDispatcher().register(cmd);
    }

    private static CompoundTag land() {
        return Territory.get(level).save(new CompoundTag(),level.registryAccess());
    }
    private static CompoundTag page(LandBook.Action action,UUID id,long signature,boolean success) throws Exception {
        require(owner.containerMenu==menu && menu.stillValid(owner),"book session replaced");
        var before=success?null:land();
        var method=Class.forName("frontier.LandLedger").getDeclaredMethod("page",
                ServerPlayer.class,BlockPos.class,LandBook.Request.class);
        method.setAccessible(true);
        var q=new LandBook.Request(menu.containerId,action,SITE,SITE,SITE,id,signature,0);
        var response=(CompoundTag)method.invoke(null,owner,CORE,q);
        require(response.getBoolean("Success")==success && response.contains("Error")!=success,
                "T12 "+action+" expected="+success+" "+response.getString("Error")+" "+response.getString("Message"));
        if (!success) {
            require(before.equals(land()),"denied action mutated land "+action);
            trace("T12 refused "+action+" "+response.getString("Error"));
        }
        return response;
    }

    private static CompoundTag card() throws Exception {
        var page=page(PLAN,LandBook.NONE,0,true);
        var card=page.getCompound("Warehouse");
        require(card.getUUID("Id").equals(booking) && card.getLong("Corner")==SITE.asLong()
                && card.getString("Front").equals("NORTH") && card.getInt("Samples")==174
                && card.getLong("Door")==SITE.east(2).asLong() && card.getLong("Lane")==SITE.east(2).north(2).asLong()
                && card.getList("Faults",Tag.TAG_COMPOUND).isEmpty()
                && !card.getString("Terms").isBlank() && card.getString("WoodId").equals("maple"),"wrong card "+card);
        require(card.getBoolean("Signed")!=page.hasUUID("Booking"),"withdrawal status "+page);
        return card;
    }

    private static void coins(int treasury,long paid) {
        var account=SettlementPayroll.get(level).account(worker);
        require(chest(TILL).countItem(item(SPUR).getItem())==treasury && account!=null
                && account.paidTotal()==paid && account.owed()==0
                && SettlementPayroll.get(level).paidTotal(CORE.asLong())==paid,"treasury or payroll "+account);
    }
    private static void queue(boolean active) {
        var calls=land().getList("Inspections",Tag.TAG_COMPOUND);
        require(calls.size()==(active?1:0) && (!active || calls.getCompound(0).getUUID("Worker").equals(worker)
                && calls.getCompound(0).getUUID("Booking").equals(booking)),"visit count "+calls+" tick="+clock+" pos="+lastPos);
    }
    private static Mob employee() {
        var mob=(Mob)level.getEntity(worker);
        require(mob!=null && mob.isAlive() && !mob.isPassenger(),"employee unavailable");
        return mob;
    }

    private static void setup() {
        StandCalendar.set(level,1200);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(FARM);
        level.players().add(owner);
        for (var p:BlockPos.betweenClosed(BASE.offset(0,-2,-3),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        Wave3Post.seed(level,owner,CORE);
        frontier.LandCommand.found(owner,CORE,BASE.north(3),BASE.offset(31,0,15));
        var c=context();
        c.core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        level.setBlock(TILL,Blocks.CHEST.defaultBlockState(),3);
        chest(TILL).setItem(0,item(SPUR).copyWithCount(64));
        SettlementService.bindTreasury(c,TILL);
        chest(TILL).setItem(1,item(SPUR).copyWithCount(64));
        bed(BED);
        level.setBlock(WORK,Blocks.CHEST.defaultBlockState(),3);
        var job=SettlementService.vacancy(c,"builder",BED,WORK);
        worker=SettlementService.invite(c,job.id());
        SettlementService.hire(c,worker);
        coins(128,0);
    }

    private static void dispatch() throws Exception {
        owner.setItemInHand(InteractionHand.OFF_HAND,item("tfc:wood/log/maple"));
        menu=new FactoriaCoreMenu(38,owner.getInventory(),CORE);
        owner.containerMenu=menu;
        require(page(PLAN,LandBook.NONE,0,true).getInt("Issues")==0,"site blocked");
        page(BOOK,LandBook.NONE,0,true);
        booking=Territory.get(level).at(SITE).id();
        var offer=card();
        long permit=offer.getLong("Signature");
        require(permit!=0 && !offer.getBoolean("Signed"),"missing permit "+offer);
        page(PERMIT_CANOPY,booking,permit,true);
        page(PERMIT_CANOPY,booking,permit,false);
        page(WITHDRAW,booking,0,false);
        var signed=card();
        require(signed.getBoolean("Signed") && !signed.getBoolean("Ready")
                && signed.getInt("Installed")==0 && signed.getLong("Signature")==0,"premature call "+signed);
        WarehouseInspectionProbe.check(owner,CORE,booking,"maple");
        WarehouseInspectionProbe.build(owner,CORE,booking,"maple");
        var unpaid=card();
        require(unpaid.getBoolean("Ready") && unpaid.getInt("Installed")==39 && unpaid.getLong("Signature")==0
                && unpaid.getString("Terms").contains("64"),"expected wage gate "+unpaid);
        page(ACCEPT_CANOPY,booking,permit,false);
        queue(false);
        coins(128,0);
        MunicipalAdvance.issue(context(),worker,64);
        coins(64,64);
        var ready=card();
        ticket=ready.getLong("Signature");
        require(ticket!=0 && ready.getBoolean("Ready") && ready.getBoolean("Signed"),"no paid call "+ready);
        origin=lastPos=employee().position();
        require(origin.distanceTo(Vec3.atBottomCenterOf(ENTRANCE))>4,"employee too close");
        page(ACCEPT_CANOPY,booking,ticket,true);
        page(ACCEPT_CANOPY,booking,ticket,false);
        queue(true);
        coins(64,64);
        require(Territory.get(level).at(SITE).state()==Territory.State.RESERVED,"accepted before arrival");
        trace("T12 sent "+worker+" from="+origin+" entrance="+ENTRANCE+" goal="+GOAL);
    }

    private static boolean observe() throws Exception {
        var mob=employee();
        var pos=mob.position();
        double shift=pos.distanceTo(lastPos);
        lastPos=pos;
        if (shift>.001) {distance+=shift;steps++;maxStep=Math.max(maxStep,shift);}
        if (entryTick==0 && mob.onGround() && pos.distanceToSqr(Vec3.atBottomCenterOf(ENTRANCE))<.16)
            entryTick=clock;
        var title=Territory.get(level).at(SITE);
        require(title.id().equals(booking) && title.owner().equals(OWNER)
                && title.kind()==Territory.Kind.STORAGE && title.cells().size()==174,"changed parcel");
        if (title.state()!=Territory.State.ACTIVE) {
            if (clock%10==0) queue(true);
            if (clock%60==0) trace("T12 walking "+clock+" "+pos+" steps="+steps+" entry="+entryTick);
            return false;
        }
        require(entryTick!=0 && entryTick<clock && mob.onGround() && mob.blockPosition().equals(GOAL)
                && pos.distanceToSqr(Vec3.atBottomCenterOf(GOAL))<.16 && steps>=10 && distance>=5 && maxStep<2,
                "unverified movement "+origin+"→"+pos+" steps="+steps+" largest="+maxStep+" at="+entryTick);
        for (int x:new int[]{1,3}) {
            var p=SITE.offset(x,0,3);
            var box=chest(p);
            require(box!=null && box.getLootTable()==null && box.isEmpty()
                    && level.getBlockState(p).getValue(net.minecraft.world.level.block.ChestBlock.FACING)==Direction.NORTH
                    && title.id().equals(Territory.get(level).at(p).id()),"bad storage "+p);
        }
        page(ACCEPT_CANOPY,booking,ticket,false);
        queue(false);
        coins(64,64);
        require(WarehousePlan.bookings(owner,CORE).isEmpty() && owner.getOffhandItem().getCount()==1,"residual project or debit");
        outcome="FRONTIER T12 PASS status=ACTIVE installed=39 paid=64 treasury=64 replay=blocked empty=2"
                +" worker="+worker+" entry="+entryTick+" goal="+GOAL.toShortString()+" steps="+steps+" distance="+distance;
        return true;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!running) return;
        try {
            if (++clock==1) force(true);
            if (clock<90) return;
            if (clock==90) setup();
            if (clock<155) return;
            if (clock==155) {dispatch();return;}
            require(clock<1100,"inspection timeout "+lastPos);
            if (!observe()) return;
        } catch (Throwable err) {
            outcome="ASSERTFAIL T12 "+err;
            err.printStackTrace();
        }
        running=false;
        trace(outcome);
        if (owner!=null) {
            owner.containerMenu=owner.inventoryMenu;
            level.players().remove(owner);
        }
        force(false);
    }

    private static void force(boolean active) {
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,active);
    }
}
