package frontier;

import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static frontier.MailRoutes.*;
import static frontier.MailChecks.*;
import static frontier.PizzaOrderChecks.*;
import static frontier.InboxChecks.*;

/** A waiting refusal and a collection in progress have the same parcel receipt. */
public final class KeepChecks {
    static void seed(Path path) throws Exception {
        var b=ReturnChecks.delivered();
        var a=b.boxes.get(id(41));
        var src=b.boxes.get(id(42));
        var parcel=a.parcelId;
        var pizzaOrder=dish();
        b.add(pizzaOrder);
        deliver(b,pizzaOrder);
        reject(()->b.keep(a,parcel));
        b.decline(a,parcel);
        src.returned=new ItemStack(Items.STONE);
        b.collect(a);
        check(b.trips.isEmpty() && a.declining && a.parcel.getCount()==3);
        reject(()->b.keep(src,parcel));
        reject(()->b.keep(a,receipt));
        b.keep(a,parcel);
        reject(()->b.keep(a,parcel));
        check(!a.declining && a.sender.equals(src.owner) && a.parcelId.equals(parcel)
                && a.parcel.getCount()==3 && src.returned.is(Items.STONE) && PizzaSale.labelled(a.inbox,receipt));
        src.returned=ItemStack.EMPTY;
        b.remove(src);
        b.decline(a,parcel);
        b.collect(a);
        check(b.trips.isEmpty() && a.declining);
        NbtIo.writeCompressed(b.save(new CompoundTag(),lookup),path);
    }

    static void read(Path path) throws Exception {
        var b=MailRoutes.load(NbtIo.readCompressed(path,NbtAccounter.create(1<<20)),lookup);
        check(!b.quarantined());
        var a=b.boxes.get(id(41));
        var parcel=a.parcelId;
        check(a.declining && parcel.equals(id(501)) && a.sender.equals(id(82)));
        b.keep(a,parcel);
        b.register(address(2));
        check(!a.declining && b.trips.isEmpty());
        b.decline(a,parcel);
        b.collect(a);
        var t=b.trips.get(parcel);
        check(t.phase==Phase.COLLECT && a.parcel.isEmpty());
        reject(()->b.keep(b.boxes.get(id(42)),parcel));
        b.keep(a,parcel);
        check(!a.declining && a.parcelId.equals(parcel) && a.parcel.getCount()==3 && b.trips.isEmpty());
        reject(()->b.keep(a,parcel));
        b.decline(a,parcel);
        b.collect(a);
        var carried=b.trips.get(parcel);
        carried.worker=id(201); carried.job=id(202); carried.phase=Phase.BACK;
        reject(()->b.keep(a,parcel));
        var again=reload(b);
        var dest=again.boxes.get(a.seal);
        check(dest.parcel.isEmpty() && again.trips.get(parcel).cargo.getCount()==3
                && PizzaSale.labelled(dest.inbox,receipt) && dest.lastSale.equals(ticket));
    }

    public static void main(String[] args) throws Exception {
        MailChecks.bootstrap();
        if (args[0].equals("seed")) seed(Path.of(args[1])); else read(Path.of(args[1]));
        System.out.println("PASS keep "+args[0]+" checks="+checks);
    }
}
