package frontier;

import frontier.CourierAccess.Binding;
import frontier.CourierOrder.Port;
import frontier.SupplyOrder.Bid;
import frontier.SupplyOrder.Purchase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static frontier.CourierChecks.*;
import static frontier.CourierJob.Phase.*;

/** F2's forced FarmStore journal, the real buyer inventory delta, L1 chest ports and the L2 coordinator. */
public final class SupplyChecks {
    private static final UUID BUYER=FarmChecks.ALICE, FARMER=FarmChecks.OWNER, ID=new UUID(6,1);
    private static final String PRODUCT="minecraft:carrot";
    private static final Binding PRIVATE=new Binding(FarmChecks.TOWN,BUYER,CORE,BUYER,WORKER,
            SettlementResidency.Form.PRIVATE,WORKER,WORK,DEST);
    private static Path root;

    static final class Deal {
        final FarmChecks.Farm f=new FarmChecks.Farm();
        final CourierJob book=new CourierJob(lookup);
        final Port src=chest(WORK), dest=chest(DEST);
        final UUID id;
        final Purchase purchase;
        final Path guard;
        final ItemStack batch;
        String status="OK";
        int calls;
        boolean access=true;
        boolean tamper;

        Deal(UUID id) {
            this.id=id;
            f.terms=new FarmAccess.Terms(0,0,6,3);
            f.stock(6);
            FarmChecks.put(f.alice,7,Items.IRON_NUGGET,12);
            purchase=new Purchase(FARMER,f.lot,PRODUCT,3,4);
            batch=f.view().stock().copyWithCount(2);
            guard=root.resolve(id+".once");
        }

        FarmMarket.Result buy() {
            calls++;
            var q=new FarmMarket.Request(id,FARMER,FarmMarket.Action.BUY,f.lot,2,3,-1);
            var paid=f.execute(q,BUYER,status);
            if (tamper) FarmChecks.put(f.alice,0,Items.CARROT,2);
            return paid;
        }

        CourierJob.View order() {
            return book.supply(BUYER,CORE,id,WORKER,DEST,2,PRODUCT,4,
                () -> book.reserve(id,PRIVATE,2,src,dest,purchase,
                    () -> SupplyOrder.transfer(guard,id,BUYER,purchase,batch,f.alice.container(),
                            src,dest,lookup,this::buy,() -> access)));
        }
        void checkBalance(long buyer,long seller,int stock) {
            check(FarmChecks.money(f.alice)==buyer && f.view().balance()==seller && f.view().free()==stock
                    && FarmChecks.money(f.cash)==0,"buyer, farmer, stock, city");
        }
    }

    private static void seed() throws Exception {
        var d=new Deal(ID);
        check(d.order().phase()==RESERVED && d.order().phase()==RESERVED && d.calls==1,"one purchase");
        check(d.batch.save(lookup).equals(d.src.items().getItem(0).save(lookup))
                && d.f.alice.container().countItem(Items.CARROT)==0 && d.dest.items().isEmpty(),"exact stock");
        d.checkBalance(6,6,4);
        var tag=new CompoundTag();
        tag.put("Book",d.book.save(new CompoundTag(),lookup));
        tag.put("Source",save(d.src));
        tag.put("Target",save(d.dest));
        NbtIo.writeCompressed(tag,root.resolve("snapshot.nbt"));
        System.out.println("PASS JVM1 F2->L2->L1: buyer 12 -> 6, seller 0 -> 6, city 0, stock 6 -> 4, reserved 2, one payment");
    }

    private static void restart() throws Exception {
        var tag=NbtIo.readCompressed(root.resolve("snapshot.nbt"),NbtAccounter.create(1<<20));
        var book=CourierJob.load(tag.getCompound("Book"),lookup);
        check(!book.quarantined(),"book");
        var src=read(WORK,tag.getCompound("Source"));
        var dest=read(DEST,tag.getCompound("Target"));
        var o=book.owned(BUYER,ID);
        check(o.purchase.farmer().equals(FARMER) && o.purchase.unit()==3 && o.purchase.ceiling()==4,"purchase");
        var before=src.items().getItem(0).save(lookup);
        for (var phase:List.of(RESERVED,CARRYING,DONE)) {
            var v=book.supply(BUYER,CORE,ID,WORKER,DEST,2,PRODUCT,4,()->{throw new AssertionError("recharged");});
            check(v.phase()==phase,"replay phase "+phase);
            denied(()->book.supply(BUYER,CORE,ID,WORKER,DEST,2,"minecraft:apple",4,()->null));
            denied(()->book.supply(BUYER,CORE,ID,WORKER,DEST,2,PRODUCT,3,()->null));
            denied(()->book.supply(OTHER,CORE,ID,WORKER,DEST,2,PRODUCT,4,()->null));
            denied(()->book.supply(BUYER,CORE,ID,WORKER,DEST,1,PRODUCT,4,()->null));
            book.visit(o,src,dest,o.target());
        }
        check(before.equals(dest.items().getItem(0).save(lookup)) && src.items().isEmpty(),"same components");
        var wrong=tag.getCompound("Book").copy();
        wrong.getList("Orders",10).getCompound(0).getCompound("Supply").putString("Item","minecraft:apple");
        check(CourierJob.load(wrong,lookup).quarantined(),"wrong goods");
        // Even a stale courier save with a different supplier available must not allow a second charge.
        var stale=new Deal(ID);
        denied(stale::order);
        check(stale.calls==0,"guard survived");
        var plain=new Scene();
        plain.reserve();
        denied(()->plain.book.supply(OWNER,CORE,ORDER,WORKER,DEST,4,PRODUCT,3,()->null));
        System.out.println("PASS JVM2 supply restored, receipt replay RESERVED/CARRYING/DONE, exact components, stale save, item/limit/count/owner and L1 collisions, corrupt product");
    }

    private static void failures() throws Exception {
        var d=new Deal(new UUID(6,2));
        var offer=new FreeFarmCounter.Offer(d.f.lot,d.batch.copyWithCount(1),5,3);
        var bid=new Bid(FARMER,offer);
        var rival=new Bid(new UUID(9,9),offer);
        var cheap=new Bid(new UUID(9,9),new FreeFarmCounter.Offer(d.f.lot,d.batch.copyWithCount(1),5,2));
        check(bid.matches(PRODUCT,2,3) && !bid.matches(PRODUCT,2,2) && !bid.matches(PRODUCT,6,4)
                && !bid.matches("minecraft:apple",2,3) && bid.beats(rival) && cheap.beats(bid),"bids");
        check(!SupplyOrder.valid("carrot") && !SupplyOrder.valid("../FAKE"),"ids");

        FarmChecks.put(d.f.alice,1,Items.CARROT,1);
        denied(d::order);
        d.f.alice.container().setItem(1,ItemStack.EMPTY);
        d.src.items().setItem(0,new ItemStack(Items.WHEAT));
        denied(d::order);
        d.src.items().setItem(0,ItemStack.EMPTY);
        for(int i=0;i<27;i++) d.dest.items().setItem(i,new ItemStack(Items.WHEAT,64));
        denied(d::order);
        d.dest.items().clearContent();
        d.dest.mark(ID,"Open");
        denied(d::order);
        d.dest.data().remove(CourierOrder.KEY);
        check(d.calls==0 && Files.notExists(d.guard),"pre-payment");
        d.checkBalance(12,0,6);
        for(int i=0;i<36;i++) if(i!=7) FarmChecks.put(d.f.alice,i,Items.STONE,64);
        d.status="NO_SPACE";
        denied(d::order);
        d.checkBalance(12,0,6);
        d.f.alice.container().clearContent();
        d.status="NO_CHANGE";
        denied(d::order);
        check(Files.notExists(d.guard),"refusal released");
        d.checkBalance(0,0,6);
        FarmChecks.put(d.f.alice,7,Items.IRON_NUGGET,6);
        d.status="OK";
        check(d.order().phase()==RESERVED && d.calls==3,"funded retry");
        d.checkBalance(0,6,4);
        d.book.cancelOwned(BUYER,d.id);
        check(d.order().phase()==CANCELLED && d.calls==3 && d.src.items().countItem(Items.CARROT)==2,"cancel");
        System.out.println("PASS deterministic price/UUID, stock, money, full inventory, occupied source, full or stamped target, funded retry, cancelled delivery keeps paid goods");
        for (int i=0;i<2;i++) {
            var held=new Deal(new UUID(6,3+i));
            held.tamper=i==0;
            held.access=i==0;
            denied(held::order);
            held.checkBalance(6,6,4);
            check(held.src.items().isEmpty() && held.f.alice.container().countItem(Items.CARROT)==2
                    && Files.exists(held.guard),"goods stayed with buyer");
            held.f.alice.container().clearContent();
            denied(held::order);
            check(held.calls==1,"one payment only");
        }
        System.out.println("PASS changed components and permission loss after payment, goods retained by buyer, no second debit");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=FarmChecks.lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        root=Files.createDirectories(Path.of(args[1]));
        FarmChecks.dir=Files.createDirectories(root.resolve(args[0]));
        if (args[0].equals("seed")) seed();
        else { restart(); failures(); }
    }
}
