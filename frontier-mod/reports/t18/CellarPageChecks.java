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

    private static void loss(int remaining) {
        var p=page(CHEESE_LIST);
        p.putUUID("Order",ORDER);
        p.putUUID("WheelOrder",WHEEL);
        p.putLong("Floor",FLOOR.asLong());
        p.putString("Phase","RIPEN");
        p.putString("Status","Загрузите погреб и проверьте доступ");
        check(read(p).lossQuote(8,CORE)==null,"unloaded is not lost");
        p.putInt("Remaining",remaining);
        check(read(p).lossQuote(8,CORE)==null,"ordinary ripening with count");
        p.putString("Status","Головка исчезла");
        check(read(p).lossQuote(8,CORE)==null,"status text is not authority");
        p.putBoolean("Lost",true);
        var lost=read(p);
        var q=lost.lossQuote(8,CORE);
        check(q.equals(new Request(8,CHEESE_QUOTE,CORE,WORK,FLOOR,WORKER,0,4)),"loss request");
        check(lost.quote(8,CORE,FLOOR)==null,"no replacement before closing");
        for (String phase:new String[]{"PICKUP","PLACE","HELD"}) {
            var invalid=p.copy();invalid.putString("Phase",phase);
            check(read(invalid)==null,"wrong loss phase");
        }
        for (String field:new String[]{"Order","WheelOrder","Remaining","Status","Work","Worker","Floor"}) {
            var invalid=p.copy();invalid.remove(field);
            check(read(invalid)==null,"incomplete loss "+field);
        }
        for (int bad:new int[]{0,-1,5}) {
            var invalid=p.copy();invalid.putInt("Remaining",bad);
            check(read(invalid)==null,"invalid loss count");
        }
        var invalid=p.copy();invalid.putByte("Lost",(byte)2);
        check(read(invalid)==null,"invalid loss flag");

        var bill=p.copy();
        bill.putString("Action","CHEESE_QUOTE");
        bill.putLong("Signature",-42L);
        bill.putString("Estimate","Write off");
        var offer=lost.reviewLoss(q,bill);
        check(offer.loss() && offer.remaining()==remaining && offer.lostOrder().equals(ORDER),"summary");
        check(offer.confirm().equals(new Request(8,CHEESE_ASSIGN,CORE,WORK,FLOOR,WORKER,-42,4)),"loss signature");
        check(CellarPage.review(q,bill)==null,"not a placement");
        for (String field:new String[]{"Signature","Estimate","Order","WheelOrder","Lost","Remaining","Status","Phase"}) {
            invalid=bill.copy();invalid.remove(field);
            check(lost.reviewLoss(q,invalid)==null,"incomplete estimate "+field);
        }
        invalid=bill.copy();invalid.putInt("Remaining",remaining%4+1);
        check(lost.reviewLoss(q,invalid)==null,"count changed");
        invalid=bill.copy();invalid.putBoolean("Lost",false);
        check(lost.reviewLoss(q,invalid)==null,"wheel found");
        invalid=bill.copy();invalid.putString("Estimate","other");
        check(!offer.equals(lost.reviewLoss(q,invalid)),"changed bill");

        var receipt=page(CHEESE_ASSIGN);
        receipt.remove("Phase");
        receipt.remove("Status");
        receipt.putLong("Confirmed",-42L);
        receipt.putBoolean("Cleared",true);
        check(offer.cleared(receipt) && offer.receipt(receipt)==null,"cleared without delivery");
        check(!offer.cleared(bill) && lost.reviewLoss(q,receipt)==null,"no cross-use");
        for (String field:new String[]{"Order","WheelOrder","Worker"}) {
            invalid=bill.copy();invalid.putUUID(field,UUID.randomUUID());
            check(lost.reviewLoss(q,invalid)==null,"substituted estimate "+field);
            invalid=receipt.copy();invalid.putUUID(field,UUID.randomUUID());
            check(!offer.cleared(invalid),"substituted receipt "+field);
        }
        for (String field:new String[]{"Work","Floor","Confirmed","Cleared","Cellar","Success"}) {
            invalid=receipt.copy();invalid.remove(field);
            check(!offer.cleared(invalid),"incomplete receipt "+field);
        }
        invalid=receipt.copy();invalid.putLong("Confirmed",42L);
        check(!offer.cleared(invalid),"wrong confirmation");
        invalid=receipt.copy();invalid.putBoolean("Cleared",false);
        check(!offer.cleared(invalid),"not cleared");
        invalid=receipt.copy();invalid.putLong("Floor",FLOOR.above().asLong());
        check(!offer.cleared(invalid),"moved floor");
        check(read(page(CHEESE_LIST)).follows(lost),"closed order");
    }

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
        for (int n=1;n<=4;n++) loss(n);
        PortionPageChecks.verify();
        System.out.println("CellarPage PASS "+checks+" checks");
    }
}
