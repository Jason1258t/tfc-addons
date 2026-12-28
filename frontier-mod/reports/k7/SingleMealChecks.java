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

/** Two JVMs. Only the pot output is staged. Actual serving and ageing belong to the F8 stand. */
public final class SingleMealChecks {
    static HolderLookup.Provider lookup;
    static final UUID OWNER=id(1),WORKER=id(2),COOK=id(3),TOWN=id(4),JOB=id(5);
    static final BlockPos CORE=new BlockPos(1606,201,1611), STORE=new BlockPos(1625,200,1607),POT=STORE.north(4);
    static final Binding FIRST=single(10,OWNER,20,null), SECOND=single(11,WORKER,21,FIRST.order());
    static final Binding CANCEL=single(12,OWNER,22,FIRST.order()), AGAIN=single(13,OWNER,23,null);
    static final Binding LEGACY=new Binding(id(14),TOWN,OWNER,COOK,JOB,CORE,POT,STORE,true);
    static UUID id(int n) { return new UUID(137,n); }
    static Binding single(int id,UUID buyer,int ticket,UUID source) {
        var seat=new Reservation(new Ticket(buyer,id(ticket)),null,6,!OWNER.equals(buyer));
        return new Binding(id(id),TOWN,OWNER,COOK,JOB,CORE,POT,STORE,true,seat,source);
    }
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
    static RestaurantCounter till(ChestBlockEntity c,Path file,Binding b) {
        return new RestaurantCounter(b.order(),new Port(c,c.getPersistentData(),c::setChanged),lookup,
                file.resolveSibling(file.getFileName()+".guard"),s->s.is(Items.EMERALD)?5:-1,
                s->s.is(Items.MUSHROOM_STEW),s->s.is(Items.BOWL),b.reservation());
    }
    static KitchenJob deliver(KitchenJob source,ChestBlockEntity c,Binding b) {
        var raw=source.save(new CompoundTag(),lookup);
        var rows=raw.getList("Orders",Tag.TAG_COMPOUND);
        var row=rows.getCompound(rows.size()-1);
        check(row.getUUID("Order").equals(b.order()));
        row.putString("Phase","HELD");
        var dish=new ItemStack(Items.MUSHROOM_STEW);
        dish.set(DataComponents.CUSTOM_NAME,Component.literal(b.order().toString()));
        row.getList("Cargo",Tag.TAG_COMPOUND).add(dish.save(lookup));
        var job=KitchenJob.load(raw,lookup);
        check(!job.quarantined());
        var data=c.getPersistentData();
        job.advance(data,KitchenJob.Phase.RETURN);
        check(job.deliver(c,data) && job.matches(data,b,KitchenJob.Phase.DONE));
        check(job.owned(OWNER,b.order()).served()==1 && c.countItem(Items.MUSHROOM_STEW)==1);
        return job;
    }

    static void sell(Path file,Binding b,KitchenJob job,ChestBlockEntity c,int expected) {
        var counter=till(c,file,b);
        var ticket=b.reservation().first();
        var buyer=ticket.buyer();
        var bag=diner(6);
        check(counter.menu().available()==1 && counter.soldMask()==0 && counter.discardedMask()==0);
        deny(()->counter.transact(bag,OWNER.equals(buyer) ? WORKER : OWNER,ticket.receipt(),false));
        deny(()->counter.transact(bag,buyer,id(99),false));
        deny(()->counter.transact(diner(5),buyer,ticket.receipt(),false));
        deny(()->job.recordSale(b,0,2));
        int[] holds={0};
        Runnable checkpoint=()->{
            check(c.countItem(Items.EMERALD)==expected-6);
            holds[0]++;
        };
        check("OK".equals(counter.transact(bag,buyer,ticket.receipt(),false,checkpoint)));
        job.recordSale(b,0,counter.soldMask());
        check("REPLAY".equals(counter.transact(bag,buyer,ticket.receipt(),false,checkpoint)));
        deny(()->job.recordSale(b,0,1));
        deny(()->job.resolveTicket(b,0,1,true));
        check(holds[0]==1 && counter.soldMask()==1 && counter.inspect(ItemStack::copy).sold()==1
                && bag.container().countItem(Items.MUSHROOM_STEW)==1 && c.countItem(Items.EMERALD)==expected);
        RestaurantCounter.confirmed(file.resolveSibling(file.getFileName()+".guard"),b.order(),b.reservation(),1,0);
    }

    static void seed(Path file) throws Exception {
        var first=FIRST.reservation();
        check(first.count()==1 && first.mask()==1 && first.second()==null && Reservation.read(first.write()).equals(first));
        deny(()->first.at(1));
        deny(()->new Reservation(first.first(),null,12));
        deny(()->single(15,WORKER,25,id(15)));
        var c=chest();
        var active=new KitchenJob(lookup);
        active.begin(FIRST,c.getPersistentData());
        var firstJob=deliver(active,c,FIRST);
        deny(()->firstJob.begin(SECOND,c.getPersistentData()));
        sell(file,FIRST,firstJob,c,6);
        deny(()->firstJob.begin(LEGACY,c.getPersistentData()));
        deny(()->firstJob.begin(AGAIN,c.getPersistentData()));
        deny(()->firstJob.begin(single(16,WORKER,20,FIRST.order()),c.getPersistentData()));
        var root=new CompoundTag();
        root.put("Job",firstJob.save(new CompoundTag(),lookup));
        root.put("Chest",c.saveCustomOnly(lookup));
        NbtIo.writeCompressed(root,file);
        System.out.println("K7 FIRST one ticket one payment till=6");
    }

    static void resume(Path file) throws Exception {
        var root=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
        var c=chest();
        c.loadCustomOnly(root.getCompound("Chest"),lookup);
        var job=KitchenJob.load(root.getCompound("Job"),lookup);
        check(!job.quarantined());
        var counter=till(c,file,FIRST);
        check(counter.transact(diner(6),OWNER,id(20),false).equals("REPLAY") && c.countItem(Items.EMERALD)==6);
        var data=c.getPersistentData();
        var stale=root.getCompound("Job").copy();
        stale.getList("Orders",Tag.TAG_COMPOUND).getCompound(0).putInt("Issued",3);
        check(KitchenJob.load(stale,lookup).quarantined());
        var held=root.getCompound("Job").copy();
        held.getList("Orders",Tag.TAG_COMPOUND).getCompound(0).putBoolean("PotHeld",true);
        var disputed=KitchenJob.load(held,lookup);
        check(!disputed.quarantined());
        deny(()->disputed.begin(SECOND,data));
        deny(()->disputed.begin(LEGACY,data));
        var spoiled=root.getCompound("Job").copy();
        spoiled.getList("Orders",Tag.TAG_COMPOUND).getCompound(0).putBoolean("PotDiscarded",true);
        var writtenOff=KitchenJob.load(spoiled,lookup);
        check(!writtenOff.quarantined());
        deny(()->writtenOff.begin(SECOND,data));
        writtenOff.begin(AGAIN,data.copy());
        check(c.countItem(Items.EMERALD)==6);
        job.begin(CANCEL,data);
        job.advance(data,KitchenJob.Phase.CANCELLED);
        var resumed=KitchenJob.load(job.save(new CompoundTag(),lookup),lookup);
        check(!resumed.quarantined());
        deny(()->resumed.begin(AGAIN,data));
        deny(()->resumed.begin(single(16,WORKER,26,id(55)),data));
        resumed.begin(SECOND,data);
        var queued=resumed.save(new CompoundTag(),lookup);
        var bad=queued.copy();
        bad.getList("Orders",Tag.TAG_COMPOUND).getCompound(2).putUUID("FromPot",id(99));
        check(KitchenJob.load(bad,lookup).quarantined());
        var secondJob=deliver(resumed,c,SECOND);
        sell(file,SECOND,secondJob,c,12);
        var finished=KitchenJob.load(secondJob.save(new CompoundTag(),lookup),lookup);
        check(!finished.quarantined());
        deny(()->finished.begin(single(17,WORKER,27,FIRST.order()),data));
        finished.begin(AGAIN,data);
        check(c.countItem(Items.EMERALD)==12 && c.countItem(Items.MUSHROOM_STEW)==0);
        System.out.println("K7 PASS buyerChanged=true portions=2 till=12 held=blocked cancellation=preserved replay=stable");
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
