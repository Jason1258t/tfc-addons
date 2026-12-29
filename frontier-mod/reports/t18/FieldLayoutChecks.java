package frontier;

import java.util.ArrayDeque;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import static frontier.LandBook.Action.*;

public final class FieldLayoutChecks {
    private static void check(boolean ok,String context) {
        if (!ok) throw new AssertionError(context);
    }
    private static void refuse(Runnable test) {
        try {
            test.run();
            throw new AssertionError("altered footprint accepted");
        } catch (IllegalArgumentException expected) {}
    }
    private static void geometry(FieldLayout.Plan plan,int size,int area) {
        var all=new HashSet<BlockPos>();
        for (var p:plan.beds()) {
            check(all.add(p) && IrrigationForecast.reaches(plan.anchor(),p),"unreachable or duplicate bed "+p);
            check(plan.paths().stream().anyMatch(a->a.distManhattan(p)==1),"no path to bed "+p);
        }
        check(plan.beds().size()==size,"size");
        if (!plan.dry()) {
            check(all.add(plan.valve()) && plan.valve().equals(plan.anchor()),"valve");
            check(plan.paths().stream().anyMatch(a->a.distManhattan(plan.valve())==1),"no access to valve");
            var rear=plan.facing().getOpposite();
            for (int i=1;i<=plan.pipes().size();i++) {
                var p=plan.anchor().relative(rear,i);
                check(plan.pipes().contains(p) && all.add(p),"pipe alignment");
            }
        } else check(plan.valve().equals(LandBook.DRY_FIELD) && plan.pipes().isEmpty()
                && plan.paths().contains(plan.anchor()),"dry");
        var queue=new ArrayDeque<BlockPos>();
        queue.add(plan.paths().getFirst());
        while (!queue.isEmpty()) {
            var p=queue.remove();
            if (!all.add(p)) continue;
            for (var side:Direction.Plane.HORIZONTAL) if (plan.paths().contains(p.relative(side))) queue.add(p.relative(side));
        }
        check(all.size()==area && BlockPos.betweenClosedStream(plan.first(),plan.last()).allMatch(all::contains),"gaps or islands");
        var beds=plan.beds().stream().mapToLong(BlockPos::asLong).toArray();
        check(plan.matches(beds),"bed list");
        beds[0]=beds.length>1?beds[1]:plan.anchor().asLong();
        check(!plan.matches(beds),"bed substitution");
    }
    private static void requests(FieldLayout.Plan p) {
        int packed=FieldLayout.pack(p.code(),new LandBook.Moisture(72,81).pack());
        check(FieldLayout.bounds(packed)==72*101+81 && FieldLayout.code(packed)==p.code(),"codec");
        for (var action:new LandBook.Action[]{CARE_LIST,CARE_QUOTE,CARE_ASSIGN}) {
            var pos=action==CARE_LIST?p.anchor():p.valve();
            int choice=action==CARE_LIST?FieldLayout.pack(p.code(),0):packed;
            var q=new LandBook.Request(1,action,pos,p.first(),p.last(),LandBook.NONE,0,choice);
            check(FieldLayout.footprint(q).equals(p),"mismatched footprint");
            refuse(()->FieldLayout.footprint(new LandBook.Request(1,action,pos.above(),p.first(),p.last(),LandBook.NONE,0,choice)));
            refuse(()->FieldLayout.footprint(new LandBook.Request(1,action,pos,p.last(),p.first(),LandBook.NONE,0,choice)));
        }
    }
    public static void main(String[] args) {
        var anchor=new BlockPos(-1245,93,-287);
        int[] beds={1,8,24,36},areas={9,15,63,81};
        var codes=new HashSet<Integer>();
        for (var design:FieldLayout.Design.values()) for (int i=0;i<4;i++) for (boolean dry:new boolean[]{false,true}) {
            int id=FieldLayout.code(design,i,dry);
            check(codes.add(id),"duplicate code");
            var plan=FieldLayout.place(id,anchor);
            geometry(plan,beds[design.ordinal()],areas[design.ordinal()]);
            requests(plan);
        }
        for (int choice:new int[]{0,100,10200})
            check(FieldLayout.pack(0,choice)==choice && FieldLayout.footprint(new LandBook.Request(1,CARE_QUOTE,
                    anchor,anchor,anchor,LandBook.NONE,0,choice))==null,"manual");
        refuse(()->FieldLayout.place(33,anchor));
        refuse(()->FieldLayout.pack(-1,0));
        refuse(()->FieldLayout.pack(1,16384));
        System.out.println("PASS "+codes.size()+" layouts, connected paths, range, valve, dry fields, full requests and manual mode");
    }
}
