package frontier;

import frontier.SurveyOrder.Phase;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Offline geometry and NBT invariants. Does not simulate payment, game movement or Easy NPC. */
public final class DevelopmentChecks {
    private static final UUID TOWN=new UUID(9,1), NEIGHBOR=new UUID(9,2), OWNER=new UUID(9,3),
            WORKER=new UUID(9,4), VACANCY=new UUID(9,5), ORDER=new UUID(9,6);
    private static final BlockPos TILL=new BlockPos(1,63,1), WORK=TILL.east(),
            LOW=new BlockPos(0,62,20), HIGH=new BlockPos(4,65,24);
    private static int assertions;
    private static void check(boolean ok,String message) {
        assertions++;
        if (!ok) throw new AssertionError(message);
    }
    private static void denied(Runnable action) {
        try {
            action.run();
            throw new AssertionError("incorrectly accepted");
        } catch (IllegalArgumentException | IllegalStateException expected) { assertions++; }
    }
    private static Territory pilot() {
        var t=new Territory(null);
        t.found(TOWN,BlockPos.ZERO,new BlockPos(9,63,9));
        t.found(NEIGHBOR,LOW.west(10),LOW.west(6));
        return t;
    }
    private static SurveyOrder order(UUID id,UUID town,BlockPos low,BlockPos high,int area) {
        return new SurveyOrder(id,town,OWNER,WORKER,VACANCY,TILL,WORK,low,high,area);
    }
    private static SurveyOrder job() { return order(ORDER,TOWN,LOW,HIGH,25); }
    private static Territory booked() {
        var t=pilot();
        t.book(job(),125);
        return t;
    }
    private static CompoundTag saved(Territory t) { return t.save(new CompoundTag(),null); }
    private static Territory reload(Territory t) {
        var before=saved(t);
        var restored=Territory.load(null,before.copy());
        check(!restored.quarantined() && !restored.isDirty() && before.equals(saved(restored)),"NBT round trip");
        return restored;
    }
    private static void geometry() {
        var t=pilot();
        check(t.previewExpand(TOWN,HIGH,LOW,125)==125,"preview");
        check(t.previewExpand(TOWN,new BlockPos(8,62,8),new BlockPos(12,65,12),121)==121,"deduct overlap");
        denied(()->t.previewExpand(TOWN,LOW,HIGH,124));
        denied(()->t.previewExpand(TOWN,LOW.west(7),HIGH,4096));
        denied(()->t.book(order(ORDER,TOWN,LOW,HIGH,24),125));
        denied(()->order(ORDER,TOWN,LOW,LOW.above().east(),2));
        denied(()->order(ORDER,TOWN,LOW,HIGH.below(3),25));
        denied(()->order(ORDER,TOWN,LOW.below(),HIGH,25));
        denied(()->order(ORDER,TOWN,LOW,HIGH.above(3000),25));
        check(t.area(TOWN)==100 && t.history().isEmpty(),"denial without effects");
        var old=saved(t);
        old.remove("Expeditions");
        old.remove("ExpeditionFormat");
        var wave8=Territory.load(null,old);
        check(!wave8.quarantined() && wave8.history().isEmpty() && wave8.area(TOWN)==100,"legacy map");
        var booked=reload(booked());
        denied(()->booked.book(job(),125));
        denied(()->booked.found(new UUID(9,7),HIGH,HIGH.east()));
        denied(()->booked.previewExpand(NEIGHBOR,LOW,HIGH,4096));
        denied(()->booked.previewExpand(TOWN,LOW.east(10),HIGH.east(10),4096));
        denied(()->booked.book(order(new UUID(9,9),NEIGHBOR,LOW.west(20),HIGH.west(20),25),4096));
        denied(()->booked.reserve(TOWN,OWNER,Territory.Kind.STORAGE,List.of(LOW.above())));
        denied(()->booked.expand(TOWN,LOW,HIGH,125,ORDER));
        check(booked.holds(TOWN) && !booked.inside(TOWN,LOW) && booked.area(TOWN)==100,"reservation is not title");
    }
    private static void cancellation() {
        for (int n=0;n<=4;n++) {
            var t=booked();
            var j=t.survey(ORDER);
            denied(j::mark);
            j.kit=true;
            for (int i=0;i<n;i++) j.mark();
            j.phase=Phase.PAUSED;
            denied(j::mark);
            t.updated(j);
            var held=reload(t).survey(ORDER);
            check(held.held()==4 && held.paid()==0 && held.visited==n && held.phase==Phase.PAUSED,
                    "no award on approach, pause or fourth corner");
            check(!held.perCorner() && t.earnings(TOWN,WORKER)==0,"new salary rule");
            denied(held::returned);
            j.phase=Phase.CANCELLED;
            t.updated(j);
            var after=reload(t);
            var returning=after.survey(ORDER);
            check(returning.held()==0 && returning.visited==n && returning.needsWorker()
                    && after.holds(TOWN) && after.area(TOWN)==100,"cancellation and tool return");
            after.found(new UUID(9,7),LOW,HIGH);
            returning.returned();
            denied(returning::returned);
            after.updated(returning);
            var done=reload(after);
            denied(()->done.book(job(),4096));
            check(!done.holds(TOWN) && done.survey(ORDER).visited==n,"return releases worker only once");
            check(done.earnings(TOWN,WORKER)==0 && done.survey(ORDER).paid()==0,"no pay on cancelled return");
        }
    }
    private static void approve() {
        var t=booked();
        t.survey(ORDER).kit=true;
        for (int i=1;i<=4;i++) {
            var j=t.survey(ORDER);
            j.mark();
            j.phase=Phase.BLOCKED;
            t.updated(j);
            t=reload(t);
            var restored=t.survey(ORDER);
            check(restored.visited==i && restored.held()==4 && restored.paid()==0 && restored.needsWorker(),
                    "progress survives load without early pay");
            if (i<4) denied(restored::returned);
            restored.phase=Phase.WALKING;
        }
        var j=t.survey(ORDER);
        denied(j::mark);
        j.returned();
        denied(j::returned);
        t.updated(j);
        var ready=reload(t);
        check(ready.holds(TOWN) && !ready.inside(TOWN,LOW) && !ready.survey(ORDER).needsWorker(),"manual approval");
        check(ready.earnings(TOWN,WORKER)==4 && ready.survey(ORDER).held()==0,"paid once before approval");
        var declined=reload(ready);
        var finished=declined.survey(ORDER);
        finished.phase=Phase.CANCELLED;
        declined.updated(finished);
        var archived=reload(declined);
        check(!archived.holds(TOWN) && !archived.inside(TOWN,LOW) && archived.earnings(TOWN,WORKER)==4,
                "owner declining the land does not revoke pay");
        denied(archived.survey(ORDER)::returned);
        denied(()->ready.expand(TOWN,LOW,HIGH,124,ORDER));
        denied(()->ready.expand(TOWN,LOW,HIGH.east(),4096,ORDER));
        denied(()->ready.expand(NEIGHBOR,LOW,HIGH,4096,ORDER));
        ready.expand(TOWN,LOW,HIGH,125,ORDER);
        var done=reload(ready);
        check(done.area(TOWN)==125 && done.inside(TOWN,LOW) && !done.inside(TOWN,LOW.north(3))
                && !done.holds(TOWN) && done.survey(ORDER).phase==Phase.APPROVED,"approved island");
        denied(()->done.expand(TOWN,LOW,HIGH,125,ORDER));
        check(done.earnings(TOWN,WORKER)==4 && done.earnings(NEIGHBOR,WORKER)==0
                && done.earnings(TOWN,OWNER)==0,"town and worker attribution");
    }
    /** Build the exact version-one fields. The original rule settled one spur immediately at each corner. */
    private static CompoundTag versionOne(int n,Phase phase,boolean carrying) {
        var old=saved(booked());
        old.putInt("ExpeditionFormat",1);
        var row=row(old);
        row.remove("PayRule");
        row.remove("Paid");
        row.putInt("Visited",n);
        row.putInt("Held",phase==Phase.CANCELLED || phase==Phase.APPROVED?0:4-n);
        row.putString("Phase",phase.name());
        row.putBoolean("Kit",carrying);
        return old;
    }
    private static void legacy() {
        for (int n=0;n<=4;n++) {
            var old=Territory.load(null,versionOne(n,Phase.BLOCKED,true));
            check(!old.quarantined() && old.earnings(TOWN,WORKER)==n,"legacy gross");
            var migrated=reload(old);
            var active=migrated.survey(ORDER);
            check(active.perCorner() && active.held()==4-n && active.paid()==n,"preserve partial pay");
            active.phase=Phase.WALKING;
            for (int i=n;i<4;i++) {
                active.mark();
                check(active.paid()==i+1 && active.held()==3-i,"old visit keeps paying per point");
            }
            active.returned();
            migrated.updated(active);
            check(reload(migrated).earnings(TOWN,WORKER)==4,"no second pay for a legacy return");
            var cancelled=reload(Territory.load(null,versionOne(n,Phase.CANCELLED,false)));
            check(cancelled.earnings(TOWN,WORKER)==n && cancelled.survey(ORDER).held()==0,"old cancellation");
            var returning=Territory.load(null,versionOne(n,Phase.PAUSED,true));
            var recalled=returning.survey(ORDER);
            int refund=recalled.held();
            recalled.phase=Phase.CANCELLED;
            recalled.returned();
            returning.updated(recalled);
            check(refund==4-n && reload(returning).earnings(TOWN,WORKER)==n,"legacy refund and retention");
        }
        var mixed=Territory.load(null,versionOne(2,Phase.CANCELLED,false));
        for (int i=0;i<2;i++) {
            var job=order(new UUID(9,20+i),TOWN,LOW,HIGH,25);
            mixed.book(job,125);
            check(!job.perCorner() && mixed.earnings(TOWN,WORKER)==2+i*4,"new visit adds nothing");
            job.kit=true;
            for (int n=0;n<4;n++) job.mark();
            check(mixed.earnings(TOWN,WORKER)==2+i*4,"legacy earnings preserved during walk");
            job.returned();
            job.phase=Phase.CANCELLED;
            mixed.updated(job);
            mixed=reload(mixed);
            check(mixed.earnings(TOWN,WORKER)==6+i*4,"sum across paid visits");
        }
        check(reload(mixed).earnings(TOWN,WORKER)==10,"repeated read and save");
    }
    private static void corrupt(Consumer<CompoundTag> change) {
        var broken=saved(booked());
        change.accept(broken);
        var locked=Territory.load(null,broken.copy());
        check(locked.quarantined() && !locked.isDirty() && saved(locked).equals(broken),"preserve malformed record");
        denied(locked::history);
        denied(()->locked.earnings(TOWN,WORKER));
        denied(()->locked.area(TOWN));
    }
    private static CompoundTag row(CompoundTag root) {
        return root.getList("Expeditions",Tag.TAG_COMPOUND).getCompound(0);
    }
    public static void main(String[] args) {
        geometry();
        cancellation();
        approve();
        legacy();
        corrupt(t->t.putInt("ExpeditionFormat",3));
        corrupt(t->t.putInt("ExpeditionFormat",1));
        corrupt(t->row(t).remove("PayRule"));
        corrupt(t->row(t).putString("PayRule","UNKNOWN"));
        corrupt(t->row(t).remove("Paid"));
        corrupt(t->{ row(t).putInt("Paid",1); row(t).putInt("Held",3); });
        corrupt(t->{ row(t).putInt("Visited",4); row(t).putBoolean("Kit",true);
            row(t).putInt("Paid",4); row(t).putInt("Held",0); });
        corrupt(t->{ row(t).putInt("Visited",4); row(t).putString("Phase","READY"); });
        corrupt(t->t.remove("Expeditions"));
        corrupt(t->row(t).remove("Work"));
        corrupt(t->row(t).putInt("Held",0));
        corrupt(t->row(t).putInt("Area",24));
        corrupt(t->row(t).putString("Phase","READY"));
        corrupt(t->row(t).putString("Phase","APPROVED"));
        corrupt(t->{ row(t).putInt("Visited",1); row(t).putInt("Held",3); });
        corrupt(t->t.getList("Expeditions",Tag.TAG_COMPOUND).add(row(t).copy()));
        System.out.println("FRONTIER T2 OFFLINE PASS assertions="+assertions);
    }
}
