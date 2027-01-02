package frontier;

import frontier.PrivatePayroll.Account;
import frontier.PrivatePayroll.State;
import frontier.SettlementResidency.Contract;
import frontier.SettlementResidency.Person;
import frontier.SettlementRoster.Town;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static frontier.SettlementResidency.Form.*;
import static frontier.SettlementResidency.Stage.SETTLED;
import static frontier.SettlementRoster.Phase.*;

/** No server. Real checkpoints, container, stack data, cadence and receipt. The coin ID is an offline substitute. */
public final class PrivateChecks {
    static final UUID OWNER=id(1),NPC=id(2),STRANGER=id(3),FARMER=id(4),CITY=id(5);
    static UUID id(int i) {return new UUID(0,i);}
    static long at(int x) {return new BlockPos(x,70,0).asLong();}
    static final long CORE=at(0),BED=at(1),WORK=at(2),CASH=at(3),TREASURY=at(4);
    static final String DIM="minecraft:overworld", CHEST="minecraft:chest";
    static final String SPUR="minecraft:iron_nugget";
    static RegistryAccess lookup;
    static Path root;
    static void check(boolean value,String what) {if(!value)throw new AssertionError(what);}
    static void reject(Runnable op) {
        try {op.run();throw new AssertionError("should reject");}
        catch(IllegalArgumentException|IllegalStateException expected) {}
    }
    static Person contract(UUID npc,UUID owner,long cash) {
        return new Person(npc,BED,WORK,CHEST,0,"warehouse_keeper",PRIVATE,SETTLED,new Contract(npc,owner,cash));
    }
    static CompoundTag title(Town t,UUID employer,long pos) {
        var data=new CompoundTag();
        data.put(PrivateEmployment.KEY,PrivateEmployment.marker(t.id(),employer,pos));
        return data;
    }
    static final class World {
        final Path path;
        SettlementJournal j;
        CompoundTag source,box;
        SimpleContainer coins=new SimpleContainer(27);
        World(String name) throws Exception {
            path=Files.createDirectories(root.resolve(name));
            restart();
        }
        void restart() throws Exception {
            j=new SettlementJournal(path.resolve("journal"),DIM,new SettlementRoster(),new SettlementPayroll());
            check(!j.roster.quarantined() && !j.book.quarantined(),"journal recovery");
            if (t()==null) {
                j.roster.addHome(j.roster.ensure(CORE,OWNER),BED);
                source=title(t(),OWNER,WORK);
                box=title(t(),OWNER,CASH);
            } else {
                var chunk=NbtIo.read(path.resolve("cash.nbt"));
                source=chunk.getCompound("Source");
                box=chunk.getCompound("Box");
                coins=new SimpleContainer(27);
                for (int i=0;i<27;i++) if (chunk.contains("Slot"+i))
                    coins.setItem(i,ItemStack.parse(lookup,chunk.getCompound("Slot"+i)).orElseThrow());
            }
        }
        void save() throws Exception {
            var n=new CompoundTag();
            n.put("Source",source); n.put("Box",box);
            for (int i=0;i<27;i++) if (!coins.getItem(i).isEmpty()) n.put("Slot"+i,coins.getItem(i).save(lookup));
            NbtIo.write(n,path.resolve("cash.nbt"));
        }
        Town t(){return j.roster.town(CORE);}
        Account a(){return t().privateAccounts.get(NPC);}
        void sign() {
            check(PrivateEmployment.unused(t(),WORK,source,true) && PrivateEmployment.unused(t(),CASH,box,true),"fresh titles");
            j.roster.signPrivate(t(),contract(NPC,OWNER,CASH));
            PrivateEmployment.bind(source,NPC); PrivateEmployment.bind(box,NPC);
            check(t().residence(NPC)==null && !t().freeHome(BED),"import barrier");
        }
        void phase(State state){j.roster.updatePrivate(t(),a(),a().transition(state));}
        PrivateEmployment.Box cash(){return new PrivateEmployment.Box(t(),a(),coins,box,SPUR);}
        void pay(){PrivatePayroll.pay(j.roster,t(),a(),cash());}
        void duty(long through) {
            for (long time=a().last()+15;time<=through;time+=15) {
                var next=j.roster.updatePrivate(t(),a(),a().observe(time,true));
                check(next.observe(time,true)==next && next.observe(time-1,true)==next,"repeat tick");
                if (next.owed()!=0) {pay();break;}
            }
        }
    }

    static void seed() throws Exception {
        var w=new World("primary");
        w.sign();
        w.save();w.restart();
        check(w.a().state()==State.ARRIVING && w.t().residences().isEmpty(),"restart before confirmation");
        w.phase(State.ACTIVE);
        check(w.t().residence(NPC).equals(contract(NPC,OWNER,CASH)) && w.t().residents().isEmpty(),"private form");
        check(w.t().treasury()==null && w.j.book.account(NPC)==null,"no treasury or municipal payroll");
        w.coins.setItem(0,new ItemStack(Items.GOLD_INGOT,7));
        var renamed=new ItemStack(Items.IRON_NUGGET,2);
        renamed.set(DataComponents.CUSTOM_NAME,Component.literal("untouchable"));
        w.coins.setItem(1,renamed);
        w.coins.setItem(26,new ItemStack(Items.IRON_NUGGET,1));
        w.duty(360);
        check(w.a().worked()==360 && w.a().paid()==0 && w.cash().receipt()==0,"no prepayment");
        w.save();w.restart();
        w.duty(375);
        check(w.a().paid()==1 && w.a().owed()==0 && w.coins.getItem(26).isEmpty(),"exact debit");
        w.pay();w.pay();
        check(w.a().paid()==1 && w.coins.getItem(0).getCount()==7 && w.coins.getItem(1).getCount()==2,"replay");
        w.duty(750);
        check(!w.a().available() && w.a().owed()==1 && w.a().paid()==1 && w.cash().receipt()==1,"shortage");
        check(w.a().observe(12000,true)==w.a(),"no extra accrual");
        w.save();
        System.out.println("C4 PASS seed: ARRIVING restart, no treasury, 360 restart, 375 paid 1, 750 debt 1, repeated tick and renamed coin");
    }

    static void reload() throws Exception {
        var w=new World("primary");
        check(w.a().paid()==1 && w.a().owed()==1 && w.cash().receipt()==1,"second process");
        check(w.t().residence(NPC).contract().employer().equals(OWNER) && w.t().residence(NPC).work()==WORK,"binding");
        reject(()->w.j.book.open(CORE,NPC,0));
        reject(()->w.j.roster.treasury(w.t(),CASH));
        reject(()->w.j.roster.removeHome(w.t(),BED));
        w.phase(State.RETIRING);
        check(w.t().residence(NPC)==null && !w.t().freeHome(BED),"retiring");
        w.save();w.restart();
        w.phase(State.CLOSED);
        w.save();w.restart();
        check(w.a().owed()==1 && !w.j.roster.knownNpc(NPC) && w.t().freeHome(BED)
                && !w.j.roster.claimed(WORK) && w.j.roster.claimed(CASH),"debt survives closure");
        var route = new CourierAccess.Binding(w.t().id(), OWNER, BlockPos.of(CORE), OWNER, CITY,
                MUNICIPAL, id(51), BlockPos.of(at(6)), BlockPos.of(CASH));
        check(!CourierAccess.dedicated(w.j.roster,new ResidentRoutineData(),route),"closed payroll destination");
        System.out.println("PASS L1 cannot deliver to a dismissed C4 employee's outstanding cash box");
        check(PrivateEmployment.unused(w.t(),WORK,w.source,true) && !PrivateEmployment.unused(w.t(),CASH,w.box,true),"reusable work only");
        reject(()->w.j.book.open(CORE,NPC,1));
        reject(()->w.j.roster.approveFarm(w.t(),NPC,BED,WORK,CHEST,1000));
        w.j.roster.approveFarm(w.t(),FARMER,BED,WORK,CHEST,1000);
        w.coins.setItem(5,new ItemStack(Items.IRON_NUGGET,4));
        var saved=w.box;
        w.box=title(w.t(),OWNER,CASH);
        reject(w::pay);
        w.box=title(w.t(),STRANGER,CASH);
        PrivateEmployment.bind(w.box,NPC);
        reject(w::pay);
        w.box=saved;
        var stale=w.a();
        w.pay();w.pay();
        reject(()->PrivatePayroll.pay(w.j.roster,w.t(),stale,w.cash()));
        check(w.coins.getItem(5).getCount()==3 && w.a().paid()==2 && w.a().owed()==0
                && !w.j.roster.claimed(CASH) && w.a().state()==State.CLOSED,"repay once");
        w.save();w.restart();w.pay();
        check(w.a().paid()==2 && w.coins.getItem(5).getCount()==3 && w.j.book.paidTotal(CORE)==0,"closed replay");
        System.out.println("C4 PASS second JVM: restored debt, RETIRING restart, CLOSED restart, free bed/work, stale and foreign boxes refused, one repayment, no municipal charge");
    }

    static void conflict() throws Exception {
        var w=new World("conflict");
        var t=w.t();
        var r=w.j.roster;
        r.treasury(t,TREASURY);
        r.addHome(t,at(5));
        r.addHome(t,at(7));
        var v=r.addVacancy(t,"warehouse_keeper",at(5),at(6),CHEST,64);
        r.reserve(t,v.id(),CITY,64,0);
        r.transition(t,CITY,PENDING,INVITED);
        r.transition(t,CITY,INVITED,HIRED);
        w.j.book.open(CORE,CITY,0);
        var farmer=r.approveFarm(t,FARMER,at(7),at(8),CHEST,0);
        farmer=r.advance(t,farmer,SettlementResidency.Stage.ARRIVING,0);
        r.advance(t,farmer,SETTLED,0);
        for (UUID npc:List.of(FARMER,CITY)) reject(()->r.signPrivate(t,contract(npc,OWNER,CASH)));
        for (long pos:List.of(WORK,BED,TREASURY,at(6),at(8))) reject(()->r.signPrivate(t,contract(NPC,OWNER,pos)));
        reject(()->r.signPrivate(t,contract(NPC,STRANGER,CASH)));
        check(!PrivateEmployment.unused(t,CASH,w.box,false),"preloaded cash");
        check(!PrivateEmployment.unused(t,WORK,w.source,false),"preloaded work");
        check(!PrivateEmployment.unused(t,CASH,new CompoundTag(),true),"unmarked");
        check(!PrivateEmployment.unused(t,CASH,w.source,true),"moved title");
        check(!PrivateEmployment.unused(t,CASH,title(t,STRANGER,CASH),true),"other employer");
        check(PrivateEmployment.foreign(w.box,STRANGER) && !PrivateEmployment.foreign(w.box,OWNER),"personal access");
        w.sign();w.phase(State.ACTIVE);
        check(!PrivateEmployment.bound(t,w.a(),WORK,new CompoundTag()),"replaced work");
        check(!PrivateEmployment.bound(t,w.a(),WORK,w.box),"cash is not work");
        check(t.independent(FARMER)!=null && t.residence(CITY).form()==MUNICIPAL && t.residence(NPC).form()==PRIVATE,"three forms");
        w.duty(375);
        check(w.a().owed()==1 && w.j.book.account(FARMER)==null && w.j.book.account(NPC)==null && w.j.book.accounts(CORE).size()==1,"no fallback");
        check(w.j.book.settle(CORE,CITY,1,64,2,null)==SettlementPayroll.Outcome.UNPAID,"city short");
        w.coins.setItem(3,new ItemStack(Items.IRON_NUGGET,2));
        w.pay();w.pay();
        check(w.a().available() && w.j.book.account(CITY).owed()==64 && w.coins.getItem(3).getCount()==1,"separate payer");
        w.save();w.restart();
        check(w.j.consistent(w.t()) && w.t().residences().size()==3,"mixed restart");
        var tag=w.j.roster.save(new CompoundTag(),null);
        var row=tag.getList("Towns",10).getCompound(0).getList("PrivateAccounts",10).getCompound(0);
        row.putLong("Paid",2);
        check(SettlementRoster.load(tag,null).quarantined(),"invalid wages");
        System.out.println("C4 PASS coexistence: no conversions or shared anchors, no preloaded chest, private debt repaid while municipal debt=64, independent unpaid, invalid NBT held");
    }

    static void interrupted() throws Exception {
        var w=new World("torn");
        w.sign();w.phase(State.ACTIVE);
        w.duty(375);
        w.coins.setItem(4,new ItemStack(Items.IRON_NUGGET,5));
        w.box.getCompound(PrivateEmployment.KEY).putLong("Paid",3);
        reject(w::pay);
        w.box.getCompound(PrivateEmployment.KEY).putLong("Paid",0);
        check(w.cash().debitOne(1),"crash after debit");
        w.save();w.restart();w.pay();
        check(w.coins.getItem(4).getCount()==4 && w.a().paid()==1 && w.a().owed()==0,"newer receipt");
        w.duty(750);
        check(w.a().paid()==2 && w.coins.getItem(4).getCount()==3,"next period");
        w.restart();
        check(w.cash().receipt()==1 && w.a().paid()==2,"older chunk");
        w.pay();
        check(w.coins.getItem(4).getCount()==4 && w.a().paid()==2,"no duplicate debit on rollback");
        check(w.a().observe(8000,true).worked()==0 && w.a().observe(765,false).worked()==0,"no catchup");
        System.out.println("C4 PASS interruption: future receipt rejected, matching newer receipt credited once, older chunk never debited twice, gap skipped");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        root=Path.of(args[1]);
        if ("c4Seed".equals(args[0])) seed();
        else {reload(); conflict(); interrupted();}
    }
}
