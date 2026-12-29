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
        System.out.println("PASS IRRIGATION BUILD checks="+checked+" layouts="+schemes+" gap masks=7 disk=ok corrupted=16");
    }
}
