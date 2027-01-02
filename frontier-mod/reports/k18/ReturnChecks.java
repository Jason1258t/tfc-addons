package frontier;

import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static frontier.MailRoutes.*;
import static frontier.MailChecks.*;
import static frontier.PizzaOrderChecks.*;
import static frontier.InboxChecks.*;
import static frontier.MailReturns.*;

/** Actual mail ledger and inventory in two JVMs. Movement and block interaction are separate stand checks. */
public final class ReturnChecks {
    static final Depot holder=new Depot(id(82),point.town(),store);

    static MailRoutes delivered() {
        var b=base(); var p=parcel(); b.add(p); deliver(b,p);
        return b;
    }

    static void ordinary() {
        var b=delivered(); var dest=b.boxes.get(id(41)); var src=b.boxes.get(id(42));
        reject(()->depart(b,src,store.above(2)));
        reject(()->depart(b,src,store.below()));
        check(b.boxes.get(src.seal)==src && dest.forward==null);
        b.decline(dest,dest.parcelId);
        b.collect(dest); // sender offline, still has an address
        var trip=b.trips.get(id(501));
        check(trip.depot==null && trip.from.equals(src.seal));
        reject(()->depart(b,src,store));
        b.stopCollection(trip);
        b.remove(src);
        b.decline(dest,dest.parcelId);
        b.collect(dest);
        check(dest.declining && dest.parcel.getCount()==3 && b.trips.isEmpty());
        var again=reload(b);
        again.register(address(2));
        var target=again.boxes.get(dest.seal);
        again.collect(target);
        check(again.trips.get(id(501)).from.equals(src.seal));
    }

    static MailRoutes returning() {
        var before=delivered();
        depart(before,before.boxes.get(id(42)),store);
        var saved=before.save(new CompoundTag(),lookup);
        saved.getList("Addresses",10).getCompound(0).getCompound("Forward").putUUID("Owner",buyer);
        damaged(saved);
        var b=reload(before);
        var dest=b.boxes.get(id(41));
        check(holder.equals(dest.forward) && b.boxes.size()==2);
        b.decline(dest,dest.parcelId);
        b.collect(dest);
        var t=b.trips.get(id(501));
        check(t.depot.equals(holder) && t.source(b).equals(store) && t.phase==Phase.COLLECT && dest.parcel.isEmpty());
        reject(()->MailReturns.store(b,t));
        b.defer(t,10,"нет прохода");
        var c=reload(b);
        c.stopCollection(c.trips.get(t.id));
        var restored=c.boxes.get(dest.seal);
        check(restored.parcel.getCount()==3 && restored.sender.equals(holder.owner()) && restored.forward.equals(holder));
        c.decline(restored,t.id);
        c.collect(restored);
        var back=c.trips.get(t.id);
        back.worker=id(201); back.job=id(202); back.phase=Phase.BACK;
        var n=c.save(new CompoundTag(),lookup);
        for (int i=0;i<5;i++) {
            var bad=n.copy();
            var row=bad.getList("Trips",10).getCompound(0);
            switch (i) {
                case 0 -> row.putString("Phase","OUT");
                case 1 -> row.putUUID("From",id(43));
                case 2 -> row.getCompound("Depot").putUUID("Town",id(77));
                case 3 -> row.getCompound("Depot").putLong("Core",store.above(2).asLong());
                case 4 -> row.remove("Depot");
            }
            damaged(bad);
        }
        c.defer(back,200,"путь назад");
        return reload(c);
    }

    static void seed(Path path) throws Exception {
        ordinary();
        for (var dir:net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var post=TradePost.Layout.fromBook(store.above(),dir);
            for (var road:java.util.List.of(store,store.above())) {
                var entry=approach(post,road,dir);
                check(entry.entrance().equals(post.customer()) && entry.stand().equals(road.relative(dir,2)));
                check(approach(post,road,dir.getOpposite())==null);
            }
        }
        var raised=delivered();
        var address=raised.boxes.get(id(41));
        depart(raised,raised.boxes.get(id(42)),store.above());
        raised.decline(address,address.parcelId);
        raised.collect(address);
        var restored=reload(raised);
        var toBook=restored.trips.get(id(501));
        check(toBook.source(restored).equals(store) && toBook.depot.core().equals(store.above()));
        toBook.phase=Phase.BACK; toBook.worker=id(201); toBook.job=id(202);
        MailReturns.store(restored,toBook);
        var atBook=reload(restored);
        var bag=new SimpleContainer(36);
        reject(()->claim(atBook,holder,id(501),bag));
        claim(atBook,new Depot(holder.owner(),holder.town(),store.above()),id(501),bag);
        check(bag.countItem(Items.PAPER)==3);
        var rejoin=delivered();
        depart(rejoin,rejoin.boxes.get(id(42)),store);
        rejoin.reconnect(address(2));
        check(rejoin.boxes.get(id(41)).forward==null);
        var stopping=delivered();
        depart(stopping,stopping.boxes.get(id(42)),store);
        var dest=stopping.boxes.get(id(41));
        stopping.decline(dest,dest.parcelId);
        stopping.collect(dest);
        stopping.reconnect(address(2));
        stopping.stopCollection(stopping.trips.get(id(501)));
        check(reload(stopping).boxes.get(id(41)).forward==null);
        var b=returning();
        var t=b.trips.get(id(501));
        check(!b.due(t,399) && b.due(t,400) && t.worker.equals(id(201)) && t.depot.equals(holder));
        var accident=reload(b);
        var lost=accident.trips.get(t.id);
        MailRescue.seal(accident,lost,new MailRescue.Seal(lost.worker,id(990),store.east(4),"minecraft:fall",true));
        var saved=reload(accident);
        MailRescue.refund(saved,saved.trips.get(t.id),"риск");
        check(saved.returnsAtCore.get(t.id).cargo().getCount()==3 && saved.trips.isEmpty());
        MailReturns.store(b,t);
        reject(()->MailReturns.store(b,t));
        check(b.returnsAtCore.size()==1 && t.cargo.isEmpty() && b.trips.isEmpty());
        NbtIo.writeCompressed(b.save(new CompoundTag(),lookup),path);
    }

    static void read(Path path) throws Exception {
        var n=NbtIo.readCompressed(path,NbtAccounter.create(1<<20));
        var b=MailRoutes.load(n,lookup);
        var key=id(501);
        check(!b.quarantined() && n.equals(b.save(new CompoundTag(),lookup)));
        var inventory=new SimpleContainer(36);
        for (var bad:java.util.List.of(new Depot(buyer,holder.town(),store),
                new Depot(holder.owner(),id(55),store),new Depot(holder.owner(),holder.town(),store.west())))
            reject(()->claim(b,bad,key,inventory));
        reject(()->claim(b,holder,id(502),inventory));
        check(inventory.isEmpty() && b.returnsAtCore.size()==1);
        for (int i=0;i<36;i++) inventory.setItem(i,new ItemStack(Items.STONE,64));
        inventory.setItem(20,new ItemStack(Items.PAPER,62));
        reject(()->claim(b,holder,key,inventory));
        check(inventory.getItem(20).getCount()==62 && b.returnsAtCore.get(key).cargo().getCount()==3);
        inventory.setItem(34,ItemStack.EMPTY);
        claim(b,holder,key,inventory);
        check(inventory.countItem(Items.PAPER)==65 && b.returnsAtCore.isEmpty());
        reject(()->claim(b,holder,key,inventory));
        var after=reload(b);
        reject(()->claim(after,holder,key,inventory));
        check(inventory.countItem(Items.PAPER)==65);
        var dup=n.copy();
        var rows=dup.getList("Returns",10);
        rows.add(rows.getCompound(0).copy());
        damaged(dup);
        var dupParcel=delivered().save(new CompoundTag(),lookup);
        dupParcel.put("Returns",n.get("Returns").copy());
        damaged(dupParcel);
        var invalid=n.copy();
        invalid.getList("Returns",10).getCompound(0).putUUID("Owner",LandBook.NONE);
        damaged(invalid);
    }

    public static void main(String[] args) throws Exception {
        MailChecks.bootstrap();
        if (args[0].equals("seed")) seed(Path.of(args[1])); else read(Path.of(args[1]));
        System.out.println("PASS returns "+args[0]+" checks="+checks);
    }
}
