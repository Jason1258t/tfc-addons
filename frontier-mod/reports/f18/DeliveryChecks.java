package frontier;

import frontier.CourierOrder.Port;
import frontier.CourierOrder.Supply;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockBehaviour;

import static frontier.CourierChecks.*;
import static frontier.CourierJob.Phase.*;

/** Standalone JVM, real block items and chest codecs. Arrival signals only, without an NPC or world. */
public final class DeliveryChecks {
    private static final UUID BUILD=id(20), BUILDER=id(21), JOB=id(22), SEAL=id(23);
    private static final String PROOF="FrontierIrrigationBuild";
    private static final Supply PIPES=new Supply(BUILD,BUILDER,JOB,SEAL,5,false);
    private static final Supply VALVE=new Supply(BUILD,BUILDER,JOB,SEAL,8,true);
    private static final IrrigationSupply PLAN=new IrrigationSupply(List.of(
            new IrrigationSupply.Trip(WORKER,VACANCY,WORK,SEAL,5,false,5,9),
            new IrrigationSupply.Trip(WORKER,VACANCY,WORK,SEAL,8,true,1,1)));
    private static final UUID ORDER=PLAN.order(BUILD,0),OTHER=PLAN.order(BUILD,1);
    private static Item pipe,valve;

    private static void bootstrap() {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var blocks=BuiltInRegistries.BLOCK;
        var items=BuiltInRegistries.ITEM;
        ((net.minecraft.core.MappedRegistry<?>)blocks).unfreeze();
        ((net.minecraft.core.MappedRegistry<?>)items).unfreeze();
        var p=ResourceLocation.parse("frontier:irrigation_pipe");
        var v=ResourceLocation.parse("frontier:irrigation_valve");
        var pipeBlock=Registry.register(blocks,p,new IrrigationPipeBlock(BlockBehaviour.Properties.of()));
        var valveBlock=Registry.register(blocks,v,new IrrigationValveBlock(BlockBehaviour.Properties.of()));
        pipe=Registry.register(items,p,new BlockItem(pipeBlock,new Item.Properties()));
        valve=Registry.register(items,v,new BlockItem(valveBlock,new Item.Properties()));
        blocks.freeze();
        items.freeze();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    private static final class Run {
        CourierJob book=new CourierJob(lookup);
        Port source=chest(WORK),dest=chest(DEST);
        Run() {
            source.data().putUUID(WarehouseSupply.KEY,SEAL);
            var proof=new CompoundTag();
            proof.putUUID("Order",BUILD);
            proof.putUUID("Worker",BUILDER);
            proof.putUUID("Job",JOB);
            proof.putUUID("Town",TOWN);
            proof.putUUID("Owner",OWNER);
            proof.putLong("Core",CORE.asLong());
            proof.putLong("Chest",DEST.asLong());
            proof.putBoolean("Installing",false);
            proof.put("Supply",PLAN.save());
            proof.putInt("Shipped",0);
            dest.data().put(PROOF,proof);
            source.items().setItem(0,new ItemStack(Items.PAPER));
            source.items().setItem(5,new ItemStack(pipe,9));
            source.items().setItem(8,new ItemStack(valve));
            dest.items().setItem(0,new ItemStack(pipe,6));
            dest.items().setItem(1,new ItemStack(valve,2));
            dest.items().setItem(2,new ItemStack(pipe));
        }
        CourierOrder order() { return book.owned(OWNER,ORDER); }
        void reserve(UUID id,int n,Supply supply) { book.reserve(id,B,n,source,dest,null,null,supply); }
        void reserve() { reserve(ORDER,5,PIPES); }
        void visit(BlockPos p) { book.visit(order(),source,dest,p); }
        CompoundTag image() { return book.save(new CompoundTag(),lookup); }
        void counts(int atSource,int carried,int received) {
            check(source.items().getItem(0).is(Items.PAPER) && source.items().getItem(5).getCount()==atSource,"source");
            check(dest.items().getItem(0).getCount()==6 && dest.items().getItem(1).getCount()==2,"protected slots");
            check(order().view(OWNER).cargo().getCount()==carried && dest.items().getItem(2).getCount()==received,"cargo");
        }
    }

    private static void seed(Path file) throws Exception {
        var f=new Run();
        f.reserve();
        f.counts(9,0,1);
        denied(()->f.book.replay(OWNER,CORE,ORDER,WORKER,DEST,5));
        f.visit(DEST);
        f.counts(9,0,1);
        f.visit(WORK);
        f.counts(4,5,1);
        var root=new CompoundTag();
        root.put("Orders",f.image());
        root.put("From",save(f.source));
        root.put("To",save(f.dest));
        NbtIo.writeCompressed(root,file);
        System.out.println("PASS JVM1 pipe pickup at slot 5, protected 0/1, ordinary replay denied, compressed NBT");
    }

    private static Run resume(Path file) throws Exception {
        var root=NbtIo.readCompressed(file,NbtAccounter.create(1<<20));
        var f=new Run();
        f.book=CourierJob.load(root.getCompound("Orders"),lookup);
        f.source=read(WORK,root.getCompound("From"));
        f.dest=read(DEST,root.getCompound("To"));
        check(!f.book.quarantined() && f.order().phase()==CARRYING && PIPES.equals(f.order().supply),"resume");
        return f;
    }

    private static void deliver(Path file) throws Exception {
        var f=resume(file);
        f.visit(DEST);
        f.visit(DEST);
        f.counts(4,0,6);
        check(f.order().phase()==DONE,"delivery");
        f.dest.data().getCompound(PROOF).putInt("Shipped",1);
        f.reserve(OTHER,1,VALVE);
        var next=f.book.owned(OWNER,OTHER);
        f.book.visit(next,f.source,f.dest,WORK);
        f.book.visit(next,f.source,f.dest,DEST);
        f.counts(4,0,6);
        check(next.phase()==DONE && f.dest.items().getItem(3).is(valve) && f.source.items().getItem(8).isEmpty(),"second trip");
        check(!CourierJob.load(f.image(),lookup).quarantined(),"closed receipts");
        f=resume(file);
        f.book.cancelOwned(OWNER,ORDER);
        check(!f.order().canReturnDirectly(),"no receipt bypass");
        var saved=f.source.items().removeItem(5,4);
        f.source.items().setItem(5,new ItemStack(Items.DIRT));
        f.visit(WORK);
        check(f.order().phase()==RETURNING && f.source.items().getItem(1).isEmpty(),"no alternative source slot");
        f.source.items().setItem(5,saved);
        f.book=CourierJob.load(f.image(),lookup);
        f.visit(WORK);
        f.visit(WORK);
        f.counts(9,0,1);
        check(f.order().phase()==CANCELLED,"returned");
        System.out.println("PASS JVM2 pipes, valve, two receipts, return only to original cell");
    }

    private static void refusals(Path file) throws Exception {
        denied(()->new Supply(BUILD,BUILDER,JOB,SEAL,-1,true));
        denied(()->new Supply(BUILD,BUILDER,JOB,SEAL,18,true));
        denied(()->PIPES.check(B,17));
        denied(()->VALVE.check(B,2));
        denied(()->new Supply(LandBook.NONE,BUILDER,JOB,SEAL,0,false).check(B,1));
        denied(()->PIPES.check(new CourierAccess.Binding(TOWN,OWNER,CORE,OWNER,WORKER,
                SettlementResidency.Form.PRIVATE,WORKER,WORK,DEST),1));
        var simulated=new SimpleContainer(4);
        var batch=new ItemStack(pipe,5);
        check(CourierOrder.supplySpace(simulated,batch,lookup)==2,"first slot");
        simulated.setItem(2,batch);
        check(CourierOrder.supplySpace(simulated,new ItemStack(valve),lookup)==3,"second slot");
        simulated.setItem(3,new ItemStack(Items.DIRT));
        check(CourierOrder.supplySpace(simulated,new ItemStack(valve),lookup)==-1,"protected slots");
        var bad=new Run();
        denied(()->bad.reserve(ORDER,5,VALVE));
        denied(()->bad.reserve(ORDER,1,PIPES));
        bad.source.items().getItem(5).set(DataComponents.CUSTOM_NAME,Component.literal("named"));
        denied(bad::reserve);
        check(!bad.source.data().contains(CourierOrder.KEY),"failed reservation stamped");
        var changed=new Run();
        changed.reserve();
        changed.source.items().getItem(5).shrink(1);
        changed.visit(WORK);
        changed.counts(8,0,1);
        var wrong=new Run();
        wrong.reserve();
        wrong.source.items().setItem(5,new ItemStack(valve,9));
        wrong.visit(WORK);
        check(wrong.order().phase()==RESERVED && wrong.source.items().getItem(5).getCount()==9,"wrong item");
        var blocked=new Run();
        for (int i=2;i<blocked.dest.items().getContainerSize();i++) blocked.dest.items().setItem(i,new ItemStack(Items.DIRT));
        denied(blocked::reserve);
        for (String key:List.of("Order","Worker","Job","Town","Owner","Chest","Installing","Shipped","Supply")) {
            var f=resume(file);
            f.dest.data().getCompound(PROOF).remove(key);
            f.visit(DEST);
            f.counts(4,5,1);
        }
        var lost=resume(file);
        lost.source.data().putUUID(WarehouseSupply.KEY,id(100));
        lost.visit(DEST);
        lost.counts(4,5,1);
        var stale=resume(file);
        stale.source.data().getCompound(CourierOrder.KEY).getCompound("Irrigation").putInt("Slot",6);
        stale.visit(DEST);
        stale.counts(4,5,1);
        var swapped=resume(file);
        swapped.visit(WORK);
        check(swapped.order().confirmed(swapped.source,swapped.dest),"loaded witnesses");
        swapped.dest=read(DEST,save(swapped.dest));
        swapped.visit(DEST);
        swapped.counts(4,5,1);
        for (String key:List.of("Slot","Build","Valve","PackedDate","Cargo","Count","Private")) {
            var f=resume(file);
            var image=f.image();
            var row=image.getList("Orders",10).getCompound(0);
            var supply=row.getCompound("Irrigation");
            switch (key) {
                case "Slot" -> supply.putInt(key,18);
                case "Build" -> supply.putUUID(key,LandBook.NONE);
                case "Valve" -> supply.putBoolean(key,true);
                case "PackedDate" -> row.putLong(key,10);
                case "Cargo" -> row.put(key,new ItemStack(Items.DIRT,5).save(lookup));
                case "Count" -> row.putInt(key,1);
                case "Private" -> { row.putString("Form","PRIVATE"); row.putUUID("Job",WORKER); }
            }
            var held=CourierJob.load(image.copy(),lookup);
            check(held.quarantined() && held.save(new CompoundTag(),lookup).equals(image),"malformed "+key);
        }
        System.out.println("PASS estimate, stamps, identity, slot limits, wrong goods, no room, seven malformed saves");
    }

    public static void main(String[] args) throws Exception {
        bootstrap();
        var file=Path.of(args[1]);
        if (args[0].equals("seed")) seed(file);
        else { deliver(file); refusals(file); }
    }
}
