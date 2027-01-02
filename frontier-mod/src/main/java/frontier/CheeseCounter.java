package frontier;

import frontier.DiningRoom.Counter;
import frontier.SettlementService.Context;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** A single inbound slice. The owning order checks arrival, carries the actual stack and retains the visit ID. */
final class CheeseCounter {
    static final String KEY="FrontierCheeseVisits";
    private static final String CHECK="Сверьте доставку сыра и квитанцию прилавка";
    private CheeseCounter() {}

    private static KitchenAccess.Binding binding(Context c,Counter point) {
        return new KitchenAccess.Binding(point.seal(),point.town(),point.owner(),point.cook(),point.vacancy(),
                c.core().getBlockPos(),point.pot(),point.store(),true);
    }

    private static KitchenAccess kitchen(Context c,Counter point) {
        LandFoundation.validate(c);
        var l=c.level();
        if (point==null || !point.owner().equals(c.actor().getUUID()) || !point.town().equals(c.town().id())
                || !point.equals(DiningRoom.registered(l,point.store()))
                || !DiningRoom.open(l,point.town(),point.cook(),point.store())) return null;
        return KitchenAccess.check(l,binding(c,point),c.actor());
    }

    static Counter find(Context c,BlockPos store) {
        try {
            var point=DiningRoom.registered(c.level(),store);
            return kitchen(c,point)==null?null:point;
        } catch (IllegalStateException | IllegalArgumentException unavailable) {return null;}
    }

    private static ChestBlockEntity destination(Context c,Counter point,Entity maker) {
        try {
            var l=c.level();
            var a=kitchen(c,point);
            if (a==null || maker==null || maker.isPassenger() || maker.isRemoved()
                    || CheeseJob.employee(c,MilkRoute.staff(c,maker.getUUID()))!=maker
                    || !DairyAccess.permissions(l,c.actor(),maker,null,point.store())
                    || KitchenPurchase.locked(l,point.cook()) || CourierJob.book(l).occupied(point.store())
                    || !KitchenJob.free(l,a,binding(c,point))) return null;
            var tray=a.store().getPersistentData().getCompound(RestaurantCounter.KEY);
            if (tray.contains("Pending") || tray.hasUUID("Meal") && KeeperLunch.serving(l,c.town(),tray.getUUID("Meal")))
                return null;
            return a.store();
        } catch (IllegalStateException | IllegalArgumentException denied) {return null;}
    }

    // Leave room for both vegetables of the next incomplete batch on an enabled standing order.
    static int keep(KitchenStockTarget.Stock stock,int target) {
        if (stock.batches()>=target) return 0;
        int next=stock.batches()+1;
        return (stock.carrots()<2*next?1:0)+(stock.cabbages()<next?1:0);
    }

    private static int reserve(Context c,Counter point,ChestBlockEntity box) {
        var data=box.getPersistentData();
        if (!data.contains(KitchenTarget.KEY)) return 0;
        var plan=KitchenTarget.Plan.read(data.getCompound(KitchenTarget.KEY));
        if (!point.equals(plan.point()) || !c.core().getBlockPos().equals(plan.core()))
            throw new IllegalStateException(KitchenTarget.HELD);
        return !plan.enabled() || plan.paused()?0:keep(KitchenStockTarget.inspect(c.level(),box),plan.batches());
    }

    static int slot(Container box,CompoundTag data,int spare,ItemStack cargo) {
        if (data.contains(RestaurantCounter.KEY) && !data.contains(RestaurantCounter.KEY,Tag.TAG_COMPOUND)) return -1;
        var tray=data.getCompound(RestaurantCounter.KEY);
        var plates=tray.getList("Plates",Tag.TAG_COMPOUND);
        if (!tray.isEmpty() && (tray.contains("Pending") || plates.isEmpty() || plates.size()>2)) return -1;
        int reserved=0;
        for (var entry:plates) {
            var plate=(CompoundTag)entry;
            int n=plate.getInt("Slot");
            if (!plate.contains("Slot",Tag.TAG_INT) || n<0 || n>=box.getContainerSize()) return -1;
            if (!plate.hasUUID("Receipt") && !plate.hasUUID("Discarded")) reserved|=1<<n;
        }
        int empty=0,slot=-1;
        for (int i=0;i<box.getContainerSize();i++) {
            var present=box.getItem(i);
            if (cargo!=null && present==cargo) return -1;
            if (!present.isEmpty() || (reserved & 1<<i)!=0) continue;
            empty++;
            if (slot<0 && (cargo==null || box.canPlaceItem(i,cargo) && box.getMaxStackSize(cargo)>=1)) slot=i;
        }
        return empty>spare?slot:-1;
    }

    static boolean room(Context c,Counter point,Entity maker) {
        var box=destination(c,point,maker);
        if (box==null) return false;
        try {
            var data=box.getPersistentData();
            return history(data)!=null && slot(box,data,reserve(c,point,box),null)>=0;
        } catch (IllegalStateException | IllegalArgumentException unavailable) {return false;}
    }

    // One byte of slot information per visit, independent of subsequent use or removal of the food.
    private static CompoundTag history(CompoundTag data) {
        if (data.contains(KEY) && !data.contains(KEY,Tag.TAG_COMPOUND)) return null;
        var seen=data.getCompound(KEY);
        for (String id:seen.getAllKeys())
            if (!seen.contains(id,Tag.TAG_BYTE) || seen.getByte(id)<0 || seen.getByte(id)>=27) return null;
        return seen;
    }

    static boolean put(Container box,CompoundTag data,ItemStack cargo,UUID visit,int spare,
                       Function<ItemStack,Tag> image) {
        var seen=history(data);
        if (seen==null || seen.contains(visit.toString())) throw new IllegalStateException(CHECK);
        if (cargo.getCount()!=1 || LandBook.NONE.equals(visit)) return false;
        int dest=slot(box,data,spare,cargo);
        if (dest<0) return false;
        var before=image.apply(cargo);
        if (!box.getItem(dest).isEmpty()) return false;
        // Seal the visit before updating the container. A disputed callback cannot authorize another insert.
        seen.putByte(visit.toString(),(byte)dest);
        data.put(KEY,seen);
        // The single vanilla chest retains exactly the supplied reference before notifying observers.
        // Debit the worker even if that notification throws. A refused write leaves the cargo in hand.
        var moved=cargo.copy();
        try {box.setItem(dest,moved);}
        finally {if (box.getItem(dest)==moved) cargo.shrink(1);}
        box.setChanged();
        if (!cargo.isEmpty() || box.getItem(dest).getCount()!=1 || !before.equals(image.apply(box.getItem(dest)))
                || !data.getCompound(KEY).contains(visit.toString(),Tag.TAG_BYTE)
                || data.getCompound(KEY).getByte(visit.toString())!=dest) throw new IllegalStateException(CHECK);
        return true;
    }

    static boolean give(Context c,Counter point,Entity maker,ItemStack portion,UUID visit) {
        if (visit==null || LandBook.NONE.equals(visit)) return false;
        var box=destination(c,point,maker);
        if (box==null) return false;
        var l=c.level();
        if (!CheeseSlice.portion(l,portion)) return false;
        int spare;
        try {spare=reserve(c,point,box);}
        catch (IllegalStateException | IllegalArgumentException unavailable) {return false;}
        try {
            if (!put(box,box.getPersistentData(),portion,visit,spare,
                    stack->KitchenReadiness.detached(l,stack).save(l.registryAccess()))) return false;
            if (box.isRemoved() || !l.hasChunkAt(point.store()) || l.getBlockEntity(point.store())!=box
                    || !point.write().equals(box.getPersistentData().get(DiningRoom.KEY)))
                throw new IllegalStateException(CHECK);
        } catch (RuntimeException | LinkageError disputed) {throw new IllegalStateException(CHECK,disputed);}
        return true;
    }
}
