package frontier;

import java.nio.file.Path;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static frontier.MailRoutes.*;
import static frontier.MailChecks.*;
import static frontier.PizzaOrderChecks.*;
import static frontier.InboxChecks.*;
import static frontier.DispatchChecks.second;

/** Exercise the real ordering, retry, ownership and NBT gates. No network, NPC or running world. */
public final class QueueChecks {
    static final long NOW=1000;
    static void assign(Trip t) { t.worker=id(201); t.job=id(202); }
    static void checkOwnership(Trip t) {
        check(t.worker.equals(id(201)) && t.job.equals(id(202)) && t.cargo.getCount()==3);
    }

    // One available carrier. The inputs replace world observations, not the selection logic.
    static char sample(boolean carried,boolean due,boolean reachable,boolean other) {
        var b=base(); var p=parcel(); var q=second();
        b.add(p); b.add(q);
        assign(p);
        if (carried) p.phase=Phase.OUT;
        b.defer(p,NOW,"закрыт проход");
        var now=NOW+RETRY_TICKS-(due?0:1);
        if (b.due(p,now) && !reachable) b.defer(p,now,"закрыт проход");
        if (!other) b.defer(q,now,"закрыт проход");
        if (p.worker!=null) {
            checkOwnership(p);
            check(p.phase==Phase.OUT && MailBag.next(b,p)==null);
            return 'D';
        }
        check(p.job==null && p.phase==Phase.WAIT && !p.readyForPickup && p.cargo.getCount()==3);
        if (b.firstReady(p)) return 'A';
        if (b.firstReady(q)) return 'B';
        return 'C';
    }

    static void vectors() {
        var verdict=new StringBuilder();
        for (int i=0;i<12;i++)
            verdict.append(sample(i>=8,i<8?(i&4)!=0:(i&2)!=0,i<8 && (i&2)!=0,(i&1)!=0));
        check(verdict.toString().equals("CBCBCBAADDDD"));
        System.out.println("PASS skip-06 "+verdict);
    }

    static void parcels() {
        var b=base(); b.register(address(4));
        var lead=parcel(); var blocked=second();
        var last=new Trip(id(503),id(44),id(43),null,List.of(),new ItemStack(Items.STONE,3));
        b.add(lead); b.add(blocked); b.add(last);
        assign(lead); lead.phase=Phase.OUT;
        check(MailBag.next(b,lead)==blocked);
        b.defer(blocked,NOW,"недоступен");
        check(b.firstReady(last) && MailBag.next(b,lead)==last);
        b.defer(lead,NOW,"нет пути");
        check(MailBag.next(b,lead)==null);
        check(!b.due(blocked,NOW+RETRY_TICKS-1) && b.due(blocked,NOW+RETRY_TICKS));
        check(!b.firstReady(last) && b.firstReady(blocked));
        check(b.due(lead,NOW-1)); // clock rollback
        checkOwnership(lead);
        check(MailBag.next(b,lead)==blocked);
        blocked.follows=lead.id; blocked.phase=Phase.OUT;
        b.defer(lead,NOW,"нет пути");
        var saved=reload(b);
        var first=saved.trips.get(lead.id);
        checkOwnership(first);
        check(MailBag.companion(saved,first).cargo.getCount()==2);
        saved.cancel(first);
        check(first.phase==Phase.BACK && first.retryAt==0);
        saved.defer(first,NOW,"обратный путь");
        checkOwnership(first);
        check(first.phase==Phase.BACK && first.retryAt==NOW+RETRY_TICKS);
        var seal=new MailRescue.Seal(first.worker,id(880),store,"minecraft:fall",true);
        MailRescue.seal(saved,first,seal);
        check(first.phase==Phase.RESCUE && first.retryAt==0 && first.worker==null);
        saved.defer(first,NOW,"не переводить спасение в очередь");
        check(first.retryAt==0 && first.seal.equals(seal));
        first.watch=60;
        MailRescue.appoint(saved,first,id(881),id(882));
        MailRescue.take(saved,first,id(881),seal.marker(),seal.site());
        saved.defer(first,NOW,"сменщик");
        var resumed=reload(saved);
        var trip=resumed.trips.get(first.id);
        check(trip.phase==Phase.BACK && trip.worker.equals(id(881)) && trip.job.equals(id(882))
                && trip.seal.equals(seal) && trip.retryAt==NOW+RETRY_TICKS && trip.cargo.getCount()==3);
        check(MailBag.companion(resumed,trip).id.equals(blocked.id));
        var n=resumed.save(new CompoundTag(),lookup);
        n.getList("Trips",10).getCompound(1).putLong("RetryAt",NOW);
        damaged(n);
    }

    static void stalled() {
        for (var phase:List.of(Phase.WAIT,Phase.OUT,Phase.BACK)) {
            var b=base(); var p=parcel(); var q=second();
            b.add(p); b.add(q); assign(p);
            p.phase=phase;
            p.planned=phase==Phase.OUT;
            for (int i=1;i<90;i++) MailCourier.waiting(b,p,NOW);
            check(p.retryAt==0 && p.phase==phase);
            checkOwnership(p);
            MailCourier.waiting(b,p,NOW);
            b.defer(p,NOW+10,"повтор");
            check(p.retryAt==NOW+RETRY_TICKS && p.attempts==0 && p.phase==phase
                    && b.firstReady(q) && b.boxes.get(p.from).returned.isEmpty());
            if (phase==Phase.WAIT) check(p.worker==null && p.job==null);
            else checkOwnership(p);
            check(p.planned==(phase==Phase.OUT));
            var restored=reload(b).trips.get(p.id);
            check(restored.phase==phase && restored.retryAt==p.retryAt && restored.cargo.getCount()==3);
        }
    }

    static void collection() {
        var b=base();
        var p=parcel(); b.add(p); deliver(b,p);
        var dest=b.boxes.get(p.to);
        b.decline(dest,p.id); b.collect(dest);
        var collect=b.trips.get(p.id);
        var q=second(); b.add(q);
        check(!b.firstReady(q));
        assign(collect); b.defer(collect,NOW,"путь назад");
        check(collect.phase==Phase.COLLECT && collect.worker==null && b.firstReady(q));
        var saved=reload(b);
        saved.stopCollection(saved.trips.get(p.id));
        check(saved.boxes.get(p.to).parcel.getCount()==3 && saved.boxes.get(p.from).returned.isEmpty()
                && !saved.trips.containsKey(p.id));
    }

    static void write(Path path) throws Exception {
        vectors(); parcels(); collection(); stalled();
        var b=base(); var order=dish(); var parcel=parcel();
        b.add(order); b.add(parcel);
        check(b.firstReady(parcel));
        order.readyForPickup=true;
        check(!b.firstReady(parcel));
        var legacy=MailRoutes.load(InboxChecks.legacy(b),lookup);
        check(!legacy.quarantined() && legacy.trips.size()==2 && legacy.trips.get(order.id).retryAt==0);
        var original=reload(b);
        check(original.trips.get(parcel.id).retryAt==0);
        assign(order);
        b.defer(order,NOW,"нет места");
        check(b.firstReady(parcel) && order.worker==null && order.job==null && order.cargo.isEmpty()
                && b.ordered(buyer) && b.boxes.get(order.to).refund.isEmpty());
        var n=b.save(new CompoundTag(),lookup);
        for (int i=0;i<4;i++) {
            var bad=n.copy();
            var row=bad.getList("Trips",10).getCompound(0);
            switch (i) {
                case 0 -> row.putLong("RetryAt",-1);
                case 1 -> row.putInt("RetryAt",100);
                case 2 -> { row.putUUID("Worker",id(201)); row.putUUID("Job",id(202)); }
                case 3 -> row.putString("Phase","HELD");
            }
            damaged(bad);
        }
        NbtIo.writeCompressed(n,path);
    }

    static void read(Path path) throws Exception {
        var n=NbtIo.readCompressed(path,NbtAccounter.create(1<<20));
        var b=MailRoutes.load(n,lookup);
        check(!b.quarantined() && n.equals(b.save(new CompoundTag(),lookup)));
        var t=b.trips.get(receipt); var q=b.trips.get(id(501));
        check(t.total()==56 && t.purse.getFirst().getCount()==7 && b.firstReady(q));
        check(!b.due(t,NOW+RETRY_TICKS-1) && b.firstReady(q));
        check(b.due(t,NOW+RETRY_TICKS));
        t.readyForPickup=true;
        check(b.firstReady(t) && !b.firstReady(q));
        b.defer(t,NOW+RETRY_TICKS,"ещё закрыто");
        b.cancel(t);
        var after=reload(b);
        var dest=after.boxes.get(t.to);
        check(dest.refundTicket.equals(ticket) && dest.refund.getFirst().getCount()==7
                && after.trips.size()==1 && after.firstReady(after.trips.get(q.id)));
        reject(()->after.cancel(t));
    }

    public static void main(String[] args) throws Exception {
        MailChecks.bootstrap();
        if (args[0].equals("seed")) write(Path.of(args[1])); else read(Path.of(args[1]));
        System.out.println("PASS queue "+args[0]+" checks="+checks);
    }
}
