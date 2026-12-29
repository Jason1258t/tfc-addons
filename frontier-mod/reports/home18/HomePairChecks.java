package frontier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import static frontier.SettlementRoster.Phase.*;

/** Two accepted projects, interrupted work and changes of employee. No block, entity or coin simulation. */
public final class HomePairChecks {
    private static final String DIM="minecraft:overworld";
    private static final BlockPos CORE=new BlockPos(1,70,1);
    private static final long BED=CORE.south(2).asLong(), WORK=CORE.east(3).asLong(), NEXT=CORE.east(5).asLong();
    private static final UUID OWNER=new UUID(19,1), FIRST=new UUID(19,2), SECOND=new UUID(19,3), THIRD=new UUID(19,4);
    private final Path file;
    private SettlementJournal journal;
    private Territory land;

    private HomePairChecks(Path file) {
        this.file=file;
        journal=new SettlementJournal(file,DIM,new SettlementRoster(),new SettlementPayroll());
        var town=journal.roster.ensure(CORE.asLong(),OWNER);
        journal.roster.treasury(town,CORE.east().asLong());
        journal.roster.addHome(town,BED);
        land=new Territory(null);
        land.found(town.id(),new BlockPos(0,70,0),new BlockPos(32,70,32));
    }

    private SettlementRoster.Town town() { return journal.roster.town(CORE.asLong()); }

    private static void check(boolean value,String what) {
        if (!value) throw new AssertionError("HOME18 "+what);
    }

    private static CompoundTag image(SettlementData data) { return data.save(new CompoundTag(),null); }

    private void denied(Runnable action) {
        var roster=image(journal.roster);
        var pay=image(journal.book);
        var orders=image(land);
        try {
            action.run();
            throw new AssertionError("HOME18 missing refusal");
        } catch (IllegalStateException|IllegalArgumentException expected) {
            check(roster.equals(image(journal.roster)) && pay.equals(image(journal.book))
                    && orders.equals(image(land)),"refusal changed data");
        }
    }

    private void reload() {
        var roster=image(journal.roster);
        var pay=image(journal.book);
        var orders=image(land);
        journal=new SettlementJournal(file,DIM,SettlementRoster.load(roster.copy(),null),SettlementPayroll.load(pay.copy(),null));
        land=Territory.load(null,orders.copy());
        check(!journal.roster.quarantined() && !journal.book.quarantined() && !land.quarantined()
                && journal.consistent(town()),"inconsistent journal");
        check(roster.equals(image(journal.roster)) && pay.equals(image(journal.book)) && orders.equals(image(land)),
                "NBT round trip");
    }

    private UUID open(long chest,long balance) {
        return journal.roster.addVacancy(town(),"builder",BED,chest,"minecraft:chest",balance).id();
    }

    private void invite(UUID job,UUID npc) {
        journal.roster.reserve(town(),job,npc,128,100);
        journal.roster.transition(town(),npc,PENDING,INVITED);
    }

    private void hire(UUID npc) { hire(npc,1); }

    private void hire(UUID npc,long day) {
        journal.atomic(()->{
            journal.book.open(town().core(),npc,day);
            journal.roster.transition(town(),npc,INVITED,HIRED);
        });
    }

    private HomeBuild.Order order(UUID id,UUID job) {
        int count=land.home(id).bill().values().stream().mapToInt(Integer::intValue).sum();
        return new HomeBuild.Order(town().id(),OWNER,CORE,BlockPos.of(WORK),new WarehouseVisit.Call(id,FIRST,job,4),
                new HomeSupply(List.of()),count);
    }

    private void finish(UUID id) {
        var o=land.homeOrder(id);
        o.done=o.total;
        land.acceptHome(id,OWNER);
    }

    private void move(UUID job,HomePlan plan) {
        journal.atomic(()->{
            journal.roster.addHome(town(),plan.head().asLong());
            journal.roster.move(town(),job,plan.head().asLong());
        });
    }

    private void households() {
        var roster=journal.roster;
        var t=town();
        var cottage=new HomePlan(new BlockPos(6,70,15),Direction.NORTH,"oak",true,12);
        var other=new HomePlan(new BlockPos(19,70,15),Direction.NORTH,"birch");
        long old=cottage.head().asLong(),next=other.head().asLong();
        roster.addHome(t,old);
        roster.addHome(t,next);
        var approved=roster.approveFarm(t,FIRST,old,WORK,"minecraft:chest",10);
        denied(()->roster.relocateSettler(t,approved,next,()->true));
        denied(()->HomeRelease.vacant(t,cottage));
        var arriving=roster.advance(t,approved,SettlementResidency.Stage.ARRIVING,11);
        denied(()->roster.relocateSettler(t,arriving,next,()->true));
        var farmer=roster.advance(t,arriving,SettlementResidency.Stage.SETTLED,12);
        denied(()->HomeRelease.vacant(t,cottage));
        denied(()->roster.relocateSettler(t,farmer,next,()->false));
        var contract=new SettlementResidency.Contract(SECOND,OWNER,CORE.west().asLong());
        var keeper=new SettlementResidency.Person(SECOND,BED,NEXT,"minecraft:chest",15,PrivatePayroll.ROLE,
                SettlementResidency.Form.PRIVATE,SettlementResidency.Stage.SETTLED,contract);
        var start=roster.signPrivate(t,keeper);
        denied(()->roster.relocateSettler(t,keeper,next,()->true));
        var active=roster.updatePrivate(t,start,start.transition(PrivatePayroll.State.ACTIVE));
        int price=RestaurantCounter.PRICE;
        var lunch=new LunchLedger(List.of(new LunchLedger.Receipt(new UUID(21,3),new UUID(21,4),9,price)),
                LunchLedger.Phase.DONE,new CompoundTag());
        var paid=roster.updatePrivate(t,active,new PrivatePayroll.Account(keeper,active.state(),
                30+(price+1)*PrivatePayroll.PERIOD,15,price+1,0,lunch));
        denied(()->roster.relocateSettler(t,farmer,BED,()->{throw new AssertionError("occupied");}));
        roster.relocateSettler(t,farmer,next,()->true);
        check(HomeRelease.vacant(t,cottage) && !t.freeHome(next),"old house still held");
        denied(()->HomeRelease.vacant(t,other));
        denied(()->roster.relocateSettler(t,farmer,old,()->true));
        denied(()->roster.relocateSettler(t,keeper,old,()->false));
        roster.relocateSettler(t,keeper,old,()->true);
        denied(()->HomeRelease.vacant(t,cottage));
        reload();
        var f=town().independent(FIRST);
        var k=town().residence(SECOND);
        var after=town().privateAccounts.get(SECOND);
        check(FIRST.equals(f.lotOwner()) && f.bed()==next && f.work()==WORK && f.since()==12
                && k.bed()==old && k.work()==NEXT && k.contract().equals(contract) && k.since()==15
                && town().freeHome(BED) && !town().freeHome(old) && !town().freeHome(next)
                && after.equals(new PrivatePayroll.Account(k,paid.state(),paid.last(),15,paid.paid(),0,lunch))
                && after.balance()==1 && journal.roster.claimed(contract.privateChest())
                && !journal.book.used(FIRST) && !journal.book.used(SECOND),"households after restart");
        System.out.println("PASS relocation refusal, reservation, farm title, private contract, wage, lunch and NBT");
    }

    private void release() {
        var ledger=new CourierJob(null);
        var job=open(WORK,64);
        invite(job,FIRST);
        hire(FIRST);
        journal.book.advance(town().core(),FIRST,1,64);
        var contract=town().residence(FIRST).contract();
        var pay=journal.book.snapshot(town().core(),OWNER);
        var plan=new HomePlan(new BlockPos(6,70,15),Direction.NORTH,"oak",true,12);
        var id=land.reserveHome(town().id(),OWNER,plan);
        var first=order(id,job);
        land.homeOrder(id,first);
        first.done=2;
        denied(()->land.releaseHome(first,OWNER,journal.roster,town(),ledger));
        first.installing=true;
        denied(()->land.releaseHome(first,OWNER,journal.roster,town(),ledger));
        first.installing=false;
        land.replaceHomeOrder(first,HomeAssignment.pause(first,true));
        reload();
        var paused=land.homeOrder(id);
        denied(()->land.releaseHome(first,OWNER,journal.roster,town(),ledger));
        denied(()->land.releaseHome(paused,SECOND,journal.roster,town(),ledger));
        land.releaseHome(paused,OWNER,journal.roster,town(),ledger);
        reload();
        check(land.homeOrder(id)==null && land.home(id)==null && plan.layout().stream().allMatch(c->land.at(c.pos())==null),
                "unfinished plot and road");
        var other=land.reserveHome(town().id(),OWNER,plan);
        land.homeOrder(other,order(other,job));
        finish(other);
        move(job,plan);
        reload();
        denied(()->land.releaseHome(paused,OWNER,journal.roster,town(),ledger));
        denied(()->land.releaseHome(land.homeOrder(other),OWNER,journal.roster,town(),ledger));
        journal.roster.move(town(),job,BED);
        var vacancy=journal.roster.addVacancy(town(),"artisan",plan.head().asLong(),NEXT,"minecraft:chest",128);
        denied(()->land.releaseHome(land.homeOrder(other),OWNER,journal.roster,town(),ledger));
        journal.roster.closeVacancy(town(),vacancy.id());
        reload();
        var complete=land.homeOrder(other);
        land.releaseHome(complete,OWNER,journal.roster,town(),ledger);
        reload();
        denied(()->land.releaseHome(complete,OWNER,journal.roster,town(),ledger));
        check(!town().homes().contains(plan.head().asLong()) && !journal.roster.claimed(plan.head().asLong())
                && town().municipal(FIRST,job) && town().residence(FIRST).contract().equals(contract)
                && town().residence(FIRST).bed()==BED && town().vacancy(job).work()==WORK
                && pay.equals(journal.book.snapshot(town().core(),OWNER))
                && plan.layout().stream().allMatch(c->land.at(c.pos())==null),"release changed payroll, worker or land");
        System.out.println("PASS home decree: paused 2, empty completed, road 12, tenant/reservation/foreign/stale denied, contract and pay retained");
    }

    private void runPair() {
        var first=open(WORK,64);
        invite(first,FIRST);
        hire(FIRST);
        journal.book.advance(town().core(),FIRST,1,64);
        var a=new HomePlan(new BlockPos(6,70,10),Direction.NORTH,"oak");
        var b=new HomePlan(new BlockPos(19,70,10),Direction.EAST,"birch",true);
        var one=land.reserveHome(town().id(),OWNER,a);
        var two=land.reserveHome(town().id(),OWNER,b);
        land.homeOrder(one,order(one,first));
        denied(()->land.homeOrder(two,order(two,first)));
        finish(one);
        move(first,a);
        reload();
        check(town().freeHome(BED) && FIRST.equals(HomeResidence.occupant(town(),a.head())),"first move");
        land.homeOrder(two,order(two,first));
        land.homeOrder(two).done=3;
        denied(()->open(NEXT,127));
        var second=open(NEXT,128);
        denied(()->journal.roster.reserve(town(),second,FIRST,128,101));
        invite(second,SECOND);
        reload();
        check(!town().freeHome(BED) && HomeResidence.candidates(town()).size()==1,"pending invitation");
        denied(()->invite(second,THIRD));
        hire(SECOND);
        denied(()->journal.book.open(town().core(),SECOND,1));
        journal.book.advance(town().core(),SECOND,1,64);
        var firstContract=town().residence(FIRST).contract();
        var secondContract=town().residence(SECOND).contract();
        var payroll=journal.book.snapshot(town().core(),OWNER);
        check(land.homeOrder(one).complete() && land.homeOrder(two).done()==3,"parallel receipts");
        finish(two);
        reload();
        check(a.equals(HomeResidence.homeAtStart(land,two,a.room()))
                && b.equals(HomeResidence.homeAtStart(land,one,b.door()))
                && HomeResidence.homeAtStart(land,two,a.entry())==null
                && HomeResidence.homeAtStart(land,two,a.corner())==null
                && HomeResidence.homeAtStart(land,two,b.room())==null,"outgoing doorway scope");
        denied(()->move(second,a));
        move(first,b);
        reload();
        check(town().freeHome(a.head().asLong()) && FIRST.equals(HomeResidence.occupant(town(),b.head())),"second move");
        move(second,a);
        denied(()->move(first,a));
        reload();
        check(town().freeHome(BED) && SECOND.equals(HomeResidence.occupant(town(),a.head()))
                && FIRST.equals(HomeResidence.occupant(town(),b.head())) && town().municipal(FIRST,first)
                && town().municipal(SECOND,second) && town().residence(FIRST).contract().equals(firstContract)
                && town().residence(SECOND).contract().equals(secondContract)
                && town().vacancy(first).work()==WORK && town().vacancy(second).work()==NEXT
                && payroll.equals(journal.book.snapshot(town().core(),OWNER)),"moves preserve identity and money");
        for (var id:List.of(one,two)) {
            var o=land.homeOrder(id);
            check(o.complete() && o.worker().equals(FIRST) && o.call.job().equals(first) && o.id().equals(id)
                    && o.chest.asLong()==WORK,"construction identity changed with tenant");
        }

        // A dismissed occupant leaves the bed with the vacancy. A fresh applicant must have a fresh account.
        journal.atomic(()->{
            journal.roster.transition(town(),SECOND,HIRED,RETIRING);
            journal.book.reason(town().core(),SECOND,SettlementPayroll.Reason.DISMISSED);
            journal.book.releaseOne(town().core(),SECOND);
            journal.roster.release(town(),SECOND);
        });
        reload();
        check(!town().freeHome(a.head().asLong()) && HomeResidence.occupant(town(),a.head())==null,"open vacancy lost bed");
        denied(()->invite(second,SECOND));
        invite(second,THIRD);
        hire(THIRD);
        reload();
        check(THIRD.equals(HomeResidence.occupant(town(),a.head())) && town().municipal(THIRD,second)
                && !town().residence(THIRD).contract().equals(secondContract)
                && journal.book.account(SECOND).status()==SettlementPayroll.Status.CLOSED
                && journal.book.account(SECOND).paidTotal()==64 && journal.book.account(THIRD).paidTotal()==0
                && journal.book.paidTotal(town().core())==128,"new hire inherited another worker's pay");
        System.out.println("FRONTIER HOME18 pair pass orders=2 occupied=2 paid=128 retired=1 new=0");
    }

    private void noSuccessor(HomeBuild.Order order,long day,String reason) {
        check(HomeAssignment.successor(town(),journal.book,order,day)==null,"automatic change despite "+reason);
    }

    /** Exercise the real NBT of both the order and the chest stamp, without simulating a chest entity. */
    private HomeBuild.Order replace(HomeBuild.Order old,HomeBuild.Order next) {
        var before=old.save();
        var roster=image(journal.roster);
        var payroll=image(journal.book);
        check(old!=next && old.call.route()!=next.call.route() && old.revision+1==next.revision
                && old.id().equals(next.id()) && old.origin.save().equals(next.origin.save())
                && old.owner.equals(next.owner) && old.town.equals(next.town) && old.core.equals(next.core)
                && old.chest.equals(next.chest) && old.supply.equals(next.supply) && old.shipped==next.shipped
                && old.done==next.done && old.total==next.total,"lost signature, cargo, route reset or progress");
        land.replaceHomeOrder(old,next);
        denied(()->land.replaceHomeOrder(old,next));
        reload();
        var current=land.homeOrder(old.id());
        check(before.equals(old.save()) && next.save().equals(current.save()) && !before.equals(current.save())
                && roster.equals(image(journal.roster)) && payroll.equals(image(journal.book)),
                "change mutated old receipt, contracts or money");
        return current;
    }

    private static HomeSupply shipment() {
        return new HomeSupply(List.of(new HomeSupply.Trip(new UUID(19,61),new UUID(19,62),CORE.offset(9,0,9),
                new UUID(19,63),2,"minecraft:glass",4,6)));
    }

    private void locked(HomeBuild.Order locked,UUID worker,UUID job,long day,String what) {
        noSuccessor(locked,day,what);
        denied(()->HomeAssignment.reassign(locked,worker,job,80));
        denied(()->HomeAssignment.pause(locked,true));
    }

    private void screenSuccessor(HomeBuild.Order held,long day) {
        noSuccessor(held,day+1,"stale wage");
        journal.roster.missing(town(),SECOND,100);
        noSuccessor(held,day,"missing employee");
        journal.roster.missing(town(),SECOND,-1);
        var core=town().core();
        var isolated=new SettlementPayroll();
        isolated.open(core,SECOND,day);
        isolated.advance(core,SECOND,day,64);
        check(HomeAssignment.successor(town(),isolated,held,day)==null,"unknown former account");
        isolated.open(core,FIRST,1);
        check(HomeAssignment.successor(town(),isolated,held,day)==null,"open former account");
        isolated.releaseOne(core,FIRST);
        check(HomeAssignment.successor(town(),isolated,held,day)!=null,"closed former account");
        isolated.hold(core);
        check(HomeAssignment.successor(town(),isolated,held,day)==null,"frozen payroll");
        var wrong=held.save();
        wrong.putUUID("Owner",THIRD);
        noSuccessor(HomeBuild.Order.load(wrong),day,"different owner");
        wrong=held.save();
        wrong.putUUID("Job",THIRD);
        noSuccessor(HomeBuild.Order.load(wrong),day,"different vacancy");
        wrong=held.save();
        wrong.putLong("Core",NEXT);
        noSuccessor(HomeBuild.Order.load(wrong),day,"different anchor");
        var job=held.call.job();
        var cargo=new HomeBuild.Order(held.town,OWNER,CORE,held.chest,held.call,shipment(),held.total);
        locked(HomeBuild.Order.load(cargo.save()),SECOND,job,day,"pending shipment");
        var installing=HomeBuild.Order.load(held.save());
        installing.installing=true;
        locked(installing,SECOND,job,day,"installation");
        var finished=HomeBuild.Order.load(held.save());
        finished.done=finished.total;
        finished.complete=true;
        locked(finished,SECOND,job,day,"completion");
        noSuccessor(HomeAssignment.pause(held,true),day,"manual pause");
    }

    /** A hire alone never grants access to the previous employee's signed work. */
    private void interrupted(boolean unpaid) {
        var job=open(WORK,64);
        invite(job,FIRST);
        hire(FIRST);
        journal.book.advance(town().core(),FIRST,1,64);
        var plan=new HomePlan(new BlockPos(6,70,10),Direction.NORTH,"oak",false,6);
        var id=land.reserveHome(town().id(),OWNER,plan);
        var original=order(id,job);
        land.homeOrder(id,original);
        original.done=56;
        var signed=original.save();
        check(!signed.contains("Revision") && !signed.contains("Origin") && !signed.contains("Paused"),"legacy stamp");
        noSuccessor(original,1,"original worker present");
        int max=SettlementRoles.get().maxUnpaidDays;
        if (unpaid) {
            check(journal.book.settle(town().core(),FIRST,2,64,max,0L)==SettlementPayroll.Outcome.PAID,"advance credit");
            for (int n=1;n<=max;n++) {
                var out=journal.book.settle(town().core(),FIRST,2+n,64,max,null);
                check(out==(n==max?SettlementPayroll.Outcome.LEAVE:SettlementPayroll.Outcome.UNPAID),"wage grace");
            }
        }
        journal.atomic(()->{
            if (!unpaid) journal.book.reason(town().core(),FIRST,SettlementPayroll.Reason.NO_HOME);
            journal.roster.transition(town(),FIRST,HIRED,RETIRING);
            journal.book.releaseOne(town().core(),FIRST);
            journal.roster.release(town(),FIRST);
        });
        reload();
        check(!town().freeHome(BED) && town().resident(FIRST)==null,"vacancy after loss");
        long day=unpaid?3L+max:2L;
        noSuccessor(land.homeOrder(id),day,"empty vacancy");
        invite(job,SECOND);
        noSuccessor(land.homeOrder(id),day,"invitation only");
        hire(SECOND,day);
        noSuccessor(land.homeOrder(id),day,"unpaid hire");
        journal.book.advance(town().core(),SECOND,day,64);
        reload();
        var pay=journal.book.account(FIRST);
        var held=land.homeOrder(id);
        check(pay.status()==SettlementPayroll.Status.CLOSED && pay.paidTotal()==64
                && pay.reason()==(unpaid?SettlementPayroll.Reason.LEFT_UNPAID:SettlementPayroll.Reason.NO_HOME)
                && journal.book.writtenOff(town().core())==(unpaid?max*64L:0L)
                && journal.book.paidTotal(town().core())==128 && WarehouseVisit.paid(journal.book.account(SECOND),town().core(),day)
                && town().municipal(SECOND,job) && !town().municipal(held.worker(),job)
                && signed.equals(held.save()) && held.done==56 && held.total==115,"silent takeover or lost debit");
        var other=land.reserveHome(town().id(),OWNER,new HomePlan(new BlockPos(20,70,10),Direction.NORTH,"oak"));
        denied(()->land.homeOrder(other,new HomeBuild.Order(town().id(),OWNER,CORE,BlockPos.of(WORK),
                new WarehouseVisit.Call(other,SECOND,job,12),new HomeSupply(List.of()),106)));
        screenSuccessor(held,day);
        // Exhaust the detailed history to exercise the durable archive of former contracts.
        if (unpaid) {
            journal.atomic(()->{
                for (int i=0;i<SettlementPayroll.MAX_CLOSED_PER_TOWN;i++) {
                    var npc=new UUID(19,100+i);
                    journal.book.open(town().core(),npc,day);
                    journal.book.releaseOne(town().core(),npc);
                }
            });
            reload();
            check(journal.book.account(FIRST)==null && journal.book.closed(town().core(),FIRST)
                    && !journal.book.closed(NEXT,FIRST),"archived worker core");
        }
        var active=land.homeOrder(id);
        var replacement=HomeAssignment.successor(town(),journal.book,active,day);
        check(replacement!=null && replacement.npc().equals(SECOND) && replacement.vacancy().equals(job)
                && signed.equals(active.save()),"incorrect or mutating successor selection");
        var next=replace(active,HomeAssignment.reassign(active,replacement.npc(),replacement.vacancy(),70));
        check(next.revision==1 && !next.paused && next.worker().equals(SECOND) && next.call.job().equals(job)
                && next.call.start()==70 && next.origin.save().equals(original.call.save())
                && next.done==56 && next.total==115 && journal.book.paidTotal(town().core())==128,"automatic change");
        noSuccessor(next,day,"successor already appointed");
        System.out.println("PASS interrupted "+pay.reason()+" 56/115 same vacancy, paid successor, archived="+unpaid);
    }

    /** The new worker's vacancy has its own workplace. All stock and the first signature stay at WORK. */
    private void manualChange() {
        var first=open(WORK,64);
        invite(first,FIRST);
        hire(FIRST);
        journal.book.advance(town().core(),FIRST,1,64);
        var bed=CORE.south(4).asLong();
        journal.roster.addHome(town(),bed);
        var second=journal.roster.addVacancy(town(),"builder",bed,NEXT,"minecraft:chest",128).id();
        invite(second,SECOND);
        hire(SECOND);
        journal.book.advance(town().core(),SECOND,1,64);

        var id=land.reserveHome(town().id(),OWNER,new HomePlan(new BlockPos(6,70,10),Direction.NORTH,"oak",false,6));
        var order=new HomeBuild.Order(town().id(),OWNER,CORE,BlockPos.of(WORK),
                new WarehouseVisit.Call(id,FIRST,first,4),shipment(),115);
        land.homeOrder(id,order);
        reload();
        var cargo=land.homeOrder(id);
        locked(cargo,SECOND,second,1,"shipment after reload");
        cargo.shipped=1; // Seed a completed manifest. No courier or physical stock simulated here.
        cargo.done=56;
        var signed=cargo.save();
        denied(()->HomeAssignment.reassign(cargo,FIRST,first,8));
        denied(()->HomeAssignment.reassign(cargo,SECOND,second,3));
        denied(()->HomeAssignment.pause(cargo,false));
        var paused=replace(cargo,HomeAssignment.pause(cargo,true));
        check(paused.paused && paused.call.save().equals(order.call.save()) && signed.equals(cargo.save()),"pause");
        denied(()->HomeAssignment.pause(paused,true));
        var play=HomeAssignment.pause(paused,false);
        var resumed=replace(paused,play);
        check(!resumed.paused && resumed.call.save().equals(paused.call.save()),"resume");
        var stopped=replace(resumed,HomeAssignment.pause(resumed,true));
        var parallel=land.reserveHome(town().id(),OWNER,new HomePlan(new BlockPos(20,70,10),Direction.NORTH,"oak"));
        land.homeOrder(parallel,new HomeBuild.Order(town().id(),OWNER,CORE,BlockPos.of(NEXT),
                new WarehouseVisit.Call(parallel,SECOND,second,9),new HomeSupply(List.of()),106));
        reload();
        var stop=land.homeOrder(id);
        var transfer=HomeAssignment.reassign(stop,SECOND,second,10);
        check(stop.paused && stop.save().equals(stopped.save()),"pause lost after another order");
        denied(()->land.replaceHomeOrder(stop,transfer));
        denied(()->land.replaceHomeOrder(stop,HomeAssignment.reassign(stop,THIRD,second,10)));
        denied(()->land.replaceHomeOrder(stop,HomeAssignment.reassign(stop,SECOND,first,10)));
        finish(parallel);
        var wrong=transfer.save();
        wrong.putLong("Chest",NEXT);
        denied(()->land.replaceHomeOrder(stop,HomeBuild.Order.load(wrong)));
        var altered=HomeBuild.Order.load(transfer.save());
        altered.done++;
        denied(()->land.replaceHomeOrder(stop,altered));
        var forged=transfer.save();
        forged.getCompound("Origin").putUUID("Booking",THIRD);
        denied(()->HomeBuild.Order.load(forged));
        var damaged=image(land);
        for (var raw:damaged.getList("Parcels",Tag.TAG_COMPOUND)) {
            var parcel=(CompoundTag)raw;
            if (id.equals(parcel.getUUID("Id"))) parcel.getCompound("HomeOrder").remove("Origin");
        }
        var quarantined=Territory.load(null,damaged.copy());
        check(quarantined.quarantined() && damaged.equals(image(quarantined)),"lost damaged receipt");
        var handed=replace(stop,transfer);
        check(handed.revision==4 && !handed.paused && handed.call.job().equals(second) && handed.worker().equals(SECOND)
                && town().vacancy(second).work()==NEXT && handed.chest.asLong()==WORK,"manual transfer");
        noSuccessor(handed,1,"new employee still present");

        var other=land.reserveHome(town().id(),OWNER,new HomePlan(new BlockPos(20,70,24),Direction.NORTH,"oak"));
        for (var job:List.of(first,second)) {
            denied(()->land.homeOrder(other,new HomeBuild.Order(town().id(),OWNER,CORE,BlockPos.of(NEXT),
                    new WarehouseVisit.Call(other,THIRD,job,11),new HomeSupply(List.of()),106)));
        }
        journal.atomic(()->{
            journal.roster.transition(town(),SECOND,HIRED,RETIRING);
            journal.book.reason(town().core(),SECOND,SettlementPayroll.Reason.NO_HOME);
            journal.book.releaseOne(town().core(),SECOND);
            journal.roster.release(town(),SECOND);
        });
        invite(second,THIRD);
        hire(THIRD);
        journal.book.advance(town().core(),THIRD,1,64);
        reload();
        var current=land.homeOrder(id);
        var replacement=HomeAssignment.successor(town(),journal.book,current,1);
        check(replacement!=null && replacement.npc().equals(THIRD) && replacement.vacancy().equals(second),
                "auto change after manual change");
        var next=HomeAssignment.reassign(current,THIRD,second,20);
        denied(()->land.replaceHomeOrder(handed,next)); // stale handle after reload
        var assigned=replace(current,next);
        check(assigned.revision==5 && assigned.origin.save().equals(order.call.save()) && assigned.worker().equals(THIRD)
                && assigned.call.job().equals(second) && assigned.chest.asLong()==WORK && assigned.shipped==1
                && assigned.supply.order(id,0).equals(order.supply.order(id,0)) && assigned.done==56 && assigned.total==115
                && journal.book.paidTotal(town().core())==192,"lost original receipt after second change");
        assigned.done=assigned.total;
        var atEnd=replace(assigned,HomeAssignment.pause(assigned,true));
        denied(()->land.acceptHome(id,OWNER));
        replace(atEnd,HomeAssignment.pause(atEnd,false));
        land.acceptHome(id,OWNER);
        reload();
        locked(land.homeOrder(id),FIRST,first,1,"accepted house");
        land.homeOrder(other,order(other,first));
        denied(()->land.replaceHomeOrder(land.homeOrder(other),assigned));
        reload();
        check(land.homeOrder(other).worker().equals(FIRST) && land.homeOrder(id).complete(),"reuse original chest");
        System.out.println("PASS manual A -> B -> paid successor of B, retained first chest, shipment and 56/115");
    }

    public static void main(String[] args) {
        try {
            var dir=Files.createTempDirectory(Path.of("build"),"home-pair-");
            for (boolean unpaid:new boolean[]{false,true}) {
                var loss=dir.resolve("loss-"+unpaid+".dat");
                try { new HomePairChecks(loss).interrupted(unpaid); }
                finally { Files.deleteIfExists(loss); }
            }
            var manual=dir.resolve("manual.dat");
            try { new HomePairChecks(manual).manualChange(); }
            finally { Files.deleteIfExists(manual); }
            var households=dir.resolve("households.dat");
            try { new HomePairChecks(households).households(); }
            finally { Files.deleteIfExists(households); }
            var release=dir.resolve("decree.dat");
            try { new HomePairChecks(release).release(); }
            finally { Files.deleteIfExists(release); }
            var file=dir.resolve("settlement.dat");
            try { new HomePairChecks(file).runPair(); }
            finally { Files.deleteIfExists(file); Files.deleteIfExists(dir); }
        } catch (IOException failure) {
            throw new AssertionError("HOME18 temporary journal",failure);
        }
    }
}
