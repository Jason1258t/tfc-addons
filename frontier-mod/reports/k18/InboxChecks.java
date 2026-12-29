package frontier;

import java.nio.file.Path;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static frontier.MailRoutes.*;
import static frontier.MailRules.Mode.*;
import static frontier.MailRules.Relation.*;
import static frontier.MailChecks.*;
import static frontier.PizzaOrderChecks.*;

/** Two lanes to one seal. Covers policy changes while the sender is looking at a previous page. */
public final class InboxChecks {
    static Trip dish() {
        var coin=net.minecraft.core.registries.BuiltInRegistries.ITEM
                .get(net.minecraft.resources.ResourceLocation.parse("numismatics:bevel"));
        return new Trip(receipt,null,id(41),ticket,List.of(new ItemStack(coin,7)),ItemStack.EMPTY);
    }
    static Trip parcel() {return new Trip(id(501),id(42),id(41),null,List.of(),new ItemStack(Items.PAPER,3));}
    static void deliver(MailRoutes b,Trip t) {
        if (t.ticket!=null) {
            t.cargo=new ItemStack(pizza);
            PizzaSale.stamp(t.cargo,t.ticket);
        }
        t.phase=Phase.HELD;
        MailCourier.handover(b,t,b.boxes.get(t.to),null);
    }
    static CompoundTag legacy(MailRoutes b) {
        var n=b.save(new CompoundTag(),lookup);
        n.remove("MailVersion");
        for (var tag:n.getList("Addresses",10)) {
            var a=(CompoundTag)tag;
            a.remove("Rules");
            if (a.contains("Parcel")) {
                a.put("Inbox",a.get("Parcel")); a.remove("Parcel");
                a.putUUID("Received",a.getUUID("ParcelId")); a.remove("ParcelId");
            }
        }
        return n;
    }
    static void seed(Path path) throws Exception {
        var b=base();
        var a=b.boxes.get(id(41));
        var s=b.boxes.get(id(42));
        var other=b.boxes.get(id(43));
        check(a.rules.mode()==ALL && a.rules.accepts(s.owner));
        for (var mode:MailRules.Mode.values()) {
            b.mode(a,mode);
            for (var relation:new MailRules.Relation[]{null,TRUST,BLOCK}) {
                b.contact(a,s.owner,relation);
                boolean accepted=mode==ALL && relation!=BLOCK || mode==TRUSTED && relation==TRUST;
                check(a.rules.accepts(s.owner)==accepted);
                var r=reload(b);
                var d=r.boxes.get(a.seal);
                check(d.rules.mode()==mode && d.rules.relation(s.owner)==relation);
                if (accepted) r.add(parcel());
                else reject(()->r.add(parcel()));
                var order=dish();
                r.add(order);
                check(!r.available(d,Slot.ORDER) && r.available(d,Slot.PARCEL)!=accepted);
                r.cancel(order);
                check(d.refundTicket.equals(ticket) && r.available(d,Slot.PARCEL)!=accepted);
                if (accepted) {
                    deliver(r,r.incoming(a.seal,Slot.PARCEL));
                    var saved=reload(r).boxes.get(a.seal);
                    check(saved.parcel.getCount()==3 && saved.refund.getFirst().getCount()==7);
                }
            }
        }
        reject(()->b.contact(a,a.owner,TRUST));
        reject(()->b.contact(a,id(999),TRUST));
        b.mode(a,TRUSTED);
        b.contact(a,s.owner,TRUST);
        b.contact(a,other.owner,BLOCK);
        b.add(parcel()); b.add(dish());
        check(!b.available(a,Slot.PARCEL) && !b.available(a,Slot.ORDER));
        reject(()->b.remove(a));
        reject(()->b.add(new Trip(id(502),other.seal,a.seal,null,List.of(),new ItemStack(Items.PAPER))));
        var wait=reload(b);
        wait.mode(wait.boxes.get(a.seal),ORDERS);
        check(wait.boxes.get(s.seal).returned.getCount()==3 && wait.assigned(receipt) && !wait.assigned(id(501)));
        var p=b.incoming(a.seal,Slot.PARCEL);
        p.phase=Phase.OUT;p.worker=id(600);p.job=id(601);
        NbtIo.writeCompressed(b.save(new CompoundTag(),lookup),path);
    }
    static void resume(Path path) throws Exception {
        var n=NbtIo.readCompressed(path,NbtAccounter.create(1<<20));
        var b=MailRoutes.load(n,lookup);
        check(!b.quarantined() && b.trips.size()==2);
        var a=b.boxes.get(id(41));
        var s=b.boxes.get(id(42));
        var other=b.boxes.get(id(43));
        var p=b.incoming(a.seal,Slot.PARCEL);
        var q=b.incoming(a.seal,Slot.ORDER);
        check(p!=q && p.phase==Phase.OUT && q.total()==56);
        check(a.rules.mode()==TRUSTED && a.rules.accepts(s.owner) && !a.rules.accepts(other.owner));
        var back=reload(b);
        back.contact(back.boxes.get(a.seal),s.owner,BLOCK);
        check(reload(back).outgoing(s.seal).phase==Phase.BACK && back.assigned(receipt));
        var rescued=reload(b);
        var sealed=rescued.outgoing(s.seal);
        MailRescue.seal(rescued,sealed,new MailRescue.Seal(sealed.worker,id(603),store.north(),"minecraft:fall",false));
        rescued.mode(rescued.boxes.get(a.seal),ORDERS);
        check(reload(rescued).boxes.get(s.seal).returned.getCount()==3 && rescued.assigned(receipt));
        reject(()->MailRescue.refund(rescued,sealed,"duplicate"));
        for (boolean first:new boolean[]{false,true}) {
            var r=reload(b);
            deliver(r,r.trips.get(first?p.id:q.id));
            var one=reload(r);
            deliver(one,one.trips.get(first?q.id:p.id));
            var both=reload(one);
            var d=both.boxes.get(a.seal);
            both.mode(d,ORDERS);
            check(d.parcel.is(Items.PAPER) && d.parcel.getCount()==3 && PizzaSale.labelled(d.inbox,receipt));
            check(d.receipt(Slot.PARCEL).equals(p.id) && d.receipt(Slot.ORDER).equals(q.id));
            reject(()->both.remove(d));
            d.clear(first?Slot.ORDER:Slot.PARCEL);
            var partial=reload(both);
            var left=partial.boxes.get(d.seal);
            check(left.free(Slot.ORDER)==first && left.free(Slot.PARCEL)!=first);
            reject(()->partial.remove(left));
            left.clear(first?Slot.PARCEL:Slot.ORDER);
            partial.remove(left);
        }
        for (boolean order:new boolean[]{true,false}) {
            var old=base(); var t=order?dish():parcel();
            old.add(t); deliver(old,t);
            var upgraded=MailRoutes.load(legacy(old),lookup);
            check(!upgraded.quarantined() && upgraded.isDirty());
            var d=reload(upgraded).boxes.get(a.seal);
            check(d.rules.mode()==ALL && d.free(Slot.ORDER)!=order && d.free(Slot.PARCEL)==order);
            check(t.id.equals(d.receipt(t.slot())));
        }
        for (String key:List.of("Rules","Contacts","Mode")) {
            var bad=n.copy();
            var row=bad.getList("Addresses",10).getCompound(0);
            if (key.equals("Rules")) row.remove(key);
            else row.getCompound("Rules").remove(key);
            damaged(bad);
        }
        var bad=n.copy();
        var contacts=bad.getList("Addresses",10).getCompound(0).getCompound("Rules").getList("Contacts",10);
        contacts.add(contacts.getCompound(0).copy());
        damaged(bad);
        bad=n.copy();
        bad.getList("Addresses",10).getCompound(0).getCompound("Rules").putString("Mode","ORDERS");
        damaged(bad);
    }
    public static void main(String[] args) throws Exception {
        bootstrap();
        if (args[0].equals("vectors")) {
            int rows=0;
            try (var input=java.nio.file.Files.newBufferedReader(Path.of(args[1]))) {
                for (var entry:com.google.gson.JsonParser.parseReader(input).getAsJsonArray()) {
                    var r=entry.getAsJsonArray();
                    var b=base();
                    var a=b.boxes.get(id(41));
                    var s=b.boxes.get(id(42));
                    b.mode(a,MailRules.Mode.values()[r.get(0).getAsInt()]);
                    b.contact(a,s.owner,switch(r.get(1).getAsInt()) {
                        case 0 -> null;
                        case 1 -> TRUST;
                        case 2 -> BLOCK;
                        default -> throw new AssertionError();
                    });
                    if (r.get(2).getAsInt()==1) {
                        a.parcel=new ItemStack(Items.PAPER);
                        a.parcelId=id(504);
                    }
                    if (r.get(3).getAsInt()==1) b.add(dish());
                    check((b.available(a,Slot.PARCEL) && a.rules.accepts(s.owner))==(r.get(4).getAsInt()==1));
                    check(b.available(a,Slot.ORDER)==(r.get(5).getAsInt()==1));
                    rows++;
                }
            }
            check(rows==16);
        } else if (args[0].equals("seed")) seed(Path.of(args[1]));
        else {
            resume(Path.of(args[1]));
            if (args.length==3) {
                var old=NbtIo.readCompressed(Path.of(args[2]),NbtAccounter.create(1<<20));
                var migrated=MailRoutes.load(old,lookup);
                check(!migrated.quarantined() && migrated.isDirty() && migrated.trips.size()==2);
                check(reload(migrated).trips.get(receipt).total()==56);
            }
        }
        System.out.println("PASS Inbox "+args[0]+" checks="+checks);
    }
}
