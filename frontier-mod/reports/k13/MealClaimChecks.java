package frontier;

import static frontier.KeeperOrderChecks.*;
import frontier.FarmStore.Port;
import frontier.KitchenAccess.Binding;
import frontier.LunchLedger.Phase;
import frontier.PrivatePayroll.Account;
import frontier.Supper.Reservation;
import frontier.Supper.Ticket;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

/** Start with the actual K11 PAID checkpoint. Only the expiry predicate and ingredients are stand-ins. */
public final class MealClaimChecks {
    static final UUID TILL=id(100), MEAL=id(101), NEW=id(102);

    static void checkDismissal(LunchLedger ledger,boolean outstanding,boolean allowed) {
        var book=LunchLedger.read(ledger.write());
        check(book.outstanding()==outstanding && !book.claims().isEmpty()==outstanding);
        if (allowed) {
            book.requireDismissal();
            MealClaims.requireCookDismissal(book,id->true);
        } else {
            deny(book::requireDismissal);
            deny(()->MealClaims.requireCookDismissal(book,id->true));
        }
        MealClaims.requireCookDismissal(book,id->false);
    }

    /** Automatic departures still archive the unmet claim after detailed contracts age out. */
    static void emergency() {
        var payroll=new SettlementPayroll();
        long core=CORE.asLong();
        payroll.open(core,ARTISAN,0);
        payroll.settle(core,ARTISAN,1,6,2,6L);
        var account=payroll.account(ARTISAN);
        var book=LunchLedger.EMPTY.begin(TICKET,ORDER,2,6,6,true);
        payroll.updateLunch(account,payroll.wallet(ARTISAN),0,book);
        book=book.advance(Phase.PAYING,new CompoundTag());
        payroll.updateLunch(account,payroll.wallet(ARTISAN),0,book);
        var dish=new CompoundTag();
        dish.putString("id","minecraft:mushroom_stew");
        book=book.advance(Phase.PAID,dish);
        payroll.updateLunch(account,payroll.wallet(ARTISAN),0,book);
        book=book.spoiled(TILL,0);
        payroll.updateLunch(account,payroll.wallet(ARTISAN),0,book);
        checkDismissal(book,true,false);
        payroll.reason(core,ARTISAN,SettlementPayroll.Reason.DIED);
        payroll.releaseOne(core,ARTISAN);
        check(payroll.account(ARTISAN).status()==SettlementPayroll.Status.CLOSED);
        for (int i=0;i<SettlementPayroll.MAX_CLOSED_PER_TOWN;i++) {
            payroll.open(core,id(500+i),0);
            payroll.releaseOne(core,id(500+i));
        }
        var restored=SettlementPayroll.load(payroll.save(new CompoundTag(),null),null);
        check(!restored.quarantined() && restored.used(ARTISAN) && restored.account(ARTISAN)==null);
        check(restored.wallet(ARTISAN).lunches().equals(book) && restored.claimed(TICKET));

        // A later paid meal or a settled second claim may not hide the first debt.
        var again=book.begin(NEW,MEAL,24000,6,6,true).advance(Phase.PAYING,new CompoundTag()).advance(Phase.PAID,dish);
        var two=again.spoiled(TILL,0);
        check(two.claims().size()==2);
        var one=two.refund(NEW);
        checkDismissal(one,true,false);
        deny(()->MealClaims.requireCookDismissal(one,ORDER::equals));
        MealClaims.requireCookDismissal(one,MEAL::equals);
        checkDismissal(one.refund(TICKET),false,true);
        var later=again.advance(Phase.EATING,new CompoundTag()).advance(Phase.EATEN,new CompoundTag())
                .advance(Phase.DONE,new CompoundTag());
        checkDismissal(later,true,false);
        checkDismissal(later.refund(TICKET),false,true);
    }

    static void municipal() {
        var payroll=new SettlementPayroll();
        payroll.open(CORE.asLong(),ARTISAN,0);
        payroll.settle(CORE.asLong(),ARTISAN,1,2L,2,2L);
        var wages=payroll.account(ARTISAN);
        var w=MunicipalWallet.EMPTY;
        var empty=new CompoundTag();
        var dish=new CompoundTag();
        dish.putString("id","minecraft:mushroom_stew");
        w=w.update(wages,4,w.lunches().begin(TICKET,ORDER,2,6,6,true));
        w=w.update(wages,4,w.lunches().advance(Phase.PAYING,empty));
        w=w.update(wages,4,w.lunches().advance(Phase.PAID,dish));
        w=w.update(wages,4,w.lunches().advance(Phase.EATING,empty));
        var debt=w.update(wages,4,w.lunches().spoiled(TILL,0));
        check(debt.view(wages,4).balance()==0 && debt.lunches().spent()==6);
        var refund=debt.update(wages,4,debt.lunches().refund(TICKET));
        var view=refund.view(wages,4);
        check(view.refunds()==6 && view.balance()==6 && view.wageSpent()==2 && view.surveySpent()==4);
        check(MunicipalWallet.read(refund.write(ARTISAN)).equals(refund));
        deny(()->refund.update(wages,4,refund.lunches()));
        deny(()->refund.lunches().begin(NEW,MEAL,24000,6,6,true,TICKET));
        var next=refund.update(wages,4,refund.lunches().begin(NEW,MEAL,24000,6,6,true));
        next=next.update(wages,4,next.lunches().advance(Phase.PAYING,empty));
        check(next.view(wages,4).balance()==0 && next.lunches().spent()==6);
    }

    static void resume(Path file) throws Exception {
        var root=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
        var job=KitchenJob.load(root.getCompound("Job"),lookup);
        var chest=chest();
        chest.loadCustomOnly(root.getCompound("Chest"),lookup);
        var paid=Account.read(root.getCompound("Account"));
        var counter=till(chest,file,PRIVATE);
        var dish=ItemStack.parse(lookup,paid.lunches().cargo()).orElseThrow();
        var forged=dish.copy();
        CustomData.update(DataComponents.CUSTOM_DATA,forged,n->n.putBoolean("extra",true));
        var moved=new AtomicBoolean();
        Runnable move=()->check(moved.compareAndSet(false,true));
        deny(()->counter.returnSpoiled(KEEPER,TICKET,0,TILL,dish,ItemStack::copy,s->false,move));
        deny(()->counter.returnSpoiled(ARTISAN,TICKET,0,TILL,dish,ItemStack::copy,s->true,move));
        deny(()->counter.returnSpoiled(KEEPER,TICKET,0,TILL,forged,ItemStack::copy,s->true,move));
        deny(()->counter.returnSpoiled(KEEPER,TICKET,0,TILL,ItemStack.EMPTY,ItemStack::copy,s->true,move));
        for (int i=0;i<27;i++) if (chest.getItem(i).isEmpty()) chest.setItem(i,new ItemStack(Items.STONE));
        deny(()->counter.returnSpoiled(KEEPER,TICKET,0,TILL,dish,ItemStack::copy,s->true,move));
        check(!moved.get() && counter.outstanding(TICKET,KEEPER));
        for (int i=0;i<27;i++) if (chest.getItem(i).is(Items.STONE)) chest.setItem(i,ItemStack.EMPTY);
        counter.returnSpoiled(KEEPER,TICKET,0,TILL,dish,ItemStack::copy,s->true,move);
        var debt=paid.lunch(paid.lunches().spoiled(TILL,0));
        var guard=file.resolveSibling(file.getFileName()+".guard");
        RestaurantCounter.verifiedReturn(guard,ORDER,0,KEEPER,TICKET,TILL);
        deny(()->RestaurantCounter.verifiedReturn(guard,ORDER,0,KEEPER,TICKET,id(777)));
        deny(()->counter.returnSpoiled(KEEPER,TICKET,0,TILL,dish,ItemStack::copy,s->true,move));
        check(moved.get() && counter.inspect(ItemStack::copy).returned()==1 && MealClaims.till(chest).equals(TILL)
                && chest.countItem(Items.MUSHROOM_STEW)==1 && chest.countItem(Items.EMERALD)==6 && chest.countItem(Items.BOWL)==0);
        check(Account.read(debt.write()).equals(debt) && !debt.lunches().pending() && debt.balance()==0
                && debt.lunches().receipts().getLast().spoiled());
        var reimbursed=debt.lunch(debt.lunches().refund(TICKET));
        check(reimbursed.paid()==6 && reimbursed.balance()==6);
        deny(()->reimbursed.lunches().refund(TICKET));
        deny(()->debt.lunches().begin(NEW,MEAL,2,6,0,true,id(999)));
        var booking=debt.lunch(debt.lunches().begin(NEW,MEAL,2,6,0,true,TICKET));
        check(booking.lunch(booking.lunches().cancel()).equals(debt));
        deny(()->booking.lunches().refund(TICKET));
        var replacement=new Reservation(new Ticket(KEEPER,NEW),null,6,true,true,TICKET);
        check(Reservation.read(replacement.write()).equals(replacement));
        var b=new Binding(MEAL,TOWN,OWNER,COOK,JOB,CORE,POT,STORE,true,replacement);
        var data=chest.getPersistentData();
        job.begin(b,data);
        job.advance(data,KitchenJob.Phase.DONE);
        var prepared=new ItemStack(Items.MUSHROOM_STEW);
        RestaurantCounter.identify(prepared,replacement.first());
        var image=FarmInventory.copy(chest,27,KeeperOrderChecks::denomination);
        image.put(prepared,0,27);
        var changes=image.changes(chest,lookup);
        image.apply(chest,changes,lookup);
        RestaurantCounter.prepare(data,MEAL,changes,replacement);
        var next=new RestaurantCounter(MEAL,new Port(chest,data,chest::setChanged),lookup,guard,
                KeeperOrderChecks::denomination,s->s.is(Items.MUSHROOM_STEW),s->s.is(Items.BOWL),replacement);
        var bag=new SimpleContainer(36);
        var customer=new Port(bag,new CompoundTag(),()->{});
        check(next.transact(customer,KEEPER,NEW,false).equals("OK"));
        check(next.transact(customer,KEEPER,NEW,false).equals("REPLAY"));
        check(chest.countItem(Items.EMERALD)==6 && chest.countItem(Items.MUSHROOM_STEW)==1 && bag.countItem(Items.MUSHROOM_STEW)==1);
        job.recordSale(b,0,1);
        var hold=booking.lunch(booking.lunches().advance(Phase.PAYING,new CompoundTag()));
        var issued=hold.lunch(hold.lunches().advance(Phase.PAID,(CompoundTag)bag.getItem(0).save(lookup)));
        var eating=issued.lunch(issued.lunches().advance(Phase.EATING,new CompoundTag()));
        var fed=eating.lunch(eating.lunches().advance(Phase.EATEN,new CompoundTag()));
        var done=fed.lunch(fed.lunches().advance(Phase.DONE,new CompoundTag()));
        check(done.lunches().spent()==6 && done.balance()==0 && done.paid()==6);
        deny(()->done.lunches().refund(TICKET));
        deny(()->done.lunches().begin(id(300),id(301),24000,6,0,true,TICKET));
        var twice=eating.lunch(eating.lunches().spoiled(TILL,0));
        deny(()->twice.lunches().begin(id(300),id(301),24000,6,0,true,TICKET));
        deny(()->twice.lunches().refund(NEW));
        check(twice.lunch(twice.lunches().refund(TICKET)).balance()==6);
        checkDismissal(paid.lunches(),false,false);
        checkDismissal(debt.lunches(),true,false);
        checkDismissal(reimbursed.lunches(),false,true);
        checkDismissal(booking.lunches(),true,false);
        checkDismissal(booking.lunches().cancel(),true,false);
        checkDismissal(hold.lunches(),true,false);
        checkDismissal(issued.lunches(),false,false);
        checkDismissal(done.lunches(),false,true);
        checkDismissal(twice.lunches(),true,false);
        checkDismissal(twice.lunches().refund(TICKET),false,true);
        deny(()->debt.transition(PrivatePayroll.State.RETIRING));
        deny(()->twice.transition(PrivatePayroll.State.RETIRING));
        check(done.transition(PrivatePayroll.State.RETIRING).balance()==0);
        check(reimbursed.transition(PrivatePayroll.State.RETIRING).balance()==6);
        emergency();
        System.out.println("K14 MODEL PASS dismissal=blocked cook=matched archived=preserved refund=release replacement=release");
        var restored=KitchenJob.load(job.save(new CompoundTag(),lookup),lookup);
        restored.checkLunchHistory(TOWN,KEEPER,Account.read(done.write()).lunches(),true);
        deny(()->restored.checkLunchHistory(TOWN,KEEPER,debt.lunches(),true));
        System.out.println("K13 MODEL PASS keeper=6 till=6 replacement=0 repeat=blocked secondRot=refund_only survey=4 wages=2");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        municipal();
        if (args[0].equals("seed")) KeeperOrderChecks.seed(Path.of(args[1]));
        else resume(Path.of(args[1]));
    }
}
