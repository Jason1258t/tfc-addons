package frontier;

import frontier.CheeseJob.Staff;
import frontier.SettlementService.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static frontier.CheeseDemand.Next.*;
import static frontier.Territory.require;

/** One actual tool and at most one portion on the normal route. The room continues ageing while idle. */
final class CheeseService {
    enum Phase { IDLE, CUT, RETURN, SEND, RECALL, HELD }
    static final int KNIFE=7, RESERVE=8, PERSONAL=12;
    static final String CHANGE="Сверьте заказ и запас сыра";
    private static final String MARK="FrontierCheeseService";
    final CellarJob book;
    final Staff staff;
    CheeseDemand demand=CheeseDemand.EMPTY;
    DiningRoom.Counter counter;
    Phase phase=Phase.IDLE;
    long revision;
    UUID completed;
    private UUID visit,lastVisit;
    private ItemStack knife=ItemStack.EMPTY, portion=ItemStack.EMPTY;
    private final List<ItemStack> disputed=new ArrayList<>();
    private String reason;

    CheeseService(CellarJob book,Staff staff) {
        this.book=book;
        this.staff=staff;
        require(!staff.worker().equals(LandBook.NONE) && !staff.owner().equals(LandBook.NONE)
                && !staff.town().equals(LandBook.NONE) && !staff.vacancy().equals(LandBook.NONE)
                && staff.work().closerThan(staff.core(),64) && !staff.work().equals(staff.core()),CHANGE);
    }
    boolean busy() {return phase!=Phase.IDLE;}
    CellarJob.Delivery wheel() {
        var d=book.jobs.get(staff.worker());
        return d!=null && d.phase==CellarJob.Phase.RIPEN && d.plan.staff().equals(staff)?d:null;
    }
    int remaining() {var d=wheel();return d==null?0:d.remaining;}
    static CheeseService routine(ServerLevel l,UUID worker) {
        var b=CellarJob.get(l);
        if (!b.quarantined()) CellarReview.tick(l,b.jobs.get(worker));
        var s=b.services.get(worker);
        return b.quarantined() || s==null || !s.busy() && s.demand.equals(CheeseDemand.EMPTY)?null:s;
    }
    static int free(ChestBlockEntity chest,int start) {
        for (int i=start;i<start+4;i++) if (chest.getItem(i).isEmpty()) return i;
        return -1;
    }
    record Stock(int count,int first) {}
    static Stock stock(ServerLevel l,ChestBlockEntity chest) {
        int count=0,first=-1;
        long oldest=Long.MAX_VALUE;
        for (int i=RESERVE;i<PERSONAL;i++) {
            var stack=chest.getItem(i);
            if (stack.isEmpty() || stack.getCount()>stack.getMaxStackSize()) continue;
            var one=stack.copyWithCount(1);
            if (!CheeseSlice.portion(l,one)) continue;
            count+=stack.getCount();
            long date=CourierFood.date(KitchenReadiness.detached(l,one).save(l.registryAccess()));
            if (date<oldest) {oldest=date;first=i;}
        }
        return new Stock(Math.min(4,count),first);
    }
    String status(ServerLevel l,Stock stock) {
        if (phase==Phase.HELD) return "Операция остановлена. Сверьте нож, выдачу и остаток головки";
        if (reason!=null) return reason;
        if (phase!=Phase.IDLE) return switch (phase) {
            case CUT -> "Сыровар несёт нож в погреб";
            case RETURN -> "Сыровар возвращается к рабочему сундуку";
            case SEND -> "Порция в пути на кухню";
            default -> "Сыровар возвращает порцию в запас";
        };
        if (demand.kitchen()==0 && demand.personal()==0 && demand.goal()<=stock.count())
            return "Запас достаточен. Без заказа сыр остаётся в погребе";
        if (stock.count()==0 || demand.kitchen()+demand.personal()==0) {
            var d=wheel();
            if (d==null) return "Поручите перенос следующей головки в погреб";
            if (!CheeseSlice.ready(l,d.plan.floor(),d.id,d.remaining)) return "Проверьте выдержку и остаток головки в погребе";
        }
        return demand.kitchen()>0?"Первой получит сыр кухня":demand.personal()>0?"Ожидается личная выдача":"Пополнение запаса в рабочее время";
    }

    private record Access(Context c,Entity npc,ChestBlockEntity chest) {}
    private Access access(ServerLevel l) {
        var owner=l.players().stream().filter(p->staff.owner().equals(p.getUUID())).findFirst().orElse(null);
        require(owner!=null,"Для выдачи владелец должен быть рядом с поселением");
        var c=LandFoundation.context(owner,staff.core());
        var npc=CheeseJob.employee(c,staff);
        var chest=DairyAccess.station(c,staff.work());
        require(!MilkRun.busy(l,staff.worker()) && !MilkRun.occupied(l,staff.work())
                && !CheeseJob.get(l).quarantined() && CheeseJob.active(l,staff.worker())==null
                && CellarJob.active(l,staff.worker())==null && DairyAccess.permissions(l,owner,npc,null,staff.work()),
                "Завершите предыдущее поручение и проверьте доступ к сундуку");
        verify(chest);
        return new Access(c,npc,chest);
    }
    private CompoundTag receipt() {
        var t=new CompoundTag();
        t.putUUID("Worker",staff.worker());
        t.putLong("Revision",revision);
        if (visit!=null || lastVisit!=null) t.putUUID("Visit",visit!=null?visit:lastVisit);
        t.putString("Phase",phase.name());
        return t;
    }
    void verify(ChestBlockEntity chest) {
        var tag=chest.getPersistentData();
        if (revision==0 && !tag.contains(MARK)) return;
        var prior=tag.getCompound(MARK);
        if (revision==0 && prior.hasUUID("Worker") && "IDLE".equals(prior.getString("Phase"))
                && !prior.getUUID("Worker").equals(staff.worker()) && !book.services.containsKey(prior.getUUID("Worker"))) return;
        require(revision>0 && receipt().equals(prior),"Сверьте квитанцию на рабочем сундуке");
    }
    private void move(ChestBlockEntity chest,Phase next) {
        if (next==Phase.IDLE && visit!=null) {lastVisit=visit;visit=null;}
        phase=next;
        revision++;
        reason=null;
        book.setDirty();
        chest.getPersistentData().put(MARK,receipt());
        chest.setChanged();
    }
    void change(CheeseDemand after,DiningRoom.Counter point,ChestBlockEntity chest) {
        require(phase!=Phase.HELD && (after.kitchen()>0)==(point!=null),CHANGE);
        verify(chest);
        demand=after;
        counter=point;
        move(chest,phase==Phase.SEND && point==null?Phase.RECALL:phase);
    }
    void observed(ChestBlockEntity chest,CellarJob.Delivery d,CheeseCellar.Stage stage) {
        require(!busy() && wheel()==d && d.stamped(chest),CHANGE);
        verify(chest);
        require(book.services.getOrDefault(staff.worker(),this)==this,CHANGE);
        if (stage==null) {
            completed=d.plan.wheel();
            book.jobs.remove(staff.worker());
        } else {
            require(CellarReview.reduced(stage,d.remaining),CHANGE);
            d.remaining=stage.count();
        }
        book.services.put(staff.worker(),this);
        move(chest,Phase.IDLE);
    }
    private boolean waitFor(String message) {reason=message;return false;}
    private boolean available(Access a) {
        if (counter!=null) return CheeseCounter.room(a.c,counter,a.npc)
                || waitFor("Освободите и откройте прилавок кухни или отзовите остаток заказа");
        boolean personal=demand.personal()>0;
        return free(a.chest,personal?PERSONAL:RESERVE)>=0
                || waitFor(personal?"Освободите место для выдачи в ячейках 13–16":"Освободите место в запасе, ячейки 9–12");
    }
    private boolean mature(Access a) {
        var d=wheel();
        if (d==null) return waitFor("Для среза нужна головка в погребе");
        var l=a.c.level();
        var pos=d.plan.floor().above();
        if (!d.stamped(a.chest)
                || !CellarJob.freeSite(a.c,pos) || !CellarJob.freeSite(a.c,pos.below())
                || !DairyAccess.permissions(l,a.c.actor(),a.npc,null,pos,pos.below()))
            return waitFor("Сверьте метку головки и доступ к погребу");
        if (!CheeseSlice.ready(l,d.plan.floor(),d.id,d.remaining)) {
            return waitFor("Проверьте выдержку и остаток головки в погребе");
        }
        return true;
    }
    private CheeseDemand.Next next(Access a,Stock st) {
        reason=null;
        var step=demand.next(st.count,remaining(),true,false);
        if (step==WAIT || !available(a)) return WAIT;
        if (step==KITCHEN_STOCK || step==PERSONAL_STOCK) return step;
        if (!mature(a)) return WAIT;
        if (!CheeseSlice.knife(phase==Phase.CUT?knife:a.chest.getItem(KNIFE))) {
            waitFor("Положите один исправный нож в восьмую ячейку");
            return WAIT;
        }
        return step;
    }

    BlockPos target(ServerLevel l) {
        if (phase==Phase.HELD) return null;
        try {
            var a=access(l);
            if (phase==Phase.IDLE && next(a,stock(l,a.chest))==WAIT) return null;
            if (phase==Phase.CUT) {
                var step=next(a,stock(l,a.chest));
                if (step==WAIT || step==KITCHEN_STOCK || step==PERSONAL_STOCK)
                    move(a.chest,Phase.RETURN);
                else return wheel().plan.floor().above();
            }
            if (phase==Phase.SEND) {
                if (!CheeseSlice.portion(l,portion)) move(a.chest,Phase.RECALL);
                else if (available(a)) return counter.store();
                else return null;
            }
            return staff.work();
        } catch (IllegalArgumentException | IllegalStateException issue) {
            reason=String.valueOf(issue.getMessage());
            return null;
        }
    }

    private void guard() {
        if (visit==null) visit=UUID.randomUUID();
        phase=Phase.HELD;
        book.setDirty();
    }
    private boolean put(ChestBlockEntity chest,int slot,ItemStack item) {
        if (slot<0 || !chest.getItem(slot).isEmpty() || item.isEmpty()) return false;
        var moved=item.copy();
        var before=item.copy();
        try {chest.setItem(slot,moved);}
        finally {if (chest.getItem(slot)==moved) item.shrink(1);}
        return item.isEmpty() && ItemStack.matches(chest.getItem(slot),before);
    }
    private boolean deliver(Access a,boolean recalled) {
        var l=a.c.level();
        var chest=a.chest;
        if (portion.isEmpty()) {move(chest,Phase.IDLE);return true;}
        boolean fresh=CheeseSlice.portion(l,portion);
        if (fresh && !recalled && counter!=null && CheeseCounter.room(a.c,counter,a.npc)) {
            move(chest,Phase.SEND);
            return true;
        }
        boolean personal=!recalled && fresh && counter==null && demand.personal()>0;
        int slot=free(chest,personal?PERSONAL:RESERVE);
        if (slot<0) {
            move(chest,recalled?Phase.RECALL:Phase.RETURN);
            return waitFor(personal?"Освободите ячейку для владельца 13–16":"Освободите ячейку для возврата 9–12");
        }
        if (!put(chest,slot,portion)) return false;
        portion=ItemStack.EMPTY;
        if (personal) demand=demand.served(false);
        move(chest,Phase.IDLE);
        return true;
    }

    boolean arrive(ServerLevel l,BlockPos focus) {
        if (!focus.equals(target(l))) return false;
        var a=access(l);
        var chest=a.chest;
        if (a.npc.distanceToSqr(Vec3.atCenterOf(focus))>9) return false;
        if (phase!=Phase.CUT) {
            var hit=l.clip(new ClipContext(a.npc.getEyePosition(),Vec3.atCenterOf(focus),
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,a.npc));
            if (hit.getType()!=HitResult.Type.MISS && !hit.getBlockPos().equals(focus)) return false;
        }
        switch (phase) {
            case IDLE -> {
                var st=stock(l,chest);
                var step=next(a,st);
                if (step==WAIT) return false;
                guard();
                if (step==KITCHEN_STOCK || step==PERSONAL_STOCK) {
                    portion=chest.removeItem(st.first,1);
                    if (!CheeseSlice.portion(l,portion)) return false;
                    return deliver(a,false);
                }
                knife=chest.removeItemNoUpdate(KNIFE);
                if (!CheeseSlice.knife(knife) || !chest.getItem(KNIFE).isEmpty()) return false;
                move(chest,Phase.CUT);
            }
            case CUT -> {
                var d=wheel();
                if (d==null || !mature(a)) return false;
                guard();
                try {portion=CheeseSlice.cut(l,d.plan.floor(),staff.worker(),d.id,d.remaining,knife);}
                catch (CheeseSlice.Dispute e) {disputed.addAll(e.held());return false;}
                if (portion.isEmpty()) {
                    move(chest,Phase.CUT);
                    return waitFor("Откройте сыровару доступ к головке");
                }
                if (--d.remaining==0) {
                    completed=d.plan.wheel();
                    book.jobs.remove(staff.worker());
                }
                move(chest,Phase.RETURN);
            }
            case RETURN, RECALL -> {
                boolean recalled=phase==Phase.RECALL;
                if (!knife.isEmpty() && !chest.getItem(KNIFE).isEmpty())
                    return waitFor("Освободите восьмую ячейку для возврата ножа");
                guard();
                if (!knife.isEmpty()) {
                    if (!put(chest,KNIFE,knife)) return false;
                    knife=ItemStack.EMPTY;
                }
                return deliver(a,recalled);
            }
            case SEND -> {
                if (!CheeseSlice.portion(l,portion) || !available(a)) return false;
                guard();
                if (!CheeseCounter.give(a.c,counter,a.npc,portion,visit)) {
                    move(chest,Phase.SEND);
                    return waitFor("Проверьте прилавок и проход к кухне");
                }
                if (!portion.isEmpty()) return false;
                portion=ItemStack.EMPTY;
                demand=demand.served(true);
                if (demand.kitchen()==0) counter=null;
                move(chest,Phase.IDLE);
            }
            default -> {return false;}
        }
        return true;
    }

    CompoundTag save(HolderLookup.Provider lookup) {
        var t=new CompoundTag();
        t.putUUID("Town",staff.town());
        t.putUUID("Owner",staff.owner());
        t.putUUID("Worker",staff.worker());
        t.putUUID("Vacancy",staff.vacancy());
        t.putLong("Core",staff.core().asLong());
        t.putLong("Work",staff.work().asLong());
        t.putString("Phase",phase.name());
        t.putLong("Revision",revision);
        t.putInt("Kitchen",demand.kitchen());
        t.putInt("Personal",demand.personal());
        t.putInt("Goal",demand.goal());
        if (completed!=null) t.putUUID("Completed",completed);
        if (counter!=null) t.put("Counter",counter.write());
        if (visit!=null) t.putUUID("Visit",visit);
        if (lastVisit!=null) t.putUUID("LastVisit",lastVisit);
        if (!knife.isEmpty()) t.put("Knife",knife.save(lookup));
        if (!portion.isEmpty()) t.put("Portion",portion.save(lookup));
        if (!disputed.isEmpty()) {
            var list=new ListTag();
            for (var item:disputed) list.add(item.save(lookup));
            t.put("Held",list);
        }
        return t;
    }

    private static ItemStack parse(HolderLookup.Provider lookup,CompoundTag t,String key) {
        if (!t.contains(key)) return ItemStack.EMPTY;
        var item=ItemStack.parse(lookup,t.get(key)).orElseThrow();
        require(CourierFood.validImage(t.get(key),item,lookup),CHANGE);
        return item;
    }
    static CheeseService read(CellarJob b,CompoundTag t,HolderLookup.Provider lookup) {
        var s=new Staff(t.getUUID("Town"),t.getUUID("Owner"),BlockPos.of(SettlementData.number(t,"Core")),
                t.getUUID("Worker"),t.getUUID("Vacancy"),BlockPos.of(SettlementData.number(t,"Work")));
        var d=new CheeseService(b,s);
        d.phase=Phase.valueOf(t.getString("Phase"));
        d.revision=SettlementData.number(t,"Revision");
        d.demand=new CheeseDemand(t.getInt("Kitchen"),t.getInt("Personal"),t.getInt("Goal"));
        if (t.contains("Completed")) d.completed=t.getUUID("Completed");
        if (t.contains("Counter")) {
            d.counter=DiningRoom.Counter.read(t.getCompound("Counter"));
            require(d.counter.owner().equals(s.owner()) && d.counter.town().equals(s.town())
                    && !d.counter.store().equals(s.work()) && !d.counter.seal().equals(LandBook.NONE),CHANGE);
        }
        if (t.contains("Visit")) d.visit=t.getUUID("Visit");
        if (t.contains("LastVisit")) {
            d.lastVisit=t.getUUID("LastVisit");
            require(!LandBook.NONE.equals(d.lastVisit) && !d.lastVisit.equals(d.visit),CHANGE);
        }
        require(d.revision>0 && (d.counter!=null)==(d.demand.kitchen()>0)
                && d.busy()==(d.visit!=null) && !LandBook.NONE.equals(d.visit) && !LandBook.NONE.equals(d.completed),CHANGE);
        d.knife=parse(lookup,t,"Knife");
        d.portion=parse(lookup,t,"Portion");
        if (t.contains("Held")) for (var tag:SettlementData.rows(t,"Held",41))
            d.disputed.add(ItemStack.parse(lookup,tag).orElseThrow());
        var wheel=b.jobs.get(s.worker());
        require(wheel==null || wheel.plan.staff().equals(s) && !wheel.plan.wheel().equals(d.completed)
                && (!d.busy() || wheel.phase==CellarJob.Phase.RIPEN),CHANGE);
        if (d.phase!=Phase.HELD) {
            require(d.disputed.isEmpty() && (d.knife.isEmpty() || CheeseSlice.knife(d.knife)),CHANGE);
            if (!d.portion.isEmpty()) {
                var image=t.getCompound("Portion");
                var date=CourierFood.date(image);
                var traits=image.getCompound("components").getCompound("tfc:food").getList("traits",8);
                require(d.portion.getCount()==1 && BuiltInRegistries.ITEM.getKey(d.portion.getItem()).toString().equals("firmalife:food/gouda")
                        && (CheeseSlice.quality(image,null,Long.MAX_VALUE) || date==CourierFood.ROTTEN && traits.size()==1
                        && List.of("firmalife:aged","firmalife:vintage").contains(traits.getString(0))),CHANGE);
            }
            require(switch (d.phase) {
                case IDLE -> d.knife.isEmpty() && d.portion.isEmpty();
                case CUT -> !d.knife.isEmpty() && d.portion.isEmpty() && d.wheel()!=null;
                case RETURN -> !d.knife.isEmpty() || !d.portion.isEmpty();
                case SEND,RECALL -> d.knife.isEmpty() && !d.portion.isEmpty() && (d.phase!=Phase.SEND || d.counter!=null);
                default -> false;
            },CHANGE);
        }
        var copy=t.copy();
        if (!d.portion.isEmpty()) copy.put("Portion",d.portion.save(lookup));
        require(copy.equals(d.save(lookup)),CHANGE);
        return d;
    }
}
