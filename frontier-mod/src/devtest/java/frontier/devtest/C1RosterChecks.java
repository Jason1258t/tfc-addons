package frontier.devtest;

import frontier.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import static frontier.SettlementRoster.Phase.*;

/** Migration and admission are deliberately tested separately. */
final class C1RosterChecks {
    private static final UUID OWNER = new UUID(42,1);
    private static final long CORE = pos(0,0);
    private static long pos(int x,int z) { return new BlockPos(x,70,z).asLong(); }
    private static UUID npc(int i) { return new UUID(43,i); }
    private static void check(boolean ok) { if(!ok)throw new AssertionError("C1 roster invariant"); }
    private static void reject(Runnable op) {
        try { op.run(); throw new AssertionError("missing rejection"); }
        catch(IllegalArgumentException|IllegalStateException expected) {}
    }
    private static CompoundTag save(SettlementRoster r) { return r.save(new CompoundTag(),null); }
    private static CompoundTag town(CompoundTag root) { return root.getList("Towns",10).getCompound(0); }
    private static void invalid(CompoundTag tag) {
        var before=tag.copy();
        var r=SettlementRoster.load(tag,null);
        r.setDirty();
        check(r.quarantined()&&!r.isDirty()&&save(r).equals(before)&&tag.equals(before));
        reject(()->r.ensure(CORE,OWNER));
    }
    private static void hire(SettlementRoster r,int i) {
        var t=r.town(CORE);
        r.addHome(t,pos(i,1));
        var v=r.addVacancy(t,"artisan",pos(i,1),pos(i,2),"minecraft:barrel",4096);
        r.reserve(t,v.id(),npc(i),4096,1);
        r.transition(t,npc(i),PENDING,INVITED);
        r.transition(t,npc(i),INVITED,HIRED);
    }
    private static SettlementRoster reload(SettlementRoster r,int count) {
        var source=save(r);
        var copy=SettlementRoster.load(source,null);
        check(!copy.quarantined()&&source.equals(save(copy)));
        var t=copy.town(r.town(CORE).id());
        check(t==copy.town(CORE)&&t.residents().size()==count);
        for(var v:t.vacancies()) {
            var a=copy.inhabitant(t,v.id());
            check(!t.freeHome(v.bed())&&copy.townOf(a.npc())==t&&t.resident(a.npc()).equals(a));
            reject(()->copy.removeHome(t,v.bed()));
            reject(()->copy.addHome(t,v.work()));
            reject(()->copy.reserve(t,v.id(),npc(999),4096,0));
        }
        check(source.equals(save(copy)));
        return copy;
    }
    static void run() {
        var a=new SettlementRoster();
        a.treasury(a.ensure(CORE,OWNER),pos(0,3));
        for(int i=1;i<=16;i++)hire(a,i);
        var v0=save(a);
        v0.remove("Schema");town(v0).remove("TownId");
        var migrated=SettlementRoster.load(v0,null);
        check(!migrated.quarantined()&&migrated.town(CORE).id().equals(SettlementRoster.load(v0,null).town(CORE).id()));
        hire(migrated,17);
        var r=reload(migrated,17);
        for(int i=18;i<=30;i++)hire(r,i);
        var full=reload(reload(r,30),30);
        var t=full.town(CORE);
        var first=t.resident(npc(1)).vacancy();
        reject(()->full.move(t,first,pos(2,1)));
        full.addHome(t,pos(31,1));
        full.move(t,first,pos(31,1));
        check(t.freeHome(pos(1,1))&&!t.freeHome(pos(31,1)));
        var moved=reload(full,30).town(CORE);
        check(moved.freeHome(pos(1,1))&&!moved.freeHome(pos(31,1)));
        full.move(t,first,pos(1,1));
        full.transition(t,npc(1),HIRED,RETIRING);
        full.release(t,npc(1));
        check(!full.knownNpc(npc(1))&&full.inhabitant(t,first)==null&&!t.freeHome(pos(1,1)));
        var released=SettlementRoster.load(save(full),null);
        check(!released.quarantined()&&!released.knownNpc(npc(1))&&released.inhabitant(released.town(CORE),first)==null
                &&!released.town(CORE).freeHome(pos(1,1)));
        full.closeVacancy(t,first);
        check(t.freeHome(pos(1,1)));
        hire(full,1);
        hire(full,31);
        hire(full,32);
        var max=reload(full,32);
        var valid=save(max);
        reject(()->max.addHome(max.town(CORE),pos(33,1)));
        check(valid.equals(save(max)));

        // A larger persisted population remains readable. No additional slots are granted.
        var large=valid.copy();
        var row=town(large);
        var vs=row.getList("Vacancies",10);
        var rs=row.getList("Residents",10);
        var homes=Arrays.copyOf(row.getLongArray("Homes"),64);
        for(int i=33;i<=64;i++) {
            homes[i-1]=pos(i,1);
            var v=vs.getCompound(0).copy();
            v.putUUID("Id",new UUID(44,i));v.putLong("Bed",pos(i,1));v.putLong("Work",pos(i,2));vs.add(v);
            var person=rs.getCompound(0).copy();
            person.putUUID("Npc",npc(i));person.putUUID("Vacancy",v.getUUID("Id"));rs.add(person);
        }
        row.putLongArray("Homes",homes);
        var largeRoster=SettlementRoster.load(large,null);
        check(!largeRoster.quarantined()&&save(largeRoster).equals(large));
        reload(largeRoster,64);
        reject(()->largeRoster.addHome(largeRoster.town(CORE),pos(-1,1)));
        row.putLongArray("Homes",Arrays.copyOf(homes,65));invalid(large);

        var bad=valid.copy();bad.putInt("Schema",2);invalid(bad);
        bad=valid.copy();bad.remove("Schema");invalid(bad);
        bad=valid.copy();town(bad).remove("TownId");invalid(bad);
        bad=valid.copy();town(bad).remove("Residents");invalid(bad);
        bad=valid.copy();town(bad).putString("Homes","bad");invalid(bad);
        bad=valid.copy();town(bad).getList("Residents",10).getCompound(0).remove("MissingSince");invalid(bad);
        bad=valid.copy();var duplicate=town(bad).getLongArray("Homes");duplicate[1]=duplicate[0];invalid(bad);
        for(String key:List.of("Id","Bed","Work","Npc","Vacancy")) {
            bad=valid.copy();
            var list=town(bad).getList(key.equals("Npc")||key.equals("Vacancy")?"Residents":"Vacancies",10);
            list.getCompound(1).put(key,list.getCompound(0).get(key));
            invalid(bad);
        }
        var extra=max.ensure(pos(-1,0),OWNER);
        max.treasury(extra,pos(-2,0));
        max.addHome(extra,pos(-3,0));
        var v=max.addVacancy(extra,"artisan",pos(-3,0),pos(-4,0),"minecraft:barrel",64);
        reject(()->max.reserve(extra,v.id(),npc(1),64,0));
        bad=save(max);bad.getList("Towns",10).getCompound(1).putUUID("TownId",max.town(CORE).id());invalid(bad);
        bad=save(max);bad.getList("Towns",10).getCompound(1).getList("Vacancies",10).getCompound(0)
            .putUUID("Id",max.town(CORE).residents().getFirst().vacancy());invalid(bad);
        invalid(new CompoundTag());
        System.out.println("C1 ROSTER PASS v0=16 -> 17 -> 30 x2, admission=32, read=64, rejected=65, duplicate and index checks");
        ledger();
        history();
    }

    private static void history() {
        var wages=new SettlementPayroll();
        var r=new SettlementRoster();
        var t=r.ensure(CORE,OWNER);
        r.treasury(t,pos(0,3));
        for(int i=101;i<=132;i++) {
            wages.open(CORE,npc(i),5);
            wages.settle(CORE,npc(i),6,64,2,null);
            wages.reason(CORE,npc(i),SettlementPayroll.Reason.DISMISSED);
            wages.release(CORE,Set.of());
        }
        for(int i=1;i<=30;i++) {
            hire(r,i);
            wages.open(CORE,npc(i),6);
            wages.settle(CORE,npc(i),7,64,2,i%2==0?64L:null);
        }
        wages.hold(CORE);
        var original=wages.save(new CompoundTag(),null);
        for(int round=0;round<2;round++) {
            r=reload(r,30);
            var snapshot=wages.writeSnapshot(wages.snapshot(CORE,OWNER));
            wages=SettlementPayroll.load(wages.save(new CompoundTag(),null),null);
            wages.merge(SettlementPayroll.readSnapshot(snapshot));
            check(wages.held(CORE)&&wages.accounts(CORE).size()==62&&wages.writtenOff(CORE)==2048
                    &&wages.paidTotal(CORE)==960&&wages.account(npc(101)).reason()==SettlementPayroll.Reason.DISMISSED
                    &&wages.save(new CompoundTag(),null).equals(original));
        }
        System.out.println("C1 HISTORY PASS 30 residents + 32 closed, owed=960 writtenOff=2048 HELD preserved x2");
    }

    private static void ledger() {
        var book=new SettlementPayroll();
        var data=new ResidentRoutineData();
        var phase=ResidentRoutinePolicy.get().phase(100);
        Set<UUID> active=new HashSet<>();
        for(int i=1;i<=64;i++) {
            active.add(npc(i));
            book.open(CORE,npc(i),0);
            book.settle(CORE,npc(i),1,64,2,i%3==0?null:64L);
            data.observe(new ResidentRoutineData.Observation(npc(i),CORE,OWNER,phase,ResidentRoutinePolicy.State.NO_PLAYER,
                    ResidentRoutinePolicy.Food.UNKNOWN,null,new ResidentRoutinePolicy.Retry(phase,0,0),10));
        }
        reject(()->book.open(CORE,npc(65),0));
        var receipt=book.writeSnapshot(book.snapshot(CORE,OWNER));
        var tooMany=receipt.copy();
        var more=tooMany.getList("Accounts",10);
        var extra=more.getCompound(2).copy();extra.putUUID("Npc",npc(65));more.add(extra);
        reject(()->SettlementPayroll.readSnapshot(tooMany));
        var later=receipt.copy();later.putInt("Schema",2);
        reject(()->SettlementPayroll.readSnapshot(later));
        var missing=receipt.copy();missing.putLong("Paid",0);
        reject(()->SettlementPayroll.readSnapshot(missing));
        var before=book.save(new CompoundTag(),null);
        for(int i=0;i<2;i++) {
            var copy=SettlementPayroll.load(before,null);
            copy.merge(SettlementPayroll.readSnapshot(receipt));
            for(UUID id:active)check(copy.settle(CORE,id,1,64,2,64L)==SettlementPayroll.Outcome.SKIPPED);
            check(!copy.held(CORE)&&copy.save(new CompoundTag(),null).equals(before));
        }
        var bad=before.copy();bad.putInt("Schema",9);
        var blocked=SettlementPayroll.load(bad,null);
        check(blocked.quarantined()&&!blocked.isDirty()&&blocked.save(new CompoundTag(),null).equals(bad));
        var saved=data.save(new CompoundTag(),null);
        var reread=ResidentRoutineData.load(saved,null);
        check(!reread.quarantined()&&reread.observedIds().equals(active)&&reread.save(new CompoundTag(),null).equals(saved));
        saved.getList("Observed",10).getCompound(0).remove("Requests");
        var locked=ResidentRoutineData.load(saved,null);
        check(locked.quarantined()&&!locked.isDirty()&&locked.save(new CompoundTag(),null).equals(saved));
        System.out.println("C1 PAYROLL PASS 64 accounts, 64 observations, 21 debts, replay x2 SKIPPED");
    }
}
