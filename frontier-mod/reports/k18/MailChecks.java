package frontier;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static frontier.MailRoutes.*;
import static frontier.PizzaOrderChecks.*;

/** Test physical stacks, coin plans and saved addresses without a running game or synthetic entity travel. */
public final class MailChecks {
    private static Item spur,bevel,cog;
    static Item register(String name) {
        return Registry.register(BuiltInRegistries.ITEM,ResourceLocation.parse(name),new Item(new Item.Properties()));
    }
    static Address address(int i) {
        return new Address(id(40+i),i==1?buyer:id(80+i),point.town(),store.east(i*2),"Guest"+i);
    }
    static MailRoutes base() {
        var b=new MailRoutes(lookup);
        for (int i=1;i<=3;i++) b.register(address(i));
        return b;
    }
    static MailRoutes reload(MailRoutes b) {
        var n=b.save(new CompoundTag(),lookup);
        var read=MailRoutes.load(n,lookup);
        check(!read.quarantined() && read.save(new CompoundTag(),lookup).equals(n));
        return read;
    }
    static void damaged(CompoundTag n) {
        var original=n.copy();
        var read=MailRoutes.load(n,lookup);
        check(read.quarantined() && read.save(new CompoundTag(),lookup).equals(original));
    }
    static void seedMail(Path path) throws Exception {
        var b=base();
        var dest=b.boxes.get(id(41));
        check(!b.removable(dest.pos,dest.seal));
        reject(()->b.register(address(1)));
        reject(()->b.register(new Address(id(77),buyer,point.town(),store.south(),"Alias")));
        reject(()->b.register(new Address(id(78),id(99),point.town(),dest.pos,"Alias")));
        reject(()->b.checkDestination(dest,dest.pos.above()));
        var customer=new SimpleContainer(36);
        var cash=new SimpleContainer(27);
        int total=menu.price()+MailFunds.FEE;
        check(total==56);
        customer.setItem(0,new ItemStack(spur,55));
        reject(()->MailFunds.plan(customer,cash,total,lookup,Restaurant::denomination));
        check(customer.countItem(spur)==55 && cash.isEmpty());
        customer.setItem(0,new ItemStack(cog,1));
        reject(()->MailFunds.plan(customer,cash,total,lookup,Restaurant::denomination));
        check(customer.countItem(cog)==1 && cash.isEmpty());
        cash.setItem(0,new ItemStack(bevel,8));
        var reserve=MailFunds.plan(customer,cash,total,lookup,Restaurant::denomination);
        check(customer.countItem(cog)==1 && cash.countItem(bevel)==8);
        reserve.apply();
        check(customer.countItem(bevel)==1 && cash.countItem(cog)==1 && cash.countItem(bevel)==0);
        check(reserve.coins().size()==1 && reserve.coins().getFirst().getCount()==7);
        reject(reserve::apply);
        var t=new Trip(receipt,null,dest.seal,ticket,reserve.coins(),ItemStack.EMPTY);
        b.add(t);
        check(b.owes(cook) && b.ordered(buyer) && b.assigned(receipt));
        reject(()->b.remove(dest));
        reject(()->b.checkDestination(dest,store));
        reject(()->b.add(new Trip(id(301),id(42),id(41),null,List.of(),new ItemStack(Items.PAPER))));
        var cancelled=reload(b);
        cancelled.cancel(cancelled.incoming(dest.seal));
        var after=reload(cancelled);
        var failed=after.boxes.get(dest.seal);
        check(!after.assigned(receipt) && !after.ordered(buyer) && !failed.free());
        var refund=MailFunds.insert(customer,36,failed.refund,lookup);
        refund.apply();
        check(customer.countItem(bevel)==8);
        reject(refund::apply);
        var parcel=new Trip(id(302),id(42),id(43),null,List.of(),new ItemStack(Items.PAPER,3));
        b.add(parcel);
        var r=reload(b);
        r.cancel(r.outgoing(id(42)));
        var returned=reload(r);
        check(returned.outgoing(id(42))==null && returned.boxes.get(id(42)).returned.getCount()==3);
        reject(()->returned.remove(returned.boxes.get(id(42))));
        check(MailMenu.sendable(parcel.cargo) && !MailMenu.sendable(ItemStack.EMPTY));
        t.worker=id(16); t.job=id(17); t.phase=Phase.OUT;
        t.cargo=new ItemStack(pizza);
        PizzaSale.stamp(t.cargo,ticket);
        check(!MailMenu.sendable(t.cargo));
        parcel.phase=Phase.OUT; parcel.worker=id(18); parcel.job=id(19);
        NbtIo.writeCompressed(b.save(new CompoundTag(),lookup),path);
        System.out.println("PASS Mail seed escrow=56 change=8 address=bound parcel=3 checks="+checks);
    }
    static void resumeMail(Path path) throws Exception {
        var n=NbtIo.readCompressed(path,NbtAccounter.create(1<<20));
        var b=MailRoutes.load(n,lookup);
        check(!b.quarantined() && b.trips.size()==2);
        var t=b.trips.get(receipt);
        check(t.ticket.equals(ticket) && t.worker.equals(id(16)) && t.job.equals(id(17)) && t.total()==56
                && t.phase==Phase.OUT && PizzaSale.labelled(t.cargo,receipt));
        check(b.incoming(id(43)).cargo.getCount()==3 && b.outgoing(id(42)).id.equals(id(302)));
        var bad=n.copy();
        bad.getList("Trips",10).getCompound(0).putUUID("To",id(42));
        damaged(bad);
        bad=n.copy();
        bad.getList("Trips",10).getCompound(0).remove("Cargo");
        damaged(bad);
        bad=n.copy();
        bad.getList("Trips",10).getCompound(0).getList("Coins",10).getCompound(0).putInt("count",1);
        damaged(bad);
        bad=n.copy();
        bad.getList("Trips",10).getCompound(1).putUUID("Worker",id(16));
        damaged(bad);
        bad=n.copy();
        bad.getList("Addresses",10).getCompound(0).putUUID("Owner",id(92));
        damaged(bad);
        bad=n.copy();
        bad.getList("Addresses",10).add(bad.getList("Addresses",10).getCompound(0).copy());
        damaged(bad);
        for (int h:new int[]{0,1,7,30,Integer.MAX_VALUE}) for (int m:new int[]{0,1,7,30,Integer.MAX_VALUE})
            check(MailCourier.quicker(h,m)==(h<m));
        var bag=new SimpleContainer(36);
        for(int i=0;i<36;i++) bag.setItem(i,new ItemStack(Items.STONE,64));
        reject(()->MailFunds.insert(bag,36,List.of(t.cargo),lookup));
        check(MailCourier.room(bag,t.cargo,lookup)==null);
        check(t.cargo.getCount()==1 && bag.countItem(pizza)==0);
        bag.removeItemNoUpdate(10);
        var transfer=MailCourier.room(bag,t.cargo,lookup);
        check(transfer!=null && bag.countItem(pizza)==0);
        var copy=reload(b);
        var inHand=copy.trips.get(receipt);
        var client=copy.boxes.get(id(41));
        inHand.phase=Phase.HELD;
        reject(()->MailCourier.handover(copy,inHand,copy.boxes.get(id(42)),transfer));
        MailCourier.handover(copy,inHand,client,transfer);
        check(client.inbox.isEmpty() && receipt.equals(client.received));
        reject(()->MailCourier.handover(copy,inHand,client,null));
        check(PizzaSale.labelled(bag.getItem(10),receipt));
        reject(transfer::apply);
        var cash=new SimpleContainer(27);
        var pay=MailFunds.insert(cash,27,t.purse,lookup);
        pay.apply();
        check(FarmInventory.copy(cash,27,Restaurant::denomination).balance(0)==56);
        reject(pay::apply);
        var r=reload(b);
        r.cancel(r.outgoing(id(42)));
        check(reload(r).outgoing(id(42)).phase==Phase.BACK);
        var box=b.boxes.get(t.to);
        t.phase=Phase.HELD;
        box.lastSale=ticket;
        MailCourier.handover(b,t,box,null);
        reject(()->MailCourier.handover(b,t,box,transfer));
        var done=reload(b);
        check(ticket.equals(done.boxes.get(t.to).lastSale));
        check(!done.owes(cook) && !done.ordered(buyer) && PizzaSale.labelled(done.boxes.get(t.to).inbox,receipt));
        reject(()->done.checkDestination(done.boxes.get(t.to),store));
        System.out.println("PASS Mail reload routes=25 wrongRecipient=blocked purse=56 full=blocked replay=blocked checks="+checks);
    }
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var registry=BuiltInRegistries.ITEM;
        ((MappedRegistry<?>)registry).unfreeze();
        pizza=register(KitchenPizza.COOKED);
        spur=register("numismatics:spur"); bevel=register("numismatics:bevel"); cog=register("numismatics:cog");
        registry.freeze();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }
    public static void main(String[] args) throws Exception {
        bootstrap();
        if (args[0].equals("seed")) seedMail(Path.of(args[1]));
        else resumeMail(Path.of(args[1]));
    }
}
