package frontier;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static frontier.MailRoutes.*;
import static frontier.MailRescue.*;
import static frontier.MailChecks.*;
import static frontier.PizzaOrderChecks.*;

/** Exercise the production ledger and dispatch gates without simulating an EasyNPC or a loaded world. */
public final class RescueChecks {
    static final UUID lost=id(301),replacement=id(302),key=id(303),parcel=id(304);
    static final BlockPos site=store.north(3);
    static Seal stamp(boolean returning) { return new Seal(lost,key,site,"minecraft:fall",returning); }

    static void seed(Path path) throws Exception {
        for (String kind:List.of("fall","starve","cramming","lava","on_fire","mob_attack","drown","freeze",
                "magic","generic_kill","arrow","explosion","player_attack","cactus","lightning_bolt","in_wall")) {
            for (int flags=0;flags<4;flags++)
                check(possible("minecraft:"+kind,(flags&1)!=0,(flags&2)!=0)
                        ==(flags==0 && List.of("fall","starve","cramming").contains(kind)));
        }
        check(!possible("custom:fall",false,false));
        check(incident("minecraft:fall",true,false).contains("нападения"));
        check(incident("minecraft:lava",false,false).contains("жара"));
        check(incident("minecraft:explosion",true,true).contains("Сменщик"));
        check(!clearPath(List.of(),p->true));
        var pathCells=List.of(site.east(3),site.east(2),site.east());
        check(clearPath(pathCells,p->true));
        for (var blocked:pathCells) check(!clearPath(pathCells,p->!p.equals(blocked)));
        check(!exhausted(1190) && exhausted(1200));
        var book=base();
        var dish=new ItemStack(pizza);
        PizzaSale.stamp(dish,ticket);
        var pay=new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM
                .get(net.minecraft.resources.ResourceLocation.parse("numismatics:bevel")),7);
        var t=new Trip(receipt,null,id(41),ticket,List.of(pay),dish);
        t.worker=lost; t.job=id(300); t.phase=Phase.OUT;
        book.add(t);
        reject(()->seal(book,t,stamp(true)));
        seal(book,t,stamp(false));
        check(t.worker==null && t.phase==Phase.RESCUE && t.total()==56 && book.ordered(buyer));
        reject(()->book.cancel(t));
        reject(()->appoint(book,t,replacement,id(310)));
        t.watch=60;
        reject(()->appoint(book,t,lost,id(310)));
        appoint(book,t,replacement,id(310));
        reject(()->appoint(book,t,id(305),id(311)));
        var p=new Trip(parcel,id(42),id(43),null,List.of(),new ItemStack(Items.PAPER,3));
        p.phase=Phase.BACK; p.worker=id(400); p.job=id(401);
        book.add(p);
        seal(book,p,new Seal(id(400),id(402),site,"minecraft:starve",true));
        NbtIo.writeCompressed(book.save(new CompoundTag(),lookup),path);
    }

    static void resume(Path path) throws Exception {
        var n=NbtIo.readCompressed(path,NbtAccounter.create(1<<20));
        var b=MailRoutes.load(n,lookup);
        check(!b.quarantined() && b.trips.size()==2);
        var t=b.trips.get(receipt);
        check(t.phase==Phase.RESCUE && t.worker.equals(replacement) && t.seal.equals(stamp(false)) && t.total()==56);
        check(PizzaSale.labelled(t.cargo,receipt) && b.boxes.get(id(41)).free());
        for (String key:List.of("Recovery","Worker","Watch","Cargo","Coins")) {
            var bad=n.copy();
            bad.getList("Trips",10).getCompound(0).remove(key);
            damaged(bad);
        }
        var bad=n.copy();
        bad.getList("Trips",10).getCompound(0).putUUID("Worker",lost);
        damaged(bad);
        bad=n.copy();
        bad.getList("Trips",10).getCompound(0).getCompound("Recovery").putString("Cause","minecraft:lava");
        damaged(bad);
        bad=n.copy();
        bad.getList("Trips",10).getCompound(1).getCompound("Recovery").putUUID("Marker",key);
        damaged(bad);
        reject(()->take(b,t,lost,key,site));
        reject(()->take(b,t,replacement,id(410),site));
        reject(()->take(b,t,replacement,key,site.west()));
        var riskBook=reload(b);
        riskBook.trips.get(receipt).risk=true;
        var halted=reload(riskBook);
        var stop=halted.trips.get(receipt);
        reject(()->take(halted,stop,replacement,key,site));
        var folder=path.resolveSibling(path.getFileName()+".receipts");
        reject(()->MailCourier.fence(folder,stop,".discard"));
        RestaurantCounter.claim(folder,order,0,buyer,receipt,".dispatch");
        MailCourier.fence(folder,stop,".discard");
        reject(()->MailCourier.fence(folder,stop,".sale"));
        reject(()->MailCourier.fence(folder,stop,".discard"));
        refund(halted,stop,"unsafe");
        reject(()->refund(halted,stop,"unsafe"));
        var client=reload(halted).boxes.get(id(41));
        check(client.inbox.isEmpty() && client.refundTicket.equals(ticket) && client.refund.getFirst().getCount()==7);
        take(b,t,replacement,key,site);
        reject(()->take(b,t,replacement,key,site));
        check(t.phase==Phase.OUT && t.seal!=null);
        var after=reload(b);
        var continuing=after.trips.get(receipt);
        reject(()->seal(after,continuing,new Seal(replacement,id(403),site,"minecraft:fall",false)));
        refund(after,continuing,"replacement lost");
        check(reload(after).boxes.get(id(41)).refundTicket.equals(ticket));
        var paid=folder.resolve("paid");
        RestaurantCounter.claim(paid,order,0,buyer,receipt,".dispatch");
        MailCourier.fence(paid,t,".sale");
        reject(()->MailCourier.fence(paid,t,".discard"));
        t.phase=Phase.HELD;
        MailCourier.handover(b,t,b.boxes.get(id(41)),null);
        check(!b.ordered(buyer) && PizzaSale.labelled(b.boxes.get(id(41)).inbox,receipt));
        var back=b.trips.get(parcel);
        back.watch=60;
        appoint(b,back,id(411),id(412));
        take(b,back,id(411),id(402),site);
        check(back.phase==Phase.BACK && back.cargo.getCount()==3);
        refund(b,back,"danger");
        reject(()->refund(b,back,"danger"));
        var done=reload(b);
        check(done.trips.isEmpty() && done.boxes.get(id(42)).returned.getCount()==3
                && done.boxes.get(id(43)).inbox.isEmpty() && back.cargo.isEmpty());
    }
    public static void main(String[] args) throws Exception {
        bootstrap();
        if (args[0].equals("seed")) seed(Path.of(args[1]));
        else resume(Path.of(args[1]));
        System.out.println("PASS Mail rescue "+args[0]+" checks="+checks);
    }
}
