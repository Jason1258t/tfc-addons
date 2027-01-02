package frontier;

import frontier.CourierAccess.Binding;
import frontier.CourierOrder.Port;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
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
import static frontier.CourierChecks.*;
import static frontier.CourierJob.Phase.*;

/** Two independent processes. Real chest block entities and a detached 45-slot cart inventory. */
public final class FreightChecks {
    static final Binding PRIVATE = new Binding(TOWN,OWNER,CORE,OWNER,WORKER,
            SettlementResidency.Form.PRIVATE,WORKER,WORK,DEST);
    static final class Trip {
        CourierJob book=new CourierJob(lookup);
        Port source=chest(WORK), target=chest(DEST);
        SimpleContainer cart=new SimpleContainer(45);
        CourierOrder o(){return book.owned(OWNER,ORDER);}
        void counts(int start,int freight,int end) {
            check(source.items().countItem(Items.CARROT)==start && cart.countItem(Items.CARROT)==freight
                    && target.items().countItem(Items.CARROT)==end && o().view(OWNER).cargo().isEmpty(),
                    "cargo count "+start+"/"+freight+"/"+end+" "+o().phase()+" "+o().reason+" "+image());
        }
        void move(){o().transferFreight(source,target,cart,lookup);}
        void reserve(){
            source.items().setItem(0,goods(6));
            book.reserve(ORDER,PRIVATE,4,source,target);
            o().freight=new FreightOrder(id(100),id(101),Direction.NORTH);
        }
        CompoundTag image(){
            var n=new CompoundTag();
            n.put("Book",book.save(new CompoundTag(),lookup));
            n.put("Start",save(source));
            n.put("End",save(target));
            if (!cart.getItem(0).isEmpty()) n.put("Cart",cart.getItem(0).save(lookup));
            return n;
        }
        void reload(CompoundTag n){
            book=CourierJob.load(n.getCompound("Book"),lookup);
            check(!book.quarantined(),"valid freight journal");
            source=read(WORK,n.getCompound("Start"));
            target=read(DEST,n.getCompound("End"));
            cart=new SimpleContainer(45);
            if(n.contains("Cart")) cart.setItem(0,ItemStack.parse(lookup,n.get("Cart")).orElseThrow());
        }
    }

    static void seed(Path file) throws Exception {
        var t=new Trip();
        t.reserve();
        t.reload(t.image());
        t.counts(6,0,0);
        t.cart.setItem(42,new ItemStack(Items.WHEAT));
        t.move();
        check(t.o().phase()==RESERVED,"foreign cart");
        t.cart.clearContent();
        t.o().arrive(t.source,t.target,lookup);
        t.counts(6,0,0);
        t.move();
        t.counts(2,4,0);
        check(t.o().phase()==CARRYING && ItemStack.matches(t.cart.getItem(0),goods(4)),"actual cart contents");
        var root=t.image();
        var entry=root.getCompound("Book").getList("Orders",10).getCompound(0);
        check(entry.contains("Manifest") && !entry.contains("Reserved") && !entry.contains("Cargo")
                && entry.get("Manifest").equals(root.get("Cart")),"manifest only");
        NbtIo.writeCompressed(root,file);
        System.out.println("PASS JVM 1 private order, occupied cart and fallback on foot denied, 6/0/0 -> 2/4/0, exact stack, no Cargo in journal");
    }

    static void resume(Path file) throws Exception {
        var root=NbtIo.readCompressed(file,NbtAccounter.create(1<<20));
        var t=new Trip();
        t.reload(root.copy());
        t.counts(2,4,0);
        check(t.o().freight.horse.equals(id(100)) && t.o().freight.cart.equals(id(101)),"actual team");
        t.cart.clearContent();
        t.move();
        t.counts(2,0,0);
        check(t.o().phase()==CARRYING,"no generation from manifest");
        t.reload(root.copy());
        t.cart.getItem(0).remove(DataComponents.CUSTOM_NAME);
        t.move();
        t.counts(2,4,0);
        check(t.o().phase()==CARRYING,"changed components");
        t.reload(root.copy());
        for(int i=0;i<27;i++) t.target.items().setItem(i,new ItemStack(Items.STONE,64));
        t.move();
        t.counts(2,4,0);
        check(t.o().phase()==CARRYING,"full destination");
        t.target.items().setItem(0,goods(60));
        t.move();
        t.reload(t.image());
        for(int i=0;i<20;i++) t.move();
        t.counts(2,0,64);
        check(t.o().phase()==DONE && ItemStack.matches(t.target.items().getItem(0),goods(64)),"once");
        System.out.println("PASS JVM 2 restored, empty cart cannot recreate cargo, changed components and full receiver blocked, exact 60+4, 20 replays");
        t.reload(root.copy());
        t.book.cancelOwned(OWNER,ORDER);
        t.reload(t.image());
        t.source.items().setItem(0,new ItemStack(Items.STONE));
        t.move();
        check(t.o().phase()==RETURNING && t.cart.countItem(Items.CARROT)==4,"blocked return");
        t.source.items().setItem(0,goods(2));
        t.move();
        t.reload(t.image());
        t.counts(6,0,0);
        check(t.o().phase()==CANCELLED,"closed return");
        for (String action : List.of("dual","parallel","missing")) {
            var n=root.getCompound("Book").copy();
            var row=n.getList("Orders",10).getCompound(0);
            switch (action) {
                case "dual" -> row.put("Cargo",root.get("Cart").copy());
                case "parallel" -> row.getCompound("Freight").putString("Side","EAST");
                case "missing" -> row.remove("Manifest");
            }
            check(CourierJob.load(n,lookup).quarantined(),"corrupt "+action);
        }
        System.out.println("PASS saved return waits for source, 6/0/0 CANCELLED, dual cargo, wrong lane and lost manifest quarantined");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var file=Files.createDirectories(Path.of(args[1])).resolve("restart.nbt");
        if(args[0].equals("seed")) seed(file); else resume(file);
    }
}
