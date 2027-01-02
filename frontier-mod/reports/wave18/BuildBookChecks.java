package frontier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import static frontier.LandBook.*;

public final class BuildBookChecks {
    private static int checks;
    private static void test(boolean ok) {
        if (!ok) throw new AssertionError("Смета "+checks);
        checks++;
    }
    private static void invalid(Runnable r) {
        try {r.run();throw new AssertionError("Принята неверная накладная");}
        catch (IllegalArgumentException expected) {checks++;}
    }
    public static void main(String[] args) {
        var anchor=new BlockPos(12,65,-40);
        var worker=new UUID(5,6);
        for (int code=1;code<=36;code++) {
            var plan=FieldLayout.place(code,anchor);
            var q=buildQuote(1,plan);
            if (plan.dry()) {test(q==null);continue;}
            for (int n=plan.pipes().size();n<=16;n++) {
                var page=new CompoundTag();
                page.putString("Action","BUILD_QUOTE");
                page.putBoolean("Success",true);
                page.putLong("Signature",25);
                page.putLong("Anchor",anchor.asLong());
                page.putLong("Tank",anchor.relative(plan.facing().getOpposite(),n+1).asLong());
                page.putInt("Layout",code);
                page.putInt("Missing",(2<<n)-1);
                page.putUUID("Worker",worker);
                page.putString("Estimate","Монтаж");
                for (int local=0;local<=n+1;local++) {
                    int need=Math.max(0,n-local);
                    page.putInt("PipesAvailable",local);
                    page.putInt("ValvesAvailable",0);
                    page.putInt("Trips",need+1);
                    page.putInt("PipesDelivery",need);
                    page.putInt("ValvesDelivery",1);
                    var approval=buildApproval(q,page);
                    test(approval!=null && approval.revision()==25 && worker.equals(approval.id()) && approval.action()==Action.BUILD_ASSIGN);
                    for (String key:List.of("Tank","Worker","PipesDelivery","ValvesDelivery","Signature","Trips","Missing","Layout","Anchor")) {
                        var bad=page.copy();bad.remove(key);
                        test(buildApproval(q,bad)==null);
                    }
                    var wrong=page.copy();
                    wrong.putInt("Trips",need+2);
                    test(buildApproval(q,wrong)==null);
                    wrong.putInt("Trips",0);
                    test(buildApproval(q,wrong)==null);
                    page.putInt("ValvesAvailable",1);
                    test(buildApproval(q,page)==null);
                    page.putInt("ValvesDelivery",0);
                    page.putInt("Trips",need>0?1:0);
                    test(buildApproval(q,page)!=null);
                    var ok=page.copy();
                    ok.putString("Action","BUILD_ASSIGN");
                    ok.remove("Signature");
                    test(buildResult(q,ok,true) && buildApproval(q,ok)==null);
                }
            }
        }
        var trips=new ArrayList<IrrigationSupply.Trip>();
        for (int i=0;i<17;i++) {
            trips.add(new IrrigationSupply.Trip(worker,new UUID(5,7),anchor,new UUID(5,8),i,i==16,1,1));
            var p=new IrrigationSupply(trips);
            var saved=p.save();
            test(p.equals(IrrigationSupply.read(saved)) && p.valves()==(i==16?1:0) && p.pipes()==Math.min(i+1,16));
            test(p.order(worker,i).equals(IrrigationSupply.read(saved).order(worker,i)));
            if (i>0) test(!p.order(worker,i).equals(p.order(worker,i-1)));
            saved.getList("Trips",10).getCompound(i).putInt("Count",2);
            invalid(()->IrrigationSupply.read(saved));
        }
        invalid(()->new IrrigationSupply(List.of(trips.getFirst(),trips.getFirst())));
        invalid(()->new IrrigationSupply(List.of(trips.getLast(),trips.getFirst())));
        System.out.println("PASS build quotes, 18 irrigated plans, 17 shipments, checks="+checks);
    }
}
