package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

import static frontier.LandBook.Action.*;
import static frontier.devtest.IrrigationBuildT18.*;
import static frontier.devtest.SupplyTest.*;

/** Optional first leg of the BUILD18 probe. No direct delivery assignments or tick simulations.
 * The only data saved by this observer is a set of witnesses on an unrelated empty chest. */
final class IrrigationDeliveryT18 {
    private static final String LOG="FRONTIER BUILD18 ",WITNESS="FrontierBuild18Witness";
    private static final BlockPos SITE=BASE.offset(26,0,4),BIN=SITE.offset(1,0,3),HOME_A=BASE.offset(15,0,2);
    private final String mode;
    private UUID canopy,keeper,trip,previousTrip,build,water;
    private int delivered,steps;
    private double distance;
    private Vec3 last;
    private boolean carrying,finished;

    IrrigationDeliveryT18(String mode) {this.mode=mode;}
    boolean started() {return canopy!=null;}
    boolean resume() {return mode.equals("resume");}
    boolean finished() {return finished;}
    int delivered() {return delivered;}

    private static CompoundTag page(NetworkBookF16 book,LandBook.Action action,BlockPos pos,UUID id,long signature) throws Exception {
        return book.page(new LandBook.Request(MENU,action,SITE,pos,pos,id,signature,0),true);
    }

    private static long permit(NetworkBookF16 book) throws Exception {
        var card=page(book,PLAN,SITE,LandBook.NONE,0).getCompound("Warehouse");
        require(card.getLong("Signature")!=0,"missing permit "+card);
        return card.getLong("Signature");
    }

    boolean prepare(NetworkBookF16 book) throws Exception {
        if (canopy==null) {
            for (var p:BlockPos.betweenClosed(SITE.below(2),SITE.offset(4,-2,4)))
                level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
            owner.setItemInHand(InteractionHand.OFF_HAND,item("tfc:wood/log/maple"));
            page(book,BOOK,SITE,LandBook.NONE,0);
            canopy=Territory.get(level).at(SITE).id();
            page(book,PERMIT_CANOPY,SITE,canopy,permit(book));
            WarehouseInspectionProbe.build(owner,CORE,canopy,"maple");
            MunicipalAdvance.issue(context(),worker,64);
            page(book,ACCEPT_CANOPY,SITE,canopy,permit(book));
            require(Territory.get(level).at(SITE).state()==Territory.State.RESERVED,"instant canopy acceptance");
            System.out.println(LOG+"canopy="+canopy+" inspector="+worker);
            return false;
        }
        var title=Territory.get(level).at(SITE);
        require(title.id().equals(canopy) && title.kind()==Territory.Kind.STORAGE,"lost canopy");
        if (title.state()!=Territory.State.ACTIVE) {
            if (ticks%200==0) System.out.println(LOG+"awaiting canopy inspection npc="+level.getEntity(worker).position());
            require(ticks<1300,"canopy inspection failed");
            return false;
        }
        require(chest(BIN).isEmpty() && chest(BIN).getContainerSize()==18 && chest(BIN.east(2)).isEmpty(),
                "unexpected canopy inventory");
        var supply=page(book,INSPECT,SITE.above(3),LandBook.NONE,0).getCompound("Supply");
        page(book,CONNECT_BIN,BIN,canopy,supply.getLong("Signature"));
        owner.setItemInHand(InteractionHand.OFF_HAND,ItemStack.EMPTY);
        chest(CITY).setItem(2,item(SPUR).copyWithCount(64));
        bed(HOME_A);
        var c=context();
        var job=SettlementService.vacancy(c,"warehouse_keeper",HOME_A,BIN);
        keeper=SettlementService.invite(c,job.id());
        SettlementService.hire(c,keeper);
        MunicipalAdvance.issue(c,keeper,64);
        require(c.town().municipal(keeper,job.id()),"no municipal keeper");
        payroll();
        // An ordinary delivery takes slot zero. This order must select exactly the two requested parts.
        chest(BIN).setItem(0,new ItemStack(Items.PAPER,3));
        chest(BIN).setItem(5,new ItemStack(Frontier.PIPE_ITEM.get(),6));
        chest(BIN).setItem(8,new ItemStack(Frontier.VALVE_ITEM.get(),4));
        source(0);
        System.out.println(LOG+"connected canopy="+canopy+" keeper="+keeper+" balance=64 paid=128");
        return true;
    }

    private void payroll() {
        var accounts=SettlementPayroll.get(level);
        for (var id:new UUID[]{worker,keeper}) {
            var a=accounts.account(id);
            require(a!=null && a.paidTotal()==64 && a.owed()==0,"unpaid "+id+" "+a);
        }
        require(accounts.paidTotal(CORE.asLong())==128 && SettlementService.balance(context())==64,"wrong payroll");
    }

    private static void source(int picked) {
        var box=chest(BIN);
        int pipes=picked==0?6:5,valves=picked<2?4:3;
        require(ItemStack.matches(box.getItem(0),new ItemStack(Items.PAPER,3))
                && ItemStack.matches(box.getItem(5),new ItemStack(Frontier.PIPE_ITEM.get(),pipes))
                && ItemStack.matches(box.getItem(8),new ItemStack(Frontier.VALVE_ITEM.get(),valves))
                && box.countItem(Frontier.PIPE_ITEM.get())==pipes && box.countItem(Frontier.VALVE_ITEM.get())==valves
                && chest(BIN.east(2)).isEmpty(),"wrong source after "+picked+" pickups");
    }

    private static void terms(LandBook.Request quote,CompoundTag page,boolean assigned) {
        require(LandBook.buildResult(quote,page,assigned) && page.getUUID("Worker").equals(worker)
                && page.getLong("Tank")==TANK.asLong() && page.getInt("Missing")==7 && page.getInt("Trips")==2
                && page.getInt("PipesAvailable")==1 && page.contains("ValvesAvailable",Tag.TAG_INT)
                && page.getInt("ValvesAvailable")==0 && page.getInt("PipesDelivery")==1 && page.getInt("ValvesDelivery")==1,
                "wrong bill "+page);
    }

    private static UUID buildId() {
        return chest(WORK).getPersistentData().getCompound("FrontierIrrigationBuild").getUUID("Order");
    }

    LandBook.Request dispatch(NetworkBookF16 book,LandBook.Request quote) throws Exception {
        var preview=book.page(quote,true);
        terms(quote,preview,false);
        source(0);
        require(!CourierJob.pending(level,keeper) && IrrigationBuild.status(context()).isEmpty(),"preview started work");
        var approval=LandBook.buildApproval(quote,preview);
        terms(quote,book.page(approval,true),true);
        build=buildId();
        book.page(approval,false);
        require(build.equals(buildId()),"replay replaced the job");
        trip=stampedTrip();
        require(trip!=null,"missing first shipment");
        progress(book,CourierJob.Phase.RESERVED);
        source(0);
        System.out.println(LOG+"builder="+worker+" order="+build+" quote="+preview);
        return approval;
    }

    private static UUID stampedTrip() {
        var t=chest(BIN).getPersistentData().getCompound("FrontierCourier");
        return t.hasUUID("Order")?t.getUUID("Order"):null;
    }

    private void progress(NetworkBookF16 book,CourierJob.Phase phase) throws Exception {
        var card=book.page(new LandBook.Request(MENU,READ,VALVE,VALVE,VALVE,LandBook.NONE,0,0),true);
        var shipment=IrrigationBuild.shipment(context());
        require(shipment!=null && shipment.order().equals(trip) && shipment.phase()==phase
                && card.getString("BuildStatus").startsWith("Снабжение монтажа · "+delivered+"/2")
                && card.getLong("BuildAnchor")==VALVE.asLong() && card.getUUID("BuildDelivery").equals(trip)
                && card.contains("BuildPhase",Tag.TAG_INT) && card.getInt("BuildPhase")==phase.ordinal(),
                "wrong book status "+card.getString("BuildStatus")+" "+shipment);
        if (phase==CourierJob.Phase.CARRYING) {
            var stale=new LandBook.Request(MENU,BUILD_RETURN,VALVE,VALVE,VALVE,trip,CourierJob.Phase.RESERVED.ordinal(),0);
            book.page(stale,false);
            require(CourierJob.status(owner,trip).phase()==phase,"stale button returned a moving load");
        }
    }

    private Vec3 position() {
        var mob=level.getEntity(keeper);
        require(mob!=null && mob.isAlive() && !mob.isPassenger(),"keeper unavailable");
        return mob.position();
    }

    private void check(CourierJob.View v) {
        require(v.worker().equals(keeper) && v.source().equals(BIN) && v.receiver().equals(WORK) && v.count()==1
                && v.order().equals(trip),"wrong shipment "+v);
        if (v.phase()==CourierJob.Phase.CARRYING)
            require(ItemStack.matches(v.cargo(),new ItemStack(delivered==0?Frontier.PIPE_ITEM.get():Frontier.VALVE_ITEM.get())),
                    "wrong cargo "+v);
        else require(v.cargo().isEmpty(),"unexpected cargo "+v);
    }

    void watch(NetworkBookF16 book) throws Exception {
        var status=IrrigationBuild.status(context());
        require(build.equals(buildId()) && !status.startsWith("Монтаж остановлен"),"order changed "+status);
        if (ticks%100==0) System.out.println(LOG+"trip="+trip+" delivered="+delivered+" npc="+position()+" "+status);
        var stamp=stampedTrip();
        if (delivered==2) {
            require(previousTrip.equals(stamp) && !CourierJob.pending(level,keeper),"extra order "+stamp);
            source(2);
            finished=status.startsWith("Монтаж полива · 0/3");
            return;
        }
        if (trip==null) {
            if (stamp==null || stamp.equals(previousTrip)) {source(delivered);return;}
            trip=stamp;
            progress(book,CourierJob.Phase.RESERVED);
        }
        var v=CourierJob.status(owner,trip);
        check(v);
        var pos=position();
        if (carrying) {
            double shift=pos.distanceTo(last);
            require(shift<2,"keeper jumped "+last+" to "+pos);
            if (shift>.001) {distance+=shift;steps++;}
        }
        last=pos;
        switch (v.phase()) {
            case RESERVED -> require(!carrying,"lost cargo "+v);
            case CARRYING -> {
                if (!carrying) {
                    require(pos.distanceToSqr(Vec3.atCenterOf(BIN))<=2.25,"pickup too far "+pos);
                    progress(book,CourierJob.Phase.CARRYING);
                    carrying=true;
                    steps=0;
                    distance=0;
                    System.out.println(LOG+"pickup "+v+" npc="+pos);
                }
            }
            case DONE -> {
                require(carrying && steps>=10 && distance>5 && pos.distanceToSqr(Vec3.atCenterOf(WORK))<=2.25,
                        "unverified handover "+v+" npc="+pos+" walked="+distance);
                delivered++;
                previousTrip=trip;
                trip=null;
                carrying=false;
                System.out.println(LOG+"delivered "+v+" npc="+pos+" walked="+distance+" steps="+steps);
            }
            default -> throw new AssertionError("interrupted trip "+v);
        }
        source(delivered+(carrying?1:0));
    }

    boolean save(LandBook.Request signed,UUID grant) {
        if (!mode.equals("carry") || !carrying) return false;
        require(delivered==0 && trip.equals(stampedTrip()),"wrong checkpoint");
        var t=new CompoundTag();
        t.putUUID("Builder",worker);
        t.putUUID("Keeper",keeper);
        t.putUUID("Farmer",farmer);
        t.putUUID("Build",build);
        t.putUUID("Trip",trip);
        t.putUUID("Water",grant);
        t.putLong("Signature",signed.revision());
        chest(TARGET).getPersistentData().put(WITNESS,t);
        chest(TARGET).setChanged();
        System.out.println(LOG+"checkpoint "+t);
        return true;
    }

    LandBook.Request restore(NetworkBookF16 book) throws Exception {
        StandCalendar.set(level,(int)Math.floorMod(level.getDayTime(),24000L));
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
        var t=chest(TARGET).getPersistentData().getCompound(WITNESS);
        worker=t.getUUID("Builder");
        keeper=t.getUUID("Keeper");
        farmer=t.getUUID("Farmer");
        build=t.getUUID("Build");
        trip=t.getUUID("Trip");
        water=t.getUUID("Water");
        payroll();
        source(1);
        var v=CourierJob.status(owner,trip);
        check(v);
        require(build.equals(buildId()) && trip.equals(stampedTrip()) && v.phase()==CourierJob.Phase.CARRYING,
                "lost job on restart "+v);
        carrying=true;
        last=position();
        var stale=new LandBook.Request(MENU,BUILD_ASSIGN,DESIGN.anchor(),DESIGN.first(),DESIGN.last(),worker,t.getLong("Signature"),DESIGN.code());
        level.players().add(owner);
        book.page(stale,false);
        progress(book,CourierJob.Phase.CARRYING);
        System.out.println(LOG+"resumed build="+build+" "+v+" npc="+last);
        return stale;
    }

    void verifyGrant(UUID grant) {require(water.equals(grant),"lost water grant");}

    String finish() {
        payroll();
        source(2);
        require(finished && previousTrip.equals(stampedTrip()) && build.equals(buildId()) && !CourierJob.pending(level,keeper)
                && CourierJob.status(owner,previousTrip).phase()==CourierJob.Phase.DONE,"extra trip or missing receipt");
        return (resume()?"RESUME":"DELIVERY")+" PASS paid=128 shipped=1+1";
    }
}
