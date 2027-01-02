package frontier;

import frontier.SettlementService.Context;
import frontier.WarehouseVisit.Call;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.Territory.require;

/** Signed instructions name individual sealed bins. They never hold or recreate a stack. */
record IrrigationSupply(List<Trip> trips) {
    static final IrrigationSupply EMPTY=new IrrigationSupply(List.of());
    private static final String INVALID="Проверьте ведомость доставки для монтажа";
    private static final String CHANGED="Условия доставки изменились. Сверьте склад и остаток у строителя";

    record Trip(UUID keeper,UUID job,BlockPos from,UUID seal,int slot,boolean valve,int count,int stock) {
        Trip {
            from=from.immutable();
            require(!keeper.equals(LandBook.NONE) && !job.equals(LandBook.NONE) && !seal.equals(LandBook.NONE)
                    && slot>=0 && slot<18 && count>0 && count<=(valve?1:16) && stock>=count && stock<=64,INVALID);
        }
        CourierOrder.Supply manifest(UUID build,Call worker) {
            return new CourierOrder.Supply(build,worker.worker(),worker.job(),seal,slot,valve);
        }
        CompoundTag save() {
            var n=new CompoundTag();
            n.putUUID("Keeper",keeper);
            n.putUUID("Job",job);
            n.putUUID("Seal",seal);
            n.putLong("From",from.asLong());
            n.putInt("Slot",slot);
            n.putBoolean("Valve",valve);
            n.putInt("Count",count);
            n.putInt("Stock",stock);
            return n;
        }
        static Trip read(CompoundTag t) {
            return new Trip(t.getUUID("Keeper"),t.getUUID("Job"),BlockPos.of(t.getLong("From")),t.getUUID("Seal"),
                    t.getInt("Slot"),t.getBoolean("Valve"),t.getInt("Count"),t.getInt("Stock"));
        }
    }

    IrrigationSupply {
        trips=List.copyOf(trips);
        var used=new HashSet<String>();
        int pipes=0,valves=0;
        for (var t:trips) {
            require(used.add(t.from.asLong()+"/"+t.slot) && (valves==0 || t.valve),INVALID);
            if (t.valve) valves+=t.count; else pipes+=t.count;
            require(pipes<=16 && valves<=1,INVALID);
        }
    }
    boolean empty() {return trips.isEmpty();}
    int pipes() {return trips.stream().filter(t->!t.valve).mapToInt(Trip::count).sum();}
    int valves() {return trips.stream().filter(Trip::valve).mapToInt(Trip::count).sum();}
    String summary() {
        if (empty()) return "";
        var text=new StringBuilder("\nДоставка по смете · рейсов ").append(trips.size());
        for (var t:trips) text.append("\n").append(t.valve?"Вентиль":"Труба").append(" × ").append(t.count)
                .append(" · ").append(t.from.toShortString()).append(" · ячейка ").append(t.slot+1);
        return text.append("\nМонтаж начнётся после приёмки всех деталей.").toString();
    }
    CompoundTag save() {
        var list=new ListTag();
        for (var t:trips) list.add(t.save());
        var root=new CompoundTag();
        root.put("Trips",list);
        return root;
    }
    static IrrigationSupply read(CompoundTag tag) {
        var rows=tag.getList("Trips",Tag.TAG_COMPOUND);
        require(rows.size()<=17,INVALID);
        var plan=new ArrayList<Trip>();
        for (int i=0;i<rows.size();i++) plan.add(Trip.read(rows.getCompound(i)));
        var s=new IrrigationSupply(plan);
        require(s.save().equals(tag),INVALID);
        return s;
    }

    private record Bin(BlockPos pos,UUID seal) {}
    private static boolean plain(ItemStack stack,boolean valve) {
        return !stack.isEmpty() && stack.is(valve?Frontier.VALVE_ITEM.get():Frontier.PIPE_ITEM.get())
                && stack.getCount()<=stack.getMaxStackSize() && stack.getComponentsPatch().isEmpty();
    }
    static IrrigationSupply quote(Context c,Call builder,ChestBlockEntity destination,int pipesNeeded,int valvesNeeded) {
        if (pipesNeeded==0 && valvesNeeded==0) return EMPTY;
        require(pipesNeeded>=0 && pipesNeeded<=16 && valvesNeeded>=0 && valvesNeeded<=1,INVALID);
        var level=c.level();
        var dest=destination.getBlockPos();
        var ledger=CourierJob.book(level);
        require(!ledger.occupied(dest),"В сундук строителя уже везут груз");
        var bins=new ArrayList<Bin>();
        for (var cert:Territory.get(level).stores(c.town().id(),c.actor().getUUID())) {
            for (int i=0;i<2;i++) {
                var bin=cert.bin(i);
                if (!WarehouseSupply.enabled(bin)) continue;
                var pos=cert.bins().get(i);
                if (pos.getY()==dest.getY() && level.hasChunkAt(pos) && !ledger.occupied(pos)) bins.add(new Bin(pos,bin.seal()));
            }
        }
        bins.sort(Comparator.comparingInt((Bin b)->b.pos.distManhattan(dest)).thenComparing(Bin::pos));
        var workers=c.town().residents().stream().filter(r->!CourierJob.pending(level,r.npc())
                && !MunicipalLunch.pending(level,r.npc()) && c.town().vacancy(r.vacancy())!=null
                && "warehouse_keeper".equals(c.town().vacancy(r.vacancy()).role()))
                .sorted(Comparator.comparing(SettlementRoster.Resident::npc)).toList();
        var space=new SimpleContainer(destination.getContainerSize());
        for (int i=2;i<space.getContainerSize();i++) space.setItem(i,destination.getItem(i).copy());
        var result=new ArrayList<Trip>();
        for (boolean valve:new boolean[]{false,true}) {
            int need=valve?valvesNeeded:pipesNeeded;
            for (var bin:bins) {
                if (need==0) break;
                ChestBlockEntity box;
                try {box=WarehouseSupply.connected(c.actor(),c.town().id(),bin.pos);}
                catch (IllegalArgumentException|IllegalStateException unavailable) {continue;}
                for (int i=0;i<Math.min(18,box.getContainerSize()) && need>0;i++) {
                    var stack=box.getItem(i);
                    if (!plain(stack,valve)) continue;
                    int count=Math.min(stack.getCount(),need);
                    for (var worker:workers) {
                        var trip=new Trip(worker.npc(),worker.vacancy(),bin.pos,bin.seal,i,valve,count,stack.getCount());
                        var access=CourierAccess.supply(level,c.actor(),c.core().getBlockPos(),trip.keeper,trip.from,dest,
                                trip.manifest(LandBook.NONE,builder));
                        if (access==null || access.source()!=box || access.receiver()!=destination) continue;
                        var load=stack.copyWithCount(count);
                        int to=CourierOrder.supplySpace(space,load,level.registryAccess());
                        require(to>=2,"Освободите место для доставки в сундуке строителя с третьей ячейки");
                        space.setItem(to,load.copyWithCount(space.getItem(to).getCount()+count));
                        result.add(trip);
                        need-=count;
                        break;
                    }
                }
            }
            require(need==0,"Не хватает "+(valve?"вентилей":"труб")+" · "+need+
                    ". Проверьте ячейки с третьей в сундуке строителя, подключённый склад на той же высоте и смену кладовщика");
        }
        return new IrrigationSupply(result);
    }

    UUID order(UUID build,int index) {
        require(index>=0 && index<trips.size() && !LandBook.NONE.equals(build),INVALID);
        return UUID.nameUUIDFromBytes(("frontier/irrigation/"+build+"/"+index).getBytes(StandardCharsets.UTF_8));
    }
    void dispatch(Context c,Call call,ChestBlockEntity chest,int index) {
        UUID id=order(call.id(),index);
        var t=trips.get(index);
        var manifest=t.manifest(call.id(),call);
        var core=c.core().getBlockPos();
        var dest=chest.getBlockPos();
        var a=CourierAccess.supply(c.level(),c.actor(),core,t.keeper,t.from,dest,manifest);
        require(a!=null && a.receiver()==chest && t.job.equals(a.binding().job()) && t.slot<a.source().getContainerSize(),CHANGED);
        var stock=a.source().getItem(t.slot);
        require(plain(stock,t.valve) && stock.getCount()==t.stock,CHANGED);
        CourierJob.assignSupply(c.actor(),core,id,t.keeper,t.from,dest,t.count,manifest);
    }
    CourierJob.View status(Context c,Call call,int index) {
        var id=order(call.id(),index);
        var t=trips.get(index);
        var o=CourierJob.book(c.level()).owned(c.actor().getUUID(),id);
        require(t.manifest(call.id(),call).equals(o.supply) && t.job.equals(o.b.job()) && t.keeper.equals(o.b.worker())
                && t.from.equals(o.b.source()) && o.count==t.count && o.b.town().equals(c.town().id()),INVALID);
        if (o.phase()==CourierJob.Phase.DONE) {
            var pos=o.b.receiver();
            require(c.level().hasChunkAt(pos) && c.level().getBlockEntity(pos) instanceof ChestBlockEntity chest
                    && new CourierOrder.Port(chest).matches(id,"Delivered"),"Проверьте накладную в сундуке строителя");
        }
        return o.view(c.actor().getUUID());
    }
}
