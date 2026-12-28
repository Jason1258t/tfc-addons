package frontier;

import frontier.KitchenAccess.Binding;
import frontier.LunchChoice.Candidate;
import frontier.LunchLedger.Phase;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

/** Two JVMs exercise selection order, K8 kitchen history and the municipal wallet with synthetic candidates. */
public final class LunchChoiceChecks {
    static final UUID WORKER=id(1),OTHER=id(2),OWNER=id(3),TOWN=id(4),COOK=id(5),TICKET=id(6);
    static final BlockPos CORE=new BlockPos(1606,201,1611), STORE=new BlockPos(1625,200,1607),POT=STORE.north(4);
    static final long WINDOW=24001;
    static final UUID ORDER=LunchChoice.order(TOWN,WORKER,WINDOW);
    static final Binding BINDING=new Binding(ORDER,TOWN,OWNER,COOK,id(7),CORE,POT,STORE,true,
            new Supper.Reservation(new Supper.Ticket(WORKER,TICKET),null,6,true));
    static int checks;
    static UUID id(int n) { return new UUID(141,n); }
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("K10 check "+checks);
        checks++;
    }
    static void denied(Runnable action) {
        try { action.run(); throw new AssertionError("accepted "+checks); }
        catch (IllegalArgumentException|IllegalStateException expected) { checks++; }
    }

    static void selection() {
        for (String role:List.of("artisan","winemaker")) {
            check(LunchChoice.eligible(role,"minecraft:chest"));
            check(!LunchChoice.eligible(role,"minecraft:barrel"));
        }
        for (String role:List.of("cook","warehouse_keeper","husbandry","unknown"))
            check(!LunchChoice.eligible(role,"minecraft:chest"));
        var near=new Candidate(COOK,CORE.east(),false);
        var far=new Candidate(COOK,STORE,false);
        var rest=new Candidate(id(8),STORE.east(),true);
        var spoiled=new Candidate(id(9),CORE.north(3),true);
        var tied=new Candidate(id(12),CORE.east(),false);
        var options=List.of(far,tied,near,rest,spoiled,spoiled);
        for (var order:List.of(options,options.reversed())) {
            var visited=new ArrayList<Candidate>();
            check(LunchChoice.select(order,CORE,c->{visited.add(c);return !c.equals(spoiled);}).equals(rest));
            check(visited.equals(List.of(spoiled,rest)));
            check(LunchChoice.select(order,CORE,c->!c.refill()).equals(near));
            check(LunchChoice.select(order,CORE,c->c.equals(far)).equals(far));
            denied(()->LunchChoice.select(order,CORE,c->false));
        }
        denied(()->LunchChoice.select(List.of(),CORE,c->true));
        check(!ORDER.equals(LunchChoice.order(TOWN,OTHER,WINDOW)));
        check(!ORDER.equals(LunchChoice.order(OTHER,WORKER,WINDOW)));
        check(!ORDER.equals(LunchChoice.order(TOWN,WORKER,WINDOW+1)));
    }

    static void post(SettlementPayroll pay,LunchLedger next) {
        pay.updateLunch(pay.account(WORKER),pay.wallet(WORKER),0,next);
    }

    static void seed(Path file) throws Exception {
        selection();
        var pay=new SettlementPayroll();
        pay.open(CORE.asLong(),WORKER,1);
        pay.open(CORE.asLong(),OTHER,1);
        var first=LunchLedger.EMPTY.begin(TICKET,ORDER,WINDOW,6,6,true);
        denied(()->post(pay,first));
        pay.advance(CORE.asLong(),WORKER,1,6);
        pay.advance(CORE.asLong(),OTHER,1,6);
        var kitchen=new KitchenJob(null);
        kitchen.checkLunchHistory(TOWN,WORKER,LunchLedger.EMPTY);
        var data=new CompoundTag();
        kitchen.begin(BINDING,data);
        denied(()->kitchen.checkLunchHistory(TOWN,WORKER,LunchLedger.EMPTY));
        post(pay,first);
        check(pay.wallet(WORKER).view(pay.account(WORKER),0).balance()==6);
        var root=new CompoundTag();
        root.put("Job",kitchen.save(new CompoundTag(),null));
        root.put("Counter",data);
        root.put("Pay",pay.save(new CompoundTag(),null));
        NbtIo.writeCompressed(root,file);
        System.out.println("K10 CHOICE checks="+checks+" first=refill charged=0");
    }

    static void reload(Path file) throws Exception {
        var root=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
        var pay=SettlementPayroll.load(root.getCompound("Pay"),null);
        var job=KitchenJob.load(root.getCompound("Job"),null);
        var data=root.getCompound("Counter");
        check(!pay.quarantined() && !job.quarantined() && job.matches(data,BINDING,KitchenJob.Phase.PICKUP));
        var book=pay.wallet(WORKER).lunches();
        check(book.pending() && book.receipts().getLast().meal().equals(ORDER));
        denied(()->job.begin(BINDING,data));
        denied(()->post(pay,book));
        denied(()->book.begin(id(11),id(12),WINDOW+1,6,6,true));
        var cancelled=KitchenJob.load(root.getCompound("Job"),null);
        cancelled.advance(data.copy(),KitchenJob.Phase.CANCELLED);
        cancelled.checkLunchHistory(TOWN,WORKER,book.cancel());
        // Stage completion only. The real cook, movement, Finish and bowl return belong to the stand.
        job.advance(data,KitchenJob.Phase.DONE);
        denied(()->job.checkLunchHistory(TOWN,WORKER,LunchLedger.EMPTY));
        var expired=KitchenJob.load(job.save(new CompoundTag(),null),null);
        expired.resolveTicket(BINDING,0,1,true);
        expired.checkLunchHistory(TOWN,WORKER,book.cancel());
        var arrival=book.defer(WINDOW+1);
        post(pay,arrival);
        var paying=arrival.advance(Phase.PAYING,new CompoundTag());
        post(pay,paying);
        denied(()->post(pay,paying));
        job.recordSale(BINDING,0,1);
        var dish=new CompoundTag();
        dish.putUUID("Ticket",TICKET);
        var meal=paying.advance(Phase.PAID,dish);
        post(pay,meal);
        for (var phase:List.of(Phase.EATING,Phase.EATEN,Phase.DONE)) {
            meal=meal.advance(phase,new CompoundTag());
            post(pay,meal);
        }
        var done=pay.wallet(WORKER).lunches();
        var restored=KitchenJob.load(job.save(new CompoundTag(),null),null);
        restored.checkLunchHistory(TOWN,WORKER,done);
        restored.checkLunchHistory(TOWN,OTHER,LunchLedger.EMPTY);
        denied(()->restored.checkLunchHistory(TOWN,WORKER,LunchLedger.EMPTY));
        denied(()->restored.checkLunchHistory(TOWN,OTHER,done));
        denied(()->new KitchenJob(null).checkLunchHistory(TOWN,WORKER,done));
        denied(()->restored.recordSale(BINDING,0,1));
        denied(()->done.begin(id(11),id(12),WINDOW+1,6,6,true));
        check(pay.wallet(WORKER).view(pay.account(WORKER),0).balance()==0);
        check(pay.wallet(OTHER).view(pay.account(OTHER),0).balance()==6);
        check(done.spent()==6 && done.receipts().size()==1 && pay.claimed(TICKET));
        System.out.println("K10 PASS checks="+checks+" charged=6 duplicate=blocked split=blocked other=6");
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("seed")) seed(Path.of(args[1]));
        else reload(Path.of(args[1]));
    }
}
