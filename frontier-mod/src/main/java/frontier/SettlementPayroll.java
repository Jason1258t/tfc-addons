package frontier;
import java.util.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

/** Per-resident wage ledger: settled game day, unpaid streak and value. Coins themselves move only in SettlementService. */
public final class SettlementPayroll extends SettlementData {
    public static final int MAX_CLOSED_PER_TOWN=32;
    public static final int MAX_ACCOUNTS=SettlementRoster.MAX_TOWNS*(SettlementRoster.RECORD_LIMIT+MAX_CLOSED_PER_TOWN);
    public enum Status { OPEN, CLOSED }
    public enum Reason { NONE, LEFT_UNPAID, NO_HOME, CORE_CHANGED, DISMISSED, DIED, RELEASED }
    public enum Outcome { PAID, UNPAID, LEAVE, SKIPPED }
    /** lastPaidRev refers to a physical debit. An advance never moves the settled-day boundary. */
    public record Account(UUID npc,long core,long settledDay,int streak,long owed,long paidTotal,long unpaidTotal,
                          long rev,long lastPaidRev,Status status,Reason reason,int advance,long advanceDay) {
        public Account(UUID npc,long core,long settledDay,int streak,long owed,long paidTotal,long unpaidTotal,
                       long rev,long lastPaidRev,Status status,Reason reason) {
            this(npc,core,settledDay,streak,owed,paidTotal,unpaidTotal,rev,lastPaidRev,status,reason,0,-1);
        }
        public Account {
            if (settledDay< -1 || streak<0 || owed<0 || paidTotal<0 || unpaidTotal<0 || rev<0 || lastPaidRev<0
                    || lastPaidRev>rev || status==Status.CLOSED && owed!=0) throw new IllegalArgumentException("payroll account");
            if (advance<0 || advance==0 && advanceDay!= -1 || advance>0 && (advance>SettlementRoles.get().dailyWageSpur
                    || advanceDay<0 || advanceDay>settledDay || lastPaidRev==0 || advance>paidTotal
                    || advanceDay==settledDay && (paidTotal!=advance || rev!=lastPaidRev || unpaidTotal!=0 || owed!=0 || streak!=0)))
                throw new IllegalArgumentException("invalid advance");
        }
        public boolean advancePending() { return advance>0 && advanceDay==settledDay; }
        boolean canAdvance(long day) {
            return day>=0 && day==settledDay && status==Status.OPEN && reason==Reason.NONE
                    && advance==0 && rev==0 && paidTotal==0 && unpaidTotal==0 && owed==0 && streak==0;
        }
        long due(long wage) { return Math.addExact(wage-(advancePending()?advance:0),owed); }
    }
    private record Book(long rev,long evidenceFloor,long paidTotal,long writtenOff,boolean held){}
    /** Open accounts copied into the treasury chunk, so the last debit is stored in the same chunk NBT as the coins. */
    public record Snapshot(long core,UUID owner,long rev,long paidTotal,List<Account> accounts){}

    private final Map<Long,Book> books=new LinkedHashMap<>();
    private final Map<UUID,Account> accounts=new LinkedHashMap<>();
    private final Map<UUID,MunicipalWallet> wallets=new LinkedHashMap<>();
    MunicipalWallet wallet(UUID worker) { return wallets.getOrDefault(worker,MunicipalWallet.EMPTY); }
    boolean claimed(UUID receipt) {
        return wallets.values().stream().flatMap(w->w.lunches().receipts().stream()).anyMatch(r->r.id().equals(receipt));
    }
    void updateLunch(Account a,MunicipalWallet before,int surveys,LunchLedger next) {
        mutable();
        if (accounts.get(a.npc())!=a || held(a.core()) || wallet(a.npc())!=before)
            throw new IllegalStateException("Сверьте последнюю ведомость работника");
        if (next.phase()==LunchLedger.Phase.WALKING) {
            var id=next.receipts().getLast().id();
            var prior=before.lunches();
            boolean same=prior.phase()==LunchLedger.Phase.WALKING && prior.receipts().getLast().reserved()
                    && prior.receipts().getLast().id().equals(id);
            if (!same && claimed(id)) throw new IllegalArgumentException("Номер покупки занят");
        }
        wallets.put(a.npc(),before.update(a,surveys,next));
        changed();
    }

    // Keep an irreversible fence even when a detailed CLOSED row ages out.
    private record Retired(long core, long throughDay) {}
    private final Map<UUID,Retired> retired = new LinkedHashMap<>();
    private static final int MAX_RETIRED = 65536;
    /** A compacted contract still proves which settlement released the worker. */
    boolean closed(long core,UUID npc) {
        var account=accounts.get(npc);
        if (account!=null) return account.core==core && account.status==Status.CLOSED;
        var end=retired.get(npc);
        return end!=null && end.core==core;
    }
    boolean used(UUID npc) { return accounts.containsKey(npc) || retired.containsKey(npc); }
    boolean hasBook(long core) { return books.containsKey(core); }
    Set<Long> cores() { return books.keySet(); }
    public SettlementPayroll(){}

    public static SettlementPayroll get(ServerLevel level){return SettlementJournal.get(level).book;}
    static SettlementPayroll disk(ServerLevel level){return get(level,SettlementJournal.PAYROLL,SettlementPayroll::new,SettlementPayroll::load);}
    public @Nullable Account account(UUID npc){return accounts.get(npc);}
    public List<Account> accounts(long core){List<Account> out=new ArrayList<>();for(Account a:accounts.values())if(a.core==core)out.add(a);return List.copyOf(out);}
    public boolean held(long core){return frozen(core) || journal!=null && journal.pending(core);}
    boolean frozen(long core){Book b=books.get(core);return b!=null&&b.held;}
    public long paidTotal(long core){Book b=books.get(core);return b==null?0:b.paidTotal;}
    public long writtenOff(long core){Book b=books.get(core);return b==null?0:b.writtenOff;}

    /** The hiring day is already settled: the first wage is due on the next game day. */
    public void open(long core,UUID npc,long settledDay){
        mutable();
        if (journal!=null) {
            var town=journal.roster.townOf(npc);
            if (journal.roster.privateId(npc) || town!=null && (town.core()!=core || town.settler(npc)!=null))
                throw new IllegalArgumentException("not a municipal worker");
        }
        if(used(npc)||settledDay<-1)throw new IllegalArgumentException("payroll account already exists");
        if(accounts.values().stream().filter(a->a.core==core&&a.status==Status.OPEN).count()>=SettlementRoster.RECORD_LIMIT)
            throw new IllegalStateException("payroll snapshot limit");
        if(accounts.size()>=MAX_ACCOUNTS)throw new IllegalStateException("payroll ledger limit");
        book(core);
        accounts.put(npc,new Account(npc,core,settledDay,0,0,0,0,0,0,Status.OPEN,Reason.NONE));changed();
    }
    /** Accounting side of a proven debit. It becomes wallet income in the same journal checkpoint. */
    void advance(long core,UUID npc,long day,long amount) {
        mutable();
        Account a=accounts.get(npc);
        if (a==null || a.core!=core || !a.canAdvance(day) || frozen(core)
                || amount<=0 || amount>SettlementRoles.get().dailyWageSpur)
            throw new IllegalArgumentException("Аванс недоступен для этого договора");
        Book b=book(core);
        long rev=Math.incrementExact(b.rev);
        var next=new Account(npc,core,a.settledDay,0,0,amount,0,rev,rev,Status.OPEN,a.reason,(int)amount,day);
        books.put(core,new Book(rev,b.evidenceFloor,Math.addExact(b.paidTotal,amount),b.writtenOff,false));
        accounts.put(npc,next);
        changed();
    }

    /** One settlement per game day and resident. paidDue is the value already debited from the treasury for this day. */
    public Outcome settle(long core,UUID npc,long day,long wage,int maxUnpaid,@Nullable Long paidDue){
        mutable();Account a=accounts.get(npc);
        if(a==null||a.core!=core||a.status==Status.CLOSED||day<=a.settledDay)return Outcome.SKIPPED;
        Book b=book(core);
        if(b.held)return Outcome.SKIPPED;
        if(wage<=0||maxUnpaid<1||day<0)throw new IllegalArgumentException("payroll policy");
        long due=a.due(wage);
        if (due<0 || due==0 && paidDue==null) throw new IllegalArgumentException("invalid wage remainder");
        long rev=Math.incrementExact(b.rev);Account next;Outcome outcome;
        if(paidDue!=null){
            if(paidDue!=due)throw new IllegalArgumentException("paid value differs from wage and owed");
            next=new Account(npc,core,day,0,0,Math.addExact(a.paidTotal,due),a.unpaidTotal,rev,
                    due==0?a.lastPaidRev:rev,Status.OPEN,a.reason,a.advance,a.advanceDay);
            books.put(core,new Book(rev,b.evidenceFloor,Math.addExact(b.paidTotal,due),b.writtenOff,b.held));outcome=Outcome.PAID;
        }else{
            int streak=a.streak+1;long owed=Math.min(due,wage*(long)maxUnpaid);
            next=new Account(npc,core,day,streak,owed,a.paidTotal,Math.addExact(a.unpaidTotal,due-a.owed),
                    rev,a.lastPaidRev,Status.OPEN,streak>=maxUnpaid?Reason.LEFT_UNPAID:a.reason,a.advance,a.advanceDay);
            books.put(core,new Book(rev,b.evidenceFloor,b.paidTotal,b.writtenOff,b.held));outcome=streak>=maxUnpaid?Outcome.LEAVE:Outcome.UNPAID;
        }
        accounts.put(npc,next);changed();return outcome;
    }
    /** Why the resident is leaving; kept when the account closes. */
    public void reason(long core,UUID npc,Reason reason){
        mutable();Account a=accounts.get(npc);if(a==null||a.core!=core||a.status==Status.CLOSED||a.reason!=Reason.NONE||reason==Reason.NONE)return;
        accounts.put(npc,new Account(npc,core,a.settledDay,a.streak,a.owed,a.paidTotal,a.unpaidTotal,a.rev,a.lastPaidRev,Status.OPEN,reason,a.advance,a.advanceDay));changed();
    }
    /** Accounts of residents that left the roster are closed; their owed value is written off, never paid or minted. */
    public int release(long core,Set<UUID> residents){
        mutable();int closed=0;for(Account a:List.copyOf(accounts.values()))if(a.core==core&&a.status==Status.OPEN&&!residents.contains(a.npc())){close(a,a.reason==Reason.NONE?Reason.RELEASED:a.reason);closed++;}
        return closed;
    }
    void releaseOne(long core,UUID npc) {
        mutable();
        Account a=accounts.get(npc);
        if (a!=null && a.core==core && a.status==Status.OPEN)
            close(a,a.reason==Reason.NONE?Reason.RELEASED:a.reason);
    }
    /** A rebound treasury chest cannot prove earlier debits: revisions up to now stay accepted as recorded. */
    public void rebind(long core){mutable();Book b=book(core);books.put(core,new Book(b.rev,b.rev,b.paidTotal,b.writtenOff,b.held));changed();}
    public void hold(long core){mutable();Book b=book(core);books.put(core,new Book(b.rev,b.evidenceFloor,b.paidTotal,b.writtenOff,true));changed();}
    public boolean resolve(long core){
        if (journal!=null) throw new IllegalStateException("verify treasury via payroll-resolve");
        return resolveMatched(core);
    }
    boolean resolveMatched(long core){
        mutable();Book b=books.get(core);if(b==null||!b.held)return false;
        books.put(core,new Book(b.rev,b.rev,b.paidTotal,b.writtenOff,false));changed();return true;
    }
    public Snapshot snapshot(long core,UUID owner){Book b=peek(core);List<Account> open=new ArrayList<>();for(Account a:accounts.values())if(a.core==core&&a.status==Status.OPEN)open.add(a);return new Snapshot(core,owner,b.rev,b.paidTotal,List.copyOf(open));}
    /** Missing proof (including a legacy shared chunk) cannot establish that a payment failed. */
    public void missingReceipt(long core){
        Book b=peek(core);
        for(Account a:accounts.values())if(a.core==core&&a.lastPaidRev>b.evidenceFloor){hold(core);return;}
    }
    // A/C1 imports have no intent. Only accept a proof consistent with the book,
    // allowing later hires, departures and unpaid days. Never roll it back or reopen a row.
    boolean compatible(long core, Snapshot receipt) {
        Book b=peek(core);
        if (receipt!=null && receipt.paidTotal>b.paidTotal) return false;
        if (receipt==null || receipt.rev<=b.evidenceFloor)
            return accounts(core).stream().noneMatch(a->a.lastPaidRev>b.evidenceFloor)
                    && (b.paidTotal==0 || b.evidenceFloor>0);
        if (receipt.paidTotal!=b.paidTotal || receipt.rev>b.rev) return false;
        for (Account proof:receipt.accounts) {
            Account a=account(proof.npc);
            if (a==null) return false; // no matching contract, never resurrect from a stale chunk
            if (a.core!=core || proof.rev>a.rev || proof.settledDay>a.settledDay
                    || proof.paidTotal!=a.paidTotal || proof.lastPaidRev!=a.lastPaidRev
                    || proof.advance!=a.advance || proof.advanceDay!=a.advanceDay
                    || proof.unpaidTotal>a.unpaidTotal || (a.status==Status.OPEN && proof.rev==a.rev
                    && (proof.owed!=a.owed || proof.streak!=a.streak || proof.settledDay!=a.settledDay))) return false;
        }
        for (Account a:accounts(core)) if (a.lastPaidRev>Math.max(receipt.rev,b.evidenceFloor)
                || (a.status==Status.OPEN && a.lastPaidRev>b.evidenceFloor
                && receipt.accounts.stream().noneMatch(p->p.npc.equals(a.npc)))) return false;
        return true;
    }

    /** The chunk copy is written together with the coins: it completes a stale ledger and disproves a debit the chest never kept. */
    public void merge(Snapshot snapshot){
        mutable();
        if (journal!=null) throw new IllegalStateException("live payroll requires journal reconciliation");
        if (held(snapshot.core())) return;
        for (Account row:snapshot.accounts) if (retired.containsKey(row.npc)) {
            Retired end=retired.get(row.npc);
            if (end.core!=snapshot.core||row.settledDay>end.throughDay) hold(snapshot.core);
            return;
        }
        Book b=peek(snapshot.core());
        if(snapshot.rev<=b.evidenceFloor){missingReceipt(snapshot.core());return;}
        validate(snapshot);
        Map<UUID,Account> proven=new HashMap<>();
        long open=accounts.values().stream().filter(a->a.core==snapshot.core&&a.status==Status.OPEN).count();
        for(Account a:snapshot.accounts) {
            Account current=accounts.get(a.npc);
            if(current!=null&&current.core!=snapshot.core)throw new IllegalArgumentException("receipt NPC belongs to another settlement");
            if(current==null&&++open>SettlementRoster.RECORD_LIMIT)throw new IllegalArgumentException("merged snapshot too large");
            proven.put(a.npc,a);
        }
        for (Account a:accounts(snapshot.core)) {
            Account row=proven.get(a.npc);
            if (a.advance>0 && (snapshot.rev<a.lastPaidRev || row==null && a.status==Status.OPEN
                    || row!=null && (row.advance!=a.advance || row.advanceDay!=a.advanceDay || row.paidTotal<a.paidTotal))) {
                hold(snapshot.core);
                return;
            }
        }
        book(snapshot.core);
        boolean changed=snapshot.rev>b.rev;if(changed)books.put(snapshot.core(),new Book(snapshot.rev,b.evidenceFloor,b.paidTotal,b.writtenOff,b.held));
        long provenRev=Math.max(snapshot.rev,b.evidenceFloor);Set<UUID> seen=new HashSet<>();
        for(Account a:List.copyOf(accounts.values())){
            if(a.core!=snapshot.core()||!seen.add(a.npc()))continue;Account fromChunk=proven.get(a.npc());
            if(fromChunk!=null&&fromChunk.rev()>a.rev()&&a.status()==Status.OPEN){accounts.put(a.npc(),fromChunk);changed=true;continue;}
            // Absent from a later copy means it had already left: its earlier debit is proven by that revision.
            if(a.lastPaidRev()>(fromChunk!=null?fromChunk.rev():provenRev)){if(fromChunk!=null)accounts.put(a.npc(),fromChunk);else accounts.remove(a.npc());changed=true;}
        }
        for(Account a:snapshot.accounts)if(a.core==snapshot.core()&&seen.add(a.npc())&&!accounts.containsKey(a.npc())){accounts.put(a.npc(),a);changed=true;}
        Book now=peek(snapshot.core());if(changed&&now.paidTotal!=snapshot.paidTotal)books.put(snapshot.core(),new Book(now.rev,now.evidenceFloor,snapshot.paidTotal,now.writtenOff,now.held));
        changed();
    }

    private void close(Account a,Reason reason){
        if (retired.size()>=MAX_RETIRED) throw new IllegalStateException("contract archive full");
        Book b=book(a.core);Account closed=new Account(a.npc(),a.core,a.settledDay,a.streak,0,a.paidTotal,a.unpaidTotal,a.rev,a.lastPaidRev,Status.CLOSED,reason,a.advance,a.advanceDay);
        accounts.put(a.npc(),closed);books.put(a.core(),new Book(b.rev,b.evidenceFloor,b.paidTotal,b.writtenOff+a.owed,b.held));
        List<Account> history=new ArrayList<>();for(Account x:accounts.values())if(x.core==a.core&&x.status==Status.CLOSED)history.add(x);
        if(history.size()>MAX_CLOSED_PER_TOWN) {
            Account old=history.getFirst();
            retired.put(old.npc,new Retired(old.core,old.settledDay));
            accounts.remove(old.npc);
        }
        changed();
    }
    private Book peek(long core){Book b=books.get(core);return b==null?new Book(0,0,0,0,false):b;}
    private Book book(long core){Book b=books.get(core);if(b==null){if(books.size()>=SettlementRoster.MAX_TOWNS)throw new IllegalStateException("payroll town limit");b=new Book(0,0,0,0,false);books.put(core,b);}return b;}

    @Override CompoundTag encode(CompoundTag root){
        if (!retired.isEmpty()) {
            ListTag history=new ListTag();
            retired.forEach((npc,end)->{
                var row=new CompoundTag();
                row.putUUID("Npc",npc);
                row.putLong("Core",end.core);
                row.putLong("Day",end.throughDay);
                history.add(row);
            });
            root.put("Retired",history);
        }
        boolean advances=accounts.values().stream().anyMatch(a->a.advance>0);
        if (advances || !wallets.isEmpty()) {
            // Older readers must not drop expenses or lose the deduction from the first wage.
            root.putInt("Schema",advances?3:2);
            if (advances) root.putInt("WalletCount",wallets.size());
            var rows=new ListTag();
            wallets.forEach((worker,wallet)->rows.add(wallet.write(worker)));
            root.put("Wallets",rows);
        }
        ListTag bs=new ListTag();
        books.forEach((core,b)->{CompoundTag n=new CompoundTag();n.putLong("Core",core);n.putLong("Rev",b.rev);n.putLong("Floor",b.evidenceFloor);n.putLong("Paid",b.paidTotal);n.putLong("WrittenOff",b.writtenOff);n.putBoolean("Held",b.held);bs.add(n);});
        root.put("Books",bs);ListTag as=new ListTag();for(Account a:accounts.values())as.add(write(a,advances));root.put("Accounts",as);return root;
    }
    public CompoundTag writeSnapshot(Snapshot s){
        validate(s);
        boolean advances=s.accounts.stream().anyMatch(a->a.advance>0);
        CompoundTag n=new CompoundTag();n.putInt("Schema",advances?3:SCHEMA);n.putLong("Core",s.core);n.putUUID("Owner",s.owner);n.putLong("Rev",s.rev);n.putLong("Paid",s.paidTotal);ListTag as=new ListTag();for(Account a:s.accounts)as.add(write(a,advances));n.put("Accounts",as);return n;}
    private static CompoundTag write(Account a,boolean advances){
        CompoundTag n=new CompoundTag();
        if (advances) {
            n.putInt("Advance",a.advance);
            n.putLong("AdvanceDay",a.advanceDay);
        }
        n.putUUID("Npc",a.npc);n.putLong("Core",a.core);n.putLong("Day",a.settledDay);n.putInt("Streak",a.streak);n.putLong("Owed",a.owed);n.putLong("Paid",a.paidTotal);n.putLong("Unpaid",a.unpaidTotal);n.putLong("Rev",a.rev);n.putLong("LastPaidRev",a.lastPaidRev);n.putString("Status",a.status.name());n.putString("Reason",a.reason.name());return n;}
    private static Account readAccount(CompoundTag n,boolean advances){
        if (advances ? !n.contains("Advance",Tag.TAG_INT) || !n.contains("AdvanceDay",Tag.TAG_LONG)
                : n.contains("Advance") || n.contains("AdvanceDay"))
            throw new IllegalArgumentException("payroll advance schema");
        if(!n.hasUUID("Npc")||!n.contains("Core",Tag.TAG_LONG)||!n.contains("Day",Tag.TAG_LONG)||!n.contains("Streak",Tag.TAG_INT)||!n.contains("Owed",Tag.TAG_LONG)||!n.contains("Paid",Tag.TAG_LONG)||!n.contains("Unpaid",Tag.TAG_LONG)||!n.contains("Rev",Tag.TAG_LONG)||!n.contains("LastPaidRev",Tag.TAG_LONG)||!n.contains("Status",Tag.TAG_STRING)||!n.contains("Reason",Tag.TAG_STRING))throw new IllegalArgumentException("payroll account record");
        return new Account(n.getUUID("Npc"),n.getLong("Core"),n.getLong("Day"),n.getInt("Streak"),n.getLong("Owed"),n.getLong("Paid"),n.getLong("Unpaid"),n.getLong("Rev"),n.getLong("LastPaidRev"),Status.valueOf(n.getString("Status")),Reason.valueOf(n.getString("Reason")),advances?n.getInt("Advance"):0,advances?n.getLong("AdvanceDay"):-1);
    }
    private static void validate(Snapshot s) {
        if(s.rev<0||s.paidTotal<0||s.accounts.size()>SettlementRoster.RECORD_LIMIT)
            throw new IllegalArgumentException("payroll snapshot bounds");
        Set<UUID> seen=new HashSet<>();
        long remaining=s.paidTotal;
        for(Account a:s.accounts) {
            if(a.core!=s.core||a.status!=Status.OPEN||a.rev>s.rev||!seen.add(a.npc)||a.paidTotal>remaining)
                throw new IllegalArgumentException("payroll snapshot account");
            remaining-=a.paidTotal;
        }
    }

    public static Snapshot readSnapshot(CompoundTag n) {
        boolean advances=n.contains("Schema",Tag.TAG_INT) && n.getInt("Schema")==3;
        if (!advances) checkSchema(n);
        if(!n.hasUUID("Owner"))throw new IllegalArgumentException("payroll owner");
        List<Account> accounts=new ArrayList<>();
        for(Tag item:rows(n,"Accounts",SettlementRoster.RECORD_LIMIT))accounts.add(readAccount((CompoundTag)item,advances));
        if (advances && accounts.stream().noneMatch(a->a.advance>0)) throw new IllegalArgumentException("missing receipt advance");
        var s=new Snapshot(number(n,"Core"),n.getUUID("Owner"),number(n,"Rev"),number(n,"Paid"),List.copyOf(accounts));
        validate(s);
        return s;
    }

    public static SettlementPayroll load(CompoundTag root,HolderLookup.Provider lookup) {
        var out=new SettlementPayroll();
        try {
            boolean advances=root.contains("Schema",Tag.TAG_INT) && root.getInt("Schema")==3;
            boolean expenses=advances || root.contains("Schema",Tag.TAG_INT) && root.getInt("Schema")==2;
            if (expenses) {
                if (!root.contains("Quarantined",Tag.TAG_BYTE) || root.getBoolean("Quarantined"))
                    throw new IllegalArgumentException("invalid municipal payroll header");
            } else {
                header(root);
                if (root.contains("Wallets")) throw new IllegalArgumentException("unexpected municipal wallets");
            }
            out.generation(root);
            Map<Long,Long> remaining=new HashMap<>();
            Map<Long,Integer> open=new HashMap<>(),closed=new HashMap<>();
            for(Tag item:rows(root,"Books",SettlementRoster.MAX_TOWNS)) {
                var n=(CompoundTag)item;
                long core=number(n,"Core"), rev=number(n,"Rev"), floor=number(n,"Floor");
                long paid=number(n,"Paid"),writtenOff=number(n,"WrittenOff");
                if(out.books.containsKey(core)||rev<0||floor<0||floor>rev||paid<0||writtenOff<0
                        ||!n.contains("Held",Tag.TAG_BYTE)||(n.getByte("Held")&~1)!=0)throw new IllegalArgumentException("payroll book values");
                out.books.put(core,new Book(rev,floor,paid,writtenOff,n.getBoolean("Held")));
                remaining.put(core,paid);
            }
            for(Tag item:rows(root,"Accounts",MAX_ACCOUNTS)) {
                Account a=readAccount((CompoundTag)item,advances);
                Book b=out.books.get(a.core);
                if(b==null||out.accounts.containsKey(a.npc)||a.rev>b.rev||a.paidTotal>remaining.get(a.core))
                    throw new IllegalArgumentException("payroll account values");
                if(a.status==Status.OPEN ? open.merge(a.core,1,Integer::sum)>SettlementRoster.RECORD_LIMIT
                        : closed.merge(a.core,1,Integer::sum)>MAX_CLOSED_PER_TOWN)
                    throw new IllegalArgumentException("payroll account limit");
                remaining.put(a.core,remaining.get(a.core)-a.paidTotal);
                out.accounts.put(a.npc,a);
            }
            if (root.contains("Retired")) for (Tag item:rows(root,"Retired",MAX_RETIRED)) {
                CompoundTag row=(CompoundTag)item;
                UUID id=row.getUUID("Npc");
                long core=number(row,"Core"),day=number(row,"Day");
                if (!out.hasBook(core)||out.used(id)||day< -1) throw new IllegalArgumentException("invalid retired contract");
                out.retired.put(id,new Retired(core,day));
            }
            if (expenses) {
                var ids=new HashSet<UUID>();
                for (Tag item:rows(root,"Wallets",MAX_ACCOUNTS+MAX_RETIRED)) {
                    var row=(CompoundTag)item;
                    var id=row.getUUID("Npc");
                    var account=out.account(id);
                    var wallet=MunicipalWallet.read(row);
                    if (!out.used(id) || account!=null && account.paidTotal()<wallet.wageFloor()
                            || out.wallets.putIfAbsent(id,wallet)!=null
                            || wallet.lunches().receipts().stream().anyMatch(r->!ids.add(r.id())))
                        throw new IllegalArgumentException("invalid wallet account");
                }
                if (advances ? !root.contains("WalletCount",Tag.TAG_INT) || out.wallets.size()!=root.getInt("WalletCount")
                        : out.wallets.isEmpty()) throw new IllegalArgumentException("missing municipal wallets");
                if (advances && out.accounts.values().stream().noneMatch(a->a.advance>0))
                    throw new IllegalArgumentException("missing contract advance");
            }
        } catch(RuntimeException invalid) {
            out=new SettlementPayroll();
            out.quarantine(root,invalid);
        }
        return out;
    }
}
