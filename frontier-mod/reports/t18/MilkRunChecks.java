package frontier.client;

import com.google.gson.JsonParser;
import frontier.LandBook;
import frontier.LandBook.Request;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import static frontier.LandBook.Action.*;

public final class MilkRunChecks {
    private static final BlockPos CORE=new BlockPos(-27,130,3),FROM=CORE.north(3),TO=CORE.east(6);
    private static final UUID WORKER=UUID.randomUUID(),ORDER=UUID.randomUUID();
    private static int checks;
    private static void check(boolean ok,String context) {
        if (!ok) throw new AssertionError(context);
        checks++;
    }
    private static ListTag row(BlockPos pos,int milk,int capacity,boolean vat) {
        var entry=new CompoundTag();
        entry.putLong("Pos",pos.asLong());
        entry.putInt("Milk",milk);
        entry.putInt("Capacity",capacity);
        entry.putBoolean("Vat",vat);
        var rows=new ListTag();
        rows.add(entry);
        return rows;
    }
    private static CompoundTag list(boolean vat) {
        var p=new CompoundTag();
        p.putBoolean("Success",true);
        p.putString("Action","MILK_LIST");
        p.putString("Phase","FREE");
        p.putUUID("Worker",WORKER);
        p.put("Sources",row(FROM,30000,60000,true));
        p.put("Receivers",row(TO,0,vat?60000:10000,vat));
        return p;
    }
    private static void route(int choice,int amount,boolean cart) {
        var page=list(amount>=10000);
        var view=MilkRunPage.read(CORE,WORKER,null,page);
        var q=view.quote(8,CORE,0,0,amount,cart);
        check(new Request(8,MILK_QUOTE,CORE,FROM,TO,WORKER,0,choice).equals(q),"choice "+choice);
        check(view.quote(8,CORE,0,0,amount<10000?10000:2000,cart)==null,"receiver type");
        page.putString("Action","MILK_QUOTE");
        page.putString("Estimate","Тара и способ доставки");
        page.putLong("Signature",-11L);
        page.putLong("Source",FROM.asLong());
        page.putLong("Receiver",TO.asLong());
        page.putInt("Amount",amount);
        page.putBoolean("Cart",cart);
        var approval=LandBook.milkApproval(q,page);
        check(new Request(8,MILK_ASSIGN,CORE,FROM,TO,WORKER,-11L,choice).equals(approval),"approval");
        for (String key:new String[]{"Worker","Source","Receiver","Amount","Cart","Signature","Estimate","Success","Action"}) {
            var bad=page.copy();
            bad.remove(key);
            check(LandBook.milkApproval(q,bad)==null,"missing "+key);
        }
        var bad=page.copy();bad.putInt("Amount",amount==2000?4000:2000);
        check(LandBook.milkApproval(q,bad)==null,"amount");
        bad=page.copy();bad.putBoolean("Cart",!cart);
        check(LandBook.milkApproval(q,bad)==null,"transport");
        bad=page.copy();bad.putByte("Cart",(byte)2);
        check(LandBook.milkApproval(q,bad)==null,"invalid byte");
        bad=page.copy();bad.putLong("Receiver",TO.south().asLong());
        check(LandBook.milkApproval(q,bad)==null,"destination");
        bad=page.copy();bad.putLong("Source",FROM.south().asLong());
        check(LandBook.milkApproval(q,bad)==null,"origin");
        bad=page.copy();bad.putUUID("Worker",ORDER);
        check(LandBook.milkApproval(q,bad)==null,"employee");
        page.remove("Signature");
        page.putString("Action","MILK_ASSIGN");
        page.putString("Phase","PICKUP");
        page.putString("Status","За тарой");
        page.putUUID("Order",ORDER);
        check(LandBook.milkResult(q,page,true) && LandBook.milkApproval(q,page)==null,"receipt");
        var cancel=LandBook.milkCancel(8,CORE,WORKER,page);
        check(new Request(8,MILK_CANCEL,CORE,FROM,TO,ORDER,0,choice).equals(cancel),"cancel");
        page.putString("Action","MILK_LIST");
        var active=MilkRunPage.read(CORE,WORKER,ORDER,page);
        check(active.active() && active.quote(8,CORE,0,0,amount,cart)==null,"busy");
        check(MilkRunPage.read(CORE,WORKER,WORKER,page)==null,"stale reply");
        check(cancel.equals(LandBook.milkCancel(8,CORE,WORKER,page)),"recall from list");
        bad=page.copy();bad.remove("Receiver");
        check(MilkRunPage.read(CORE,WORKER,ORDER,bad)==null,"missing route");
        for (var phase:new String[]{"CARRYING","DONE","CANCELLED"}) {
            page.putString("Phase",phase);
            check(LandBook.milkCancel(8,CORE,WORKER,page)==null,"late recall");
            var fresh=MilkRunPage.read(CORE,WORKER,ORDER,page);
            check(fresh.active()==phase.equals("CARRYING"),"availability");
        }
        page.putString("Action","MILK_CANCEL");
        page.remove("Estimate");
        check(LandBook.milkCancelled(cancel,WORKER,page),"cancel receipt");
        page.putUUID("Order",WORKER);
        check(!LandBook.milkCancelled(cancel,WORKER,page),"wrong cancellation");
    }
    private static void parked(int amount) {
        int count=Math.max(1,amount/10000);
        var parking=UUID.randomUUID();
        var p=list(amount>=10000);
        var from=p.getList("Sources",Tag.TAG_COMPOUND).getCompound(0);
        from.putInt("Parked",count);
        from.putUUID("Parking",parking);
        from.putLong("Destination",TO.asLong());
        var receivers=p.getList("Receivers",Tag.TAG_COMPOUND);
        receivers.addFirst(row(TO.east(),0,60000,true).getCompound(0));
        var view=MilkRunPage.read(CORE,WORKER,null,p);
        check(view.parking(0).id().equals(parking) && view.parking(0).count()==count,"parked barrels");
        var repeat=view.repeat(0,amount);
        check(repeat!=null && repeat.receiver()==1 && repeat.amount()==amount,"preselect original receiver and amount");
        var quote=view.quote(8,CORE,0,1,amount,true);
        check(quote!=null && quote.last().equals(TO),"use same barrels");
        check(view.quote(8,CORE,0,0,count*10000,true)==null,"no other destination by cart");
        check(view.quote(8,CORE,0,0,10000,false)!=null,"separate foot trip");
        if (amount>=10000) check(view.quote(8,CORE,0,1,amount==10000?20000:10000,true)==null,"different rack size");

        from.putInt("Milk",0);
        view=MilkRunPage.read(CORE,WORKER,null,p);
        check(view.parking(0).count()==count && view.quote(8,CORE,0,1,amount,true)==null,"parked at empty tap");
        receivers.clear();
        view=MilkRunPage.read(CORE,WORKER,null,p);
        check(view.parking(0)!=null && view.repeat(0,amount)==null,"release instructions without a destination");
        for (String key:new String[]{"Parking","Destination","Parked"}) {
            var broken=p.copy();
            broken.getList("Sources",Tag.TAG_COMPOUND).getCompound(0).remove(key);
            check(MilkRunPage.read(CORE,WORKER,null,broken)==null,"missing "+key);
        }
        for (int bad:new int[]{-1,0,4}) {
            from.putInt("Parked",bad);
            check(MilkRunPage.read(CORE,WORKER,null,p)==null,"invalid rack "+bad);
        }
        from.putInt("Parked",count);
        from.putLong("Destination",FROM.asLong());
        check(MilkRunPage.read(CORE,WORKER,null,p)==null,"self destination");
        from.putLong("Destination",TO.asLong());
        var duplicate=from.copy();
        duplicate.putLong("Pos",FROM.south().asLong());
        p.getList("Sources",Tag.TAG_COMPOUND).add(duplicate);
        check(MilkRunPage.read(CORE,WORKER,null,p)==null,"same rack at two taps");

        var page=new CompoundTag();
        page.putBoolean("Success",true);
        page.putString("Action","MILK_QUOTE");
        page.putLong("Signature",1234);
        page.putUUID("Worker",WORKER);
        page.putLong("Source",FROM.asLong());
        page.putLong("Receiver",TO.asLong());
        page.putInt("Amount",amount);
        page.putBoolean("Cart",true);
        page.putString("Estimate","Parked cart");
        check(LandBook.milkApproval(quote,page,parking)==null,"no silent fallback to new barrels");
        page.putUUID("Parking",parking);
        var approval=LandBook.milkApproval(quote,page,parking);
        check(approval!=null && approval.equals(LandBook.milkApproval(quote,page)),"compatible approval");
        check(LandBook.milkApproval(quote,page,null)==null && LandBook.milkApproval(quote,page,ORDER)==null,"replaced rack");
        page.putBoolean("Cart",false);
        check(LandBook.milkRoute(8,CORE,page)==null,"no parked barrels on foot");
        page.putBoolean("Cart",true);
        page.remove("Signature");
        page.putUUID("Order",ORDER);
        page.putString("Action","MILK_ASSIGN");
        page.putString("Phase","PICKUP");
        page.putString("Status","Booked");
        check(LandBook.milkResult(quote,page,true,parking) && LandBook.milkResult(quote,page,true),"reuse receipt");
        check(!LandBook.milkResult(quote,page,true,ORDER) && !LandBook.milkResult(quote,page,true,null),"rack is not the trip");
        page.putString("Action","MILK_LIST");
        page.putString("Phase","BACK");
        var back=MilkRunPage.read(CORE,WORKER,ORDER,page);
        check(back.active() && back.receivers().isEmpty() && LandBook.milkCancel(8,CORE,WORKER,page)==null,"return still active");
        page.putString("Phase","DONE");
        page.put("Sources",row(FROM,0,60000,true));
        page.put("Receivers",new ListTag());
        var done=page.getList("Sources",Tag.TAG_COMPOUND).getCompound(0);
        done.putInt("Parked",count);done.putUUID("Parking",parking);done.putLong("Destination",TO.asLong());
        var parked=MilkRunPage.read(CORE,WORKER,ORDER,page);
        check(!parked.active() && parked.parking(0).count()==count,"parked after return");
    }
    private static void labels() throws Exception {
        var dir=Path.of("src/main/resources/assets/frontier/lang");
        var ru=JsonParser.parseString(Files.readString(dir.resolve("ru_ru.json"))).getAsJsonObject();
        var en=JsonParser.parseString(Files.readString(dir.resolve("en_us.json"))).getAsJsonObject();
        var calls=Pattern.compile("tr\\(\"([a-z0-9_]+)\"").matcher(Files.readString(Path.of("src/main/java/frontier/client/MilkRunScreen.java")));
        int count=0;
        while (calls.find()) {
            var key="frontier.land."+calls.group(1);
            check(ru.has(key) && en.has(key),key);
            check(ru.get(key).getAsString().split("%s",-1).length==en.get(key).getAsString().split("%s",-1).length,key);
            count++;
        }
        check(count>25,"labels");
    }
    public static void main(String[] args) throws Exception {
        check(new Request(8,MILK_LIST,CORE,CORE,CORE,WORKER,0,0).equals(LandBook.milkList(8,CORE,WORKER)),"open");
        int[] amounts={2000,4000,2000,4000,10000,10000,20000,30000};
        for (int i=0;i<amounts.length;i++) route(i,amounts[i],i==2 || i==3 || i>=5);
        var p=list(true);
        var view=MilkRunPage.read(CORE,WORKER,null,p);
        check(view.quote(8,CORE,0,0,20000,false)==null && view.quote(8,CORE,0,0,30000,false)==null,"too heavy");
        check(view.quote(8,CORE,0,0,15000,true)==null,"partial barrel");
        p.put("Receivers",row(TO,31000,60000,true));
        check(MilkRunPage.read(CORE,WORKER,null,p).quote(8,CORE,0,0,30000,true)==null,"no room");
        p.put("Receivers",row(FROM,0,60000,true));
        check(MilkRunPage.read(CORE,WORKER,null,p).quote(8,CORE,0,0,10000,true)==null,"same vat");
        p.put("Receivers",row(TO,1000,10000,false));
        check(MilkRunPage.read(CORE,WORKER,null,p).quote(8,CORE,0,0,2000,true)==null,"nonempty barrel");
        p.put("Receivers",row(TO,0,10000,false));
        var sources=row(FROM,1000,60000,true);
        p.put("Sources",sources);
        check(MilkRunPage.read(CORE,WORKER,null,p).quote(8,CORE,0,0,2000,true)==null,"insufficient");
        sources.add(sources.getCompound(0).copy());
        check(MilkRunPage.read(CORE,WORKER,null,p)==null,"duplicate source");
        for (int amount:new int[]{2000,4000,10000,20000,30000}) parked(amount);
        labels();
        frontier.MilkCartPayloadChecks.verify();
        // Oak barrel bounds are [2,14]² in its 16-pixel model. Deck clearances from TFCSupplyCartModel.
        double half=6*MilkRackLayout.SCALE;
        for (int n=0;n<=3;n++) {
            var seats=MilkRackLayout.forCount(n);
            check(seats.size()==n,"seat count");
            for (var a:seats) {
                check(Math.abs(a.x())+half<11 && a.z()-half>-14.5 && a.z()+half<13.5,"inside rack");
                for (var b:seats) if (a!=b)
                    check(Math.abs(a.x()-b.x())>2*half || Math.abs(a.z()-b.z())>2*half,"barrel collision");
            }
        }
        System.out.println("MilkRun PASS "+checks+" checks");
    }
}
