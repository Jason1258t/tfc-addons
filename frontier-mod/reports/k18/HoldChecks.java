package frontier;

import java.nio.file.Path;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import static frontier.MailRoutes.*;
import static frontier.MailChecks.*;
import static frontier.PizzaOrderChecks.*;

/** Two paid orders after pickup, including a retry saved on disk. No world or death event. */
public final class HoldChecks {
    static final long NOW=1000;
    static void seed(Path path) throws Exception {
        var b=base();
        var lead=InboxChecks.dish();
        var next=new PizzaTicket(id(901),b.boxes.get(id(42)).owner,id(902),menu);
        var tail=new Trip(next.receipt(),null,id(42),next,InboxChecks.dish().purse,ItemStack.EMPTY);
        b.add(lead);
        b.add(tail);
        lead.worker=id(201);
        lead.job=id(202);
        for (var t:List.of(lead,tail)) {
            t.phase=Phase.OUT;
            t.cargo=new ItemStack(pizza);
            PizzaSale.stamp(t.cargo,t.ticket);
        }
        tail.follows=lead.id;
        b.defer(lead,NOW,"закрыт проход");
        b.defer(tail,NOW,"второй адрес");
        check(lead.retryAt==NOW+200 && tail.retryAt==0 && !b.firstReady(tail));
        var n=b.save(new CompoundTag(),lookup);
        for (int i=0;i<4;i++) {
            var bad=n.copy();
            var trips=bad.getList("Trips",Tag.TAG_COMPOUND);
            var second=trips.getCompound(1);
            switch (i) {
                case 0 -> second.putUUID("Follows",id(999));
                case 1 -> second.put("Cargo",trips.getCompound(0).getCompound("Cargo").copy());
                case 2 -> second.remove("Coins");
                case 3 -> trips.getCompound(0).remove("Worker");
            }
            damaged(bad);
        }
        NbtIo.writeCompressed(n,path);
    }

    static void read(Path path) throws Exception {
        var n=NbtIo.readCompressed(path,NbtAccounter.create(1<<20));
        var b=MailRoutes.load(n,lookup);
        check(!b.quarantined() && n.equals(b.save(new CompoundTag(),lookup)));
        var lead=b.trips.get(receipt);
        var tail=MailBag.companion(b,lead);
        check(tail.id.equals(id(902)) && tail.worker==null && tail.job==null);
        for (long tick=NOW;tick<NOW+400;tick+=10) {
            if (tick==NOW+200) {
                check(b.due(lead,tick));
                b.defer(lead,tick,"всё ещё закрыто");
            } else check(!b.due(lead,tick));
            check(lead.worker.equals(id(201)) && lead.job.equals(id(202)) && MailBag.companion(b,lead)==tail);
            for (var t:List.of(lead,tail))
                check(PizzaSale.labelled(t.cargo,t.id) && t.phase==Phase.OUT && t.purse.getFirst().getCount()==7);
        }
        check(b.due(lead,NOW+400));
        MailRescue.refund(b,lead,"до выдачи");
        reject(()->MailRescue.refund(b,lead,"повтор"));
        reject(()->MailRescue.refund(b,tail,"повтор"));
        var after=reload(b);
        check(after.trips.isEmpty());
        for (var t:List.of(lead,tail)) {
            var a=after.boxes.get(t.to);
            check(a.refundTicket.equals(t.ticket) && a.refund.size()==1 && a.refund.getFirst().getCount()==7
                    && a.inbox.isEmpty() && a.lastSale==null && !after.available(a,Slot.ORDER));
        }
    }

    public static void main(String[] args) throws Exception {
        MailChecks.bootstrap();
        if (args[0].equals("seed")) seed(Path.of(args[1])); else read(Path.of(args[1]));
        System.out.println("PASS hold "+args[0]+" checks="+checks);
    }
}
