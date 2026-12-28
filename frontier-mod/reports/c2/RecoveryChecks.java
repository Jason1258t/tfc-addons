package frontier;

import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import static frontier.SettlementRoster.Phase.*;

/** Disk-backed fault injection. Only the slots and the chunk write are simulated. */
public class RecoveryChecks {
    static final String DIM="minecraft:overworld";
    static final UUID OWNER=new UUID(1,1), NPC=new UUID(2,2);
    static final long CORE=p(0), OTHER=p(8);
    static long p(int x) { return new BlockPos(x,70,0).asLong(); }
    static void require(boolean valid) { if (!valid) throw new AssertionError(); }
    static void reject(Runnable op) {
        try { op.run(); throw new AssertionError("not rejected"); }
        catch (IllegalStateException | IllegalArgumentException expected) {}
    }
    static CompoundTag image(SettlementData data) { return data.save(new CompoundTag(),null); }
    static class Cut extends Error {}
    enum At { PREPARED, PARTIAL_STACK, STACK, BOOK, RECEIPT, COMMIT, STALE_CHUNK, BAD_CHUNK }
    static class World {
        Path path;
        SettlementJournal j;
        CompoundTag roster=new CompoundTag(),book=new CompoundTag(),chunk=new CompoundTag();
        UUID vacancy;
        int coins=4;
        World(Path root) throws Exception {
            path=Files.createTempDirectory(root,"case-").resolve("journal");
            j=new SettlementJournal(path,DIM,new SettlementRoster(),new SettlementPayroll());
            var town=j.roster.ensure(CORE,OWNER);
            j.roster.addHome(town,p(1));
            j.roster.treasury(town,p(2));
            vacancy=j.roster.addVacancy(town,"artisan",p(1),p(3),"minecraft:barrel",512).id();
            var other=j.roster.ensure(OTHER,OWNER);
            j.roster.treasury(other,p(9));
            require(j.evidence(town).check(j,chunk,false));
            save();
        }
        void save() { roster=image(j.roster); book=image(j.book); }
        SettlementRoster.Town town() { return j.roster.town(CORE); }
        PayrollEvidence evidence() { return j.evidence(town()); }
        void restart() {
            j=new SettlementJournal(path,DIM,SettlementRoster.load(roster,null),SettlementPayroll.load(book,null));
            require(!j.roster.quarantined() && !j.book.quarantined());
        }
        void reserve() { j.roster.reserve(town(),vacancy,NPC,512,1); }
        void invite() { j.roster.transition(town(),NPC,PENDING,INVITED); }
        void hire() {
            j.atomic(()->{
                j.book.open(CORE,NPC,0);
                j.roster.transition(town(),NPC,INVITED,HIRED);
            });
        }
        void debit(At at) {
            var intent=new PayrollEvidence.Intent(NPC,vacancy,2,300,128,new int[]{0,2,1,1,1,2,3,1});
            evidence().pay(j,intent,()->{
                if (at==At.PREPARED) throw new Cut();
                coins--;
                if (at==At.PARTIAL_STACK) throw new Cut();
                coins--;
                if (at==At.STACK) throw new Cut();
            },tag->{
                require(j.book.paidTotal(CORE)==128);
                if (at==At.BOOK) throw new Cut();
                chunk=tag.copy();
                if (at==At.RECEIPT) throw new Cut();
            });
        }
    }

    static void payment(Path root,At at,int projections) throws Exception {
        World w=new World(root);
        w.reserve();
        w.invite();
        w.hire();
        w.j.book.settle(CORE,NPC,1,64,2,null);
        try { w.debit(at); require(at.ordinal()>=At.COMMIT.ordinal()); }
        catch (Cut stop) { require(at.ordinal()<At.COMMIT.ordinal()); }
        CompoundTag exact=w.chunk.copy();
        if (at==At.STALE_CHUNK) { w.chunk=new CompoundTag(); w.coins=4; }
        if (at==At.BAD_CHUNK) w.chunk.getCompound("Debit").putLong("Tick",999);
        // No server save interleaves a synchronous world-thread operation. Select projections
        // from the last durable boundary, independently stale in each direction.
        if (at.ordinal()>=At.COMMIT.ordinal()) {
            if ((projections&1)!=0) w.roster=image(w.j.roster);
            if ((projections&2)!=0) w.book=image(w.j.book);
        }
        int balance=w.coins;
        boolean paid=at.ordinal()>=At.RECEIPT.ordinal();
        boolean held=at!=At.COMMIT && at!=At.RECEIPT;
        for (int pass=0;pass<2;pass++) {
            w.restart();
            require(w.town().resident(NPC).phase()==HIRED && w.j.consistent(w.town()));
            require(w.evidence().check(w.j,w.chunk,false)!=held);
            require(w.j.book.held(CORE)==held && !w.j.book.held(OTHER));
            require(w.j.book.paidTotal(CORE)==(paid?128:0) && w.j.book.account(NPC).owed()==(paid?0:64));
            require(w.j.book.writtenOff(CORE)==0 && w.coins==balance);
            require(w.j.book.settle(CORE,NPC,2,64,2,128L)==SettlementPayroll.Outcome.SKIPPED);
            reject(()->w.debit(At.COMMIT));
            if (held) require(!w.evidence().check(w.j,w.chunk,true));
            if (held && paid) require(!w.evidence().check(w.j,exact,false)); // no implicit unlock
            require(w.coins==balance);
            w.save();
        }
        if (held && paid) {
            require(w.evidence().check(w.j,exact,true));
            w.save();
            w.restart();
            require(w.evidence().check(w.j,exact,false) && !w.j.book.held(CORE));
        }
        System.out.printf("PASS %-14s R%d B%d x2 paid=%d owed=%d cog=%d HELD=%b%n",
                at,projections&1,projections>>1,paid?128:0,paid?0:64,balance,held);
    }

    static void hiring(Path root) throws Exception {
        for (int cut=0;cut<=4;cut++) {
            World w=new World(root);
            if (cut>=1) w.reserve();
            if (cut>=2) w.invite();
            if (cut==3) try {
                w.j.atomic(()->{ w.j.book.open(CORE,NPC,0); throw new Cut(); });
            } catch (Cut stop) {}
            if (cut==4) w.hire();
            for (int pass=0;pass<2;pass++) {
                w.restart();
                var resident=w.j.roster.inhabitant(w.town(),w.vacancy);
                require(!w.town().freeHome(p(1)) && (resident==null)==(cut==0));
                if (cut>0) {
                    require(resident.npc().equals(NPC) && resident.phase()==(cut==1?PENDING:cut==4?HIRED:INVITED));
                    reject(()->w.j.roster.reserve(w.town(),w.vacancy,UUID.randomUUID(),512,2));
                }
                require((w.j.book.account(NPC)!=null)==(cut==4));
                reject(()->w.j.roster.addVacancy(w.town(),"artisan",p(1),p(4),"minecraft:barrel",512));
                w.save();
            }
            if (cut==1) { w.invite(); w.hire(); }
            System.out.println("PASS hire cut="+cut+" x2 last bed reserved");
        }
    }

    static void history(Path root) throws Exception {
        var b=new SettlementPayroll();
        b.open(CORE,NPC,0);
        b.settle(CORE,NPC,1,64,2,64L);
        var old=b.snapshot(CORE,OWNER);
        b.settle(CORE,NPC,2,64,2,null);
        b.release(CORE,Set.of());
        for (int i=0;i<32;i++) { b.open(CORE,new UUID(4,i),3); b.release(CORE,Set.of()); }
        for (int i=0;i<2;i++) {
            var restored=SettlementPayroll.load(image(b),null);
            restored.merge(old);
            require(!restored.quarantined() && restored.account(NPC)==null && restored.writtenOff(CORE)==64
                    && restored.paidTotal(CORE)==64 && restored.accounts(CORE).size()==32);
            reject(()->restored.open(CORE,NPC,0));
            b=restored;
        }
        System.out.println("PASS eviction after 32 CLOSED x2 replay blocked, paid=64 writtenOff=64");
    }

    static void damage(Path root) throws Exception {
        var w=new World(root);
        var original=Files.readAllBytes(w.path);
        var flipped=original.clone();
        flipped[flipped.length/2]^=1;
        for (byte[] bytes:new byte[][]{flipped,Arrays.copyOf(original,23),null}) {
            if (bytes==null) Files.delete(w.path); else Files.write(w.path,bytes);
            for (int pass=0;pass<2;pass++) {
                var j=new SettlementJournal(w.path,DIM,SettlementRoster.load(w.roster,null),SettlementPayroll.load(w.book,null));
                require(j.roster.quarantined() && j.book.quarantined() && !j.book.isDirty());
                reject(()->j.book.open(CORE,NPC,0));
                require(bytes==null ? Files.notExists(w.path) : Arrays.equals(bytes,Files.readAllBytes(w.path)));
            }
        }
        System.out.println("PASS checksum, truncation and missing journal x2 preserved");
    }
    static void relocation(Path root) throws Exception {
        for (boolean stale:new boolean[]{false,true}) {
            World w=new World(root);
            w.reserve();
            w.invite();
            w.hire();
            w.j.book.settle(CORE,NPC,1,64,2,null);
            w.debit(At.COMMIT);
            Long old=w.town().treasury();
            w.evidence().validateTarget(w.j.book,p(26),new CompoundTag());
            w.j.atomic(()->{
                w.j.roster.treasury(w.town(),p(26));
                w.evidence().rebind(old,new CompoundTag());
                w.j.book.rebind(CORE);
            });
            for (int pass=0;pass<2;pass++) {
                w.restart();
                require(w.town().treasury()==p(26) && w.j.book.paidTotal(CORE)==128);
                if (pass==0 || stale) require(!w.evidence().checkPrevious(w.j,key->null));
                require(w.j.book.held(CORE)==(stale && pass>0));
                require(w.evidence().checkPrevious(w.j,key->stale ? new CompoundTag() : w.chunk)!=stale);
                require(w.j.book.held(CORE)==stale);
                if (!stale) require(w.evidence().check(w.j,new CompoundTag(),false));
                w.save();
            }
            System.out.println("PASS rebind previous chunk unavailable -> "+(stale?"stale HELD":"confirmed")+" x2");
        }
    }

    static CompoundTag read(Path path) throws Exception {
        return net.minecraft.nbt.NbtIo.readCompressed(path,net.minecraft.nbt.NbtAccounter.create(8L<<20));
    }

    static void old(Path root) throws Exception {
        try (var zip=FileSystems.newFileSystem(Path.of("reports/c1/saves.zip"))) {
            for (String stage:List.of("legacy","combined","seed","second")) {
                var files=zip.getPath(stage);
                var r=read(files.resolve("frontier_settlement_roster.dat")).getCompound("data");
                var b=read(files.resolve("frontier_settlement_payroll.dat")).getCompound("data");
                var path=root.resolve(stage);
                for (int pass=0;pass<2;pass++) {
                    var j=new SettlementJournal(path,DIM,SettlementRoster.load(r,null),SettlementPayroll.load(b,null));
                    require(!j.roster.quarantined() && !j.book.quarantined());
                    for (var t:j.roster.towns()) {
                        var attachment=read(files.resolve("receipt-"+t.core()+".nbt"));
                        var tag=TreasuryReceipts.read(attachment,t.core());
                        require(j.consistent(t) && j.evidence(t).check(j,tag,false));
                        require(!j.book.held(t.core()));
                        if (pass==1) System.out.printf("PASS import %s x2 town=%s residents=%d paid=%d writtenOff=%d%n",
                                stage,t.id(),t.residents().size(),j.book.paidTotal(t.core()),j.book.writtenOff(t.core()));
                    }
                    var canonical=image(j.book);
                    canonical.remove("Generation");
                    var raw=SettlementPayroll.load(b,null);
                    require(canonical.equals(image(raw)));
                }
            }
        }
    }

    static void orphan(Path root) throws Exception {
        var w=new World(root);
        w.reserve();
        w.invite();
        w.hire();
        w.j.book.settle(CORE,NPC,1,64,2,null);
        var b=image(w.j.book);
        b.remove("Generation");
        w.roster.remove("Generation");
        for (int pass=0;pass<2;pass++) {
            var j=new SettlementJournal(root.resolve("orphan"),DIM,SettlementRoster.load(w.roster,null),SettlementPayroll.load(b,null));
            var town=j.roster.town(CORE);
            require(!j.consistent(town));
            j.evidence(town).hold(j,"orphan");
            require(j.book.held(CORE) && !j.book.held(OTHER) && j.book.account(NPC).owed()==64 && j.book.writtenOff(CORE)==0);
            reject(()->j.book.resolve(CORE));
        }
        System.out.println("PASS orphan account x2 owed=64 writtenOff=0 HELD");
    }
    static void race(Path root) throws Exception {
        UUID other=new UUID(3,3);
        // Two requests ready on the same tick. The game serializes them on the
        // server thread; exhaust both orders without introducing an unsafe writer.
        for (var order:List.of(List.of(NPC,other),List.of(other,NPC))) {
            World w=new World(root);
            int accepted=0;
            for (var candidate:order) {
                try {
                    w.j.roster.reserve(w.town(),w.vacancy,candidate,512,1);
                    accepted++;
                } catch (IllegalArgumentException refused) { require(candidate.equals(order.getLast())); }
            }
            require(accepted==1);
            for (int pass=0;pass<2;pass++) {
                w.restart();
                var winner=w.j.roster.inhabitant(w.town(),w.vacancy);
                require(winner.npc().equals(order.getFirst()) && winner.phase()==PENDING && w.town().residents().size()==1);
                reject(()->w.j.roster.reserve(w.town(),w.vacancy,order.getLast(),512,1));
                reject(()->w.j.roster.removeHome(w.town(),p(1)));
                w.save();
            }
            System.out.println("PASS last bed same tick x2 winner="+order.getFirst()+" rejected="+order.getLast());
        }
    }

    static void manual(Path root) throws Exception {
        var w=new World(root);
        w.reserve();
        w.invite();
        w.hire();
        w.j.book.settle(CORE,NPC,1,64,2,null);
        try { w.debit(At.RECEIPT); throw new AssertionError(); }
        catch (Cut interrupted) {}
        w.restart();
        require(!w.evidence().check(w.j,new CompoundTag(),false));
        for (int pass=0;pass<2;pass++) {
            w.save();
            w.restart();
            require(!w.evidence().check(w.j,w.chunk,false));
            require(w.j.book.held(CORE) && w.j.book.account(NPC).owed()==64 && w.coins==2);
        }
        require(w.evidence().check(w.j,w.chunk,true));
        for (int pass=0;pass<2;pass++) {
            w.save();
            w.restart();
            require(w.evidence().check(w.j,w.chunk,false) && w.j.book.paidTotal(CORE)==128
                    && w.j.book.account(NPC).owed()==0 && w.coins==2 && !w.j.book.held(CORE));
        }
        System.out.println("PASS manual exact post-image after sticky HELD x2 paid=128 owed=0 cog=2");
    }

    static void failure(Path root) throws Exception {
        var w=new World(root);
        w.reserve();
        w.invite();
        w.hire();
        w.j.book.settle(CORE,NPC,1,64,2,null);
        byte[] before=Files.readAllBytes(w.path);
        Files.move(w.path,w.path.resolveSibling("original"));
        Files.createDirectory(w.path); // refuse atomic replacement before any edit
        reject(()->w.debit(At.COMMIT));
        require(w.coins==4 && w.j.book.quarantined() && w.j.roster.quarantined());
        Files.delete(w.path);
        Files.write(w.path,before);
        for (int pass=0;pass<2;pass++) {
            w.restart();
            require(w.j.book.account(NPC).owed()==64 && w.j.book.paidTotal(CORE)==0 && w.coins==4);
        }
        System.out.println("PASS failed intent write x2 no slot changes");
    }
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory(Path.of("build/c2"),"faults-");
        for (At at:At.values()) for (int saved=0;saved<(at.ordinal()>=At.COMMIT.ordinal()?4:1);saved++)
            payment(root,at,saved);
        hiring(root);
        history(root);
        damage(root);
        old(root);
        relocation(root);
        orphan(root);
        race(root);
        manual(root);
        failure(root);
        System.out.println("C2 MATRIX PASS");
    }
}
