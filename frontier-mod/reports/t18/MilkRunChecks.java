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
