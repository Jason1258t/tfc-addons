package frontier;

import frontier.KitchenAccess.Binding;
import frontier.LunchLedger.Receipt;
import java.io.DataOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

/** Two separate JVMs, real codecs and checkpoints. No game, TFC, pathfinding or time simulation. */
public final class LunchCapacityChecks {
    static final UUID OWNER=id(1),COOK=id(2);
    static final BlockPos CORE=new BlockPos(1606,201,1611), STORE=new BlockPos(1625,200,1607),POT=STORE.north(4);
    static final int MAX=8192;
    static int checks;
    static UUID id(int n) { return new UUID(121,n); }
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("K12 check "+checks);
        checks++;
    }
    static void denied(Runnable action) {
        try { action.run(); throw new AssertionError("accepted "+checks); }
        catch (IllegalArgumentException|IllegalStateException expected) { checks++; }
    }
    static void preflight() {
        check(KeeperLunch.mealWindow(999)==0 && KeeperLunch.mealWindow(1000)==-1);
        check(KeeperLunch.mealWindow(5499)==-1 && KeeperLunch.mealWindow(5500)==2);
        check(KeeperLunch.mealWindow(6499)==2 && KeeperLunch.mealWindow(6500)==-1);
        var work=LunchLedger.EMPTY.begin(id(3),id(4),1,6,6,true);
        var stale=work.receipts().getLast();
        var food=work.defer(KeeperLunch.mealWindow(5500));
        var current=food.receipts().getLast();
        denied(()->KeeperLunch.requirePayment(food,stale,2));
        denied(()->KeeperLunch.requirePayment(food,current,-1));
        denied(()->KeeperLunch.requirePayment(food,current,24000));
        KeeperLunch.requirePayment(food,current,2);
        var next=food.defer(24000);
        KeeperLunch.requirePayment(next,next.receipts().getLast(),24000);
        var paying=food.advance(LunchLedger.Phase.PAYING,new CompoundTag());
        denied(()->KeeperLunch.requirePayment(paying,current,2));
        check(food.spent()==0 && paying.spent()==6);
        long limit=32L<<20,heap=128L<<20;
        SettlementJournal.requireSpace(limit-(1L<<20),heap-(8L<<20),1L<<20,8L<<20);
        denied(()->SettlementJournal.requireSpace(limit-(1L<<20)+1,0,1L<<20,8L<<20));
        denied(()->SettlementJournal.requireSpace(0,heap-(8L<<20)+1,1L<<20,8L<<20));
        SettlementJournal.requireSpace(limit-100000,heap-600000,65536+1000,524288+4000);
        denied(()->SettlementJournal.requireSpace(limit-65536,0,65536+1000,524288+4000));
        check(food.spent()==0 && food.phase()==LunchLedger.Phase.WALKING);

        var rows=new ArrayList<Receipt>();
        for (int i=0;i<1024;i++) {
            if (i==256) {
                var old=new LunchLedger(rows,LunchLedger.Phase.DONE,new CompoundTag());
                var replay=LunchLedger.read(old.write());
                check(replay.equals(old) && replay.begin(id(9000),id(9001),8000000,6,6,true).receipts().size()==257);
            }
            rows.add(new Receipt(id(10000+i),id(20000+i),i*24000L,6,true));
        }
        var full=new LunchLedger(rows,LunchLedger.Phase.DONE,new CompoundTag());
        check(LunchLedger.read(full.write()).spent()==6144);
        denied(()->full.begin(id(9000),id(9001),30000000,6,6,true));
        rows.add(new Receipt(id(9000),id(9001),30000000,6,true));
        denied(()->new LunchLedger(rows,LunchLedger.Phase.DONE,new CompoundTag()));
    }

    static Binding binding(UUID town,UUID vacancy,int i,int count) {
        var seats=new Supper.Reservation(new Supper.Ticket(id(100+i%count),id(10000+i)),null,6,true);
        return new Binding(id(20000+i),town,OWNER,COOK,vacancy,CORE,POT,STORE,true,seats,i%2==0?null:id(19999+i));
    }

    static CompoundTag kitchen(UUID town,UUID vacancy,int count) {
        // Make one canonical pair. Fill the intervening history directly to avoid O(n²) setup.
        var sample=new KitchenJob(null);
        var data=new CompoundTag();
        for (int i=0;i<2;i++) {
            var b=binding(town,vacancy,i,count);
            sample.begin(b,data);
            sample.advance(data,KitchenJob.Phase.DONE);
            sample.recordSale(b,0,1);
        }
        var root=sample.save(new CompoundTag(),null);
        var rows=SettlementData.rows(root,"Orders",2);
        for (int i=2;i<MAX-1;i++) {
            if (i==4096) check(KitchenJob.load(root,null).remainingOrders()==4096);
            var row=rows.getCompound(i%2).copy();
            var b=binding(town,vacancy,i,count);
            row.putUUID("Order",b.order());
            if (b.fromPot()!=null) row.putUUID("FromPot",b.fromPot());
            row.put("Reservation",b.reservation().write());
            rows.add(row);
        }
        var job=KitchenJob.load(root,null);
        check(job.remainingOrders()==1);
        var last=binding(town,vacancy,MAX-1,count);
        var lastStamp=new CompoundTag();
        job.begin(last,lastStamp);
        check(job.remainingOrders()==0);
        job.advance(lastStamp,KitchenJob.Phase.DONE);
        job.recordSale(last,0,1);
        check(job.remainingOrders()==0);
        denied(()->job.begin(binding(town,vacancy,MAX,count),new CompoundTag()));
        denied(()->job.recordSale(last,0,1));
        return job.save(new CompoundTag(),null);
    }

    static void seed(Path file,int count) throws Exception {
        var roster=new SettlementRoster();
        var town=roster.ensure(CORE.asLong(),OWNER);
        roster.treasury(town,CORE.south().asLong());
        var payroll=new SettlementPayroll();
        for (int i=0;i<=count;i++) {
            long bed=CORE.offset(i,0,4).asLong(),work=i==count?POT.asLong():CORE.offset(i,0,5).asLong();
            roster.addHome(town,bed);
            var vacancy=roster.addVacancy(town,i==count?"cook":"artisan",bed,work,
                    i==count?"tfc:pot":"minecraft:chest",100000);
            var worker=i==count?COOK:id(100+i);
            roster.reserve(town,vacancy.id(),worker,100000,0);
            roster.transition(town,worker,SettlementRoster.Phase.PENDING,SettlementRoster.Phase.INVITED);
            roster.transition(town,worker,SettlementRoster.Phase.INVITED,SettlementRoster.Phase.HIRED);
            payroll.open(town.core(),worker,0);
            for (int day=1;day<=96;day++) payroll.settle(town.core(),worker,day,64,2,64L);
        }
        var jobs=kitchen(town.id(),town.resident(COOK).vacancy(),count);
        var rows=new ListTag();
        for (int i=0;i<count;i++) {
            var receipts=new ArrayList<Receipt>();
            for (int j=i;j<MAX;j+=count)
                receipts.add(new Receipt(id(10000+j),id(20000+j),24000L*(j/count)+2,6,true));
            rows.add(new MunicipalWallet(6144,0,0,new LunchLedger(receipts,LunchLedger.Phase.DONE,new CompoundTag())).write(id(100+i)));
        }
        var root=payroll.save(new CompoundTag(),null);
        root.putInt("Schema",2);
        root.put("Wallets",rows);
        var journal=new SettlementJournal(file,"minecraft:overworld",roster,SettlementPayroll.load(root,null));
        journal.requireMealBooking();
        journal.changed();
        journal.requireMealPayment(new CompoundTag());
        NbtIo.writeCompressed(jobs,Path.of(file+".kitchen"));
        var out=new DataOutputStream(OutputStream.nullOutputStream());
        NbtIo.write(jobs,out);
        System.out.println("K12 diners="+count+" journalBytes="+Files.size(file)+" kitchenBytes="+out.size()
                +" kitchenCompressed="+Files.size(Path.of(file+".kitchen")));
    }

    static void reload(Path file,int count) throws Exception {
        var journal=new SettlementJournal(file,"minecraft:overworld",new SettlementRoster(),new SettlementPayroll());
        journal.requireMealBooking();
        var town=journal.roster.town(CORE.asLong());
        check(journal.consistent(town));
        var kitchen=Path.of(file+".kitchen");
        var root=NbtIo.readCompressed(kitchen,NbtAccounter.create(128L<<20));
        var job=KitchenJob.load(root,null);
        check(job.remainingOrders()==0 && job.owned(OWNER,id(20000)).phase().equals("DONE"));
        long spent=0;
        for (int i=0;i<count;i++) {
            var worker=id(100+i);
            var book=journal.book.wallet(worker).lunches();
            job.checkLunchHistory(town.id(),worker,book);
            spent+=book.spent();
        }
        check(spent==49152 && journal.book.claimed(id(10000)) && journal.book.claimed(id(18191)));
        denied(()->job.checkLunchHistory(town.id(),id(100),LunchLedger.EMPTY));
        denied(()->job.checkLunchHistory(town.id(),id(100),journal.book.wallet(id(100)).lunches(),true));
        long before=journal.book.paidTotal(town.core());
        journal.book.settle(town.core(),COOK,97,64,2,64L);
        check(journal.book.paidTotal(town.core())==before+64);
        var rows=SettlementData.rows(root,"Orders",MAX);
        rows.add(rows.getCompound(0).copy());
        var bad=KitchenJob.load(root,null);
        check(bad.quarantined() && bad.save(new CompoundTag(),null).equals(root));
        Files.delete(kitchen);
        Files.delete(file);
    }

    public static void main(String[] args) throws Exception {
        preflight();
        for (int count:List.of(10,30)) {
            var file=Path.of(args[1]+"."+count);
            if ("seed".equals(args[0])) seed(file,count);
            else reload(file,count);
        }
        System.out.println("K12 "+args[0]+" PASS checks="+checks);
    }
}
