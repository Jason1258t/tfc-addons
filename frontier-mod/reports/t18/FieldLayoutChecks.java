package frontier;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;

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
        check(FieldLayout.restore(plan.code(),plan.beds().reversed()).equals(plan),"bed order");
        int toggle=FieldLayout.code(plan.design(),plan.turns(),!plan.dry());
        var switched=FieldLayout.restore(toggle,plan.beds());
        check(switched.beds().equals(plan.beds()) && switched.dry()!=plan.dry()
                && (plan.design()==FieldLayout.Design.DRILL || switched.anchor().equals(plan.anchor())),"water toggle");
        var wrong=new ArrayList<>(plan.beds());
        wrong.removeFirst();
        refuse(()->FieldLayout.restore(plan.code(),wrong));
        if (size>1) {
            wrong.add(wrong.getFirst());
            refuse(()->FieldLayout.restore(plan.code(),wrong));
        }
    }
    private static void requests(FieldLayout.Plan p) {
        int packed=FieldLayout.pack(p.code(),new LandBook.Moisture(72,81).pack());
        check(FieldLayout.bounds(packed)==72*101+81 && FieldLayout.code(packed)==p.code(),"codec");
        var page=new CompoundTag();
        page.putBoolean("Success",true);
        page.putString("Action",CARE_QUOTE.name());
        page.putString("Estimate","OK");
        page.putLong("Signature",27);
        page.putUUID("Farmer",LandBook.NONE);
        page.putLong("Work",p.first().above().asLong());
        page.putLong("Valve",p.valve().asLong());
        page.putLong("First",p.first().asLong());
        page.putLong("Last",p.last().asLong());
        page.putInt("Bounds",FieldLayout.bounds(packed));
        page.putInt("Layout",p.code());
        page.putLongArray("CareBeds",p.beds().stream().mapToLong(BlockPos::asLong).toArray());
        page.putInt("Outside",0);
        page.putInt("Gaps",p.paths().size()+p.pipes().size()+(p.dry()?0:1));
        var approval=LandBook.careApproval(1,page);
        check(approval!=null && approval.choice()==packed && FieldLayout.footprint(approval).equals(p),"approval");
        page.putInt("Layout",37);
        check(LandBook.careApproval(1,page)==null,"unknown layout on approval");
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
        frontier.client.FieldLayoutMapChecks.verify();
        var anchor=new BlockPos(-1245,93,-287);
        int[] beds={1,8,24,36,6},areas={9,15,63,81,63};
        var legacy=java.util.List.of("BED","GARDEN","GRAIN","INDUSTRIAL");
        var codes=new HashSet<Integer>();
        for (var design:FieldLayout.Design.values()) for (int i=0;i<4;i++) for (boolean dry:new boolean[]{false,true}) {
            int id=FieldLayout.code(design,i,dry);
            var plan=FieldLayout.place(id,anchor);
            check(plan.design()==design && plan.dry()==dry && plan.code()==id,"mode");
            boolean drill=design==FieldLayout.Design.DRILL;
            if (drill) {
                int turns=i==1 || i==2?2:0;
                check(id==33+turns/2+(dry?2:0) && plan.turns()==turns,"drill code");
                check(plan.heading()==(turns==0?Direction.SOUTH:Direction.NORTH),"lane orientation");
                check(plan.facing()==(turns==0?Direction.WEST:Direction.EAST),"lateral feed");
                check(FieldLayout.code(design,i-4,dry)==id && FieldLayout.code(design,i+4,dry)==id,"turn wrap");
                if (i%2!=0) continue;
            } else {
                check(id==1+legacy.indexOf(design.name())*8+i+(dry?4:0) && plan.turns()==i,"legacy code");
                check(plan.facing()==new Direction[]{Direction.SOUTH,Direction.WEST,Direction.NORTH,Direction.EAST}[i],"legacy turn");
            }
            check(codes.add(id),"duplicate code");
            geometry(plan,beds[design.ordinal()],drill && dry?45:areas[design.ordinal()]);
            requests(plan);
        }
        for (int choice:new int[]{0,100,10200})
            check(FieldLayout.pack(0,choice)==choice && FieldLayout.footprint(new LandBook.Request(1,CARE_QUOTE,
                    anchor,anchor,anchor,LandBook.NONE,0,choice))==null,"manual");
        check(codes.size()==36 && FieldLayout.valid(0),"all codes");
        for (int id=1;id<=36;id++) check(codes.contains(id) && FieldLayout.valid(id),"missing "+id);
        for (int id:new int[]{-1,37,38,39,40,Integer.MAX_VALUE}) {
            check(!FieldLayout.valid(id),"unknown layout");
            refuse(()->FieldLayout.place(id,anchor));
            refuse(()->FieldLayout.pack(id,0));
        }
        refuse(()->FieldLayout.place(0,anchor));
        refuse(()->FieldLayout.pack(-1,0));
        refuse(()->FieldLayout.pack(1,16384));
        System.out.println("PASS "+codes.size()+" layouts, connected paths, range, valve, dry fields, full requests and manual mode");
    }
}
