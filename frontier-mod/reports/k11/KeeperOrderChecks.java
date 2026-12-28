package frontier;

import frontier.FarmStore.Port;
import frontier.KitchenAccess.Binding;
import frontier.LunchLedger.Phase;
import frontier.PrivatePayroll.Account;
import frontier.SettlementResidency.*;
import frontier.Supper.Reservation;
import frontier.Supper.Ticket;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** The real reservation, expense ledger and till. TFC soup and the physical walk belong to the stand. */
public final class KeeperOrderChecks {
    static HolderLookup.Provider lookup;
    static final UUID OWNER=id(1),ARTISAN=id(2),KEEPER=id(3),TOWN=id(4),COOK=id(5),JOB=id(6),TICKET=id(7);
    static final UUID ORDER=LunchChoice.privateOrder(TOWN,KEEPER,1);
    static final BlockPos CORE=new BlockPos(1606,201,1611), STORE=new BlockPos(1625,200,1607),POT=STORE.north(4);
    static final Reservation PRIVATE=new Reservation(new Ticket(KEEPER,TICKET),null,6,true,true);
    static final Reservation MUNICIPAL=new Reservation(new Ticket(ARTISAN,id(8)),null,6,true);
    static final Binding FIRST=new Binding(id(9),TOWN,OWNER,COOK,JOB,CORE,POT,STORE,true,MUNICIPAL);
    static final Binding SECOND=new Binding(ORDER,TOWN,OWNER,COOK,JOB,CORE,POT,STORE,true,PRIVATE,FIRST.order());
    static UUID id(int n) { return new UUID(151,n); }
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static void deny(Runnable action) {
        try { action.run(); throw new AssertionError("not denied"); }
        catch (IllegalArgumentException|IllegalStateException expected) {}
    }
    static int denomination(ItemStack stack) { return stack.is(Items.EMERALD)?5:-1; }
    static ChestBlockEntity chest() { return new ChestBlockEntity(STORE,Blocks.CHEST.defaultBlockState()); }
    static RestaurantCounter till(ChestBlockEntity c,Path file,Reservation seats) {
        return new RestaurantCounter(ORDER,new Port(c,c.getPersistentData(),c::setChanged),lookup,
                file.resolveSibling(file.getFileName()+".guard"),KeeperOrderChecks::denomination,
                s->s.is(Items.MUSHROOM_STEW),s->s.is(Items.BOWL),seats);
    }

    static void seed(Path file) throws Exception {
        check(!ORDER.equals(LunchChoice.order(TOWN,KEEPER,1)) && !ORDER.equals(LunchChoice.privateOrder(TOWN,ARTISAN,1)));
        check(!MUNICIPAL.write().contains("Keeper") && Reservation.read(MUNICIPAL.write()).equals(MUNICIPAL));
        check(PRIVATE.write().getBoolean("Keeper") && Reservation.read(PRIVATE.write()).equals(PRIVATE));
        var forged=PRIVATE.write();
        forged.remove("Worker");
        deny(()->Reservation.read(forged));
        deny(()->new Reservation(PRIVATE.first(),MUNICIPAL.first(),6,true,true));
        var person=new Person(KEEPER,5,7,"minecraft:chest",0,"warehouse_keeper",Form.PRIVATE,Stage.SETTLED,
                new Contract(KEEPER,OWNER,13L));
        var five=new Account(person,PrivatePayroll.State.ACTIVE,2250,0,5,1);
        deny(()->five.lunches().begin(TICKET,ORDER,1,6,five.balance(),true));
        var six=five.credit();
        var legacy=six.lunch(six.lunches().begin(id(20),id(21),1,6,6));
        check(Account.read(legacy.write()).equals(legacy) && !legacy.lunches().receipts().getLast().reserved());
        var waiting=six.lunch(six.lunches().begin(TICKET,ORDER,1,6,six.balance(),true));
        check(waiting.balance()==6 && waiting.lunch(waiting.lunches().cancel()).equals(six));
        deny(()->waiting.transition(PrivatePayroll.State.RETIRING));
        deny(()->waiting.lunch(six.lunches().begin(id(33),ORDER,2,6,6,true)));
        var walking=waiting.lunch(waiting.lunches().defer(2));
        var chest=chest();
        var data=chest.getPersistentData();
        var job=new KitchenJob(lookup);
        job.begin(FIRST,data);
        job.advance(data,KitchenJob.Phase.DONE);
        job.recordSale(FIRST,0,1);
        job.checkLunchHistory(TOWN,KEEPER,LunchLedger.EMPTY,true);
        job.begin(SECOND,data);
        job.advance(data,KitchenJob.Phase.DONE);
        deny(()->job.checkLunchHistory(TOWN,KEEPER,LunchLedger.EMPTY,true));
        var dish=new ItemStack(Items.MUSHROOM_STEW);
        RestaurantCounter.identify(dish,PRIVATE.first());
        var image=FarmInventory.copy(chest,27,KeeperOrderChecks::denomination);
        image.put(dish,0,1);
        var changes=image.changes(chest,lookup);
        image.apply(chest,changes,lookup);
        RestaurantCounter.prepare(data,ORDER,changes,PRIVATE);
        var counter=till(chest,file,PRIVATE);
        deny(()->till(chest,file,new Reservation(PRIVATE.first(),null,6,true)));
        var bag=new SimpleContainer(36);
        bag.setItem(0,new ItemStack(Items.EMERALD,6));
        var port=new Port(bag,new CompoundTag(),()->{});
        var wallet=new AtomicReference<>(walking);
        Runnable hold=()->{
            check(chest.countItem(Items.EMERALD)==0 && wallet.get().balance()==6);
            wallet.set(walking.lunch(walking.lunches().advance(Phase.PAYING,new CompoundTag())));
        };
        deny(()->counter.transact(port,OWNER,TICKET,false,hold));
        deny(()->counter.transact(port,ARTISAN,TICKET,false,hold));
        deny(()->counter.transact(port,KEEPER,MUNICIPAL.first().receipt(),false,hold));
        check(counter.transact(port,KEEPER,TICKET,false,hold).equals("OK"));
        job.recordSale(SECOND,0,counter.soldMask());
        var held=wallet.get();
        deny(()->held.lunch(walking.lunches()));
        check(held.paid()==6 && held.balance()==0 && chest.countItem(Items.EMERALD)==6);
        var paid=held.lunch(held.lunches().advance(Phase.PAID,(CompoundTag)bag.getItem(0).save(lookup)));
        var root=new CompoundTag();
        root.put("Job",job.save(new CompoundTag(),lookup));
        root.put("Chest",chest.saveCustomOnly(lookup));
        root.put("Account",paid.write());
        root.put("Bill",port.data());
        NbtIo.writeCompressed(root,file);
        System.out.println("K11 MODEL PAID paid=6 balance=0 till=6");
    }

    static void resume(Path file) throws Exception {
        var root=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
        var job=KitchenJob.load(root.getCompound("Job"),lookup);
        var c=chest();
        c.loadCustomOnly(root.getCompound("Chest"),lookup);
        check(!job.quarantined() && job.matches(c.getPersistentData(),SECOND,KitchenJob.Phase.DONE));
        var paid=Account.read(root.getCompound("Account"));
        check(paid.lunches().phase()==Phase.PAID && paid.paid()==6 && paid.balance()==0);
        var counter=till(c,file,PRIVATE);
        var bag=new SimpleContainer(36);
        var port=new Port(bag,root.getCompound("Bill"),()->{});
        check(counter.transact(port,KEEPER,TICKET,false).equals("REPLAY") && bag.isEmpty());
        var dish=ItemStack.parse(lookup,paid.lunches().cargo()).orElseThrow();
        var eating=paid.lunch(paid.lunches().advance(Phase.EATING,new CompoundTag()));
        deny(()->eating.lunch(paid.lunches()));
        bag.setItem(0,new ItemStack(Items.BOWL));
        deny(()->counter.transact(port,KEEPER,TICKET,true));
        RestaurantCounter.eaten(port.data(),dish);
        var eaten=eating.lunch(eating.lunches().advance(Phase.EATEN,new CompoundTag()));
        check(counter.transact(port,KEEPER,TICKET,true).equals("OK") && bag.isEmpty());
        check(counter.transact(port,KEEPER,TICKET,true).equals("REPLAY"));
        var done=eaten.lunch(eaten.lunches().advance(Phase.DONE,new CompoundTag()));
        check(Account.read(done.write()).equals(done) && done.lunches().spent()==6 && done.balance()==0);
        deny(()->done.lunch(LunchLedger.EMPTY));
        job.checkLunchHistory(TOWN,KEEPER,done.lunches(),true);
        deny(()->job.checkLunchHistory(TOWN,KEEPER,done.lunches(),false));
        deny(()->job.checkLunchHistory(TOWN,KEEPER,LunchLedger.EMPTY,true));
        deny(()->job.recordSale(SECOND,0,1));
        check(counter.inspect(ItemStack::copy).returned()==1 && c.countItem(Items.EMERALD)==6
                && c.countItem(Items.BOWL)==1 && c.countItem(Items.MUSHROOM_STEW)==0);
        System.out.println("K11 MODEL PASS paid=6 balance=0 till=6 returned=1 replay=blocked payer=private");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if (args[0].equals("seed")) seed(Path.of(args[1]));
        else resume(Path.of(args[1]));
    }
}
