package frontier;

import java.nio.file.Path;
import java.util.UUID;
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
        System.out.println("FRONTIER PURCHASE18 NBT PASS checks="+checked);
    }
}
