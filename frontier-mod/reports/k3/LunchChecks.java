package frontier;

import frontier.LunchLedger.Phase;
import frontier.PrivatePayroll.Account;
import frontier.PrivatePayroll.State;
import frontier.SettlementResidency.*;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Account serialization, physical K2 exchange and fences, no TFC or Easy NPC substitution claims. */
public final class LunchChecks {
    static UUID id(int n) { return new UUID(8,n); }
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static void deny(Runnable action) {
        try { action.run(); throw new AssertionError("not denied"); }
        catch (IllegalArgumentException | IllegalStateException expected) {}
    }
    static int denomination(ItemStack stack) { return stack.is(Items.EMERALD) ? 5 : -1; }
    static Account reload(Account a) {
        var b=Account.read(a.write());
        check(b.equals(a));
        return b;
    }
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var employee=new Person(id(1),5,7,"minecraft:chest",0,"warehouse_keeper",Form.PRIVATE,Stage.SETTLED,
                new Contract(id(1),id(2),13L));
        var five=reload(new Account(employee,State.ACTIVE,2250,0,5,1));
        check(!five.write().contains("Lunches") && five.balance()==5 && five.owed()==1);
        deny(()->five.lunches().begin(id(4),id(3),2,6,five.balance()));
        var six=reload(five.credit());
        var walking=reload(six.lunch(six.lunches().begin(id(4),id(3),2,6,six.balance())));
        check(walking.balance()==6 && walking.lunch(walking.lunches().cancel()).equals(six));
        deny(()->walking.transition(State.RETIRING));
        var pantry=new FarmStore.Port(new SimpleContainer(27),new CompoundTag(),()->{});
        var image=FarmInventory.copy(pantry.container(),27,LunchChecks::denomination);
        image.put(new ItemStack(Items.MUSHROOM_STEW),0,1);
        image.put(new ItemStack(Items.MUSHROOM_STEW),1,2);
        var changes=image.changes(pantry.container(),lookup);
        image.apply(pantry.container(),changes,lookup);
        RestaurantCounter.prepare(pantry.data(),id(3),changes);
        var journal=java.nio.file.Files.createTempDirectory(java.nio.file.Path.of("build/k3"),"check-");
        var till=new RestaurantCounter(id(3),pantry,lookup,journal,LunchChecks::denomination,
                stack->stack.is(Items.MUSHROOM_STEW),stack->stack.is(Items.BOWL));
        check(till.open().available()==2);
        var bag=new SimpleContainer(36);
        var customer=new FarmStore.Port(bag,new CompoundTag(),()->{});
        var wallet=new AtomicReference<>(walking);
        Runnable hold=()-> {
            check(pantry.container().countItem(Items.EMERALD)==0);
            wallet.set(reload(walking.lunch(walking.lunches().advance(Phase.PAYING,new CompoundTag()))));
        };
        bag.setItem(0,new ItemStack(Items.EMERALD,5));
        deny(()->till.transact(customer,id(1),id(4),false,hold));
        check(wallet.get().balance()==6 && till.menu().available()==2 && bag.countItem(Items.EMERALD)==5);
        bag.setItem(0,new ItemStack(Items.EMERALD,6));
        check(till.transact(customer,id(1),id(4),false,hold).equals("OK"));
        var held=wallet.get();
        check(held.paid()==6 && held.balance()==0 && held.owed()==0 && till.outstanding(id(4),id(1)));
        check(pantry.container().countItem(Items.EMERALD)==6 && bag.countItem(Items.EMERALD)==0);
        deny(held.lunches()::cancel);
        deny(()->held.lunches().begin(id(5),id(3),5,6,6));
        deny(()->five.lunch(held.lunches()));
        var dish=bag.getItem(0);
        check(dish.is(Items.MUSHROOM_STEW));
        var paid=reload(held.lunch(held.lunches().advance(Phase.PAID,(CompoundTag)dish.save(lookup))));
        check(ItemStack.matches(ItemStack.parse(lookup,paid.lunches().cargo()).orElseThrow(),dish));
        check(till.transact(customer,id(1),id(4),false,hold).equals("REPLAY"));
        var damaged=paid.write();
        damaged.getCompound("Lunches").remove("Dish");
        deny(()->Account.read(damaged));
        var eating=reload(paid.lunch(paid.lunches().advance(Phase.EATING,new CompoundTag())));
        var eaten=reload(eating.lunch(eating.lunches().advance(Phase.EATEN,new CompoundTag())));
        RestaurantCounter.eaten(customer.data(),dish);
        bag.setItem(0,new ItemStack(Items.BOWL));
        check(till.transact(customer,id(1),id(4),true).equals("OK"));
        check(!till.outstanding(id(4),id(1)) && till.menu().sold()==1 && till.menu().returned()==1 && bag.isEmpty());
        var done=reload(eaten.lunch(eaten.lunches().advance(Phase.DONE,new CompoundTag())));
        deny(()->done.lunches().begin(id(4),id(3),5,6,6));
        deny(()->done.lunches().begin(id(7),id(3),2,6,6));
        Account next=done;
        for (long tick=2265;tick<=2625;tick+=15) next=next.observe(tick,true);
        check(next.paid()==6 && next.owed()==1 && next.balance()==0);
        next=reload(next.credit().transition(State.RETIRING).transition(State.CLOSED));
        check(next.paid()==7 && next.balance()==1 && next.owed()==0);
        System.out.println("PASS K3 C4 import, refusal, wage credit, once-only debit, K2 till, NBT reload, dish, bowl, next wage, retirement");
    }
}
