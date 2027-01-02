package frontier;

import frontier.IrrigationBuild.Run;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class InstallationChecks {
    private static int checked;
    private static final BlockPos ANCHOR=new BlockPos(1621,199,1606);
    private static UUID id(int n) {return new UUID(18,n);}
    private static void test(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
        checked++;
    }

    private static Run run(int code,BlockPos anchor,int distance,int mask,int n) {
        var plan=FieldLayout.place(code,anchor);
        var site=new IrrigationSite(code,anchor,anchor.relative(plan.facing().getOpposite(),distance),id(1),mask);
        return new Run(id(2),id(3),ANCHOR.west(15).above(2),ANCHOR.west(13).above().south(n),
                new WarehouseVisit.Call(id(4+n),id(20+n),id(40+n),1200),site,mask);
    }

    private static CompoundTag image(Run... runs) {
        var root=new CompoundTag();
        root.putInt("Schema",1);
        root.putBoolean("Quarantined",false);
        var rows=new ListTag();
        for (var r:runs) rows.add(r.save());
        root.put("Orders",rows);
        return root;
    }

    private static CompoundTag save(IrrigationBuild book) {
        return book.save(new CompoundTag(),RegistryAccess.EMPTY);
    }

    private static void locked(CompoundTag root) {
        var book=IrrigationBuild.load(root.copy());
        test(book.quarantined() && !book.isDirty() && save(book).equals(root),"changed malformed record");
    }

    private static void sequence(int code,int mask) {
        var r=run(code,ANCHOR,17,mask,0);
        int remaining=mask;
        int n=0;
        for (int i=16;i>=0;i--) if ((mask&(1<<i))!=0) {
            test(r.active() && r.site.next()==i && r.site.valves()==(remaining&1)
                    && r.site.pipes()==Integer.bitCount(remaining>>>1),"wrong next");
            var before=r.proof();
            r.installing=true;
            var half=r.save();
            test(!before.equals(r.proof()) && !Run.read(half).active()
                    && Run.read(half).report().startsWith("Монтаж остановлен"),"resume in flight");
            r.installed();
            n++;
            remaining&=~(1<<i);
            test(!r.proof().equals(before) && !r.proof().equals(half) && !r.installing && r.site.missing()==remaining,"duplicate receipt");
            var tag=r.save();
            var restored=Run.read(tag.copy());
            test(r.proof().equals(restored.proof()) && restored.save().equals(tag)
                    && restored.call.route()!=r.call.route() && restored.entrance==null && restored.goal==null,"route retained");
            r=restored;
        }
        test(!r.active() && r.site.next()==-1 && n==Integer.bitCount(mask) && r.report().startsWith("Поливная линия готова"),"finish");
    }

    private static void denied(Runnable call) {
        try { call.run(); }
        catch (IllegalArgumentException|IllegalStateException expected) { checked++; return; }
        throw new AssertionError("unexpected supply approval");
    }

    private static CourierJob.View receipt(Run r,CourierJob.Phase phase,int change) {
        var t=r.supply.trips().get(r.shipped);
        return new CourierJob.View(change==1?id(71):r.delivery(),change==2?id(72):t.keeper(),change==3?t.from().north():t.from(),
                change==4?r.chest.west():r.chest,change==5?t.count()+1:t.count(),phase,
                change==6?new ItemStack(Items.STICK):ItemStack.EMPTY,"");
    }

    private static Run resume(Path path,Run r) throws Exception {
        var original=image(r);
        NbtIo.writeCompressed(original,path);
        var loaded=IrrigationBuild.load(NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap()));
        test(!loaded.quarantined() && save(loaded).equals(original),"supply disk roundtrip");
        var copy=Run.read(save(loaded).getList("Orders",10).getCompound(0));
        test(copy.proof().equals(r.proof()) && copy.shipped==r.shipped && copy.report().equals(r.report()),"supply proof");
        return copy;
    }

    private static void supply(Path path) throws Exception {
        var order=run(1,ANCHOR,3,7,0);
        test(!order.proof().contains("Supply") && !order.proof().contains("Shipped"),"legacy proof");
        var from=ANCHOR.west(17).above();
        var pipes=new IrrigationSupply.Trip(id(60),id(61),from,id(62),5,false,1,7);
        var valve=new IrrigationSupply.Trip(id(60),id(61),from,id(62),8,true,1,4);
        order.supply=new IrrigationSupply(List.of(pipes,valve));
        var first=resume(path,order);
        var begin=first.proof();
        test(first.active() && first.waiting() && first.shipped==0 && first.report().startsWith("Снабжение монтажа · 0/2")
                && order.delivery().equals(first.delivery()),"first trip");
        first.checkBalance(1,0);
        denied(()->first.checkBalance(2,0));
        denied(()->first.checkBalance(1,1));
        for (var phase:CourierJob.Phase.values()) if (phase!=CourierJob.Phase.DONE) {
            var v=receipt(first,phase,0);
            denied(()->first.accept(v));
            test(first.proof().equals(begin),"receipt mutated at "+phase);
        }
        for (int change=1;change<=6;change++) {
            var altered=receipt(first,CourierJob.Phase.DONE,change);
            denied(()->first.accept(altered));
        }
        first.installing=true;
        denied(first::installed);
        locked(image(first));
        first.installing=false;
        for (int i=0;i<7;i++) {
            var root=image(first);
            var row=root.getList("Orders",10).getCompound(0);
            var trip=row.getCompound("Supply").getList("Trips",10).getCompound(0);
            switch (i) {
                case 0 -> row.putInt("Shipped",-1);
                case 1 -> row.putInt("Shipped",3);
                case 2 -> row.putInt("Missing",3);
                case 3 -> row.remove("Shipped");
                case 4 -> trip.putLong("From",first.chest.asLong());
                case 5 -> trip.putUUID("Keeper",first.call.worker());
                case 6 -> trip.putInt("Count",3);
            }
            locked(root);
        }
        var arrival=receipt(first,CourierJob.Phase.DONE,0);
        first.accept(arrival);
        var second=resume(path,first);
        test(second.waiting() && second.shipped==1 && !second.delivery().equals(arrival.order())
                && !begin.equals(second.proof()) && second.site.missing()==7,"second trip");
        denied(()->second.accept(arrival));
        second.checkBalance(2,0);
        denied(()->second.checkBalance(2,1));
        denied(()->second.checkBalance(1,0));
        second.accept(receipt(second,CourierJob.Phase.DONE,0));
        var ready=resume(path,second);
        test(!ready.waiting() && ready.active() && ready.delivery()==null && ready.report().startsWith("Монтаж полива · 0/3"),"all arrived");
        ready.checkBalance(2,1);
        denied(()->ready.checkBalance(2,0));
        denied(()->ready.checkBalance(1,1));
        denied(()->ready.accept(arrival));
        ready.installing=true;
        ready.installed();
        var after=resume(path,ready);
        test(after.site.missing()==3 && after.shipped==2 && !after.waiting(),"no repeat after work");
        order.stopped="Доставка отменена";
        var cancelled=resume(path,order);
        test(!cancelled.active() && !cancelled.waiting() && cancelled.delivery()==null,"cancel survives restart");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        int schemes=0;
        for (int code=1;code<=36;code++) {
            if (FieldLayout.place(code,ANCHOR).dry()) continue;
            schemes++;
            for (int mask:new int[]{1,2,7,0b10101,0b111100,1<<16,0x1ffff}) sequence(code,mask);
        }
        var a=run(1,ANCHOR,3,7,0);
        a.installing=true;
        a.installed();
        var b=run(1,ANCHOR.east(4),3,3,1);
        var root=image(a,b);
        Path file=Path.of(args[0]);
        NbtIo.writeCompressed(root,file);
        var restored=IrrigationBuild.load(NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap()));
        test(!restored.quarantined() && save(restored).equals(root),"two assignments disk roundtrip");
        var old=Run.read(save(restored).getList("Orders",10).getCompound(0));
        test(old.active() && old.site.next()==1 && old.proof().equals(a.proof()),"resume second pipe");
        old.stopped="Проход закрыт";
        test(!Run.read(old.save()).active() && Run.read(old.save()).report().contains("Проход закрыт"),"lost stop");
        locked(image(a,a));
        locked(image(a,run(1,ANCHOR.north(),3,7,1)));
        for (String key:List.of("Order","Job","Grant","Chest","Original","Missing","Installing","Start","Stopped")) {
            var bad=root.copy();
            bad.getList("Orders",10).getCompound(0).remove(key);
            locked(bad);
        }
        for (int badMask:new int[]{-1,2,5,6,8}) {
            var bad=root.copy();
            bad.getList("Orders",10).getCompound(0).putInt("Missing",badMask);
            locked(bad);
        }
        supply(file);
        System.out.println("PASS IRRIGATION BUILD checks="+checked+" layouts="+schemes+" gap masks=7 disk=ok trips=2 corrupted=24");
    }
}
