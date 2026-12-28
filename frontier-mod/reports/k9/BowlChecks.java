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

/** Real K7 order and K2 sale. Vanilla stand-ins for TFC food, Finish and bowl. */
public final class BowlChecks {
    static HolderLookup.Provider lookup;
    static final UUID OWNER=id(1),WORKER=id(2),COOK=id(3),TOWN=id(4),JOB=id(5);
    static final BlockPos CORE=new BlockPos(1606,201,1611), STORE=new BlockPos(1625,200,1607),POT=STORE.north(4);
    static final Binding FIRST=single(10,OWNER,20,null), SECOND=single(11,WORKER,21,FIRST.order());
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

    static final UUID ID=FIRST.reservation().first().receipt();
    static final String BILL=RestaurantCounter.key(ID);

    static String previous(Path file,ChestBlockEntity c,Port actor,UUID buyer,UUID ticket,int sales,boolean commit) {
        return RestaurantCounter.previous(FIRST,buyer,ticket,sales,0,new Port(c,c.getPersistentData(),c::setChanged),
                actor,lookup,file.resolveSibling(file.getFileName()+".guard"),s->s.is(Items.EMERALD)?5:-1,
                s->s.is(Items.BOWL) && s.getComponentsPatch().isEmpty(),commit);
    }

    static void seed(Path file,boolean cancel) throws Exception {
        var c=chest();
        var data=c.getPersistentData();
        data.put(PrivateEmployment.KEY,PrivateEmployment.marker(TOWN,OWNER,STORE.asLong()));
        var start=new KitchenJob(lookup);
        start.begin(FIRST,data);
        var job=deliver(start,c,FIRST);
        var original=c.saveCustomOnly(lookup).copy();
        var actor=diner(6);
        var first=till(c,file,FIRST);
        check(first.transact(actor,OWNER,ID,false).equals("OK"));
        job.recordSale(FIRST,0,first.soldMask());
        check(first.transact(actor,OWNER,ID,false).equals("REPLAY"));
        check(actor.container().countItem(Items.MUSHROOM_STEW)==1 && c.countItem(Items.EMERALD)==6);
        deny(()->previous(file,c,actor,OWNER,ID,1,true)); // still the current tray
        job.begin(SECOND,data);
        check(!data.contains(RestaurantCounter.KEY));
        deny(()->first.transact(actor,OWNER,ID,false)); // detached handle
        deny(()->first.transact(actor,OWNER,ID,true));
        if (cancel) job.advance(data,KitchenJob.Phase.CANCELLED);
        else job=deliver(job,c,SECOND);
        var root=new CompoundTag();
        root.put("Job",job.save(new CompoundTag(),lookup));
        root.put("Original",original);
        root.put("Chest",c.saveCustomOnly(lookup));
        root.put("Customer",actor.data());
        root.put("Dish",actor.container().getItem(0).save(lookup));
        NbtIo.writeCompressed(root,file);
        System.out.println("K9 SOLD till=6 next="+(cancel?"CANCELLED":"DONE"));
    }

    static void resume(Path file,boolean cancel) throws Exception {
        var saved=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
        var c=chest();
        c.loadCustomOnly(saved.getCompound("Chest"),lookup);
        var job=KitchenJob.load(saved.getCompound("Job"),lookup);
        var data=c.getPersistentData();
        check(!job.quarantined() && job.matches(data,SECOND,cancel ? KitchenJob.Phase.CANCELLED : KitchenJob.Phase.DONE));
        check(data.contains(RestaurantCounter.KEY)!=cancel);
        check(c.countItem(Items.EMERALD)==6);
        var tagBefore=data.copy();
        var actor=new Port(new SimpleContainer(36),saved.getCompound("Customer").copy(),()->{});
        var dish=ItemStack.parse(lookup,saved.getCompound("Dish")).orElseThrow();
        actor.container().setItem(0,dish);
        actor.container().setItem(1,new ItemStack(Items.BOWL));
        deny(()->previous(file,c,actor,OWNER,ID,1,true)); // before Finish
        RestaurantCounter.eaten(actor.data(),new ItemStack(Items.MUSHROOM_STEW));
        deny(()->previous(file,c,actor,OWNER,ID,1,true));
        actor.container().clearContent();
        RestaurantCounter.eaten(actor.data(),dish);
        deny(()->previous(file,c,actor,OWNER,ID,1,true)); // no bowl
        var fake=new ItemStack(Items.BOWL);
        fake.set(DataComponents.CUSTOM_NAME,Component.literal("other vessel"));
        actor.container().setItem(0,fake);
        deny(()->previous(file,c,actor,OWNER,ID,1,true));
        actor.container().setItem(0,new ItemStack(Items.BOWL,2));
        deny(()->previous(file,c,actor,WORKER,ID,1,true));
        deny(()->previous(file,c,actor,OWNER,id(21),1,true));
        deny(()->previous(file,c,actor,OWNER,ID,0,true));
        deny(()->previous(file,c,actor,OWNER,ID,3,true));
        deny(()->previous(file.resolveSibling("missing-"+file.getFileName()),c,actor,OWNER,ID,1,true));
        var bill=actor.data().getCompound(BILL);
        bill.putUUID("Meal",SECOND.order());
        deny(()->previous(file,c,actor,OWNER,ID,1,true));
        bill.putUUID("Meal",FIRST.order());
        data.put(PrivateEmployment.KEY,PrivateEmployment.marker(TOWN,OWNER,STORE.east().asLong()));
        deny(()->previous(file,c,actor,OWNER,ID,1,true));
        data.put(PrivateEmployment.KEY,PrivateEmployment.marker(TOWN,OWNER,STORE.asLong()));
        var full=chest();
        full.loadCustomOnly(c.saveCustomOnly(lookup).copy(),lookup);
        for (int i=0;i<full.getContainerSize();i++) if (full.getItem(i).isEmpty()) full.setItem(i,new ItemStack(Items.STONE));
        deny(()->previous(file,full,actor,OWNER,ID,1,true));
        var before=actor.data().copy();
        check(previous(file,c,actor,OWNER,ID,1,false).equals("AVAILABLE"));
        check(actor.data().equals(before) && data.equals(tagBefore));
        check(c.countItem(Items.BOWL)==0 && actor.container().countItem(Items.BOWL)==2);
        check(previous(file,c,actor,OWNER,ID,1,true).equals("OK"));
        check(previous(file,c,actor,OWNER,ID,1,true).equals("REPLAY"));
        check(!actor.data().contains(BILL) && c.countItem(Items.BOWL)==1 && actor.container().countItem(Items.BOWL)==1);
        actor.data().put(BILL,before.getCompound(BILL));
        deny(()->previous(file,c,actor,OWNER,ID,1,true)); // stale player and durable return fence
        check(actor.container().countItem(Items.BOWL)==1 && c.countItem(Items.BOWL)==1);
        check(data.equals(tagBefore) && c.countItem(Items.EMERALD)==6 && c.countItem(Items.MUSHROOM_STEW)==(cancel?0:1));
        deny(()->job.recordSale(FIRST,0,1));
        deny(()->till(c,file,FIRST));
        var stale=chest();
        stale.loadCustomOnly(saved.getCompound("Original"),lookup);
        var payer=diner(6);
        deny(()->till(stale,file,FIRST).transact(payer,OWNER,ID,false));
        check(payer.container().countItem(Items.EMERALD)==6 && stale.countItem(Items.EMERALD)==0);
        if (!cancel) {
            var next=till(c,file,SECOND);
            check(next.inspect(ItemStack::copy).available()==1);
            deny(()->next.transact(payer,OWNER,ID,false));
            check(next.transact(payer,WORKER,id(21),false).equals("OK"));
            job.recordSale(SECOND,0,next.soldMask());
            check(c.countItem(Items.EMERALD)==12 && c.countItem(Items.BOWL)==1);
        }
        System.out.println("K9 PASS next="+(cancel?"CANCELLED":"DONE")+" archivedReturn=1 replay=blocked duplicateSale=blocked");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        for (boolean cancel:new boolean[]{false,true}) {
            var file=Path.of(args[1]+(cancel?".cancel":".done"));
            if (args[0].equals("seed")) seed(file,cancel);
            else resume(file,cancel);
        }
    }
}
