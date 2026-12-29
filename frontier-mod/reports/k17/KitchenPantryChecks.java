package frontier;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import static frontier.CourierChecks.*;

/** Vanilla inventory movement is real. Only the detached TFC comparison tag is a fixture. */
public final class KitchenPantryChecks {
    private static CompoundTag row(CompoundTag journal) {
        return journal.getList("Orders",Tag.TAG_COMPOUND).getCompound(0);
    }

    private static CompoundTag cabbage() {
        var food=new CompoundTag();
        food.putLong("creation_date",1234);
        var components=new CompoundTag();
        components.put("tfc:food",food);
        var item=new CompoundTag();
        item.putString("id","tfc:food/cabbage");
        item.putInt("count",5);
        item.put("components",components);
        return item;
    }

    private static void seed(Path file) throws Exception {
        var scene=new Scene();
        scene.dest.items().setItem(0,goods(1));
        scene.reserve();
        scene.visit(WORK);
        scene.visit(DEST);
        scene.counts(2,0,5);
        var journal=scene.image();
        scene.reload();
        check(journal.equals(scene.image()) && scene.view().phase()==CourierJob.Phase.DONE,"legacy receipt");
        denied(()->scene.o().lot(scene.dest));
        scene.dest.data().putUUID(WarehouseSupply.KEY,id(17));
        var after=cabbage();
        var proof=KitchenLot.proof(scene.dest,0,4,1234,after);
        check(proof!=null && KitchenLot.valid(proof,4,1234),"proof");
        check(KitchenLot.proof(scene.dest,-1,4,1234,after)==null && KitchenLot.proof(scene.dest,27,4,1234,after)==null
                && KitchenLot.proof(scene.dest,0,6,1234,after)==null && KitchenLot.proof(scene.dest,0,4,1235,after)==null,
                "slot, size and date");
        after.putString("id","tfc:food/carrot");
        check(KitchenLot.proof(scene.dest,0,4,1234,after)!=null,"carrot");
        after.putString("id","tfc:food/vegetables_soup");
        check(KitchenLot.proof(scene.dest,0,4,1234,after)==null,"not an ingredient");
        after.putString("id","tfc:food/carrot");
        after.putString("oversized","a".repeat(4096));
        check(KitchenLot.proof(scene.dest,0,4,1234,after)==null,"bounded proof");
        row(journal).putLong("PackedDate",1234);
        row(journal).put(KitchenLot.KEY,proof.copy());
        scene.dest.data().getCompound(CourierOrder.KEY).put(KitchenLot.KEY,proof.copy());
        var root=new CompoundTag();
        root.put("Orders",journal);
        root.put("Receiver",save(scene.dest));
        NbtIo.writeCompressed(root,file);
        System.out.println("PASS JVM 1 legacy DONE, merged 1+4, proof constraints, compressed journal and real chest");
    }

    private static void reload(Path file) throws Exception {
        var root=NbtIo.readCompressed(file,NbtAccounter.create(1<<20));
        var journal=root.getCompound("Orders");
        var book=CourierJob.load(journal,lookup);
        var order=book.inbound(TOWN,OWNER,DEST);
        var dest=read(DEST,root.getCompound("Receiver"));
        var mark=dest.data().getCompound(CourierOrder.KEY);
        var proof=mark.getCompound(KitchenLot.KEY);
        check(order!=null && book.inbound(TOWN,OTHER,DEST)==null && book.inbound(TOWN,OWNER,WORK)==null,"scope");
        denied(()->order.lot(read(WORK,root.getCompound("Receiver"))));
        proof.putInt("Slot",1);
        denied(()->order.lot(dest));
        proof.putInt("Slot",0);
        dest.data().putUUID(WarehouseSupply.KEY,id(18));
        denied(()->order.lot(dest));
        dest.data().putUUID(WarehouseSupply.KEY,id(17));
        var lot=order.lot(dest);
        check(lot.slot()==0 && lot.count()==4 && lot.date()==1234 && lot.image().equals(cabbage()),"proof restored");
        denied(()->order.lot(read(DEST,root.getCompound("Receiver"))));
        denied(()->order.claim(dest,new KitchenLot(0,5,1234,cabbage())));
        order.claim(dest,lot);
        denied(()->order.claim(dest,lot));
        check(dest.matches(ORDER,"Receiving"),"claim first");
        var spent=book.save(new CompoundTag(),lookup);
        check(!row(spent).contains(KitchenLot.KEY) && row(spent).getLong("PackedDate")==1234,"preserve history");
        var oldBook=CourierJob.load(journal,lookup);
        var newBook=CourierJob.load(spent,lookup);
        denied(()->newBook.owned(OWNER,ORDER).lot(read(DEST,root.getCompound("Receiver"))));
        denied(()->oldBook.owned(OWNER,ORDER).lot(dest));
        dest.mark(ORDER,"KitchenReceived");
        denied(()->oldBook.owned(OWNER,ORDER).lot(dest));
        denied(()->newBook.owned(OWNER,ORDER).lot(dest));
        check(newBook.replay(OWNER,CORE,ORDER,WORKER,DEST,4).phase()==CourierJob.Phase.DONE,"receipt remains");
        var bad=journal.copy();
        row(bad).putLong("PackedDate",0);
        var locked=CourierJob.load(bad,lookup);
        check(locked.quarantined() && bad.equals(locked.save(new CompoundTag(),lookup)),"malformed journal");
        System.out.println("PASS JVM 2 two witnesses, stale and mixed snapshots rejected, corrupt journal quarantined");
    }

    private static void visits() {
        var point=new DiningRoom.Counter(TOWN,OWNER,WORKER,VACANCY,DEST.north(),DEST,id(18));
        var visit=LandBook.Action.PANTRY_VISIT;
        var retire=LandBook.Action.REMOVE_COUNTER;
        var offer=new KitchenBook.Offer(point.seal(),8,1200,visit);
        var q=new LandBook.Request(48,visit,CORE,DEST,CORE,point.seal(),8,0);
        check(offer.matches(point,q,1199) && !offer.matches(point,q,1200),"visit expiry boundary");
        check(!offer.matches(null,q,100) && !offer.matches(new DiningRoom.Counter(TOWN,OWNER,WORKER,VACANCY,
                DEST.north(),DEST,id(19)),q,100),"missing or replaced counter");
        check(!offer.matches(point,new LandBook.Request(48,visit,CORE,WORK,CORE,point.seal(),8,0),100),"other address");
        check(!offer.matches(point,new LandBook.Request(48,visit,CORE,DEST,CORE,point.seal(),9,0),100),"other revision");
        check(!offer.matches(point,new LandBook.Request(48,visit,CORE,DEST,CORE,id(19),8,0),100),"other seal");
        var removal=new LandBook.Request(48,retire,CORE,DEST,CORE,point.seal(),8,0);
        var obsolete=new KitchenBook.Offer(point.seal(),8,1200,retire);
        check(!offer.matches(point,removal,100) && !obsolete.matches(point,q,100)
                && obsolete.matches(point,removal,100),"counter removal and visit isolated");
        System.out.println("K18 PASS visit expiry, replaced counter, address, revision, seal and action");
    }

    private static void stock() {
        var source=(ChestBlockEntity)chest(DEST).items();
        var store=(ChestBlockEntity)chest(DEST.east(2)).items();
        source.setItem(0,goods(5));
        store.setItem(0,new ItemStack(Items.DIAMOND,7));
        var lot=new KitchenLot(0,4,1234,(CompoundTag)goods(5).save(lookup));
        denied(()->lot.transfer(source,source,1,lookup));
        denied(()->lot.transfer(source,store,0,lookup));
        denied(()->lot.transfer(source,store,27,lookup));
        denied(()->new KitchenLot(0,6,1234,lot.image()).transfer(source,store,1,lookup));
        source.setItem(0,new ItemStack(Items.CARROT,5));
        denied(()->lot.transfer(source,store,1,lookup));
        source.setItem(0,goods(4));
        denied(()->lot.transfer(source,store,1,lookup));
        source.setItem(0,goods(5));
        lot.transfer(source,store,1,lookup);
        denied(()->lot.transfer(source,store,2,lookup));
        check(ItemStack.matches(source.getItem(0),goods(1)) && ItemStack.matches(store.getItem(1),goods(4))
                && store.countItem(Items.DIAMOND)==7 && store.countItem(Items.CARROT)==4,"take exact delta");
        var last=new KitchenLot(0,1,1234,(CompoundTag)goods(1).save(lookup));
        last.transfer(source,store,2,lookup);
        check(source.isEmpty() && ItemStack.matches(store.getItem(2),goods(1)),"no residual");
        System.out.println("PASS actual transfer, count/component mismatch blocked, unrelated slot preserved, 5 → 1+4, 1 → 0+1");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if (args[0].equals("seed")) { seed(Path.of(args[1])); return; }
        reload(Path.of(args[1]));
        visits();
        stock();
    }
}
