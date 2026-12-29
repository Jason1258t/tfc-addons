package frontier;

import frontier.DairyAccess.Binding;
import frontier.SettlementService.Context;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import static frontier.Territory.require;

/** The owner delegates a place, never a permanent right to a particular animal. */
final class DairyPens extends SettlementData {
    static final int LIMIT=1024, BATCH=4*DairyTfc.PORTION;
    record Pen(UUID id,UUID town,UUID owner,BlockPos core,UUID vacancy,UUID worker,BlockPos work,
               BlockPos receiver,BlockPos first,BlockPos last) {
        Pen {
            require(LandBook.penBounds(first,last),
                    "Отметьте загон на одной высоте у ног животных, до 16 × 16 блоков");
            require(!work.equals(receiver) && first.closerThan(core,64) && last.closerThan(core,64)
                    && work.closerThan(core,64) && receiver.closerThan(core,64)
                    && !List.of(id,town,owner,vacancy,worker).contains(LandBook.NONE),"Проверьте границы и рабочие точки");
        }
        BlockPos min() {return BlockPos.min(first,last);}
        BlockPos max() {return BlockPos.max(first,last);}
        boolean contains(BlockPos p) {
            var a=min();var b=max();
            return p.getY()==a.getY() && p.getX()>=a.getX() && p.getX()<=b.getX()
                    && p.getZ()>=a.getZ() && p.getZ()<=b.getZ();
        }
        boolean overlaps(Pen other) {
            var a=min();var b=max();var c=other.min();var d=other.max();
            return a.getX()<=d.getX() && b.getX()>=c.getX() && a.getZ()<=d.getZ() && b.getZ()>=c.getZ();
        }
        boolean belongs(Context c) {
            return town.equals(c.town().id()) && core.asLong()==c.town().core()
                    && owner.equals(c.town().owner()) && owner.equals(c.actor().getUUID());
        }
        Binding binding(UUID animal) {return new Binding(id,town,owner,core,vacancy,worker,work,animal,receiver);}
        boolean permits(Context c,Entity cow) {
            return belongs(c) && cow!=null && contains(cow.blockPosition()) && DairyAccess.visible(c,cow)
                    && !cow.isPassenger() && !cow.isVehicle()
                    && !(cow instanceof net.minecraft.world.entity.Mob mob && mob.isLeashed());
        }
        List<Entity> herd(Context c) {
            if (!belongs(c)) return List.of();
            var l=c.level();
            // The entity section query does not request chunks. Test feet even for large hitboxes.
            var result=new ArrayList<>(l.getEntities((Entity)null,AABB.encapsulatingFullBlocks(min(),max()),
                    e->DairyTfc.cow(e) && permits(c,e)));
            result.sort(Comparator.comparingInt(DairyTfc::uses).thenComparing(Entity::getUUID));
            return result;
        }
        void checkArea(Context c) {
            require(belongs(c),"Загон другого поселения");
            var seen=new java.util.HashSet<Long>();
            for (var p:BlockPos.betweenClosed(min(),max())) {
                require(DairyAccess.site(c,p),"Уберите из контура недоступную землю · "+p.toShortString());
                if (seen.add(net.minecraft.world.level.ChunkPos.asLong(p)))
                    require(DairyAccess.permissions(c.level(),c.actor(),null,null,p),"Нет доступа к участку загона");
            }
        }
        CompoundTag describe() {
            var t=new CompoundTag();
            t.putUUID("Pen",id);t.putUUID("Worker",worker);
            t.putLong("Work",work.asLong());t.putLong("Receiver",receiver.asLong());
            t.putLong("First",first.asLong());t.putLong("Last",last.asLong());
            return t;
        }
    }

    private final Map<UUID,Pen> pens=new LinkedHashMap<>();
    private final Map<UUID,Long> next=new java.util.HashMap<>();
    static DairyPens get(ServerLevel level) {
        return get(level,"frontier_dairy_pens",DairyPens::new,(tag,lookup)->load(tag));
    }
    List<Pen> owned(Context c) {
        mutable();
        return pens.values().stream().filter(p->p.belongs(c)).toList();
    }
    Pen find(UUID worker) {return quarantined()?null:pens.get(worker);}
    void available(Pen p) {
        mutable();
        require(pens.size()<LIMIT,"Слишком много загонов");
        require(!pens.containsKey(p.worker),"Сначала остановите прежнее поручение животновода");
        for (var old:pens.values()) {
            require(!p.id.equals(old.id) && !p.overlaps(old),"Границы загонов пересекаются");
            require(!p.work.equals(old.work) && !p.receiver.equals(old.receiver),"Сундук или бочка уже закреплены за загоном");
        }
    }
    void add(Pen p) {available(p);pens.put(p.worker,p);setDirty();}
    void remove(Pen p) {
        mutable();
        require(pens.remove(p.worker,p),"Загон уже изменён");
        next.remove(p.worker);
        setDirty();
    }
    // Called by the regular resident work rotation. Never request a chunk or simulate an off-line visit.
    static void dispatch(ServerLevel level,UUID worker) {
        var data=get(level);
        var p=data.find(worker);
        if (p==null || data.next.getOrDefault(worker,0L)>level.getGameTime()) return;
        var job=DairyJob.get(level);
        if (job.quarantined() || job.phase()!=DairyJob.Phase.FREE && job.phase()!=DairyJob.Phase.DONE) return;
        data.next.put(worker,level.getGameTime()+100);
        var owner=level.players().stream().filter(e->p.owner.equals(e.getUUID())).findFirst().orElse(null);
        if (owner==null || !DairyAccess.permitted(level,p.binding(LandBook.NONE))) return;
        try {
            var c=SettlementService.context(owner,p.core,true);
            if (!p.belongs(c) || !DairyAccess.receiver(c,p.receiver) || CheeseJob.occupied(level,p.receiver)
                    || !DairyTfc.bucket(DairyAccess.station(c,p.work).getItem(0),false)) return;
            var barrel=level.getBlockEntity(p.receiver);
            if (!batch(barrel)) return;
            var herd=p.herd(c);
            // After a blocked approach, try a different eligible animal on the next visit.
            var last=job.binding();
            if (last!=null && last.worker().equals(worker) && herd.size()>1) {
                for (int i=0;i<herd.size();i++) if (herd.get(i).getUUID().equals(last.animal())) {
                    java.util.Collections.rotate(herd,-i-1);
                    break;
                }
            }
            for (var cow:herd) {
                if (!DairyTfc.condition(cow).isEmpty() || DairyAccess.check(level,p.binding(cow.getUUID()),owner)==null
                        || ResidentRoutines.adjacent(level,cow.blockPosition())==null) continue;
                job.assignFromBook(c,worker,cow.getUUID(),p.receiver);
                return;
            }
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            // Access, stock and employment are reconsidered on the next visit.
        }
    }
    static boolean batch(net.minecraft.world.level.block.entity.BlockEntity barrel) {
        if (!DairyTfc.accepts(barrel)) return false;
        int n=DairyTfc.tank(barrel).getFluidInTank(0).getAmount();
        return n%DairyTfc.PORTION==0 && n<BATCH;
    }
    @Override CompoundTag encode(CompoundTag root) {
        var list=new ListTag();
        for (var p:pens.values()) {
            var t=p.describe();
            t.putUUID("Town",p.town);t.putUUID("Owner",p.owner);
            t.putLong("Core",p.core.asLong());t.putUUID("Vacancy",p.vacancy);
            list.add(t);
        }
        root.put("Pens",list);
        return root;
    }
    static DairyPens load(CompoundTag root) {
        var data=new DairyPens();
        try {
            header(root);
            for (var row:rows(root,"Pens",LIMIT)) {
                var t=(CompoundTag)row;
                data.add(new Pen(t.getUUID("Pen"),t.getUUID("Town"),t.getUUID("Owner"),BlockPos.of(number(t,"Core")),
                        t.getUUID("Vacancy"),t.getUUID("Worker"),BlockPos.of(number(t,"Work")),
                        BlockPos.of(number(t,"Receiver")),BlockPos.of(number(t,"First")),BlockPos.of(number(t,"Last"))));
            }
            data.setDirty(false);
        } catch (RuntimeException invalid) {data.quarantine(root,invalid);}
        return data;
    }
}
