package frontier;

import frontier.DairyAccess.Binding;
import frontier.DairyTfc.Milk;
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
               BlockPos receiver,BlockPos first,BlockPos last,Milk milk,DairyDestination destination) {
        Pen(UUID id,UUID town,UUID owner,BlockPos core,UUID vacancy,UUID worker,BlockPos work,
            BlockPos receiver,BlockPos first,BlockPos last,Milk milk) {
            this(id,town,owner,core,vacancy,worker,work,receiver,first,last,milk,DairyDestination.BARREL);
        }
        Pen {
            destination.verify(receiver);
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
            return belongs(c) && Milk.of(cow)==milk && contains(cow.blockPosition()) && DairyAccess.visible(c,cow)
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
            destination.write(t);
            t.putInt("Species",milk.ordinal());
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
    Pen find(UUID worker,Milk milk) {
        if (quarantined()) return null;
        for (var p:pens.values()) if (p.worker.equals(worker) && p.milk==milk) return p;
        return null;
    }
    boolean assigned(UUID worker) {return pens.values().stream().anyMatch(p->p.worker.equals(worker));}
    Pen receiver(BlockPos pos) {
        if (quarantined()) return null;
        for (var p:pens.values()) if (p.receiver.equals(pos)) return p;
        return null;
    }
    void available(Pen p) {
        mutable();
        require(pens.size()<LIMIT,"Слишком много загонов");
        require(!pens.containsKey(p.id) && receiver(p.receiver)==null,"Бочка уже закреплена за загоном");
        for (var old:pens.values()) {
            require(p.destination.tap().equals(LandBook.NONE) || !p.destination.tap().equals(old.destination.tap()),
                    "Этот кран уже закреплён за загоном");
            if (p.worker.equals(old.worker)) {
                require(p.milk!=old.milk,"Для этого вида молока уже есть бочка");
                require(p.town.equals(old.town) && p.owner.equals(old.owner) && p.core.equals(old.core)
                        && p.work.equals(old.work) && p.vacancy.equals(old.vacancy)
                        && p.min().equals(old.min()) && p.max().equals(old.max()),
                        "Для другой бочки выберите тот же загон животновода");
            } else {
                require(!p.town.equals(old.town) || !p.vacancy.equals(old.vacancy),"Вакансия уже закреплена за другим животноводом");
                require(!p.overlaps(old),"Границы загонов пересекаются");
                require(!p.work.equals(old.work),"Сундук уже закреплён за загоном");
            }
        }
    }
    void add(Pen p) {available(p);pens.put(p.id,p);setDirty();}
    void remove(Pen p) {
        mutable();
        require(pens.remove(p.id,p),"Загон уже изменён");
        next.remove(p.worker);
        setDirty();
    }
    // Called by the regular resident work rotation. Never request a chunk or simulate an off-line visit.
    static void dispatch(ServerLevel level,UUID worker) {
        var data=get(level);
        if (data.quarantined() || !data.assigned(worker) || data.next.getOrDefault(worker,0L)>level.getGameTime()) return;
        var job=DairyJob.get(level);
        if (job.quarantined() || job.phase()!=DairyJob.Phase.FREE && job.phase()!=DairyJob.Phase.DONE) return;
        data.next.put(worker,level.getGameTime()+100);
        // A missing receiver for one milk must not stall visits for the other species.
        int offset=job.binding()!=null && worker.equals(job.worker())?job.milk().ordinal()+1:0;
        for (int i=0;i<Milk.values().length;i++) {
            var p=data.find(worker,Milk.choose((offset+i)%Milk.values().length));
            if (p==null) continue;
            try {dispatch(level,p,job);}
            catch (IllegalArgumentException | IllegalStateException unavailable) {
                // Reevaluate this receiver on the next visit.
            }
            if (job.phase()!=DairyJob.Phase.FREE && job.phase()!=DairyJob.Phase.DONE) return;
        }
    }

    private static void dispatch(ServerLevel level,Pen p,DairyJob job) {
        var worker=p.worker;
        var owner=level.players().stream().filter(e->p.owner.equals(e.getUUID())).findFirst().orElse(null);
        if (owner==null || !DairyAccess.permitted(level,p.binding(LandBook.NONE))) return;
        var c=SettlementService.context(owner,p.core,true);
        if (!p.belongs(c) || !p.destination.equals(DairyDestination.at(c,p.receiver)) || CheeseJob.occupied(level,p.receiver)
                || !DairyTfc.bucket(DairyAccess.station(c,p.work).getItem(0),false,p.milk)) return;
        var barrel=level.getBlockEntity(p.receiver);
        if (!batch(barrel,p.milk)) return;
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
    }
    static boolean batch(net.minecraft.world.level.block.entity.BlockEntity barrel,Milk milk) {
        if (!DairyTfc.accepts(barrel,milk)) return false;
        int n=DairyTfc.tank(barrel).getFluidInTank(0).getAmount();
        return n%DairyTfc.PORTION==0 && n<DairyDestination.limit(barrel);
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
                        BlockPos.of(number(t,"Receiver")),BlockPos.of(number(t,"First")),BlockPos.of(number(t,"Last")),Milk.load(t),DairyDestination.load(t)));
            }
            data.setDirty(false);
        } catch (RuntimeException invalid) {data.quarantine(root,invalid);}
        return data;
    }
}
