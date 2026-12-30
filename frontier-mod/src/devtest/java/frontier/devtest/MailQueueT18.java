package frontier.devtest;

import frontier.SettlementPayroll;
import frontier.SettlementService;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import static frontier.devtest.MailJourneyT18.*;
import static frontier.devtest.PizzaCounterT18.*;
import static frontier.devtest.PizzaOrderT18.click;
import static frontier.devtest.PizzaOrderT18.count;
import static frontier.devtest.SupplyTest.*;

/** A courier holds a parcel. The second employee may carry the next order only with permission. */
final class MailQueueT18 {
    static final BlockPos SPARE=BASE.offset(15,0,2),BIN=BASE.offset(17,0,6),THIRD=BASE.offset(21,0,13);
    static UUID backup,backupJob,third;
    static boolean nominated,paused,relieved,unposted;
    static UUID returner;

    static CompoundTag address(CompoundTag book,ServerPlayer player) {
        for (var entry:book.getList("Addresses",Tag.TAG_COMPOUND)) {
            var a=(CompoundTag)entry;
            if (player.getUUID().equals(a.getUUID("Owner"))) return a;
        }
        throw new AssertionError("no mailbox "+player.getUUID());
    }

    static void hireBackup() {
        bed(SPARE);
        level.setBlockAndUpdate(BIN,Blocks.CHEST.defaultBlockState());
        near(BIN);
        var c=context();
        backupJob=SettlementService.vacancy(c,KEEPER,SPARE,BIN).id();
        backup=SettlementService.invite(c,backupJob);
        SettlementService.hire(c,backup);
    }

    static void prepare() throws Exception {
        for (int i=1;i<=3;i++) chest(KitchenK4Test.TILL).setItem(i,item(SPUR).copyWithCount(64));
        hireBackup();
        // Hires the other keeper, registers FROM and TO and advances to the first payroll date.
        MailJourneyT18.setup();
        place(guests[1],THIRD);
    }

    static void parcelTo(ServerPlayer player,BlockPos from,UUID target,ItemStack contents) throws Exception {
        player.getInventory().selected=2;
        player.setItemInHand(InteractionHand.MAIN_HAND,contents);
        open(player,from);
        var cmd=button(player,"send",target);
        require(click(player,cmd)==1 && click(player,cmd)==0 && player.getMainHandItem().isEmpty(),"parcel send");
    }

    static void enqueue() throws Exception {
        require(!worker.equals(backup) && SettlementPayroll.get(level).account(backup).paidTotal()==64,"second keeper");
        treasury=cash();
        transfer("courier","courier",true);
        var book=journal();
        parcelTo(owner,FROM,dest(book).getUUID("Seal"),new ItemStack(Items.STICK,3));
        pizza=MailBagT18.ship(1);
        parcelTo(guests[1],THIRD,address(book,owner).getUUID("Seal"),new ItemStack(Items.PAPER,2));
        var trips=journal().getList("Trips",Tag.TAG_COMPOUND);
        require(trips.size()==3 && pizza.equals(trips.getCompound(1).getUUID("Id")),"queue insertion order");
        parcel=trips.getCompound(0).getUUID("Id");
        third=trips.getCompound(2).getUUID("Id");
        require(!third.equals(parcel) && count(SPUR)==0 && cash()==treasury,"premature credit");
    }

    static void relief(boolean enable) throws Exception {
        open(owner,FROM);
        choose(owner,"staff");
        var cmd=button(owner,enable?"relief_on":"relief_off");
        require(click(guest(),cmd)==0 && click(owner,cmd)==1 && click(owner,cmd)==0,"relief permission");
        require(address(journal(),owner).getBoolean("Relief")==enable,"relief journal");
    }

    static void assigned(CompoundTag t,UUID person,UUID vacancy) {
        require(person.equals(t.getUUID("Worker")) && vacancy.equals(t.getUUID("Job")) && !t.hasUUID("Follows"),
                "unexpected carrier "+t.getUUID("Id"));
    }

    static void pending(CompoundTag trip,UUID id) {
        require(id.equals(trip.getUUID("Id")) && "WAIT".equals(trip.getString("Phase"))
                && !trip.hasUUID("Worker") && !trip.hasUUID("Follows") && !trip.contains("RetryAt"),"jumped queue "+id);
    }

    static void saleChecked(CompoundTag book) {
        var receipt=data().getCompound("FrontierLastPizza");
        var guestBox=address(book,guests[1]);
        require(pizza.equals(guestBox.getUUID("Received")) && pizza.equals(receipt.getUUID("Receipt"))
                && guestBox.contains("Inbox") && backup.equals(receipt.getUUID("Courier"))
                && "MUNICIPAL".equals(receipt.getString("Carrier")) && count(SPUR)==48 && cash()==treasury+8,
                "substitute payment");
    }

    static void finish(CompoundTag book) throws Exception {
        saleChecked(book);
        require(returner!=null && !dest(book).contains("Parcel") && address(book,owner).contains("Returned"),
                "ordinary keeper return");
        open(owner,FROM);
        choose(owner,"return");
        choose(owner,"parcel");
        open(guests[1],THIRD);
        choose(guests[1],"receive");
        var inv=owner.getInventory();
        var buyer=guests[1].getInventory();
        require(inv.countItem(Items.STICK)==3 && inv.countItem(Items.PAPER)==2
                && buyer.items.stream().anyMatch(x->labelled(x,pizza)) && buyer.countItem(item(SPUR).getItem())==8
                && buyer.countItem(Items.PAPER)==0 && !address(journal(),owner).contains("Returned")
                && count(SPUR)==48 && cash()==treasury+8,"final inventory");
        result="PASS queue=parcel,pizza,parcel relief=off,on,off busy=kept paid=48+8 keep=cancelled automatic=keeper";
    }

    static void step() throws Exception {
        if (ticks==155) { prepare(); return; }
        if (ticks>=5200) throw new AssertionError("queue timeout phase="+phase);
        if (phase==0) {
            if (SettlementPayroll.get(level).paidTotal(CORE.asLong())<192) return;
            enqueue();
            phase=1;
            return;
        }
        var book=journal();
        var trips=book.getList("Trips",Tag.TAG_COMPOUND);
        var lead=trips.getCompound(0);
        if (ticks%200==0) System.out.println(LOG+"queue phase="+phase+" tick="+ticks+" size="+trips.size()
                +" first="+status(parcel)+" pizza="+status(pizza)+" last="+status(third));
        if (phase<=2) {
            require(parcel.equals(lead.getUUID("Id")) && !dest(book).contains("Parcel"),"first parcel removed");
            pending(trips.getCompound(trips.size()-1),third);
            if (lead.hasUUID("Worker")) { assigned(lead,worker,job); nominated=true; }
            if (phase==1) {
                pending(trips.getCompound(1),pizza);
                if (!paused && "OUT".equals(lead.getString("Phase"))) {
                    require(nominated,"first not assigned");
                    gate(true);
                    paused=true;
                } else if (paused && lead.contains("RetryAt")) {
                    require(status(pizza).contains("подмену") && status(third).contains("очереди")
                            && lead.contains("Cargo"),"waiting for permission");
                    relief(true);
                    phase=2;
                }
            } else if (trips.size()==3) {
                var meal=trips.getCompound(1);
                require(pizza.equals(meal.getUUID("Id")) && lead.contains("RetryAt") && lead.contains("Cargo"),
                        "interrupted active trip");
                if (meal.hasUUID("Worker")) {
                    assigned(meal,backup,backupJob);
                    if (!relieved) { relief(false); relieved=true; }
                }
            } else {
                require(relieved && trips.size()==2 && lead.contains("RetryAt"),"substitute missing");
                saleChecked(book);
                gate(false);
                phase=3;
            }
        } else if (phase==3 && !trips.isEmpty()) {
            require(lead.hasUUID("Worker"),"no primary courier");
            assigned(lead,worker,job);
            if (trips.size()==2) pending(trips.getCompound(1),third);
            else require(third.equals(lead.getUUID("Id")) && parcel.equals(dest(book).getUUID("ParcelId")),
                    "wrong final parcel");
        } else if (phase==3) {
            require(third.equals(address(book,owner).getUUID("ParcelId")) && parcel.equals(dest(book).getUUID("ParcelId")),
                    "missing delivered parcels");
            transfer("keeper",KEEPER,true);
            unposted=true;
            open(guest(),TO);
            choose(guest(),"decline");
            choose(guest(),"keep");
            var kept=dest(journal());
            require(!kept.getBoolean("Declined") && parcel.equals(kept.getUUID("ParcelId")),"waiting refusal");
            choose(guest(),"decline");
            phase=4;
        } else if (trips.isEmpty()) {
            if (returner!=null) finish(book);
        } else {
            require(unposted && trips.size()==1 && parcel.equals(lead.getUUID("Id")),"return order");
            if (!lead.hasUUID("Worker")) return;
            if (returner==null) returner=lead.getUUID("Worker");
            require(returner.equals(worker) || returner.equals(backup),"unpaid substitute");
            assigned(lead,returner,returner.equals(worker)?job:backupJob);
            require(KEEPER.equals(context().town().residence(returner).profession()),"courier still appointed");
        }
    }
}
