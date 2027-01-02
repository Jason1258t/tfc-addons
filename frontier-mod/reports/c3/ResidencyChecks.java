package frontier;

import frontier.SettlementResidency.Contract;
import frontier.SettlementResidency.Person;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import static frontier.SettlementResidency.Form.*;
import static frontier.SettlementResidency.Stage.*;
import static frontier.SettlementRoster.Phase.*;

/** Real journal and NBT, synthetic world observations and Easy NPC callback. No server required. */
public class ResidencyChecks {
    static final UUID OWNER=new UUID(1,1), FARMER=new UUID(2,2), WORKER=new UUID(3,3), PRIVATE_NPC=new UUID(4,4);
    static final String CHEST="minecraft:chest", DIM="minecraft:overworld";
    static long at(int x) { return new BlockPos(x,70,0).asLong(); }
    static final long CORE=at(0),BED=at(1),WORK=at(2),TREASURY=at(3);
    static void require(boolean valid) { if (!valid) throw new AssertionError(); }
    static void reject(Runnable op) {
        try { op.run(); throw new AssertionError("not rejected"); }
        catch (IllegalStateException | IllegalArgumentException expected) {}
    }
    static CompoundTag image(SettlementData data) { return data.save(new CompoundTag(),null); }

    static class World {
        final Path path;
        SettlementJournal j;
        CompoundTag roster,book;
        World(Path root) throws Exception {
            path=Files.createTempDirectory(root,"case-").resolve("journal");
            j=new SettlementJournal(path,DIM,new SettlementRoster(),new SettlementPayroll());
            j.roster.addHome(j.roster.ensure(CORE,OWNER),BED);
            save();
        }
        SettlementRoster.Town town() { return j.roster.town(CORE); }
        void save() { roster=image(j.roster); book=image(j.book); }
        void restart() {
            j=new SettlementJournal(path,DIM,SettlementRoster.load(roster,null),SettlementPayroll.load(book,null));
            require(!j.roster.quarantined() && !j.book.quarantined());
        }
        Person approve() { return j.roster.approveFarm(town(),FARMER,BED,WORK,CHEST,1); }
        SettlementRoster.Vacancy vacancy(long bed,long work) {
            return j.roster.addVacancy(town(),"husbandry",bed,work,CHEST,512);
        }
        void tick(Probe probe) {
            var t=town();
            var p=t.immigration.next(t);
            if (p!=null) t.immigration.observe(j.roster,t,p,probe.now+=20,probe);
        }
        void noPayroll() {
            require(town().treasury()==null && town().vacancies().isEmpty() && town().residents().isEmpty());
            require(j.roster.next()==null && j.consistent(town()));
            var before=image(j.book);
            j.importLegacy(town(),4);
            reject(()->j.book.open(CORE,FARMER,0));
            for (int day=1;day<=30;day++)
                require(j.book.settle(CORE,FARMER,day,64,2,day%2==0?64L:null)==SettlementPayroll.Outcome.SKIPPED);
            require(!j.book.held(CORE) && !j.book.hasBook(CORE) && !j.book.used(FARMER)
                    && j.book.paidTotal(CORE)==0 && image(j.book).equals(before));
        }
    }

    static class Probe implements SettlementImmigration.Arrival {
        int now,imports;
        boolean market=true,bed=true,accessible=true,owned,live,crash;
        CompoundTag chest=new CompoundTag();
        public boolean ready() { return market && bed && accessible && SettlementImmigration.owns(chest,FARMER); }
        public void spawn() {
            imports++;
            if (crash) throw new Interrupted();
        }
        public boolean confirmed() { return ready() && owned && live; }
        void consent() {
            SettlementImmigration.requireEmpty(true,chest);
            SettlementImmigration.stamp(chest,FARMER);
        }
    }
    static class Interrupted extends Error {}

    static void arrival(Path root) throws Exception {
        var w=new World(root);
        var probe=new Probe();
        var p=w.approve();
        require(p.stage()==APPROVED && w.town().independent(FARMER)==null);
        w.noPayroll();
        w.restart();
        w.tick(probe); w.tick(probe);
        require(probe.chest.isEmpty() && probe.imports==0);
        reject(()->SettlementImmigration.requireEmpty(false,probe.chest));
        probe.chest.putString("FrontierFarmOwner","damaged");
        reject(probe::consent);
        w.tick(probe);
        probe.chest.putUUID("FrontierFarmOwner",WORKER);
        reject(probe::consent);
        w.tick(probe); w.tick(probe);
        require(probe.imports==0 && probe.chest.getUUID("FrontierFarmOwner").equals(WORKER));
        probe.chest=new CompoundTag();
        probe.consent();
        require(probe.chest.getUUID("FrontierFarmOwner").equals(FARMER));
        reject(()->SettlementImmigration.stamp(probe.chest,WORKER));
        w.tick(probe);
        probe.market=false; w.tick(probe);
        probe.market=true; w.tick(probe);
        probe.bed=false; w.tick(probe);
        probe.bed=true; probe.accessible=false; w.tick(probe);
        probe.accessible=true; w.tick(probe);
        w.restart(); w.tick(probe);
        require(probe.imports==0 && w.town().settler(FARMER).stage()==APPROVED);
        probe.crash=true;
        try { w.tick(probe); throw new AssertionError("cut missed"); } catch (Interrupted expected) {}
        for(int i=0;i<2;i++) {
            w.restart();
            require(w.town().settler(FARMER).stage()==ARRIVING && w.town().independent(FARMER)==null);
            reject(()->w.j.roster.cancelFarm(w.town(),FARMER));
            reject(()->w.j.roster.removeHome(w.town(),BED));
            w.j.roster.release(w.town(),FARMER);
            w.tick(probe);
            probe.live=true; w.tick(probe);
            require(probe.imports==1 && w.town().independent(FARMER)==null && !w.town().freeHome(BED));
            w.noPayroll();
        }
        probe.owned=true;
        var marked=probe.chest;
        probe.chest=new CompoundTag(); w.tick(probe);
        require(w.town().independent(FARMER)==null && probe.chest.isEmpty());
        probe.chest=marked; w.tick(probe);
        for (int i=0;i<2;i++) {
            w.restart(); probe.live=false; w.tick(probe);
            var farmer=w.town().independent(FARMER);
            require(farmer!=null && farmer.bed()==BED && farmer.work()==WORK && farmer.profession().equals("farmer"));
            require(farmer.contract()==null && FARMER.equals(farmer.lotOwner()) && w.town().residences().size()==1);
            require(w.j.roster.townOf(FARMER)==w.town() && w.town().resident(FARMER)==null && probe.imports==1);
            w.noPayroll(); w.save();
        }
        System.out.println("C3 PASS consent, foreign/missing marker, interest, interrupted import x2, UUID recovery x2, 30 days without payroll");
    }

    static void competition(Path root) throws Exception {
        var w=new World(root);
        var t=w.town();
        var r=w.j.roster;
        r.treasury(t,TREASURY);
        var p=w.approve();
        reject(()->w.vacancy(BED,at(5)));
        r.addHome(t,at(4));
        reject(()->w.vacancy(at(4),WORK));
        reject(()->r.treasury(t,WORK));
        var b=r.ensure(at(8),WORKER);
        r.addHome(b,at(9));
        reject(()->r.approveFarm(b,WORKER,at(9),WORK,CHEST,2));
        reject(()->r.approveFarm(b,FARMER,at(9),at(10),CHEST,2));
        reject(()->w.j.book.open(b.core(),FARMER,4));
        r.cancelFarm(t,FARMER);
        require(!r.knownNpc(FARMER) && t.freeHome(BED));
        reject(()->r.advance(t,p,ARRIVING,2));
        var v=w.vacancy(BED,WORK);
        reject(()->r.approveFarm(t,FARMER,BED,at(5),CHEST,2));
        reject(()->r.approveFarm(t,FARMER,at(4),WORK,CHEST,2));
        r.approveFarm(t,FARMER,at(4),at(5),CHEST,2);
        reject(()->r.move(t,v.id(),at(4)));
        reject(()->r.reserve(t,v.id(),FARMER,512,3));
        require(r.inhabitant(t,v.id())==null && r.townOf(FARMER)==t && !t.freeHome(BED));
        w.restart();
        require(w.town().vacancies().size()==1 && !w.town().freeHome(at(4)) && !w.town().freeHome(BED));
        System.out.println("C3 PASS last bed and work in both orders, cancellation, stale claim, other town, treasury and move conflicts");
    }

    static CompoundTag row(CompoundTag root,String list) {
        return root.getList("Towns",Tag.TAG_COMPOUND).getCompound(0).getList(list,Tag.TAG_COMPOUND).getCompound(0);
    }
    static void corrupt(CompoundTag original,Consumer<CompoundTag> edit) {
        var tag=original.copy(); edit.accept(tag);
        var roster=SettlementRoster.load(tag,null);
        require(roster.quarantined() && image(roster).equals(tag));
    }
    static Person privatePerson(UUID player,long source) {
        return new Person(PRIVATE_NPC,at(6),at(7),CHEST,3,"farmer",PRIVATE,SETTLED,
                new Contract(PRIVATE_NPC,player,source));
    }
    static void contracts(Path root) throws Exception {
        var w=new World(root);
        w.j.roster.treasury(w.town(),TREASURY);
        var v=w.vacancy(BED,WORK);
        w.j.roster.reserve(w.town(),v.id(),WORKER,512,1);
        w.j.roster.transition(w.town(),WORKER,PENDING,INVITED);
        w.j.atomic(()->{
            w.j.book.open(CORE,WORKER,0);
            w.j.roster.transition(w.town(),WORKER,INVITED,HIRED);
        });
        w.save();
        require(w.roster.getInt("Schema")==1 && !row(w.roster,"Residents").contains("Form"));
        w.restart();
        var t=w.town();
        var r=w.j.roster;
        require(t.residence(WORKER).form()==MUNICIPAL && t.residence(WORKER).contract().employer().equals(t.id()));
        r.addHome(t,at(6));
        reject(()->r.registerPrivate(t,privatePerson(t.id(),at(8))));
        reject(()->r.registerPrivate(t,privatePerson(OWNER,TREASURY)));
        reject(()->new Person(PRIVATE_NPC,at(6),at(7),CHEST,3,"farmer",PRIVATE,SETTLED,new Contract(PRIVATE_NPC,OWNER,null)));
        var employee=r.registerPrivate(t,privatePerson(OWNER,at(8)));
        reject(()->r.treasury(t,at(8)));
        reject(()->w.j.book.open(CORE,PRIVATE_NPC,1));
        require(!t.municipal(PRIVATE_NPC,v.id()) && t.independent(PRIVATE_NPC)==null);
        r.addHome(t,at(4));
        r.approveFarm(t,FARMER,at(4),at(5),CHEST,2);
        var probe=new Probe(); probe.consent(); probe.live=probe.owned=true;
        w.tick(probe); w.tick(probe);
        w.restart();
        var loaded=w.town();
        require(loaded.residence(PRIVATE_NPC).equals(employee) && employee.contract().employer().equals(OWNER)
                && employee.contract().privateChest()==at(8) && employee.lotOwner()==null);
        require(loaded.residences().size()==3 && loaded.residents().size()==1 && loaded.independent(FARMER)!=null);
        require(!loaded.municipal(FARMER,v.id()) && loaded.municipal(WORKER,v.id()) && !loaded.municipal(WORKER,FARMER));
        require(loaded.resident(FARMER)==null && loaded.resident(PRIVATE_NPC)==null && w.j.consistent(loaded));
        require(w.j.book.accounts(CORE).size()==1 && w.j.book.account(WORKER)!=null && !w.j.book.held(CORE));
        var tag=image(w.j.roster);
        require(tag.getInt("Schema")==2 && row(tag,"Residents").getUUID("Employer").equals(loaded.id()));
        corrupt(tag,n->n.putInt("Schema",1));
        corrupt(tag,n->row(n,"Residents").putUUID("Employer",OWNER));
        corrupt(tag,n->row(n,"Settlers").putLong("PrivateChest",TREASURY));
        corrupt(tag,n->row(n,"Settlers").remove("Employer"));
        corrupt(tag,n->row(n,"Settlers").putLong("Work",WORK));
        corrupt(tag,n->n.getList("Towns",10).getCompound(0).getList("Settlers",10).getCompound(1).putUUID("LotOwner",OWNER));
        corrupt(tag,n->n.getList("Towns",10).getCompound(0).getList("Settlers",10).getCompound(1).putUUID("Employer",OWNER));
        corrupt(tag,n->n.getList("Towns",10).getCompound(0).remove("Settlers"));
        System.out.println("C3 PASS C2 municipal migration, private payer+chest, 3 forms, foreign contract denial, 8 corruptions quarantined");
    }

    static void mixedTown(Path root) throws Exception {
        var w=new World(root);
        var t=w.town();
        w.j.roster.treasury(t,TREASURY);
        w.j.book.hold(CORE);
        // An earlier stalled arrival cannot monopolize the town's immigration cursor.
        w.j.roster.addHome(t,at(4));
        var pending=w.j.roster.approveFarm(t,WORKER,at(4),at(5),CHEST,1);
        w.j.roster.advance(t,pending,ARRIVING,2);
        w.approve();
        var probe=new Probe(); probe.consent();
        for (int i=0;i<4;i++) {
            var p=t.immigration.next(t);
            probe.owned=probe.live=p.npc().equals(FARMER);
            t.immigration.observe(w.j.roster,t,p,20L*(i+1),probe);
        }
        w.restart();
        require(probe.imports==1 && w.town().independent(FARMER)!=null && w.town().independent(WORKER)==null);
        require(w.j.book.held(CORE) && w.j.book.accounts(CORE).isEmpty() && w.j.book.paidTotal(CORE)==0);
        require(w.town().settler(WORKER).stage()==ARRIVING);
        var id=new VisitorIdentity(FARMER,w.town().owner(),DIM,BlockPos.of(CORE));
        var other=new VisitorIdentity(FARMER,FARMER,DIM,BlockPos.of(CORE));
        require(id.matches(FARMER,id.marker(),DIM) && !id.matches(FARMER,other.marker(),DIM));
        System.out.println("C3 PASS delayed neighbour, market owner marker distinct from lot owner, existing HELD preserved");
    }

    static void failClosed(Path root) throws Exception {
        var w=new World(root);
        w.approve();
        var probe=new Probe(); probe.consent();
        w.tick(probe);
        var saved=Files.move(w.path,w.path.resolveSibling("good"));
        Files.createDirectory(w.path);
        reject(()->w.tick(probe));
        require(w.j.roster.quarantined() && w.j.book.quarantined() && probe.imports==0);
        Files.delete(w.path);
        Files.move(saved,w.path);
        w.restart();
        require(w.town().settler(FARMER).stage()==APPROVED);
        w.tick(probe);
        require(probe.imports==0);
        probe.live=probe.owned=true;
        w.tick(probe);
        require(w.town().independent(FARMER)!=null && probe.imports==1);
        // Conflicting historical saved data must never import an independent resident as a paid hire.
        var roster=new SettlementRoster();
        var town=roster.ensure(CORE,OWNER);
        roster.addHome(town,BED);
        roster.approveFarm(town,FARMER,BED,WORK,CHEST,1);
        var book=new SettlementPayroll();
        book.open(CORE,FARMER,0);
        var broken=new SettlementJournal(root.resolve("conflict"),DIM,roster,book);
        require(broken.roster.quarantined() && broken.book.quarantined());
        System.out.println("C3 PASS failed journal before spawn, confirmed single recovery, payroll conflict quarantined");
    }

    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory(Path.of("build/c3"),"journals-");
        arrival(root);
        competition(root);
        contracts(root);
        failClosed(root);
        mixedTown(root);
    }
}
