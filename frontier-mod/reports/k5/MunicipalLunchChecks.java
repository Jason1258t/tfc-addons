package frontier;

import frontier.LunchLedger.Phase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Real settlement journal and K2 sale fence, vanilla stand-ins for food and spurs. */
public final class MunicipalLunchChecks {
    static final UUID WORKER=new UUID(12,1), OWNER=new UUID(12,2), MEAL=new UUID(12,3), TICKET=new UUID(12,4);
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static void deny(Runnable action) {
        try { action.run(); throw new AssertionError("not denied"); }
        catch (IllegalArgumentException | IllegalStateException expected) {}
    }
    static int denomination(ItemStack stack) { return stack.is(Items.EMERALD) ? 5 : -1; }
    static SettlementJournal restore(Path file) {
        var j=new SettlementJournal(file,"minecraft:overworld",new SettlementRoster(),new SettlementPayroll());
        check(!j.roster.quarantined() && !j.book.quarantined());
        return j;
    }
    static void advance(SettlementPayroll book,Phase phase,CompoundTag item) {
        var w=book.wallet(WORKER);
        book.updateLunch(book.account(WORKER),w,4,w.lunches().advance(phase,item));
    }
    static void debt() {
        var book=new SettlementPayroll();
        book.open(0,WORKER,0);
        book.settle(0,WORKER,1,64,2,null);
        var a=book.account(WORKER);
        var w=book.wallet(WORKER);
        var four=w.view(a,4);
        check(four.owed()==64 && four.wages()==0 && four.balance()==4);
        deny(()->w.lunches().begin(TICKET,MEAL,1,6,four.balance()));
        var walk=w.lunches().begin(TICKET,MEAL,1,6,w.view(a,8).balance());
        book.updateLunch(a,w,8,walk);
        var before=book.wallet(WORKER);
        var charge=walk.advance(Phase.PAYING,new CompoundTag());
        deny(()->book.updateLunch(a,before,4,charge));
        book.updateLunch(a,before,8,charge);
        var paid=book.wallet(WORKER).view(a,8);
        check(paid.owed()==64 && paid.balance()==2 && paid.surveySpent()==6 && paid.wageSpent()==0);
        check(book.account(WORKER)==a && book.paidTotal(0)==0);
    }
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        debt();
        var lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var dir=Files.createTempDirectory(Path.of("build/k5"),"wallet-");
        var file=dir.resolve("settlement");
        var j=restore(file);
        var t=j.roster.ensure(0,OWNER);
        j.roster.treasury(t,1);
        j.roster.addHome(t,2);
        var v=j.roster.addVacancy(t,"artisan",2,3,"minecraft:chest",64);
        j.roster.reserve(t,v.id(),WORKER,64,0);
        j.roster.transition(t,WORKER,SettlementRoster.Phase.PENDING,SettlementRoster.Phase.INVITED);
        j.book.open(0,WORKER,0);
        j.roster.transition(t,WORKER,SettlementRoster.Phase.INVITED,SettlementRoster.Phase.HIRED);
        var unpaid=j.book.account(WORKER);
        var chest=new SimpleContainer(27);
        chest.setItem(0,new ItemStack(Items.EMERALD,64));
        var evidence=j.evidence(t);
        check(evidence.check(j,new CompoundTag(),false));
        var proof=new AtomicReference<CompoundTag>();
        var debit=new PayrollEvidence.Intent(WORKER,v.id(),1,10,64,new int[]{0,5,64,64});
        evidence.pay(j,debit,()->chest.getItem(0).shrink(64),proof::set);
        var wage=j.book.account(WORKER);
        var old=j.book.save(new CompoundTag(),null);
        check(chest.isEmpty() && old.getInt("Schema")==1 && !old.contains("Wallets")
                && !SettlementPayroll.load(old,null).quarantined());
        var snapshot=j.book.writeSnapshot(j.book.snapshot(0,OWNER));
        var w=j.book.wallet(WORKER);
        check(w.view(wage,4).balance()==68 && w.view(wage,4).balance()==68);
        var walk=w.lunches().begin(TICKET,MEAL,5,6,68);
        deny(()->j.book.updateLunch(unpaid,w,4,walk));
        j.book.updateLunch(wage,w,4,walk);
        var walking=j.book.wallet(WORKER);
        deny(()->j.book.updateLunch(wage,w,4,walk));
        deny(()->walking.view(unpaid,4));
        deny(()->walking.view(wage,0));
        check(walking.view(wage,4).balance()==68);
        deny(()->j.book.updateLunch(wage,walking,4,walk.advance(Phase.PAYING,new CompoundTag()).advance(Phase.PAID,proof.get())));
        var pantry=new FarmStore.Port(new SimpleContainer(27),new CompoundTag(),()->{});
        var image=FarmInventory.copy(pantry.container(),27,MunicipalLunchChecks::denomination);
        image.put(new ItemStack(Items.MUSHROOM_STEW),0,1);
        image.put(new ItemStack(Items.MUSHROOM_STEW),1,2);
        var changes=image.changes(pantry.container(),lookup);
        image.apply(pantry.container(),changes,lookup);
        RestaurantCounter.prepare(pantry.data(),MEAL,changes);
        var till=new RestaurantCounter(MEAL,pantry,lookup,dir,MunicipalLunchChecks::denomination,
                stack->stack.is(Items.MUSHROOM_STEW),stack->stack.is(Items.BOWL));
        check(till.open().available()==2);
        var bag=new SimpleContainer(36);
        bag.setItem(0,new ItemStack(Items.EMERALD,6));
        var customer=new FarmStore.Port(bag,new CompoundTag(),()->{});
        var failed=dir.resolve("crash");
        Files.copy(file,failed);
        var split=restore(failed);
        Files.move(failed,dir.resolve("previous"));
        Files.createDirectory(failed); // force journal replacement failure inside the sale callback
        var blocked=new RestaurantCounter(MEAL,pantry,lookup,dir.resolve("held"),MunicipalLunchChecks::denomination,
                stack->stack.is(Items.MUSHROOM_STEW),stack->stack.is(Items.BOWL));
        deny(()->blocked.transact(customer,WORKER,TICKET,false,()->advance(split.book,Phase.PAYING,new CompoundTag())));
        check(split.book.quarantined() && split.roster.quarantined() && bag.countItem(Items.EMERALD)==6
                && pantry.container().countItem(Items.EMERALD)==0 && blocked.menu().available()==2);
        deny(()->blocked.transact(customer,WORKER,TICKET,false));
        check(till.transact(customer,WORKER,TICKET,false,()->{
            check(pantry.container().countItem(Items.EMERALD)==0);
            advance(j.book,Phase.PAYING,new CompoundTag());
            var held=restore(file).book;
            check(held.wallet(WORKER).lunches().phase()==Phase.PAYING
                    && held.wallet(WORKER).view(held.account(WORKER),4).balance()==62);
            deny(()->held.wallet(WORKER).lunches().cancel());
        }).equals("OK"));
        var dish=bag.getItem(0);
        advance(j.book,Phase.PAID,(CompoundTag)dish.save(lookup));
        var resumed=restore(file);
        var book=resumed.book;
        var paid=book.wallet(WORKER);
        check(resumed.evidence(resumed.roster.town(0)).check(resumed,proof.get(),false)
                && book.writeSnapshot(book.snapshot(0,OWNER)).equals(snapshot)
                && paid.view(wage,4).equals(new MunicipalLunch.Wallet(64,0,4,2,4))
                && ItemStack.matches(ItemStack.parse(lookup,paid.lunches().cargo()).orElseThrow(),dish));
        deny(()->paid.view(wage,0));
        deny(()->till.transact(customer,OWNER,TICKET,false));
        check(till.transact(customer,WORKER,TICKET,false).equals("REPLAY"));
        advance(book,Phase.EATING,new CompoundTag());
        advance(book,Phase.EATEN,new CompoundTag());
        RestaurantCounter.eaten(customer.data(),dish);
        bag.setItem(0,new ItemStack(Items.BOWL));
        check(till.transact(customer,WORKER,TICKET,true).equals("OK"));
        advance(book,Phase.DONE,new CompoundTag());
        check(till.transact(customer,WORKER,TICKET,true).equals("REPLAY") && bag.isEmpty()
                && pantry.container().countItem(Items.EMERALD)==6 && pantry.container().countItem(Items.BOWL)==1);
        var done=restore(file).book;
        var wallet=done.wallet(WORKER);
        check(done.claimed(TICKET) && !wallet.lunches().pending() && wallet.view(wage,8).balance()==66
                && wallet.view(wage,8).surveySpent()==4 && done.account(WORKER).equals(wage));
        deny(()->wallet.lunches().begin(UUID.randomUUID(),MEAL,5,6,62));
        deny(()->done.updateLunch(done.account(WORKER),wallet,4,walk));
        var bad=done.save(new CompoundTag(),null);
        check(bad.getInt("Schema")==2 && snapshot.getInt("Schema")==1);
        bad.getList("Wallets",Tag.TAG_COMPOUND).getCompound(0).putLong("SurveySpent",5);
        check(SettlementPayroll.load(bad,null).quarantined());
        bad.remove("Wallets");
        check(SettlementPayroll.load(bad,null).quarantined());
        System.out.println("K5 PASS wages=64 survey=4 surveySpent=4 wageSpent=2 balance=62 recovery=held replay=stable");
    }
}
