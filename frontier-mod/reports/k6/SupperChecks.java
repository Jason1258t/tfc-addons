package frontier;

import frontier.FarmStore.Port;
import frontier.KitchenAccess.Binding;
import frontier.Supper.Reservation;
import frontier.Supper.Ticket;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** Two JVMs exercise kitchen persistence and the actual K2 till with vanilla stand-ins. */
public final class SupperChecks {
    static HolderLookup.Provider lookup;
    static final UUID OWNER=id(1),OTHER=id(2),COOK=id(3),ORDER=id(4),TOWN=id(5),JOB=id(6),A=id(7),B=id(8);
    static final Reservation SEATS=new Reservation(new Ticket(OWNER,A),new Ticket(OWNER,B),6);
    static final BlockPos CORE=new BlockPos(1606,201,1611), STORE=new BlockPos(1625,200,1607),POT=STORE.north(4);
    static final Binding ACTIVE=new Binding(ORDER,TOWN,OWNER,COOK,JOB,CORE,POT,STORE,true,SEATS);
    static final Binding LEGACY=new Binding(id(10),TOWN,OWNER,COOK,JOB,CORE,POT,STORE,true);

    static UUID id(int n) { return new UUID(126,n); }
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static void deny(Runnable action) {
        try { action.run(); throw new AssertionError("not denied"); }
        catch (IllegalArgumentException|IllegalStateException expected) {}
    }
    static Port diner(int count) {
        var inv=new SimpleContainer(36);
        inv.setItem(0,new ItemStack(Items.EMERALD,count));
        return new Port(inv,new CompoundTag(),()->{});
    }
    static ChestBlockEntity chest() { return new ChestBlockEntity(STORE,Blocks.CHEST.defaultBlockState()); }
    static RestaurantCounter till(ChestBlockEntity c,Path file,Reservation seats,boolean fresh) {
        return new RestaurantCounter(ORDER,new Port(c,c.getPersistentData(),c::setChanged),lookup,
                file.resolveSibling(file.getFileName()+".guard"),s->s.is(Items.EMERALD)?5:-1,
                s->fresh && s.is(Items.MUSHROOM_STEW),s->s.is(Items.BOWL),seats);
    }

    static void seed(Path file) throws Exception {
        var c=chest();
        var data=c.getPersistentData();
        var job=new KitchenJob(lookup);
        deny(()->new Reservation(SEATS.first(),SEATS.first(),6));
        deny(()->new Reservation(SEATS.first(),SEATS.second(),5));
        deny(()->new Binding(ORDER,TOWN,OTHER,COOK,JOB,CORE,POT,STORE,true,SEATS));
        deny(()->new Binding(ORDER,TOWN,OWNER,COOK,JOB,CORE,POT,STORE,false,SEATS));
        var cancel=new Binding(id(9),TOWN,OWNER,COOK,JOB,CORE,POT,STORE,true,
                new Reservation(new Ticket(OWNER,id(11)),new Ticket(OWNER,id(12)),6));
        job.begin(cancel,data);
        job.advance(data,KitchenJob.Phase.CANCELLED);
        deny(()->job.begin(cancel,data));
        job.begin(ACTIVE,data);
        deny(()->job.begin(LEGACY,data));
        deny(()->job.replay(OTHER,CORE,ORDER,COOK,STORE));
        deny(()->job.replay(OWNER,CORE,ORDER,COOK,STORE.east()));
        var raw=job.save(new CompoundTag(),lookup);
        var pending=KitchenJob.load(raw,lookup);
        check(!pending.quarantined() && pending.matches(data,ACTIVE,KitchenJob.Phase.PICKUP));
        deny(()->pending.recordSale(ACTIVE,0,1));
        var bad=raw.copy();
        bad.getList("Orders",Tag.TAG_COMPOUND).getCompound(1).getCompound("Reservation").putInt("Price",4);
        check(KitchenJob.load(bad,lookup).quarantined());
        var row=raw.getList("Orders",Tag.TAG_COMPOUND).getCompound(1);
        // Only stage the final trip. The server scene exercises the recipe and real cooking.
        row.putString("Phase","HELD");
        var cargo=row.getList("Cargo",Tag.TAG_COMPOUND);
        for (String name:List.of("one","two")) {
            var dish=new ItemStack(Items.MUSHROOM_STEW);
            dish.set(DataComponents.CUSTOM_NAME,Component.literal(name));
            cargo.add(dish.save(lookup));
        }
        var ready=KitchenJob.load(raw,lookup);
        check(!ready.quarantined());
        ready.advance(data,KitchenJob.Phase.RETURN);
        check(ready.deliver(c,data));
        var counter=till(c,file,SEATS,true);
        var original=c.saveCustomOnly(lookup).copy();
        writeOff(file.resolveSibling(file.getFileName()+".waste"),original,ready.save(new CompoundTag(),lookup));
        var actor=diner(6);
        deny(()->till(c,file,null,true));
        deny(()->counter.transact(actor,OTHER,B,false));
        deny(()->counter.transact(actor,OWNER,id(99),false));
        deny(()->counter.transact(diner(5),OWNER,A,false));
        deny(()->till(c,file,SEATS,false).transact(actor,OWNER,B,false));
        c.setItem(1,new ItemStack(Items.MUSHROOM_STEW));
        deny(()->counter.transact(actor,OWNER,B,false)); // plate 1 still available, no substitution
        c.loadCustomOnly(original.copy(),lookup);
        var active=till(c,file,SEATS,true);
        check(active.transact(actor,OWNER,B,false).equals("OK"));
        ready.recordSale(ACTIVE,0,active.soldMask());
        deny(()->ready.recordSale(ACTIVE,0,2));
        deny(()->ready.begin(LEGACY,c.getPersistentData()));
        check(active.soldMask()==2 && c.countItem(Items.EMERALD)==6 && c.countItem(Items.MUSHROOM_STEW)==1
                && actor.container().getItem(0).getHoverName().getString().equals("two"));
        var root=new CompoundTag();
        root.put("Job",ready.save(new CompoundTag(),lookup));
        root.put("Pantry",c.saveCustomOnly(lookup));
        root.put("Previous",original);
        NbtIo.writeCompressed(root,file);
        System.out.println("K6 FIRST address=2 sold=1 till=6 reserved=1");
    }

    static void writeOff(Path file,CompoundTag original,CompoundTag book) {
        var c=chest();
        c.loadCustomOnly(original.copy(),lookup);
        var job=KitchenJob.load(book,lookup);
        var counter=till(c,file,SEATS,true);
        deny(()->counter.discard(0,ItemStack::copy,s->false));
        var buyer=diner(6);
        check(counter.transact(buyer,OWNER,B,false).equals("OK"));
        job.recordSale(ACTIVE,0,2);
        deny(()->counter.discard(1,ItemStack::copy,s->true));
        var actual=c.getItem(0);
        var different=actual.copy();
        different.set(DataComponents.CUSTOM_NAME,Component.literal("substitution"));
        c.setItem(0,different);
        deny(()->counter.discard(0,ItemStack::copy,s->true));
        c.setItem(0,actual);
        check(counter.discard(0,ItemStack::copy,s->true).equals("OK") && c.getItem(0)==actual);
        check(counter.discard(0,ItemStack::copy,s->true).equals("REPLAY"));
        job.resolveTicket(ACTIVE,0,counter.discardedMask(),true);
        deny(()->job.recordSale(ACTIVE,2,3));
        deny(()->job.resolveTicket(ACTIVE,1,3,true));
        deny(()->counter.transact(diner(6),OWNER,A,false));
        check(counter.soldMask()==2 && counter.discardedMask()==1 && counter.menu().available()==0
                && c.countItem(Items.EMERALD)==6 && c.countItem(Items.MUSHROOM_STEW)==1);
        RestaurantCounter.confirmed(file.resolveSibling(file.getFileName()+".guard"),ORDER,SEATS,2,1);
        var restored=KitchenJob.load(job.save(new CompoundTag(),lookup),lookup);
        check(!restored.quarantined());
        var invalid=job.save(new CompoundTag(),lookup);
        invalid.getList("Orders",Tag.TAG_COMPOUND).getCompound(1).putInt("Discarded",3);
        check(KitchenJob.load(invalid,lookup).quarantined());
        restored.begin(LEGACY,c.getPersistentData());
        check(c.getItem(0)==actual);
        var stale=chest();
        stale.loadCustomOnly(original.copy(),lookup);
        deny(()->till(stale,file,SEATS,true).inspect(ItemStack::copy));
    }

    static void resume(Path file) throws Exception {
        var root=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
        var c=chest();
        c.loadCustomOnly(root.getCompound("Previous"),lookup);
        var stale=till(c,file,SEATS,true);
        deny(()->stale.inspect(ItemStack::copy));
        deny(()->stale.transact(diner(6),OWNER,B,false));
        var ready=KitchenJob.load(root.getCompound("Job"),lookup);
        check(!ready.quarantined());
        c.loadCustomOnly(root.getCompound("Pantry"),lookup);
        var counter=till(c,file,SEATS,true);
        var actor=diner(6);
        check(counter.soldMask()==2 && counter.inspect(ItemStack::copy).sold()==1);
        check(counter.transact(actor,OWNER,B,false).equals("REPLAY") && actor.container().countItem(Items.EMERALD)==6);
        deny(()->ready.begin(LEGACY,c.getPersistentData()));
        deny(()->counter.transact(actor,OTHER,A,false));
        check(counter.transact(actor,OWNER,A,false).equals("OK"));
        ready.recordSale(ACTIVE,2,counter.soldMask());
        check(actor.container().getItem(0).getHoverName().getString().equals("one")
                && counter.transact(actor,OWNER,A,false).equals("REPLAY")
                && c.countItem(Items.EMERALD)==12 && c.countItem(Items.MUSHROOM_STEW)==0 && counter.soldMask()==3);
        RestaurantCounter.confirmed(file.resolveSibling(file.getFileName()+".guard"),ORDER,SEATS,3,0);
        ready.begin(LEGACY,c.getPersistentData());
        var saved=ready.save(new CompoundTag(),lookup);
        check(!KitchenJob.load(saved,lookup).quarantined());
        saved.getList("Orders",Tag.TAG_COMPOUND).getCompound(1).putInt("Issued",4);
        check(KitchenJob.load(saved,lookup).quarantined());
        System.out.println("K6 PASS sold=2 till=12 outstanding=0 replay=stable");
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
