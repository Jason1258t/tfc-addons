package frontier.devtest;

import frontier.Frontier;
import frontier.MailMenu;
import frontier.SettlementPayroll;
import frontier.SettlementService;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import static frontier.devtest.PizzaCounterT18.*;
import static frontier.devtest.PizzaOrderT18.click;
import static frontier.devtest.PizzaOrderT18.count;
import static frontier.devtest.SupplyTest.*;

/** The fake buyer is intentionally absent from PlayerList. Only the server courier can fill the box. */
final class MailJourneyT18 {
    static final BlockPos FROM=BASE.offset(15,0,7),TO=BASE.offset(28,0,11),WORK=BASE.offset(12,0,6);
    static final String KEY="FrontierMailFixture",KEEPER="warehouse_keeper";
    static UUID job,parcel,pizza;
    static String face;
    static int treasury,moves;
    static boolean blocked,busy,full;
    static Vec3 lastPos;
    static ServerPlayer guest() { return guests[0]; }

    // Read only issued buttons, never mint a nonce or invoke a route transition from the fixture.
    static Object field(Object o,Class<?> type,String key) throws Exception {
        var f=type.getDeclaredField(key);
        f.setAccessible(true);
        return f.get(o);
    }
    static String button(ServerPlayer actor,String action) throws Exception { return button(actor,action,null); }
    static String button(ServerPlayer actor,String action,UUID target) throws Exception {
        var page=((Map<?,?>)field(null,MailMenu.class,"pages")).get(actor);
        require(page!=null,"missing mail page for "+action);
        var actions=(Map<?,?>)field(page,page.getClass(),"actions");
        for (var entry:actions.entrySet()) {
            var offer=entry.getValue();
            if (action.equals(field(offer,offer.getClass(),"action"))
                    && (target==null || target.equals(field(offer,offer.getClass(),"target")))) return "/frontier-mail "+entry.getKey();
        }
        throw new AssertionError("mail button "+action+" absent");
    }
    static void open(ServerPlayer actor,BlockPos pos) throws Exception {
        actor.setPos(Vec3.atBottomCenterOf(pos.south(2)));
        var method=MailMenu.class.getDeclaredMethod(pos.equals(CORE)?"offerReturn":"open",ServerPlayer.class,BlockPos.class);
        method.setAccessible(true);
        method.invoke(null,actor,pos);
    }
    static void choose(ServerPlayer actor,String action) throws Exception {
        var command=button(actor,action);
        require(click(actor,command)==1 && click(actor,command)==0,"rejected or replayable "+action);
    }
    static void place(ServerPlayer actor,BlockPos pos) throws Exception {
        var box=Frontier.MAILBOX.get();
        var state=box.defaultBlockState();
        require(level.isEmptyBlock(pos) && level.setBlockAndUpdate(pos,state),"mailbox site "+pos);
        box.setPlacedBy(level,pos,state,actor,new ItemStack(box));
        open(actor,pos);
        choose(actor,"register");
    }
    static String status(UUID receipt) throws Exception {
        var type=Class.forName("frontier.MailRoutes");
        var get=type.getDeclaredMethod("get",ServerLevel.class);
        get.setAccessible(true);
        var trips=(Map<?,?>)field(get.invoke(null,level),type,"trips");
        var trip=trips.get(receipt);
        return trip==null?"":(String)field(trip,trip.getClass(),"status");
    }
    static CompoundTag journal() throws Exception {
        var book=Class.forName("frontier.MailRoutes");
        var get=book.getDeclaredMethod("get",ServerLevel.class);
        var encode=book.getDeclaredMethod("encode",CompoundTag.class);
        get.setAccessible(true);
        encode.setAccessible(true);
        return (CompoundTag)encode.invoke(get.invoke(null,level),new CompoundTag());
    }
    static CompoundTag dest(CompoundTag book) {
        for (var row:book.getList("Addresses",Tag.TAG_COMPOUND)) {
            var address=(CompoundTag)row;
            if (address.getUUID("Owner").equals(guest().getUUID()) && address.getLong("Pos")==TO.asLong()) return address;
        }
        throw new AssertionError("missing destination");
    }
    static int cash() { return chest(KitchenK4Test.TILL).countItem(item(SPUR).getItem()); }
    static void identity(String role) {
        var person=context().town().residence(worker);
        require(person.npc().equals(worker) && person.contract().id().equals(worker) && context().town().resident(worker).vacancy().equals(job) && person.bed()==BED.east().asLong()
                && person.work()==WORK.asLong() && person.profession().equals(role)
                && face.equals(BaselineRestartTest.outfit(level,worker,role))
                && SettlementPayroll.get(level).account(worker).paidTotal()==64,"identity, job or wage "+person);
    }
    static void transfer(String action,String role,boolean allow) throws Exception {
        open(owner,FROM);
        choose(owner,"staff");
        var command=button(owner,action,worker);
        var wages=SettlementPayroll.get(level).account(worker);
        require(click(guest(),command)==0 && click(owner,command)==(allow?1:0) && click(owner,command)==0,
                "assignment "+action+" allow="+allow);
        require(wages.equals(SettlementPayroll.get(level).account(worker)),"wages changed");
        identity(role);
    }
    static void gate(boolean closed) {
        for (var d:Direction.Plane.HORIZONTAL) for (int h=0;h<2;h++) {
            var p=TO.relative(d).above(h);
            require(closed?level.isEmptyBlock(p):level.getBlockState(p).is(Blocks.STONE),"gate "+p);
            level.setBlockAndUpdate(p,(closed?Blocks.STONE:Blocks.AIR).defaultBlockState());
        }
    }
    static void setup() throws Exception {
        var till=chest(KitchenK4Test.TILL);
        for (int i=1;i<=2;i++) till.setItem(i,item(SPUR).copyWithCount(64));
        bed(BED);
        level.setBlockAndUpdate(WORK,Blocks.CHEST.defaultBlockState());
        near(WORK);
        var c=context();
        job=SettlementService.vacancy(c,KEEPER,BED,WORK).id();
        worker=SettlementService.invite(c,job);
        face=BaselineRestartTest.outfit(level,worker,"applicant");
        SettlementService.hire(c,worker);
        place(owner,FROM);
        place(guest(),TO);
        StandCalendar.set(level,1300);
        StandCalendar.set(level,1200);
    }
    static void dispatch() throws Exception {
        treasury=cash();
        identity(KEEPER);
        transfer("courier","courier",true);
        transfer("keeper",KEEPER,true);
        transfer("courier","courier",true);
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.STICK,3));
        open(owner,FROM);
        String stale=button(owner,"send");
        owner.getMainHandItem().shrink(1);
        require(click(owner,stale)==0 && owner.getMainHandItem().getCount()==2,"changed parcel sent");
        owner.getMainHandItem().grow(1);
        gate(true);
        open(owner,FROM);
        choose(owner,"send");
        require(owner.getMainHandItem().isEmpty(),"duplicate parcel");
        var trips=journal().getList("Trips",Tag.TAG_COMPOUND);
        require(trips.size()==1,"queue");
        parcel=trips.getCompound(0).getUUID("Id");
    }
    static void ship() throws Exception {
        near(TARGET);
        var buyer=guest();
        buyer.setPos(owner.position());
        buyer.getInventory().setItem(0,item(SPUR).copyWithCount(64));
        pizza=portion(0);
        send(buyer,"pizza ship");
        require(buyer.getInventory().countItem(item(SPUR).getItem())==8 && count(SPUR)==0 && cash()==treasury,
                "incorrect reservation");
        near(FROM);
        var till=chest(KitchenK4Test.TILL);
        for (int i=0;i<till.getContainerSize();i++) {
            if (till.getItem(i).isEmpty()) till.setItem(i,new ItemStack(Items.STONE,64));
            else require(till.getItem(i).getCount()==64,"treasury has room");
        }
    }
    static void sale(CompoundTag address) {
        var receipt=data().getCompound("FrontierLastPizza");
        require(pizza.equals(address.getUUID("Received")) && pizza.equals(receipt.getUUID("Receipt"))
                && worker.equals(receipt.getUUID("Courier")) && "MUNICIPAL".equals(receipt.getString("Carrier"))
                && receipt.getInt("Delivery")==8 && receipt.getInt("Paid")==48 && cash()==treasury+8
                && count(SPUR)==48 && ready(pizza).isEmpty(),"wrong allocation "+receipt);
    }
    static void stored(CompoundTag book) {
        var returns=book.getList("Returns",Tag.TAG_COMPOUND);
        var address=dest(book);
        sale(address);
        require(returns.size()==1 && parcel.equals(returns.getCompound(0).getUUID("Receipt"))
                && book.getList("Trips",Tag.TAG_COMPOUND).isEmpty() && book.getList("Addresses",Tag.TAG_COMPOUND).size()==1
                && address.contains("Inbox") && !address.contains("Parcel"),"depot or order missing");
        identity("courier");
        require(level.getEntity(worker).getPersistentData().getInt("FrontierMailDelivered")==2,"delivery XP");
    }
    static void save(CompoundTag book) {
        stored(book);
        require(busy && blocked && moves>8,"movement or refusal missing");
        var proof=new CompoundTag();
        proof.putUUID("Process",PROCESS);
        proof.putUUID("Courier",worker);
        proof.putUUID("Vacancy",job);
        proof.putUUID("Pizza",pizza);
        proof.putUUID("Parcel",parcel);
        proof.putString("Face",face);
        proof.putInt("Treasury",treasury);
        data().put(KEY,proof);
        chest(TARGET).setChanged();
        result="SAVED mail=offline gate=retry busy=blocked slots=2 treasury=retry paid=48+8 depot=1 moves="+moves;
    }
    static void restore() throws Exception {
        var proof=data().getCompound(KEY);
        require(!PROCESS.equals(proof.getUUID("Process")),"restart required");
        worker=proof.getUUID("Courier");
        job=proof.getUUID("Vacancy");
        pizza=proof.getUUID("Pizza");
        parcel=proof.getUUID("Parcel");
        face=proof.getString("Face");
        treasury=proof.getInt("Treasury");
        stored(journal());
        open(guest(),TO);
        require(click(owner,button(guest(),"receive"))==0,"foreign order collection");
        choose(guest(),"receive");
        require(guest().getInventory().items.stream().anyMatch(x->labelled(x,pizza))
                && guest().getInventory().countItem(item(PIZZA).getItem())==1,"missing stamped pizza");
        var inv=owner.getInventory();
        for (int i=0;i<36;i++) inv.setItem(i,new ItemStack(Items.STONE,64));
        open(owner,CORE);
        String cmd=button(owner,"depot");
        require(click(guest(),cmd)==0 && click(owner,cmd)==0 && inv.countItem(Items.STICK)==0,"full bag or foreign return");
        inv.setItem(35,ItemStack.EMPTY);
        require(click(owner,cmd)==0,"failed claim reused");
        open(owner,CORE);
        choose(owner,"depot");
        var book=journal();
        require(!book.contains("Returns") && !dest(book).contains("Inbox") && inv.countItem(Items.STICK)==3
                && guest().getInventory().countItem(Items.STICK)==0 && count(SPUR)==48 && cash()==treasury+8,
                "claim, refund or double credit");
        result="PASS mail=reload face=kept xp=2 wage=64 pizza=1 sticks=3 full=blocked foreign=blocked replay=blocked paid=48+8";
    }
    static void step() throws Exception {
        if ("returns".equals(mode)) { restore(); return; }
        require(ticks<4000,"timeout mail phase="+phase);
        if (ticks==155) { setup(); return; }
        if (phase==0) {
            if (SettlementPayroll.get(level).paidTotal(CORE.asLong())<128) return;
            dispatch();
            phase=1;
            return;
        }
        var mob=level.getEntity(worker);
        require(mob!=null,"missing courier");
        var book=journal();
        var trips=book.getList("Trips",Tag.TAG_COMPOUND);
        var trip=trips.getCompound(0);
        var address=dest(book);
        if (ticks%200==0) System.out.println(LOG+"mail phase="+phase+" tick="+ticks+" trip="+trip.getString("Phase")
                +" assigned="+trip.hasUUID("Worker")+" retry="+trip.getLong("RetryAt")+" pos="+mob.blockPosition()+" status="+(trips.isEmpty()?"":status(trip.getUUID("Id"))));
        if (trip.hasUUID("Worker")) {
            require(worker.equals(trip.getUUID("Worker")) && job.equals(trip.getUUID("Job")),"wrong worker");
            if (lastPos!=null && lastPos.distanceToSqr(mob.position())>.001) moves++;
            lastPos=mob.position();
        }
        if (phase==1 && !blocked) {
            require(trip.getString("Phase").equals("WAIT") && parcel.equals(trip.getUUID("Id"))
                    && trip.contains("Cargo") && !address.contains("Parcel"),"parcel through wall");
            if (trip.getLong("RetryAt")>level.getGameTime()) {
                require(!trip.hasUUID("Worker") && status(parcel).startsWith("Нет прохода к получателю"),
                        "unexpected deferral "+status(parcel));
                gate(false);
                blocked=true;
            }
        } else if (phase==1 && trip.getString("Phase").equals("OUT") && !busy) {
            transfer("keeper","courier",false);
            busy=true;
        } else if (phase==1 && trips.isEmpty()) {
            require(parcel.equals(address.getUUID("ParcelId")) && address.contains("Parcel") && busy,"lost parcel");
            ship();
            phase=2;
        } else if (phase==2 && !full && status(pizza).contains("место и размен")) {
            require(trip.getString("Phase").equals("OUT") && trip.contains("Cargo")
                    && !trip.getList("Coins",Tag.TAG_COMPOUND).isEmpty() && !address.contains("Inbox")
                    && count(SPUR)==0 && cash()==treasury,"partial payment at full treasury");
            var till=chest(KitchenK4Test.TILL);
            for (int i=0;i<till.getContainerSize();i++)
                if (till.getItem(i).is(Items.STONE)) till.setItem(i,ItemStack.EMPTY);
            full=true;
        } else if (phase==2 && trips.isEmpty()) {
            require(full,"full treasury accepted");
            require(parcel.equals(address.getUUID("ParcelId")) && address.contains("Parcel") && address.contains("Inbox"),
                    "delivery overwrote parcel");
            sale(address);
            open(owner,FROM);
            choose(owner,"depart");
            open(guest(),TO);
            choose(guest(),"decline");
            phase=3;
        } else if (phase==3 && book.contains("Returns")) save(book);
    }
}
