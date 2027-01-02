package frontier;

import java.nio.file.Path;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static frontier.MailRoutes.*;
import static frontier.MailChecks.*;
import static frontier.PizzaOrderChecks.*;
import static frontier.InboxChecks.dish;
import static frontier.InboxChecks.parcel;
import static frontier.InboxChecks.deliver;

public final class DispatchChecks {
    static Trip second() { return new Trip(id(502),id(43),id(42),null,List.of(),new ItemStack(Items.STONE,2)); }
    static void finance() {
        var bevel=dish().purse.getFirst().getItem();
        for (boolean municipal:new boolean[]{false,true}) {
            var till=new SimpleContainer(27);
            var treasury=new SimpleContainer(27);
            var pouch=dish().purse;
            var plan=MailFunds.proceeds(till,municipal?treasury:null,pouch,48,lookup);
            check(till.isEmpty() && treasury.isEmpty());
            plan.apply();
            check(till.countItem(bevel)==(municipal?6:7) && treasury.countItem(bevel)==(municipal?1:0));
            reject(plan::apply);
            check(till.countItem(bevel)+treasury.countItem(bevel)==7);
            reject(()->MailFunds.proceeds(till,till,pouch,48,lookup));
            reject(()->MailFunds.proceeds(till,treasury,pouch,56,lookup));
            reject(()->MailFunds.proceeds(till,treasury,List.of(new ItemStack(Items.PAPER)),48,lookup));
        }
        var tight=new SimpleContainer(1);
        tight.setItem(0,new ItemStack(bevel,58));
        var transport=new SimpleContainer(1);
        MailFunds.proceeds(tight,transport,dish().purse,48,lookup).apply();
        check(tight.countItem(bevel)==64 && transport.countItem(bevel)==1);
        var register=new SimpleContainer(1);
        var full=new SimpleContainer(1);
        full.setItem(0,new ItemStack(Items.PAPER,64));
        reject(()->MailFunds.proceeds(register,full,dish().purse,48,lookup));
        check(register.isEmpty() && full.countItem(Items.PAPER)==64);
    }
    static void refusal() {
        var book=base(); var p=parcel(); book.add(p); deliver(book,p);
        book.boxes.get(p.to).reminded=500;
        var b=reload(book);
        check(b.boxes.get(p.to).reminded==500);
        var dest=b.boxes.get(p.to);
        var src=b.boxes.get(p.from);
        check(dest.sender.equals(src.owner));
        reject(()->b.decline(dest,id(111)));
        b.decline(dest,p.id);
        reject(()->b.decline(dest,p.id));
        b.mode(dest,MailRules.Mode.ORDERS);
        src.returned=new ItemStack(Items.STONE);
        b.collect(dest);
        check(dest.declining && dest.parcel.getCount()==3 && b.trips.isEmpty());
        src.returned=ItemStack.EMPTY;
        var resumed=reload(b);
        var d=resumed.boxes.get(p.to);
        resumed.collect(d);
        var t=resumed.trips.get(p.id);
        check(d.parcel.isEmpty() && d.sender==null && t.phase==Phase.COLLECT && t.cargo.getCount()==3);
        check(resumed.available(d,Slot.ORDER) && !resumed.available(d,Slot.PARCEL));
        var after=reload(resumed);
        var a=after.boxes.get(p.to);
        var trip=after.trips.get(p.id);
        after.stopCollection(trip);
        check(a.sender.equals(src.owner) && a.parcel.getCount()==3 && !a.declining);
        reject(()->after.stopCollection(trip));
        after.decline(a,p.id); after.collect(a);
        var back=after.trips.get(p.id);
        back.worker=id(201); back.job=id(202); back.phase=Phase.BACK;
        var saved=reload(after);
        var recalled=saved.trips.get(p.id);
        MailRescue.refund(saved,recalled,"test");
        check(saved.boxes.get(p.from).returned.getCount()==3 && saved.boxes.get(p.to).parcel.isEmpty());
        reject(()->MailRescue.refund(saved,recalled,"duplicate"));
        var old=book.save(new CompoundTag(),lookup);
        old.getList("Addresses",10).getCompound(0).remove("Sender");
        var oldBox=MailRoutes.load(old,lookup);
        check(!oldBox.quarantined() && oldBox.boxes.get(p.to).sender==null);
        reject(()->oldBox.decline(oldBox.boxes.get(p.to),p.id));
    }
    static void twoMeals() {
        var b=base(); var one=dish();
        var secondTicket=new PizzaTicket(id(901),b.boxes.get(id(42)).owner,id(902),menu);
        var two=new Trip(secondTicket.receipt(),null,id(42),secondTicket,dish().purse,ItemStack.EMPTY);
        b.add(one); b.add(two);
        check(b.firstReady(two));
        one.readyForPickup=true;
        check(!b.firstReady(two));
        one.worker=id(910); one.job=id(911);
        for (var t:List.of(one,two)) {
            t.phase=Phase.OUT;
            t.cargo=new ItemStack(pizza);
            PizzaSale.stamp(t.cargo,t.ticket);
        }
        two.follows=one.id;
        var accident=reload(b);
        var lost=accident.trips.get(one.id);
        MailRescue.seal(accident,lost,new MailRescue.Seal(lost.worker,id(912),store,"minecraft:fall",false));
        var after=reload(accident);
        MailRescue.refund(after,after.trips.get(one.id),"unsafe");
        check(after.trips.isEmpty());
        for (var t:List.of(one,two)) {
            var a=after.boxes.get(t.to);
            check(a.refundTicket.equals(t.ticket) && a.refund.getFirst().getCount()==7 && a.inbox.isEmpty());
        }
        var original=reload(b);
        var delivered=original.trips.get(one.id);
        delivered.phase=Phase.HELD;
        MailCourier.handover(original,delivered,original.boxes.get(one.to),null);
        var remaining=reload(original);
        var last=remaining.trips.get(two.id);
        check(last.worker.equals(one.worker) && last.job.equals(one.job) && last.follows==null);
        MailRescue.refund(remaining,last,"lost after first stop");
        var done=reload(remaining);
        check(done.trips.isEmpty() && done.boxes.get(one.to).refund.isEmpty()
                && PizzaSale.labelled(done.boxes.get(one.to).inbox,one.id));
        check(done.boxes.get(two.to).refundTicket.equals(two.ticket) && done.boxes.get(two.to).inbox.isEmpty());
    }
    static void seed(Path path) throws Exception {
        finance(); refusal(); twoMeals();
        var b=base(); var staff=b.boxes.get(id(41)).staff;
        staff.posted.add(id(800)); staff.relief=true;
        check(staff.rank(false,false,false,false,false)==2);
        check(staff.rank(false,true,false,true,false)<0);
        check(staff.rank(false,false,false,true,true)==2);
        check(staff.rank(false,false,true,true,false)==1);
        check(staff.rank(true,true,true,false,false)==0);
        check(staff.rank(true,true,false,false,true)<0 && staff.rank(true,false,true,false,true)<0);
        var p=parcel(); var q=second(); b.add(p); b.add(q);
        check(b.firstReady(p) && !b.firstReady(q));
        p.worker=id(201); p.job=id(202); p.phase=Phase.OUT;
        check(MailBag.next(b,p)==q);
        for (int w:new int[]{0,1,16,32,63,64,65})
            for (int x:new int[]{1,16,32,64})
                for (long ticks:new long[]{0,1399,1400,1401,Long.MAX_VALUE})
                    check(MailBag.fits(new MailBag.Load(w,ticks),new MailBag.Load(x,Long.MAX_VALUE),10)
                            ==(w>0 && w+x<=64 && ticks>1400));
        check(MailBag.passes(List.of(store,store.east(),store.east(2)),store.south()));
        check(!MailBag.passes(List.of(store,store.east()),store.above()));
        q.follows=p.id; q.phase=Phase.OUT;
        check(MailBag.next(b,p)==null);
        var bad=b.save(new CompoundTag(),lookup);
        bad.getList("Trips",10).getCompound(1).putUUID("Follows",id(700));
        damaged(bad);
        MailRescue.seal(b,p,new MailRescue.Seal(p.worker,id(300),store,"minecraft:fall",false));
        NbtIo.writeCompressed(b.save(new CompoundTag(),lookup),path);
    }
    static void resume(Path path) throws Exception {
        var raw=NbtIo.readCompressed(path,NbtAccounter.create(1<<20));
        var b=MailRoutes.load(raw,lookup);
        check(!b.quarantined() && b.trips.size()==2);
        var staff=b.boxes.get(id(41)).staff;
        check(staff.relief && staff.posted.contains(id(800)));
        var p=b.trips.get(id(501)); var q=MailBag.companion(b,p);
        check(p.phase==Phase.RESCUE && q!=null && q.worker==null && q.cargo.getCount()==2);
        var risk=reload(b);
        MailRescue.refund(risk,risk.trips.get(p.id),"danger");
        check(risk.trips.isEmpty() && risk.boxes.get(p.from).returned.getCount()==3
                && risk.boxes.get(q.from).returned.getCount()==2);
        p.watch=60;
        MailRescue.appoint(b,p,id(203),id(204));
        MailRescue.take(b,p,id(203),id(300),store);
        b.cancel(q);
        check(q.phase==Phase.BACK && p.phase==Phase.OUT);
        deliver(b,p);
        check(q.follows==null && q.worker.equals(id(203)) && q.seal!=null && q.seal.returning());
        reject(()->MailRescue.seal(b,q,new MailRescue.Seal(q.worker,id(401),store,"minecraft:fall",true)));
        var finalBook=reload(b);
        check(finalBook.trips.size()==1 && finalBook.boxes.get(p.to).parcel.getCount()==3);
        MailRescue.refund(finalBook,finalBook.trips.get(q.id),"no third worker");
        check(finalBook.boxes.get(q.from).returned.getCount()==2 && finalBook.trips.isEmpty());
    }
    public static void main(String[] args) throws Exception {
        bootstrap();
        if (args[0].equals("seed")) seed(Path.of(args[1])); else resume(Path.of(args[1]));
        System.out.println("PASS dispatch "+args[0]+" checks="+checks);
    }
}
