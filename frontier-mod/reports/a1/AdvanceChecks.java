package frontier;

import frontier.SettlementPayroll.Outcome;
import frontier.SettlementRoster.Phase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** No world or fake NPC. The interrupted-write checks run the actual journal and proof codec. */
public final class AdvanceChecks {
    private static final UUID WORKER=new UUID(12,1), OWNER=new UUID(12,2);
    private static final BlockPos SITE=new BlockPos(10,65,10);
    private static final long CORE=SITE.asLong();
    private static int assertions;

    private static void check(boolean ok,String message) {
        assertions++;
        if (!ok) throw new AssertionError(message);
    }

    private static void denied(Runnable call) {
        try {
            call.run();
            throw new AssertionError("unexpected approval");
        } catch (IllegalArgumentException | IllegalStateException expected) {
            assertions++;
        }
    }

    private static SettlementPayroll hired() {
        var b=new SettlementPayroll();
        b.open(CORE,WORKER,10);
        return b;
    }

    private static CompoundTag image(SettlementPayroll b) { return b.save(new CompoundTag(),null); }

    private static SettlementPayroll reload(SettlementPayroll b,int schema) {
        var tag=image(b);
        var copy=SettlementPayroll.load(tag.copy(),null);
        check(!copy.quarantined() && tag.getInt("Schema")==schema && tag.equals(image(copy)),"payroll round trip");
        var snapshot=b.snapshot(CORE,OWNER);
        check(snapshot.equals(SettlementPayroll.readSnapshot(b.writeSnapshot(snapshot))),"receipt round trip");
        return copy;
    }

    private static long balance(SettlementPayroll b) { return b.wallet(WORKER).view(b.account(WORKER),0).balance(); }

    private static void lunch(SettlementPayroll b) {
        var a=b.account(WORKER);
        var w=b.wallet(WORKER);
        var walking=w.lunches().begin(new UUID(12,3),new UUID(12,4),11,RestaurantCounter.PRICE,balance(b));
        b.updateLunch(a,w,0,walking);
        b.updateLunch(a,b.wallet(WORKER),0,walking.advance(LunchLedger.Phase.PAYING,new CompoundTag()));
    }

    private static void wages() {
        var old=reload(hired(),1);
        check(old.account(WORKER).canAdvance(10) && balance(old)==0,"implicit income");
        old.settle(CORE,WORKER,11,64,2,64L);
        lunch(old);
        var prior=reload(old,2);
        denied(()->prior.advance(CORE,WORKER,11,12));
        check(balance(prior)==64-RestaurantCounter.PRICE,"old wallet");

        var b=hired();
        var before=image(b);
        denied(()->b.advance(CORE,WORKER,9,12));
        denied(()->b.advance(CORE,WORKER,11,12));
        denied(()->b.advance(CORE+1,WORKER,10,12));
        denied(()->b.advance(CORE,OWNER,10,12));
        denied(()->b.advance(CORE,WORKER,10,0));
        denied(()->b.advance(CORE,WORKER,10,65));
        check(image(b).equals(before),"refusal mutated book");
        b.advance(CORE,WORKER,10,12);
        denied(()->b.advance(CORE,WORKER,10,12));
        var p=reload(b,3);
        check(balance(p)==12 && p.account(WORKER).advancePending() && p.account(WORKER).due(64)==52,"partial");
        lunch(p);
        var spent=reload(p,3);
        check(balance(spent)==12-RestaurantCounter.PRICE,"advance not spendable");
        denied(()->spent.advance(CORE,WORKER,10,1));
        denied(()->spent.settle(CORE,WORKER,11,64,2,64L));
        check(spent.settle(CORE,WORKER,10,64,2,52L)==Outcome.SKIPPED,"same day");
        check(spent.settle(CORE,WORKER,11,64,2,52L)==Outcome.PAID && spent.paidTotal(CORE)==64
                && balance(spent)==64-RestaurantCounter.PRICE && !spent.account(WORKER).advancePending(),"first wage");
        check(spent.settle(CORE,WORKER,11,64,2,52L)==Outcome.SKIPPED,"duplicate wage");
        check(spent.settle(CORE,WORKER,12,64,2,64L)==Outcome.PAID && spent.paidTotal(CORE)==128,"second wage");
        denied(()->spent.advance(CORE,WORKER,12,1));
        var corrupt=image(spent);
        corrupt.getList("Accounts",Tag.TAG_COMPOUND).getCompound(0).remove("AdvanceDay");
        check(SettlementPayroll.load(corrupt,null).quarantined(),"dropped deduction");
        corrupt=image(spent);
        corrupt.getList("Wallets",Tag.TAG_COMPOUND).clear();
        check(SettlementPayroll.load(corrupt,null).quarantined(),"dropped expenses");

        var full=hired();
        full.advance(CORE,WORKER,10,64);
        var proof=full.snapshot(CORE,OWNER);
        check(full.settle(CORE,WORKER,11,64,2,0L)==Outcome.PAID && full.paidTotal(CORE)==64
                && full.account(WORKER).lastPaidRev()==proof.rev() && full.compatible(CORE,proof),"full deduction");
        check(reload(full,3).account(WORKER).due(64)==64,"next wage after full deduction");

        var debt=hired();
        debt.advance(CORE,WORKER,10,12);
        check(debt.settle(CORE,WORKER,11,64,2,null)==Outcome.UNPAID && debt.account(WORKER).owed()==52
                && debt.account(WORKER).unpaidTotal()==52 && balance(debt)==12,"unpaid first remainder");
        var arrears=reload(debt,3);
        check(arrears.settle(CORE,WORKER,12,64,2,116L)==Outcome.PAID && balance(arrears)==128,"arrears");
        check(debt.settle(CORE,WORKER,12,64,2,null)==Outcome.LEAVE && debt.account(WORKER).owed()==116,"leave");
        debt.release(CORE,java.util.Set.of());
        check(debt.writtenOff(CORE)==116 && reload(debt,3).account(WORKER).advance()==12,"write-off");
        denied(()->debt.open(CORE,WORKER,12));
    }

    private static SettlementJournal restore(Path file) {
        var j=new SettlementJournal(file,"minecraft:overworld",new SettlementRoster(),new SettlementPayroll());
        check(!j.book.quarantined() && !j.roster.quarantined(),"journal restore");
        return j;
    }

    private static void journal(Path dir) throws IOException {
        var registry=new SettlementRoster();
        var town=registry.ensure(CORE,OWNER);
        long bed=SITE.east().asLong();
        registry.addHome(town,bed);
        registry.treasury(town,SITE.south().asLong());
        var job=registry.addVacancy(town,"artisan",bed,SITE.west().asLong(),"minecraft:chest",64);
        registry.reserve(town,job.id(),WORKER,64,1);
        registry.transition(town,WORKER,Phase.PENDING,Phase.INVITED);
        registry.transition(town,WORKER,Phase.INVITED,Phase.HIRED);
        Path file=dir.resolve("main"),pending=dir.resolve("pending"),missing=dir.resolve("missing");
        var j=new SettlementJournal(file,"minecraft:overworld",registry,hired());
        var evidence=j.evidence(town);
        check(j.consistent(town) && evidence.check(j,new CompoundTag(),false),"initial evidence");
        var order=new PayrollEvidence.Intent(WORKER,job.id(),10,2,12,new int[]{0,5,64,12},true);
        var witness=new CompoundTag[1];
        int[] cash={64};
        evidence.pay(j,order,()->{
            try {
                Files.copy(file,pending);
                Files.copy(file,missing);
            } catch (IOException e) { throw new UncheckedIOException(e); }
            cash[0]-=12;
        },tag->witness[0]=tag.copy());
        denied(()->evidence.pay(j,order,()->cash[0]-=12,tag->{}));
        check(cash[0]==52 && balance(j.book)==12 && witness[0].getCompound("Debit").getBoolean("Advance"),
                "duplicate cashier debit");

        var interrupted=restore(pending);
        var replay=interrupted.evidence(interrupted.roster.town(CORE));
        check(interrupted.book.held(CORE) && interrupted.book.paidTotal(CORE)==0 && replay.pending(),"missing pre-image");
        check(replay.check(interrupted,witness[0],false) && replay.check(interrupted,witness[0],false)
                && !interrupted.book.held(CORE) && balance(interrupted.book)==12 && cash[0]==52,"post twice");
        var lost=restore(missing);
        check(!lost.evidence(lost.roster.town(CORE)).check(lost,new CompoundTag(),false)
                && lost.book.frozen(CORE) && lost.book.paidTotal(CORE)==0,"unproven advance issued");
        var done=restore(file);
        var receipt=done.evidence(done.roster.town(CORE));
        check(receipt.check(done,witness[0],false) && balance(done.book)==12,"committed debit");
        var wage=new PayrollEvidence.Intent(WORKER,job.id(),11,3,52,new int[]{0,5,52,52});
        var old=witness[0];
        receipt.pay(done,wage,()->cash[0]-=52,tag->witness[0]=tag.copy());
        check(cash[0]==0 && balance(done.book)==64 && !witness[0].getCompound("Debit").contains("Advance"),
                "wrong remainder");
        var paid=restore(file);
        var verify=paid.evidence(paid.roster.town(CORE));
        check(verify.check(paid,witness[0],false) && !verify.check(paid,old,false)
                && paid.book.frozen(CORE) && paid.book.paidTotal(CORE)==64,"receipt rollback");
    }

    public static void main(String[] args) throws IOException {
        wages();
        var dir=Files.createTempDirectory(Path.of("build/a1"),"journal-");
        try {
            journal(dir);
        } finally {
            for (String name:java.util.List.of("main","pending","missing")) Files.deleteIfExists(dir.resolve(name));
            Files.deleteIfExists(dir);
        }
        System.out.println("FRONTIER A1 MODEL PASS assertions="+assertions);
    }
}
