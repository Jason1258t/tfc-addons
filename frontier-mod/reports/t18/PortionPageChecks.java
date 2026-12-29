package frontier.client;

import frontier.LandBook;
import frontier.LandBook.Request;
import frontier.client.PortionPage.Counter;
import frontier.client.PortionPage.Kind;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import static frontier.LandBook.Action.*;

final class PortionPageChecks {
    private static final UUID WORKER=UUID.randomUUID();
    private static final BlockPos CORE=new BlockPos(-27,88,22),WORK=CORE.north(3);
    private static final Counter A=new Counter(WORK.south(9),UUID.randomUUID());
    private static final Counter B=new Counter(WORK.east(4),UUID.randomUUID());
    private static int checks;
    private static void check(boolean ok,String context) {
        if (!ok) throw new AssertionError(context);
        checks++;
    }
    private static void put(CompoundTag row,Counter counter) {
        row.putLong("Store",counter.store().asLong());
        row.putUUID("Seal",counter.seal());
    }
    private static CompoundTag snapshot(int goal,int owner,int kitchen,Counter... counters) {
        var p=new CompoundTag();
        p.putBoolean("Success",true);
        p.putString("Action","CHEESE_LIST");
        p.putBoolean("Service",true);
        p.putUUID("Worker",WORKER);
        p.putLong("Work",WORK.asLong());
        p.putInt("Goal",goal);p.putInt("Stock",1);p.putInt("Remaining",0);
        p.putInt("Personal",owner);p.putInt("Kitchen",kitchen);
        if (kitchen>0) put(p,A);
        p.putString("Status","Waiting");
        var list=new ListTag();
        for (var c:counters) {
            var row=new CompoundTag();
            put(row,c);
            list.add(row);
        }
        p.put("Counters",list);
        return p;
    }
    private static PortionPage read(CompoundTag p) {return PortionPage.read(WORKER,WORK,p);}
    private static CompoundTag answer(CompoundTag p,Request q) {
        var out=p.copy();
        out.putString("Action",q.action().name());
        out.putInt("Choice",q.choice());
        out.putLong("Destination",q.last().asLong());
        if (q.action()==CHEESE_QUOTE) {
            out.putString("Estimate","One task");
            out.putLong("Signature",-400);
        } else out.putLong("Confirmed",q.revision());
        return out;
    }
    private static void route(Kind kind,int n) {
        boolean kitchen=kind==Kind.KITCHEN,personal=kind==Kind.PERSONAL;
        int goal=n==0?1:0;
        int waitingKitchen=kitchen && n>0?0:3;
        int waitingOwner=personal && n>0?0:2;
        var list=snapshot(goal,waitingOwner,waitingKitchen,kitchen && n==0?new Counter[]{B}:new Counter[]{B,A});
        var before=read(list);
        var order=before.select(17,CORE,kind,n,kitchen?A:null);
        int choice=(kitchen?30:personal?20:10)+n;
        var to=kitchen?A.store():WORK;
        check(order.quote().equals(new Request(17,CHEESE_QUOTE,CORE,WORK,to,WORKER,0,choice)),"quote "+choice);
        if (kitchen) {
            check(before.select(17,CORE,kind,n,new Counter(A.store(),B.seal()))==null,"substituted seal");
            if (n==0) check(before.select(17,CORE,kind,n,B)==null,"cancel other destination");
        }
        var estimate=answer(list,order.quote());
        var offer=order.review(estimate);
        check(offer.confirm().equals(new Request(17,CHEESE_ASSIGN,CORE,WORK,to,WORKER,-400,choice)),"confirm");
        check(read(estimate)==null,"no offer as list");
        var newList=snapshot(kind==Kind.STOCK?n:goal,personal?n:waitingOwner,kitchen?n:waitingKitchen,B,A);
        var receipt=answer(newList,offer.confirm());
        check(offer.receipt(receipt).equals(read(newList)) && read(receipt)==null,"receipt");
        check(order.review(receipt)==null && offer.receipt(estimate)==null,"replay");
        for (String key:new String[]{"Service","Worker","Work","Goal","Stock","Remaining","Status","Kitchen","Personal",
                "Counters","Choice","Destination","Estimate","Signature"}) {
            var invalid=estimate.copy();invalid.remove(key);
            check(order.review(invalid)==null,"missing "+key);
        }
        var altered=estimate.copy();altered.putInt("Stock",0);
        check(order.review(altered)==null,"stock changed");
        altered=estimate.copy();altered.putString("Status","Carrying");
        check(order.review(altered)==null,"new phase");
        altered=estimate.copy();altered.putLong("Destination",B.store().asLong());
        check(order.review(altered)==null,"changed destination");
        altered=estimate.copy();altered.putInt("Choice",choice+1);
        check(order.review(altered)==null,"changed choice");
        altered=estimate.copy();altered.putLong("Signature",0L);
        check(order.review(altered)==null,"unsigned");
        altered=receipt.copy();altered.putLong("Confirmed",400L);
        check(offer.receipt(altered)==null,"wrong nonce");
        altered=receipt.copy();altered.putInt("Choice",choice+1);
        check(offer.receipt(altered)==null,"wrong order type");
        altered=receipt.copy();altered.putInt(kitchen?"Kitchen":personal?"Personal":"Goal",(n+1)%5);
        check(offer.receipt(altered)==null,"wrong count");
        if (kitchen && n>0) {
            altered=estimate.copy();
            altered.getList("Counters",Tag.TAG_COMPOUND).getCompound(1).putUUID("Seal",B.seal());
            check(order.review(altered)==null,"replaced counter");
            altered=receipt.copy();altered.putUUID("Seal",B.seal());
            check(offer.receipt(altered)==null,"wrong receipt counter");
        }
    }

    static void verify() {
        check(PortionPage.list(17,CORE,WORK).equals(new Request(17,CHEESE_LIST,CORE,WORK,WORK,LandBook.NONE,0,3)),"list");
        var p=snapshot(1,2,3);
        check(CellarPage.read(WORKER,WORK,p)==null && CheesePage.read(WORK,p)==null,"other page");
        check(read(p).select(1,CORE,Kind.KITCHEN,1,A)==null && read(p).select(1,CORE,Kind.PERSONAL,1,null)==null,
                "no duplicate");
        check(read(p).select(1,CORE,Kind.STOCK,1,null)==null,"no change");
        check(read(p).select(1,CORE,Kind.KITCHEN,0,A)!=null,"cancel missing counter");
        p.remove("Seal");
        check(read(p)==null,"missing active seal");
        check(read(snapshot(1,0,0,A,A))==null,"duplicate destination");
        var idle=read(snapshot(0,0,0));
        check(idle.remaining()==0 && idle.select(1,CORE,Kind.STOCK,4,null)!=null
                && idle.select(1,CORE,Kind.PERSONAL,4,null)!=null,"service before first wheel");
        check(idle.select(1,CORE,Kind.KITCHEN,1,A)==null,"unknown counter");
        for (var kind:Kind.values()) {
            for (int n=0;n<=4;n++) route(kind,n);
            for (int n:new int[]{-1,5}) check(idle.select(1,CORE,kind,n,null)==null,"limit");
        }
        for (var key:new String[]{"Goal","Stock","Kitchen","Personal","Remaining"}) {
            var bad=snapshot(0,0,0);
            bad.putInt(key,5);check(read(bad)==null,"overflow "+key);
            bad.putInt(key,-1);check(read(bad)==null,"negative "+key);
        }
        System.out.println("PortionPage PASS "+checks+" checks, 15 service choices");
    }
}
