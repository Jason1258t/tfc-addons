package frontier;

import java.util.*;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.slf4j.LoggerFactory;

/** One outstanding physical debit per town. The NPC UUID is unique to one hire. */
final class PayrollEvidence {
    private final SettlementRoster.Town town;
    private CompoundTag proof; // null before A/C1 import, empty for an observed absence
    private Intent pending;
    private String dispute="";
    // A rebind can precede the save of the OLD chunk. Keep its final proof until
    // observed from disk on the next boot. One proof per chunk in the core radius.
    private final Map<Long,CompoundTag> previous=new LinkedHashMap<>();
    private boolean wroteThisSession;
    private boolean restored;

    PayrollEvidence(SettlementRoster.Town town) { this.town=town; }

    /** Slots are tuples of index, denomination, before, removed. Never invert these edits on recovery. */
    record Intent(UUID contract,UUID vacancy,long period,long tick,long due,int[] slots,boolean advance) {
        Intent(UUID contract,UUID vacancy,long period,long tick,long due,int[] slots) {
            this(contract,vacancy,period,tick,due,slots,false);
        }
        Intent {
            slots=slots.clone();
            long total=0;
            int last=-1;
            if (slots.length%4!=0 || slots.length>27*4 || period<0 || tick<0 || due<=0)
                throw new IllegalArgumentException("invalid debit intent");
            for (int i=0;i<slots.length;i+=4) {
                int slot=slots[i],coin=slots[i+1],before=slots[i+2],take=slots[i+3];
                if (slot<=last || slot>=27 || coin<0 || coin>=PayrollPlan.VALUES.length
                        || take<=0 || take>before) throw new IllegalArgumentException("invalid debit slots");
                last=slot;
                total+=take*PayrollPlan.VALUES[coin];
            }
            if (total!=due) throw new IllegalArgumentException("debit value mismatch");
        }
        CompoundTag save() {
            var n=new CompoundTag();
            n.putUUID("Contract",contract);
            n.putUUID("Vacancy",vacancy);
            n.putLong("Period",period);
            n.putLong("Tick",tick);
            n.putLong("Due",due);
            n.putIntArray("Slots",slots);
            if (advance) n.putBoolean("Advance",true);
            return n;
        }
        static Intent load(CompoundTag n) {
            if (n.contains("Advance") && (!n.contains("Advance",Tag.TAG_BYTE) || n.getByte("Advance")!=1))
                throw new IllegalArgumentException("invalid advance intent");
            return new Intent(n.getUUID("Contract"),n.getUUID("Vacancy"),SettlementData.number(n,"Period"),
                    SettlementData.number(n,"Tick"),SettlementData.number(n,"Due"),n.getIntArray("Slots"),n.getBoolean("Advance"));
        }
    }

    private void validate(SettlementPayroll book,Intent intent) {
        var r=town.resident(intent.contract);
        var a=book.account(intent.contract);
        if (town.treasury()==null || r==null || !r.vacancy().equals(intent.vacancy)
                || r.phase()!=SettlementRoster.Phase.HIRED || a==null || a.core()!=town.core()
                || a.status()!=SettlementPayroll.Status.OPEN || a.reason()!=SettlementPayroll.Reason.NONE
                || (intent.advance ? !a.canAdvance(intent.period) || intent.due>SettlementRoles.get().dailyWageSpur
                        : a.settledDay()>=intent.period || intent.due!=a.due(SettlementRoles.get().dailyWageSpur)))
            throw new IllegalStateException("debit contract mismatch");
    }

    private CompoundTag receipt(SettlementPayroll book) {
        var tag=book.writeSnapshot(book.snapshot(town.core(),town.owner()));
        tag.putUUID("TownId",town.id());
        tag.putLong("Treasury",town.treasury());
        tag.put("Debit",pending.save());
        return tag;
    }

    private void post(SettlementPayroll book) {
        if (pending.advance) {
            book.advance(town.core(),pending.contract,pending.period,pending.due);
            return;
        }
        var roles=SettlementRoles.get();
        if (book.settle(town.core(),pending.contract,pending.period,roles.dailyWageSpur,roles.maxUnpaidDays,pending.due)
                !=SettlementPayroll.Outcome.PAID) throw new IllegalStateException("duplicate debit");
    }

    void pay(SettlementJournal journal,Intent intent,Runnable shrink,Consumer<CompoundTag> write) {
        if (journal.book.held(town.core()) || pending!=null || proof==null)
            throw new IllegalStateException("treasury not reconciled");
        validate(journal.book,intent);
        pending=intent;
        journal.changed(); // durable pre-image before the first slot changes
        journal.atomic(()->{
            journal.changed(); // any exception now locks both projections until restart
            shrink.run();
            post(journal.book);
            CompoundTag next=receipt(journal.book);
            write.accept(next);
            proof=next;
            wroteThisSession=true;
            pending=null;
        });
    }

    private SettlementPayroll.Snapshot parse(CompoundTag tag) {
        if (tag.isEmpty()) return null;
        var snapshot=SettlementPayroll.readSnapshot(tag);
        if (snapshot.core()!=town.core() || !snapshot.owner().equals(town.owner())
                || tag.contains("TownId") && !town.id().equals(tag.getUUID("TownId")))
            throw new IllegalArgumentException("receipt identity mismatch");
        if (tag.contains("Debit") || tag.contains("TownId") || tag.contains("Treasury")) {
            if (!town.id().equals(tag.getUUID("TownId"))) throw new IllegalArgumentException("wrong settlement");
            SettlementData.number(tag,"Treasury");
            var debit=Intent.load(tag.getCompound("Debit"));
            if (snapshot.accounts().stream().noneMatch(a->a.npc().equals(debit.contract)
                    && a.settledDay()==debit.period && a.lastPaidRev()==snapshot.rev()
                    && a.advancePending()==debit.advance && (!debit.advance || a.advance()==debit.due)))
                throw new IllegalArgumentException("receipt contract mismatch");
        }
        return snapshot;
    }

    /** Never touch the chest here. An exact post-image permits completing only the accounting side. */
    boolean check(SettlementJournal j,CompoundTag actual,boolean manual) {
        long core=town.core();
        if (j.book.frozen(core) && !manual) return false;
        var snapshot=parse(actual);
        if (pending!=null) {
            validate(j.book,pending);
            var expected=SettlementPayroll.load(j.book.save(new CompoundTag(),null),null);
            expected.resolve(core);
            post(expected);
            if (!receipt(expected).equals(actual)) return hold(j,"нет точной квитанции незавершённого списания");
            j.atomic(()->{
                if (manual) j.book.resolveMatched(core);
                post(j.book);
                proof=actual.copy();
                pending=null;
                dispute="";
            });
            return true;
        }
        if (proof==null) {
            if (actual.contains("Debit") || manual && actual.isEmpty())
                return hold(j,"нет исходного журнала для такой квитанции");
            if (!j.book.compatible(core,snapshot)) return hold(j,"старая книга и касса расходятся");
            proof=actual.copy();
            j.changed();
        } else if (!proof.equals(actual)) return hold(j,"квитанция не совпадает с журналом");
        if (manual) {
            dispute="";
            j.book.resolveMatched(core);
        }
        return true;
    }

    private static boolean sameChunk(long a,long b) {
        BlockPos x=BlockPos.of(a),y=BlockPos.of(b);
        return (x.getX()>>4)==(y.getX()>>4) && (x.getZ()>>4)==(y.getZ()>>4);
    }

    boolean checkPrevious(SettlementJournal j,java.util.function.LongFunction<CompoundTag> read) {
        if (!restored) return true;
        for (var entry:previous.entrySet()) {
            var actual=read.apply(entry.getKey());
            if (actual==null) return false;
            if (!entry.getValue().equals(actual))
                return hold(j,"не подтверждена прежняя касса "+BlockPos.of(entry.getKey()).toShortString());
        }
        previous.clear();
        restored=false;
        j.changed();
        return true;
    }

    void validateTarget(SettlementPayroll book,long targetPos,CompoundTag target) {
        var prior=parse(target);
        if (prior!=null && prior.paidTotal()>book.paidTotal(town.core()))
            throw new IllegalArgumentException("target treasury ahead of payroll");
        for (var entry:previous.entrySet()) if (sameChunk(entry.getKey(),targetPos) && !entry.getValue().equals(target))
            throw new IllegalArgumentException("unverified old treasury");
    }

    void rebind(Long old,CompoundTag target) {
        long pos=town.treasury();
        if (old!=null && !sameChunk(old,pos) && wroteThisSession) {
            previous.put(old,proof);
            wroteThisSession=false;
        }
        if (previous.keySet().removeIf(key->sameChunk(key,pos))) wroteThisSession=true;
        proof=target.copy();
    }

    boolean hold(SettlementJournal j,String reason) {
        if (!j.book.frozen(town.core())) {
            dispute=reason;
            j.book.hold(town.core());
            LoggerFactory.getLogger("frontier").warn("Payroll HELD {}",detail());
        }
        return false;
    }

    boolean pending() { return pending!=null; }

    String detail() {
        String key=town.id()+" касса "+town.treasury();
        CompoundTag intent=pending!=null ? pending.save() : proof==null ? new CompoundTag() : proof.getCompound("Debit");
        if (!intent.isEmpty()) key+=" договор "+intent.getUUID("Contract")+" день "+intent.getLong("Period")
                +" сумма "+intent.getLong("Due")+" spur тик "+intent.getLong("Tick");
        return key+" "+dispute+". Сверьте журнал и чанк кассы с резервной копией. "
                +"После восстановления точной квитанции выполните payroll-resolve.";
    }

    CompoundTag save() {
        var n=new CompoundTag();
        n.putUUID("TownId",town.id());
        if (town.treasury()!=null) n.putLong("Treasury",town.treasury());
        if (proof!=null) n.put("Proof",proof.copy());
        if (pending!=null) n.put("Pending",pending.save());
        ListTag old=new ListTag();
        for (var entry:previous.entrySet()) {
            CompoundTag row=new CompoundTag();
            row.putLong("Pos",entry.getKey());
            row.put("Receipt",entry.getValue());
            old.add(row);
        }
        n.put("Previous",old);
        n.putString("Dispute",dispute);
        return n;
    }

    static PayrollEvidence load(SettlementRoster.Town town,SettlementPayroll book,CompoundTag n) {
        var state=new PayrollEvidence(town);
        if (!Objects.equals(town.treasury(),n.contains("Treasury")?SettlementData.number(n,"Treasury"):null)
                || !n.contains("Dispute",Tag.TAG_STRING)) throw new IllegalArgumentException("invalid journal treasury");
        for (Tag item:SettlementData.rows(n,"Previous",81)) {
            CompoundTag row=(CompoundTag)item;
            long pos=SettlementData.number(row,"Pos");
            CompoundTag receipt=row.getCompound("Receipt");
            if (state.parse(receipt)==null || town.treasury()==null || sameChunk(town.treasury(),pos)
                    || state.previous.put(pos,receipt)!=null) throw new IllegalArgumentException("invalid former treasury");
            state.restored=true;
        }
        state.dispute=n.getString("Dispute");
        if (!state.dispute.isEmpty() && !book.held(town.core())) throw new IllegalArgumentException("lost hold");
        if (n.contains("Proof")) {
            if (!(n.get("Proof") instanceof CompoundTag tag)) throw new IllegalArgumentException("invalid proof");
            state.parse(tag);
            state.proof=tag;
        }
        if (n.contains("Pending")) {
            state.pending=Intent.load(n.getCompound("Pending"));
            if (state.proof==null) throw new IllegalArgumentException("missing pre-image");
            state.validate(book,state.pending);
        }
        return state;
    }
}
