package frontier;

import java.nio.file.Path;
import java.util.UUID;
import java.util.List;
import java.lang.ref.WeakReference;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;

/** Pure load tests. Wallet phases in these fixtures carry no stock and never contact a live farm. */
public final class KitchenPurchaseChecks {
    private static UUID id(int n) {return new UUID(18,n);}
    private static int checked;
    private static final BlockPos SITE=new BlockPos(1625,200,1607);

    private static void test(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
        checked++;
    }

    private static CompoundTag row(int number,int offset,boolean cancelled) {
        var p=SITE.east(offset);
        var point=new DiningRoom.Counter(id(1),id(2),id(3+offset),id(8+offset),p.north(4),p,id(12+offset));
        var q=new KitchenTrade.Quote(id(16),SITE.west(17),id(17),"tfc:food/cabbage",17000,2,3);
        var wallet=KitchenTrade.create(id(number),point,q).save(RegistryAccess.EMPTY);
        wallet.putString("Phase",cancelled?"CANCELLED":"RESERVED");
        var t=new CompoundTag();
        t.putUUID("Order",id(number));
        t.putUUID("Worker",id(20));
        t.putUUID("Job",id(21));
        t.putLong("Core",SITE.west(19).above().asLong());
        t.put("Counter",point.write());
        t.put("Quote",q.save());
        t.putBoolean("Changing",false);
        t.putBoolean("Cancel",cancelled);
        t.putBoolean("Reserved",!cancelled);
        t.putBoolean("Funded",false);
        t.putBoolean("Bought",false);
        t.putBoolean("Cancelled",cancelled);
        t.putBoolean("Delivered",cancelled);
        t.putBoolean("Held",false);
        t.put("Wallet",wallet);
        return t;
    }

    private static CompoundTag image(CompoundTag... rows) {
        var root=new CompoundTag();
        root.putInt("Schema",1);
        root.putBoolean("Quarantined",false);
        var list=new ListTag();
        for (var r:rows) list.add(r);
        root.put("Orders",list);
        return root;
    }

    private static CompoundTag save(KitchenPurchase b) {
        return b.save(new CompoundTag(),RegistryAccess.EMPTY);
    }

    private static void deny(CompoundTag... rows) {
        var t=image(rows);
        var b=KitchenPurchase.load(t.copy(),RegistryAccess.EMPTY);
        test(b.quarantined() && !b.isDirty() && save(b).equals(t),"unsafe or overwritten record "+t);
    }

    private static void noSelection(List<KitchenTrade.Quote> rows,UUID selection,int count) {
        try {
            KitchenOrderBook.select(rows,selection,count);
            throw new AssertionError("ambiguous or unavailable purchase "+selection);
        } catch (IllegalArgumentException expected) {checked++;}
    }

    private static LandBook.Request sign(DiningRoom.Counter point,UUID selection) {
        return new LandBook.Request(1,LandBook.Action.FARM_BUY,SITE,SITE,point.pot(),selection,100,2);
    }

    private static void lotChecks() {
        var farmer=id(16);
        var work=SITE.west(17);
        var cabbage=new KitchenTrade.Quote(farmer,work,id(17),"tfc:food/cabbage",17000,4,3);
        var carrot=new KitchenTrade.Quote(farmer,work,id(18),"tfc:food/carrot",19000,2,3);
        var rows=List.of(cabbage,carrot);
        var list=KitchenOrderBook.list(rows);
        test(list.size()==2,"one visible offer per lot");
        for (int i=0;i<rows.size();i++) {
            var row=rows.get(i);
            var view=list.getCompound(i);
            test(view.getInt("Available")==row.count() && view.getInt("Count")==1
                    && view.getUUID("Lot").equals(row.lot()) && view.getUUID("Farmer").equals(farmer)
                    && view.getString("Item").equals(row.item()) && view.getLong("Date")==row.date(),"lot card");
            test(KitchenOrderBook.select(rows,row.lot(),2).equals(row),"select by lot");
            test(KitchenOrderBook.select(rows.reversed(),row.lot(),2).equals(row),"order independent");
            test(KitchenOrderBook.select(List.of(row),farmer,1).equals(row),"legacy single lot");
        }
        noSelection(rows,farmer,1);
        noSelection(rows,farmer,4);
        noSelection(rows,carrot.lot(),3);
        noSelection(rows,carrot.lot(),0);
        noSelection(rows,id(111),1);
        noSelection(List.of(cabbage),carrot.lot(),1);
        var other=new KitchenTrade.Quote(id(91),work.north(),carrot.lot(),carrot.item(),19000,1,3);
        noSelection(List.of(cabbage,carrot,other),carrot.lot(),2);
        var alias=new KitchenTrade.Quote(carrot.lot(),work.north(),id(92),carrot.item(),19000,1,3);
        noSelection(List.of(carrot,alias),carrot.lot(),1);

        var point=DiningRoom.Counter.read(row(80,0,false).getCompound("Counter"));
        var chest=Blocks.CHEST.defaultBlockState();
        var till=new ChestBlockEntity(SITE,chest);
        var source=new ChestBlockEntity(work,chest);
        var keeper=id(32);
        var substitute=new KitchenTrade.Quote(farmer,work,cabbage.lot(),cabbage.item(),cabbage.date(),2,3);
        for (var selection:List.of(farmer,carrot.lot())) {
            var offer=new KitchenOrderBook.Offer(100,1200,point,selection,carrot,keeper,
                    new WeakReference<>(till),new WeakReference<>(source));
            var yes=sign(point,selection);
            test(offer.matches(yes,1199,point,carrot,keeper,till,source),"quote signed");
            var swapped=selection.equals(farmer)?carrot.lot():farmer;
            test(!offer.matches(sign(point,swapped),1199,point,carrot,keeper,till,source),"changed selector");
            test(!offer.matches(sign(point,cabbage.lot()),1199,point,substitute,keeper,till,source),"changed crop");
            test(!offer.matches(yes,1199,point,substitute,keeper,till,source),"same cost, wrong lot");
            test(!offer.matches(yes,1200,point,carrot,keeper,till,source),"expired quote");
            test(!offer.matches(yes,1199,point,carrot,keeper,till,new ChestBlockEntity(work,chest)),"replaced farm");
        }
    }

    private static void targetChecks(Path path) throws Exception {
        var waiting=row(80,0,false);
        waiting.putInt("Target",3);
        var point=DiningRoom.Counter.read(waiting.getCompound("Counter"));
        var core=BlockPos.of(waiting.getLong("Core"));
        var plan=KitchenTarget.decode(point,core,LandBook.targetChoice(3,18));
        var paused=plan.pause();
        test(paused.paused() && !paused.revision().equals(plan.revision()),"pause keeps a fresh revision");
        var till=new net.minecraft.world.level.block.entity.ChestBlockEntity(SITE,
                net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState());
        var offer=new KitchenTarget.Offer(point,plan,0,9,25000,new java.lang.ref.WeakReference<>(till));
        var q=new LandBook.Request(1,LandBook.Action.FARM_TARGET_SET,SITE,SITE,point.pot(),LandBook.NONE,9,0);
        test(offer.matches(q,point,plan,23999,till) && !offer.matches(q,point,plan,24000,till)
                && !offer.matches(q,point,paused,23999,till) && !offer.matches(q,point,plan,23999,null),"stale plan");
        var wrong=new LandBook.Request(1,LandBook.Action.FARM_TARGET_SET,SITE,SITE,point.pot(),LandBook.NONE,8,0);
        test(!offer.matches(wrong,point,plan,23999,till),"wrong nonce");
        for (int i:new int[]{Integer.MIN_VALUE,-1,1,999,1000,2000,16000,17000,17001,Integer.MAX_VALUE}) {
            try {KitchenTarget.decode(point,core,i);throw new AssertionError("invalid plan "+i);}
            catch (IllegalArgumentException expected) {checked++;}
        }
        for (int batches=1;batches<=16;batches++) for (int limit=1;limit<=999;limit++) {
            var p=KitchenTarget.decode(point,core,LandBook.targetChoice(batches,limit));
            test(p.batches()==batches && p.limit()==limit && !p.paused(),"bad plan encoding");
        }
        var buy=row(70,0,true);
        buy.putBoolean("Cancel",false);
        buy.putBoolean("Cancelled",false);
        buy.putBoolean("Bought",true);
        buy.putLong("PaidPeriod",12);
        var wallet=buy.getCompound("Wallet");
        var paid=KitchenTrade.read(wallet,RegistryAccess.EMPTY);
        wallet.putString("Phase","DELIVERED");
        wallet.getCompound("Wallet").putUUID("FrontierFarm_"+paid.quote().farmer(),paid.request(FarmMarket.Action.BUY).id());
        var data=image(buy.copy(),row(71,0,true),waiting);
        var list=new ListTag();
        list.add(plan.save());
        data.put("Targets",list);
        NbtIo.writeCompressed(data,path);
        var b=KitchenPurchase.load(NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap()),RegistryAccess.EMPTY);
        test(!b.quarantined() && data.equals(save(b)),"target reload");
        var now=b.balance(point,12);
        test(now.spent()==6 && now.reserved()==6 && now.available(plan)==6,"sale and reservation");
        test(now.available(paused)==6 && now.available(null)==Long.MAX_VALUE,"pause versus off");
        test(now.available(KitchenTarget.decode(point,core,3006))==0,"edit never refunds a purchase");
        test(b.balance(point,13).available(plan)==12,"only unpaid trip rolls forward");
        test(b.balance(DiningRoom.Counter.read(row(72,1,false).getCompound("Counter")),12).available(plan)==18,
                "other kitchen isolated");
        var denied=waiting.copy();denied.putLong("PaidPeriod",12);deny(denied);
        denied=waiting.copy();denied.putInt("Target",17);deny(denied);
        buy.putInt("Target",3);buy.remove("PaidPeriod");deny(buy);
        for (var key:java.util.List.of("Revision","Paused","Limit","Batches","Point","Core")) {
            var broken=data.copy();
            broken.getList("Targets",10).getCompound(0).remove(key);
            test(KitchenPurchase.load(broken,RegistryAccess.EMPTY).quarantined(),"missing "+key);
        }
        list.add(paused.save());
        test(KitchenPurchase.load(data,RegistryAccess.EMPTY).quarantined(),"duplicate plans");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.Map.of());
        Bootstrap.bootStrap();
        var first=row(30,0,false);
        var cancelled=row(31,0,true);
        var next=row(32,0,false);
        var path=Path.of(args[0]);
        for (var t:new CompoundTag[]{image(),image(first),image(cancelled),image(cancelled,next)}) {
            NbtIo.writeCompressed(t,path);
            var b=KitchenPurchase.load(NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap()),RegistryAccess.EMPTY);
            test(!b.quarantined() && save(b).equals(t),"unsafe roundtrip "+t);
        }
        var torn=first.copy();
        torn.putBoolean("Changing",true);
        var held=KitchenPurchase.load(image(torn),RegistryAccess.EMPTY);
        torn.putBoolean("Held",true);
        test(!held.quarantined() && save(held).equals(image(torn)),"torn transition resumed");
        deny(first,next);
        deny(first,row(33,1,false));
        deny(cancelled,cancelled);
        for (String key:new String[]{"Worker","Core","Counter","Quote","Job","Order","Wallet","Changing","Held"}) {
            var copy=first.copy();copy.remove(key);deny(copy);
        }
        for (String key:new String[]{"Reserved","Funded","Bought","Delivered","Cancelled"}) {
            var copy=first.copy();copy.putBoolean(key,!copy.getBoolean(key));deny(copy);
        }
        var forged=first.copy();forged.getCompound("Quote").putInt("Count",3);deny(forged);
        var missing=first.copy();missing.getCompound("Wallet").putString("Phase","FUNDED");deny(missing);
        var wrong=first.copy();wrong.getCompound("Wallet").putUUID("Order",id(37));deny(wrong);
        targetChecks(path);
        lotChecks();
        System.out.println("FRONTIER PURCHASE18 NBT PASS checks="+checked);
    }
}
