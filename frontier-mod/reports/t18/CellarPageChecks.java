package frontier.client;

import frontier.LandBook;
import frontier.LandBook.Request;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

import static frontier.LandBook.Action.*;

public final class CellarPageChecks {
    private static final UUID WORKER=UUID.randomUUID(),WHEEL=UUID.randomUUID(),ORDER=UUID.randomUUID();
    private static final BlockPos CORE=new BlockPos(444,3,-999),WORK=CORE.west(4),FLOOR=WORK.below(7).east(10);
    private static int checks;
    private static void check(boolean ok,String context) {
        if (!ok) throw new AssertionError(context);
        checks++;
    }

    private static CompoundTag page(LandBook.Action action) {
        var p=new CompoundTag();
        p.putString("Action",action.name());
        p.putBoolean("Success",true);
        p.putBoolean("Cellar",true);
        p.putUUID("Worker",WORKER);
        p.putLong("Work",WORK.asLong());
        if (action!=CHEESE_LIST) {
            p.putLong("Floor",FLOOR.asLong());
            p.putUUID("WheelOrder",WHEEL);
        }
        if (action==CHEESE_QUOTE) {
            p.putLong("Signature",-11L);
            p.putString("Estimate","To cellar");
        }
        if (action==CHEESE_ASSIGN) {
            p.putString("Phase","PICKUP");
            p.putUUID("Order",ORDER);
            p.putString("Status","Carrying");
        }
        return p;
    }
    private static CellarPage read(CompoundTag p) {return CellarPage.read(WORKER,WORK,p);}

    public static void main(String[] args) {
        check(CellarPage.position("450","-4","-999").equals(FLOOR),"negative Y and Z");
        for (var bad:new String[]{"","-","1.5","123a","999999999999","33554432"})
            check(CellarPage.position(bad,"0","0")==null,"bad X");
        check(CellarPage.position("0","2048","0")==null,"no coordinate wrap");
        check(new Request(8,CHEESE_LIST,CORE,WORK,WORK,LandBook.NONE,0,2).equals(CellarPage.list(8,CORE,WORK)),"list");
        var p=page(CHEESE_LIST);
        var idle=read(p);
        check(idle.ready(),"head ready");
        var q=idle.quote(8,CORE,FLOOR);
        check(q.equals(new Request(8,CHEESE_QUOTE,CORE,WORK,FLOOR,WORKER,0,2)),"floor, not wheel");
        check(idle.quote(8,CORE,null)==null && idle.quote(8,CORE,FLOOR.below(4096))==null,"invalid floor");
        p.putString("Reason","No cheese");
        check(!read(p).ready() && read(p).quote(8,CORE,FLOOR)==null && read(p).status().equals("No cheese"),"reason");
        p.putString("Reason","");
        check(read(p).ready(),"blank reason");
        p.remove("Cellar");
        p.put("Barrels",new ListTag());
        check(read(p)==null && CheesePage.read(WORK,p)!=null,"late cheese list");
        var estimate=page(CHEESE_QUOTE);
        var offer=CellarPage.review(q,estimate);
        check(offer.confirm().equals(new Request(8,CHEESE_ASSIGN,CORE,WORK,FLOOR,WORKER,-11L,2)),"signature");
        check(offer.wheel().equals(WHEEL) && offer.estimate().equals("To cellar"),"wheel and bill");
        var receipt=page(CHEESE_ASSIGN);
        var accepted=offer.receipt(receipt);
        check(accepted.order().equals(ORDER) && accepted.floor().equals(FLOOR) && accepted.follows(idle),"receipt");
        check(CellarPage.review(offer.confirm(),receipt)==null && offer.receipt(estimate)==null,"no replay");
        for (var key:new String[]{"Success","Action","Cellar","Worker","Work","WheelOrder","Floor","Signature","Estimate"}) {
            var broken=estimate.copy();broken.remove(key);
            check(CellarPage.review(q,broken)==null,"missing "+key);
        }
        for (var key:new String[]{"Success","Action","Cellar","Worker","Work","WheelOrder","Floor","Order","Status","Phase"}) {
            var broken=receipt.copy();broken.remove(key);
            check(offer.receipt(broken)==null,"missing "+key);
        }
        var wrong=estimate.copy();wrong.putLong("Floor",FLOOR.above().asLong());
        check(CellarPage.review(q,wrong)==null,"support substituted");
        wrong=estimate.copy();wrong.putUUID("Worker",ORDER);
        check(CellarPage.review(q,wrong)==null,"worker changed");
        wrong=estimate.copy();wrong.putLong("Signature",0L);
        check(CellarPage.review(q,wrong)==null,"zero signature");
        wrong=estimate.copy();wrong.putUUID("WheelOrder",ORDER);
        check(!offer.equals(CellarPage.review(q,wrong)),"changed bill");
        wrong=receipt.copy();wrong.putUUID("WheelOrder",WORKER);
        check(offer.receipt(wrong)==null,"changed wheel");
        wrong=receipt.copy();wrong.putLong("Work",CORE.asLong());
        check(offer.receipt(wrong)==null,"changed work chest");
        wrong=receipt.copy();wrong.putLong("Floor",FLOOR.north().asLong());
        check(offer.receipt(wrong)==null,"changed cellar");
        wrong=receipt.copy();wrong.putLong("Signature",123L);
        check(offer.receipt(wrong)==null,"signed receipt");
        p=page(CHEESE_LIST);
        p.putUUID("Order",ORDER);
        p.putLong("Floor",FLOOR.asLong());
        p.putString("Status","Waiting");
        for (var phase:new String[]{"PICKUP","PLACE","RIPEN","HELD"}) {
            p.putString("Phase",phase);
            var active=read(p);
            check(active.follows(accepted) && !active.ready() && active.quote(8,CORE,FLOOR)==null,"busy "+phase);
            check(CheesePage.read(WORK,p)==null,"late cellar list "+phase);
        }
        check(idle.follows(read(p)),"wheel fully served");
        p.putUUID("Order",WORKER);
        check(!read(p).follows(accepted),"late order");
        p.putUUID("Order",ORDER);
        p.putLong("Floor",FLOOR.south().asLong());
        check(!read(p).follows(accepted),"moved after placement");
        p.putString("Phase","OTHER");
        check(read(p)==null,"unknown phase");
        PortionPageChecks.verify();
        System.out.println("CellarPage PASS "+checks+" checks");
    }
}
