package frontier;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.dries007.tfc.common.component.food.FoodCapability;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static frontier.CheeseChecks.*;
import static frontier.CheeseDemand.Next.*;

/** Disk contract. The registry fixture only exercises item identity and preservation. */
final class CellarJournalChecks {
    static Item head,gouda;
    static final long CREATED=7_776_000L;
    static int rejected;
    static CompoundTag delivery(int n,String phase) {
        var t=row(n,phase,2);
        t.remove("WithCloth");
        t.remove("Count");
        t.remove("Barrel");
        t.putUUID("WheelOrder",id(200+n));
        t.putLong("Floor",new BlockPos(15,54,n).asLong());
        if (phase.equals("PLACE")) t.put("Cargo",new ItemStack(head).save(lookup));
        return t;
    }
    static void refuse(CompoundTag... rows) {
        rejectImage(file(rows));
    }
    static void rejectImage(CompoundTag snapshot) {
        var b=CellarJob.load(snapshot.copy(),lookup);
        if (!b.quarantined() || b.isDirty() || !b.save(new CompoundTag(),lookup).equals(snapshot))
            throw new AssertionError("Invalid snapshot accepted or changed: "+snapshot);
        rejected++;
    }
    static void conflict(Consumer<CompoundTag> change) {
        var other=delivery(2,"PLACE");
        change.accept(other);
        refuse(delivery(1,"RIPEN"),other);
    }
    // The expected outcome is expressed as disjoint physical conditions, independent of next() ordering.
    static void dispatch() {
        var totals=new EnumMap<CheeseDemand.Next,Integer>(CheeseDemand.Next.class);
        for (int k=0;k<=4;k++) for (int p=0;p<=4;p++) for (int goal=0;goal<=4;goal++) {
            var demand=CheeseDemand.EMPTY.edit(10+goal);
            if (k>0) demand=demand.edit(30+k);
            if (p>0) demand=demand.edit(20+p);
            check(demand.equals(new CheeseDemand(k,p,goal)));
            if (k>0) check(demand.served(true).equals(new CheeseDemand(k-1,p,goal))
                    && demand.edit(30).equals(new CheeseDemand(0,p,goal)));
            if (p>0) check(demand.served(false).equals(new CheeseDemand(k,p-1,goal))
                    && demand.edit(20).equals(new CheeseDemand(k,0,goal)));
            for (int stock=0;stock<=4;stock++) for (int left=0;left<=4;left++)
                for (int flags=0;flags<4;flags++) {
                    boolean mature=(flags&1)!=0, blocked=(flags&2)!=0;
                    var actual=demand.next(stock,left,mature,blocked);
                    boolean cut=mature && left>0, order=k+p>0;
                    boolean ok=switch (actual) {
                        case WAIT -> blocked || (order ? stock==0 && !cut : stock>=goal || !cut);
                        case KITCHEN_STOCK -> !blocked && stock>0 && k>0;
                        case KITCHEN_CUT -> !blocked && stock==0 && k>0 && cut;
                        case PERSONAL_STOCK -> !blocked && stock>0 && k==0 && p>0;
                        case PERSONAL_CUT -> !blocked && stock==0 && k==0 && p>0 && cut;
                        case RESERVE_CUT -> !blocked && !order && stock<goal && cut;
                    };
                    if (!ok) throw new AssertionError(demand+" stock="+stock+" remaining="+left
                            +" mature="+mature+" blocked="+blocked+" -> "+actual);
                    totals.merge(actual,1,Integer::sum);
                }
        }
        check(totals.equals(Map.of(WAIT,7180,KITCHEN_STOCK,4000,KITCHEN_CUT,400,
                PERSONAL_STOCK,800,PERSONAL_CUT,80,RESERVE_CUT,40)));
        for (int n:List.of(-1,5)) {
            TradeChecks.deny(()->new CheeseDemand(n,0,0));
            TradeChecks.deny(()->new CheeseDemand(0,n,0));
            TradeChecks.deny(()->new CheeseDemand(0,0,n));
            TradeChecks.deny(()->CheeseDemand.EMPTY.next(n,0,false,true));
            TradeChecks.deny(()->CheeseDemand.EMPTY.next(0,n,false,true));
        }
        for (int n:List.of(0,9,15,20,25,30,35)) TradeChecks.deny(()->CheeseDemand.EMPTY.edit(n));
        TradeChecks.deny(()->CheeseDemand.EMPTY.edit(21).edit(24));
        TradeChecks.deny(()->CheeseDemand.EMPTY.edit(32).edit(31));
        TradeChecks.deny(()->CheeseDemand.EMPTY.served(true));
        TradeChecks.deny(()->CheeseDemand.EMPTY.served(false));
        System.out.println("PASS cheese dispatch "+totals);
    }

    static CompoundTag portion(String age,long date) {
        var stack=new ItemStack(gouda);
        var food=new CompoundTag();
        var traits=new ListTag();
        traits.add(StringTag.valueOf("firmalife:"+age));
        food.put("traits",traits);
        food.putLong("creation_date",date);
        stack.set(TradeChecks.food,food);
        return (CompoundTag)stack.save(lookup);
    }

    static CompoundTag service(int n,String phase) {
        var t=delivery(n,"RIPEN");
        for (String key:List.of("Order","Floor","WheelOrder")) t.remove(key);
        t.putString("Phase",phase);
        t.putLong("Revision",17);
        t.putInt("Goal",2);
        t.putInt("Personal",0);
        t.putInt("Kitchen",phase.equals("SEND")?1:0);
        if (phase.equals("SEND")) {
            var store=new BlockPos(8,55,6);
            t.put("Counter",new DiningRoom.Counter(id(41),id(40),id(60),id(61),store.north(),store,id(62)).write());
        }
        if (!phase.equals("IDLE")) {
            t.putUUID("Visit",id(300+n));
            t.put("Portion",portion("aged",CREATED));
        }
        return t;
    }

    static CompoundTag snapshot(int remaining,CompoundTag... services) {
        var wheel=delivery(1,"RIPEN");
        if (remaining!=4) wheel.putInt("Remaining",remaining);
        var root=remaining==0?file():file(wheel);
        if (services.length>0) {
            var list=new ListTag();
            for (var s:services) list.add(s);
            root.put("Service",list);
        }
        return root;
    }

    static void roundTrip(int remaining,CompoundTag record) {
        var image=snapshot(remaining,record);
        for (int load=0;load<3;load++) {
            var journal=CellarJob.load(image.copy(),lookup);
            var service=journal.services.get(id(1));
            if (journal.quarantined() || service==null) throw new AssertionError("Rejected valid service "+image);
            check(service.remaining()==remaining && service.phase.name().equals(record.getString("Phase"))
                    && service.demand.equals(new CheeseDemand(record.getInt("Kitchen"),0,2))
                    && service.busy()==record.hasUUID("Visit") && record.equals(service.save(lookup)));
            var saved=journal.save(new CompoundTag(),lookup);
            check(saved.equals(image));
            image=saved;
        }
    }

    static void services() {
        for (int n=1;n<=4;n++) for (var phase:List.of("IDLE","SEND","RECALL","HELD"))
            roundTrip(n,service(1,phase));
        var last=service(1,"RETURN");
        last.putUUID("Completed",id(201));
        roundTrip(0,last); // knife returned, no free slot for the final quarter
        var recall=service(1,"RECALL");
        recall.put("Portion",portion("vintage",CREATED-24000));
        roundTrip(2,recall);
        var disputed=service(1,"HELD");
        var held=new ListTag();
        held.add(new ItemStack(Items.STICK).save(lookup));
        disputed.put("Held",held);
        roundTrip(3,disputed);

        // A saved fresh serving may go stale in transit. Only its date may change.
        var before=snapshot(1,service(1,"SEND"));
        try {
            FoodCapability.expiredBefore=CREATED+1;
            var journal=CellarJob.load(before.copy(),lookup);
            check(!journal.quarantined());
            var expected=before.copy();
            var row=expected.getList("Service",Tag.TAG_COMPOUND).getCompound(0);
            row.getCompound("Portion").getCompound("components").getCompound("tfc:food")
                    .putLong("creation_date",CourierFood.ROTTEN);
            check(expected.equals(journal.save(new CompoundTag(),lookup)));
            roundTrip(1,row);
        } finally {FoodCapability.expiredBefore=0;}
    }

    static void badService(String phase,Consumer<CompoundTag> change) {
        var row=service(1,phase);
        change.accept(row);
        rejectImage(snapshot(1,row));
    }

    static void corrupt() {
        for (String key:service(1,"SEND").getAllKeys()) badService("SEND",s->s.remove(key));
        for (String key:List.of("Town","Owner","Worker","Vacancy","Visit"))
            badService("SEND",s->s.putUUID(key,LandBook.NONE));
        for (int n:List.of(-1,5)) for (String key:List.of("Goal","Kitchen","Personal"))
            badService("SEND",s->s.putInt(key,n));
        for (var phase:List.of("SEND","RECALL","RETURN")) {
            badService(phase,s->s.remove("Portion"));
            badService(phase,s->s.put("Portion",new ItemStack(Items.STICK).save(lookup)));
            badService(phase,s->s.getCompound("Portion").putInt("count",2));
            badService(phase,s->s.put("Portion",portion("fresh",CREATED)));
            badService(phase,s->s.put("Portion",portion("aged",-1)));
        }
        badService("IDLE",s->s.put("Portion",portion("aged",CREATED)));
        badService("IDLE",s->s.putUUID("Visit",id(301)));
        badService("IDLE",s->s.putUUID("Completed",id(201)));
        badService("SEND",s->s.putLong("Revision",0));
        badService("SEND",s->s.putString("Phase","BROKEN"));
        badService("SEND",s->s.putUUID("Vacancy",id(22)));
        badService("SEND",s->s.getCompound("Counter").putUUID("Owner",id(99)));
        badService("SEND",s->s.getCompound("Counter").putUUID("Seal",LandBook.NONE));
        badService("SEND",s->s.getCompound("Counter").putLong("Store",s.getLong("Work")));
        badService("RECALL",s->s.put("Knife",new ItemStack(Items.STICK).save(lookup)));
        badService("RECALL",s->s.putString("Phase","CUT"));

        var a=service(1,"IDLE");
        rejectImage(snapshot(1,a,a.copy()));
        var other=service(2,"IDLE");
        for (long pos:List.of(a.getLong("Work"),new BlockPos(15,54,1).asLong(),new BlockPos(15,55,1).asLong())) {
            other.putLong("Work",pos);
            rejectImage(snapshot(1,a,other));
        }
        for (int n:List.of(-1,5)) rejectImage(snapshot(n,a));
        for (int n:List.of(0,4)) {
            var row=delivery(1,"RIPEN");
            row.putInt("Remaining",n);
            refuse(row);
        }
        var pending=delivery(1,"PLACE");
        pending.putInt("Remaining",3);
        refuse(pending);
        for (int n=1;n<4;n++) {
            rejectImage(snapshot(n));
            rejectImage(snapshot(n,service(2,"IDLE")));
        }
    }

    static void vectors(String spec,String path) throws java.io.IOException {
        var lines=java.nio.file.Files.readAllLines(java.nio.file.Path.of(spec)).stream()
                .filter(s->s.matches("[0-4]( [0-4]){4} [01] [01]")).toList();
        var input=java.nio.file.Path.of(path);
        check(java.nio.file.Files.isRegularFile(input,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                && java.nio.file.Files.size(input)<16384);
        var parser=new com.google.gson.stream.JsonReader(java.nio.file.Files.newBufferedReader(input));
        try (parser) {
            parser.setLenient(false);
            parser.beginArray();
            check(lines.size()==16);
            for (var line:lines) {
                parser.beginArray();
                var numbers=line.split(" ");
                int[] v=new int[7];
                for (int i=0;i<7;i++) {
                    check(parser.peek()==com.google.gson.stream.JsonToken.NUMBER && parser.nextString().equals(numbers[i]));
                    v[i]=Integer.parseInt(numbers[i]);
                }
                check(parser.peek()==com.google.gson.stream.JsonToken.STRING);
                String actual=new CheeseDemand(v[0],v[1],v[2]).next(v[3],v[4],v[5]==1,v[6]==1)
                        .name().toLowerCase(java.util.Locale.ROOT);
                var expected=parser.nextString();
                if (!actual.equals(expected)) throw new AssertionError(line+" -> "+actual+" expected "+expected);
                parser.endArray();
            }
            parser.endArray();
            check(parser.peek()==com.google.gson.stream.JsonToken.END_DOCUMENT);
        }
        System.out.println("PASS cheese service external decisions="+lines.size());
    }

    static void manual() {
        var state=net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState();
        int cases=0;
        for (String age:List.of("fresh","aged","vintage")) for (int count=1;count<=4;count++)
            for (int before=1;before<=4;before++) for (boolean rack:List.of(false,true)) {
                var stage=new CheeseCellar.Stage(count,age,false,rack);
                check(CellarReview.reduced(stage,before)==(!rack && count<before));
                cases++;
            }
        for (int left=1;left<=3;left++) {
            var book=CellarJob.load(snapshot(4),lookup);
            var d=book.jobs.get(id(1));
            var s=d.plan.staff();
            var chest=new net.minecraft.world.level.block.entity.ChestBlockEntity(s.work(),state);
            var data=chest.getPersistentData();
            data.putUUID("FrontierCellarOrder",d.id);
            data.putString("FrontierCellarStep","RIPEN");
            var service=new CheeseService(book,s);
            var cut=new CheeseCellar.Stage(left,"aged",false,false);
            service.observed(chest,d,cut);
            check(service.demand.equals(CheeseDemand.EMPTY) && service.remaining()==left
                    && service.revision==1 && book.isDirty() && chest.isEmpty());
            TradeChecks.deny(()->service.observed(chest,d,cut));
            TradeChecks.deny(()->service.observed(chest,d,new CheeseCellar.Stage(4,"aged",false,false)));
            var target=new DiningRoom.Counter(id(41),id(40),id(60),id(61),
                    new BlockPos(8,55,5),new BlockPos(8,55,6),id(62));
            var orders=new CheeseDemand(2,1,3);
            service.change(orders,target,chest);
            var restored=CellarJob.load(book.save(new CompoundTag(),lookup),lookup);
            var delivery=restored.jobs.get(id(1));
            var active=restored.services.get(id(1));
            check(!restored.quarantined() && active.remaining()==left && orders.equals(active.demand));
            data.putUUID("FrontierCellarOrder",id(999));
            TradeChecks.deny(()->active.observed(chest,delivery,null));
            data.putUUID("FrontierCellarOrder",delivery.id);
            var stamp=data.getCompound("FrontierCheeseService");
            stamp.putLong("Revision",1);
            TradeChecks.deny(()->active.observed(chest,delivery,null));
            stamp.putLong("Revision",2);
            active.observed(chest,delivery,null);
            TradeChecks.deny(()->active.observed(chest,delivery,null));
            check(restored.jobs.isEmpty() && active.revision==3 && chest.isEmpty());
            restored=CellarJob.load(restored.save(new CompoundTag(),lookup),lookup);
            var done=restored.services.get(id(1));
            done.verify(chest);
            check(!restored.quarantined() && done.remaining()==0 && done.completed.equals(id(201))
                    && done.counter.equals(target) && orders.equals(done.demand) && !done.busy());
        }
        System.out.println("PASS manual stage cases="+cases+" reduced=1..3 loss reload no credit replay=blocked");
    }

    static void retiring() {
        var old=service(1,"IDLE");
        old.putUUID("LastVisit",id(307));
        roundTrip(0,old);
        var journal=CellarJob.load(snapshot(0,old),lookup);
        var previous=journal.services.get(id(1));
        var s=previous.staff;
        var next=new CheeseJob.Staff(s.town(),s.owner(),s.core(),id(2),s.vacancy(),s.work());
        TradeChecks.deny(()->journal.checkStation(next));
        check(!journal.idle(id(1)));
        journal.retired(id(1));
        check(journal.services.containsKey(id(1)));
        previous.demand=CheeseDemand.EMPTY;
        check(journal.idle(id(1)));
        journal.retired(id(1));
        check(journal.services.isEmpty() && journal.isDirty());
        journal.checkStation(next);
        var ripening=CellarJob.load(snapshot(4),lookup);
        check(!ripening.idle(id(1)));
        TradeChecks.deny(()->ripening.checkStation(next));
        badService("SEND",t->t.putUUID("LastVisit",t.getUUID("Visit")));
        badService("IDLE",t->t.putUUID("LastVisit",LandBook.NONE));
    }
    public static void main(String[] args) throws java.io.IOException {
        TradeChecks.bootstrap();
        var items=BuiltInRegistries.ITEM;
        ((MappedRegistry<?>)items).unfreeze();
        head=Registry.register(items,ResourceLocation.parse("firmalife:gouda_wheel"),new Item(new Item.Properties()));
        gouda=Registry.register(items,ResourceLocation.parse("firmalife:food/gouda"),new Item(new Item.Properties()));
        items.freeze();
        lookup=TradeChecks.lookup;
        for (String phase:List.of("PICKUP","PLACE","RIPEN","HELD","HELD_WITH_ITEM")) {
            var t=delivery(1,phase.equals("HELD_WITH_ITEM")?"PLACE":phase);
            if (phase.equals("HELD_WITH_ITEM")) t.putString("Phase","HELD");
            var snapshot=file(t,delivery(2,"RIPEN"));
            for (int i=0;i<3;i++) {
                var job=CellarJob.load(snapshot.copy(),lookup);
                check(!job.quarantined() && job.save(new CompoundTag(),lookup).equals(snapshot));
                snapshot=job.save(new CompoundTag(),lookup);
            }
            for (String key:t.getAllKeys()) {
                if (phase.equals("HELD_WITH_ITEM") && key.equals("Cargo")) continue;
                var copy=t.copy();
                copy.remove(key);
                refuse(copy);
            }
            for (String key:List.of("Town","Owner","Worker","Vacancy","WheelOrder","Order")) {
                var copy=t.copy();
                copy.putUUID(key,LandBook.NONE);
                refuse(copy);
            }
            for (var item:List.of(new ItemStack(head,2),new ItemStack(Items.STICK),new ItemStack(head))) {
                if (item.is(head) && item.getCount()==1 && (phase.equals("PLACE") || phase.startsWith("HELD"))) continue;
                var copy=t.copy();
                copy.put("Cargo",item.save(lookup));
                refuse(copy);
            }
        }
        var a=delivery(1,"PICKUP");
        for (var key:List.of("Worker","Order","WheelOrder","Work","Floor"))
            conflict(b->b.put(key,a.get(key).copy()));
        conflict(b->b.putUUID("Order",a.getUUID("WheelOrder")));
        conflict(b->b.putLong("Floor",BlockPos.of(a.getLong("Floor")).above().asLong()));
        conflict(b->b.putLong("Floor",BlockPos.of(a.getLong("Work")).below().asLong()));
        conflict(b->b.putLong("Floor",BlockPos.of(a.getLong("Core")).north(64).asLong()));
        dispatch();
        services();
        retiring();
        manual();
        if (args.length>0) vectors(args[0],args[1]);
        corrupt();
        System.out.println("PASS cellar journal 5 states x 3 loads, invalid snapshots="+rejected
                +", service=IDLE/SEND/RECALL/RETURN/HELD remaining=1..4 dispatch=12500");
    }
}
