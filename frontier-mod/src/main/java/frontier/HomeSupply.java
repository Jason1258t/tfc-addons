package frontier;

import frontier.SettlementService.Context;
import frontier.WarehouseVisit.Call;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

import static frontier.Territory.require;

/** The signed list names every authorized bin and stack. It never contains transferable cargo. */
record HomeSupply(List<Trip> trips) {
    // A long approach can require 133 individual items, even if each signed bin slot holds only one.
    private static final int MAX_TRIPS=106+3*(HomePlan.MAX_ROAD-HomePlan.MIN_ROAD);
    private static final String INVALID="Проверьте ведомость доставки для дома";
    record Trip(UUID keeper,UUID job,BlockPos from,UUID seal,int slot,String item,int count,int stock) {
        Trip {
            from=from.immutable();
            require(!keeper.equals(LandBook.NONE) && !job.equals(LandBook.NONE) && !seal.equals(LandBook.NONE)
                    && slot>=0 && slot<18 && count>0 && count<=stock && stock<=64
                    && allowed(item),INVALID);
        }
        CourierOrder.Supply manifest(UUID build,UUID builder,UUID vacancy) {
            return new CourierOrder.Supply(build,builder,vacancy,seal,slot,false,item);
        }
        CompoundTag save() {
            var n=new CompoundTag();
            n.putUUID("Keeper",keeper);
            n.putUUID("Job",job);
            n.putUUID("Seal",seal);
            n.putLong("From",from.asLong());
            n.putInt("Slot",slot);
            n.putString("Item",item);
            n.putInt("Count",count);
            n.putInt("Stock",stock);
            return n;
        }
        static Trip read(CompoundTag t) {
            return new Trip(t.getUUID("Keeper"),t.getUUID("Job"),BlockPos.of(t.getLong("From")),t.getUUID("Seal"),
                    t.getInt("Slot"),t.getString("Item"),t.getInt("Count"),t.getInt("Stock"));
        }
    }

    HomeSupply {
        trips=List.copyOf(trips);
        var used=new HashSet<String>();
        require(trips.size()<=MAX_TRIPS && trips.stream().allMatch(t->used.add(t.from.asLong()+"/"+t.slot)),INVALID);
    }
    int count() { return trips.stream().mapToInt(Trip::count).sum(); }
    UUID order(UUID build,int index) {
        require(index>=0 && index<trips.size() && !LandBook.NONE.equals(build),INVALID);
        return UUID.nameUUIDFromBytes(("frontier/home/"+build+"/"+index).getBytes(StandardCharsets.UTF_8));
    }
    CompoundTag save() {
        var list=new ListTag();
        for (var t:trips) list.add(t.save());
        var root=new CompoundTag();
        root.put("Trips",list);
        return root;
    }
    static HomeSupply read(CompoundTag tag) {
        var plan=new ArrayList<Trip>();
        for (var row:SettlementData.rows(tag,"Trips",MAX_TRIPS)) plan.add(Trip.read((CompoundTag)row));
        var s=new HomeSupply(plan);
        require(s.save().equals(tag),INVALID);
        return s;
    }
    static boolean allowed(String item) {
        return item.equals("minecraft:white_bed") || item.equals("minecraft:glass") || item.equals("minecraft:glass_pane")
                || item.length()<=128 && item.matches("tfc:wood/(log|planks|door)/[a-z_]+");
    }
    static boolean plain(ItemStack stack,String item) {
        return !stack.isEmpty() && stack.getCount()<=stack.getMaxStackSize() && stack.getComponentsPatch().isEmpty()
                && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(item);
    }
    boolean authorized(CourierOrder o,int index,Container source) {
        var s=o.supply;
        if (index<0 || index>=trips.size() || !order(s.build(),index).equals(o.id)) return false;
        var t=trips.get(index);
        return t.manifest(s.build(),s.builder(),s.vacancy()).equals(s) && t.job.equals(o.b.job())
                && t.keeper.equals(o.b.worker()) && t.from.equals(o.b.source()) && t.count==o.count
                && t.slot<source.getContainerSize()
                && (o.phase()!=CourierJob.Phase.RESERVED || source.getItem(t.slot).getCount()==t.stock);
    }

    private record Bin(BlockPos pos,UUID seal) {}
    /** Reduce only the deficit. The player still sees the quantities the warehouses cannot supply. */
    static HomeSupply quote(Context c,Call call,ChestBlockEntity chest,Map<String,Integer> missing) {
        var result=new ArrayList<Trip>();
        if (missing.isEmpty()) return new HomeSupply(result);
        var l=c.level();
        var dest=chest.getBlockPos();
        var bins=new ArrayList<Bin>();
        for (var cert:Territory.get(l).stores(c.town().id(),c.actor().getUUID())) {
            for (int i=0;i<2;i++) {
                var bin=cert.bin(i);
                if (!WarehouseSupply.enabled(bin)) continue;
                var pos=cert.bins().get(i);
                if (pos.getY()==dest.getY() && l.hasChunkAt(pos) && !CourierJob.book(l).occupied(pos))
                    bins.add(new Bin(pos,bin.seal()));
            }
        }
        bins.sort(Comparator.comparingInt((Bin b)->b.pos.distManhattan(dest)).thenComparing(Bin::pos));
        var workers=c.town().residents().stream().filter(r->!CourierJob.pending(l,r.npc())
                && !MunicipalLunch.pending(l,r.npc()) && c.town().vacancy(r.vacancy())!=null
                && "warehouse_keeper".equals(c.town().vacancy(r.vacancy()).role()))
                .sorted(Comparator.comparing(SettlementRoster.Resident::npc)).toList();
        var space=new SimpleContainer(chest.getContainerSize());
        for (int i=2;i<space.getContainerSize();i++) space.setItem(i,chest.getItem(i).copy());
        for (var bin:bins) {
            if (missing.isEmpty()) break;
            ChestBlockEntity box;
            try { box=WarehouseSupply.connected(c.actor(),c.town().id(),bin.pos); }
            catch (IllegalStateException|IllegalArgumentException unavailable) { continue; }
            for (int i=0;i<Math.min(18,box.getContainerSize());i++) {
                var stack=box.getItem(i);
                var item=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                int need=missing.getOrDefault(item,0);
                if (need<=0 || !plain(stack,item)) continue;
                int count=Math.min(need,stack.getCount());
                for (var worker:workers) {
                    var t=new Trip(worker.npc(),worker.vacancy(),bin.pos,bin.seal,i,item,count,stack.getCount());
                    var access=CourierAccess.supply(l,c.actor(),c.core().getBlockPos(),t.keeper,t.from,dest,
                            t.manifest(LandBook.NONE,call.worker(),call.job()));
                    if (access==null || access.source()!=box || access.receiver()!=chest) continue;
                    var load=stack.copyWithCount(count);
                    int to=CourierOrder.supplySpace(space,load,l.registryAccess());
                    require(to>=2,"Освободите место с 3-й ячейки в рабочем сундуке строителя");
                    space.setItem(to,load.copyWithCount(space.getItem(to).getCount()+count));
                    result.add(t);
                    if (count==need) missing.remove(item);
                    else missing.put(item,need-count);
                    break;
                }
            }
        }
        return new HomeSupply(result);
    }

    // A later slot can cover only a whole batch. Never skip an oversized batch of this material.
    int uncovered(int start,String item,int need) {
        for (int i=start;i<trips.size() && need>0;i++) {
            var next=trips.get(i);
            if (!next.item.equals(item)) continue;
            if (next.count>need) break;
            need-=next.count;
        }
        return need;
    }

    int uncoveredAfter(int index,int need) {
        return uncovered(index+1,trips.get(index).item,need);
    }

    /** The deterministic shipment id survives restarts even before the builder sees the signed receipt. */
    boolean arrived(Context c,Call call,ChestBlockEntity chest,int index,Map<String,Integer> missing) {
        var id=order(call.id(),index);
        var t=trips.get(index);
        var manifest=t.manifest(call.id(),call.worker(),call.job());
        var core=c.core().getBlockPos();
        var dest=chest.getBlockPos();
        var ledger=CourierJob.book(c.level());
        CourierOrder o;
        try { o=ledger.owned(c.actor().getUUID(),id); }
        catch (IllegalArgumentException unassigned) {
            int need=missing.getOrDefault(t.item,0);
            if (need==0) return true; // The owner already supplied it.
            require(need>=t.count,"Не нужна целая партия. Донесите "+need+" шт. "+t.item);
            var access=CourierAccess.supply(c.level(),c.actor(),core,t.keeper,t.from,dest,manifest);
            require(access!=null && access.receiver()==chest && t.job.equals(access.binding().job())
                    && t.slot<access.source().getContainerSize(),"Проверьте смену кладовщика и доступ к складу");
            var stack=access.source().getItem(t.slot);
            require(plain(stack,t.item) && stack.getCount()==t.stock,
                    "Склад изменился · "+t.from.toShortString()+" · верните "+t.stock+" шт. "+t.item+" в ячейку "+(t.slot+1));
            CourierJob.assignSupply(c.actor(),core,id,t.keeper,t.from,dest,t.count,manifest);
            return false;
        }
        require(manifest.equals(o.supply) && t.job.equals(o.b.job()) && t.keeper.equals(o.b.worker())
                && t.from.equals(o.b.source()) && dest.equals(o.b.receiver()) && o.count==t.count
                && core.equals(o.b.core()) && o.b.town().equals(c.town().id()),INVALID);
        if (o.phase()==CourierJob.Phase.CANCELLED) {
            int need=missing.getOrDefault(t.item,0);
            if (o.homeLoss()) need=uncoveredAfter(index,need);
            require(need==0,(o.homeLoss()?"Груз списан":"Доставка отменена")+". Донесите "+need+" шт. "+t.item);
            return true;
        }
        if (o.phase()!=CourierJob.Phase.DONE) {
            require(o.reason.isBlank(),o.reason);
            return false;
        }
        require(new CourierOrder.Port(chest).matches(id,"Delivered"),"Проверьте накладную в сундуке строителя");
        return true;
    }
}
