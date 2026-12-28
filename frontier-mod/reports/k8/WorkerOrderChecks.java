package frontier;

import frontier.LunchLedger.Phase;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Real wallet transitions and payroll NBT. Cooking, movement and the contents of the pot belong to the stand. */
public final class WorkerOrderChecks {
    private static final UUID WORKER=new UUID(13,1), OTHER=new UUID(13,2);
    private static final UUID MEAL=new UUID(13,3), TICKET=new UUID(13,4), FOREIGN=new UUID(13,5);
    private static final long CORE=15;
    private static int count;

    private static void check(boolean ok,String message) {
        count++;
        if (!ok) throw new AssertionError(message);
    }

    private static void denied(Runnable action) {
        try {
            action.run();
            throw new AssertionError("invalid ticket accepted");
        } catch (IllegalArgumentException | IllegalStateException expected) { count++; }
    }

    private static void post(SettlementPayroll b,UUID worker,LunchLedger next) {
        b.updateLunch(b.account(worker),b.wallet(worker),0,next);
    }

    private static SettlementPayroll reload(SettlementPayroll b,Phase phase,int balance) {
        var tag=b.save(new CompoundTag(),null);
        var copy=SettlementPayroll.load(tag.copy(),null);
        check(!copy.quarantined() && tag.equals(copy.save(new CompoundTag(),null)),"payroll round trip");
        var w=copy.wallet(WORKER);
        check(w.lunches().phase()==phase && w.view(copy.account(WORKER),0).balance()==balance,"unexpected debit");
        return copy;
    }

    public static void main(String[] args) {
        var old=LunchLedger.EMPTY.begin(TICKET,MEAL,1,6,6);
        check(!old.write().getList("Receipts",Tag.TAG_COMPOUND).getCompound(0).contains("Reserved")
                && old.equals(LunchLedger.read(old.write())),"K5 legacy");
        denied(()->old.defer(2));
        var b=new SettlementPayroll();
        b.open(CORE,WORKER,0);
        b.open(CORE,OTHER,0);
        var order=LunchLedger.EMPTY.begin(TICKET,MEAL,1,6,6,true);
        denied(()->post(b,WORKER,order));
        denied(()->LunchLedger.EMPTY.begin(TICKET,MEAL,1,6,5,true));
        denied(()->LunchLedger.EMPTY.begin(TICKET,MEAL,1,12,12,true));
        b.advance(CORE,WORKER,0,6);
        b.advance(CORE,OTHER,0,6);
        post(b,WORKER,order);
        denied(()->post(b,OTHER,order));
        denied(()->post(b,WORKER,order));
        post(b,OTHER,LunchLedger.EMPTY.begin(FOREIGN,OTHER,1,6,6,true));
        var waiting=reload(b,Phase.WALKING,6);
        var next=order.defer(2);
        denied(()->order.defer(0));
        denied(()->post(waiting,WORKER,LunchLedger.EMPTY.begin(FOREIGN,MEAL,2,6,6,true)));
        denied(()->post(waiting,WORKER,LunchLedger.EMPTY.begin(TICKET,OTHER,2,6,6,true)));
        denied(()->post(waiting,WORKER,LunchLedger.EMPTY.begin(TICKET,MEAL,2,6,6)));
        check(waiting.wallet(WORKER).lunches().equals(order),"forged defer");
        post(waiting,WORKER,next);
        denied(()->post(waiting,WORKER,next));
        var deferred=reload(waiting,Phase.WALKING,6);
        var later=next.defer(24000);
        post(deferred,WORKER,later);
        var cancelled=reload(deferred,Phase.WALKING,6);
        post(cancelled,WORKER,later.cancel());
        check(!reload(cancelled,Phase.DONE,6).claimed(TICKET) && cancelled.claimed(FOREIGN),"cancellation");
        var held=later.advance(Phase.PAYING,new CompoundTag());
        post(deferred,WORKER,held);
        var split=reload(deferred,Phase.PAYING,0);
        denied(()->post(split,WORKER,held));
        denied(held::cancel);
        denied(()->held.defer(24002));
        var cargo=new CompoundTag();
        cargo.putUUID("Ticket",TICKET);
        var paid=held.advance(Phase.PAID,cargo);
        post(split,WORKER,paid);
        var ready=reload(split,Phase.PAID,0);
        var eating=paid.advance(Phase.EATING,new CompoundTag());
        post(ready,WORKER,eating);
        var eaten=eating.advance(Phase.EATEN,new CompoundTag());
        post(ready,WORKER,eaten);
        var done=eaten.advance(Phase.DONE,new CompoundTag());
        post(ready,WORKER,done);
        var finalBook=reload(ready,Phase.DONE,0);
        check(finalBook.claimed(TICKET) && finalBook.wallet(WORKER).lunches().spent()==6
                && finalBook.wallet(OTHER).view(finalBook.account(OTHER),0).balance()==6,"double debit");
        denied(()->done.begin(UUID.randomUUID(),MEAL,24000,6,64,true));
        denied(()->post(finalBook,WORKER,order));
        var damaged=done.write();
        damaged.getList("Receipts",Tag.TAG_COMPOUND).getCompound(0).putInt("Reserved",1);
        denied(()->LunchLedger.read(damaged));
        System.out.println("FRONTIER K8 MODEL PASS assertions="+count+" spent=6 foreign=blocked deferred=24000");
    }
}
