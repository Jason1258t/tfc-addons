package frontier;

import frontier.CheeseJob.Staff;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** One signed placement of a delivered wheel. The block ages independently of the maker's schedule. */
final class CellarJob extends SettlementData {
    enum Phase { PICKUP, PLACE, RIPEN, HELD }
    private static final String MARK="FrontierCellarOrder", STEP="FrontierCellarStep";
    private static final String CHANGE="Условия изменились. Проверьте погреб заново";
    static final int LIMIT=SettlementRoster.MAX_TOWNS*SettlementRoster.MAX_VACANCIES;
    final Map<UUID,Delivery> jobs=new LinkedHashMap<>();
    final Map<UUID,CheeseService> services=new LinkedHashMap<>();
    private final HolderLookup.Provider lookup;
    private CellarJob(HolderLookup.Provider lookup) {this.lookup=lookup;}
    static CellarJob get(ServerLevel l) {
        return get(l,"frontier_cellar",()->new CellarJob(l.registryAccess()),CellarJob::load);
    }
    static Delivery active(ServerLevel l,UUID worker) {
        var b=get(l);
        var d=b.jobs.get(worker);
        return b.quarantined() || d==null || d.phase==Phase.RIPEN?null:d;
    }
    static boolean busy(ServerLevel l,UUID worker) {
        var service=get(l).services.get(worker);
        return get(l).quarantined() || active(l,worker)!=null || service!=null && service.busy();
    }

    void checkStation(Staff s) {
        for (var entry:services.values()) require(entry.staff.equals(s)
                || !entry.staff.work().equals(s.work()) && !entry.staff.worker().equals(s.worker()),CHANGE);
        for (var d:jobs.values()) require(d.plan.staff().equals(s) || !Plan.uses(s.work(),d.plan.floor())
                && !d.plan.staff().work().equals(s.work()) && !d.plan.staff().worker().equals(s.worker()),CHANGE);
    }
    boolean idle(UUID worker) {
        var entry=services.get(worker);
        return !quarantined() && !jobs.containsKey(worker) && (entry==null
                || !entry.busy() && entry.demand.equals(CheeseDemand.EMPTY));
    }
    void retired(UUID worker) {
        if (idle(worker) && services.remove(worker)!=null) setDirty();
    }

    record Plan(Staff staff,UUID wheel,BlockPos floor) {
        Plan {
            floor=floor.immutable();
            var core=staff.core();
            require(!staff.town().equals(LandBook.NONE) && !staff.owner().equals(LandBook.NONE)
                    && !staff.vacancy().equals(LandBook.NONE) && !staff.worker().equals(LandBook.NONE)
                    && !wheel.equals(LandBook.NONE) && floor.closerThan(core,64) && floor.above().closerThan(core,64)
                    && staff.work().closerThan(core,64) && !staff.work().equals(core)
                    && !uses(staff.work(),floor) && !uses(core,floor),"Выберите пол погреба рядом с факторией");
        }
        private static boolean uses(BlockPos at,BlockPos floor) {return at.equals(floor) || at.equals(floor.above());}
    }
    record Access(Entity npc,ChestBlockEntity chest,UUID wheel) {}
    record Offer(Plan plan,long nonce,long expires,WeakReference<Entity> npc,
                 WeakReference<ChestBlockEntity> chest,BlockState support,ItemStack stock) {}

    private static Access source(Context c,Staff s,boolean pickup) {
        var l=c.level();
        get(l).checkStation(s);
        var service=get(l).services.get(s.worker());
        require(service==null || service.staff.equals(s) && !service.busy(),"Сначала завершите выдачу порции");
        var npc=CheeseJob.employee(c,s);
        var chest=DairyAccess.station(c,s.work());
        if (service!=null) service.verify(chest);
        require(!MilkRun.busy(l,s.worker()) && !MilkRun.occupied(l,s.work())
                && DairyAccess.permissions(l,c.actor(),npc,null,s.work()),"Проверьте доступ к сундуку и завершите рейс за молоком");
        var wheel=CheeseJob.get(l).latest(s.worker());
        require(wheel!=null && wheel.delivered(s,chest),"Сначала получите головку гауды по последнему заказу этого сыровара");
        require(service==null || !wheel.id.equals(service.completed),"Ожидается следующая головка гауды");
        if (pickup) require(CheeseJob.head(chest.getItem(3)),"В четвёртой ячейке нужна одна целая головка гауды");
        return new Access(npc,chest,wheel.id);
    }

    static boolean freeSite(Context c,BlockPos pos) {
        return DairyAccess.site(c,pos) && DairyAccess.dedicated(c,pos) && !c.roster().claimed(pos.asLong())
                && !CheeseJob.occupied(c.level(),pos) && !DairyJob.occupied(c.level(),pos);
    }
    private static void site(Context c,Access a,Plan p,ItemStack wheel,boolean route) {
        var l=c.level();
        var floor=p.floor();
        var at=floor.above();
        for (var pos:new BlockPos[]{floor,at}) require(freeSite(c,pos),
                "Выберите свободное место внутри поселения");
        require(DairyAccess.permissions(l,c.actor(),a.npc(),null,floor,at),"Сыровару нужен доступ к полу и месту для сыра");
        require(CheeseCellar.ready(l,floor,wheel,route?a.npc():null),"Нужна свободная клетка над прочным полом погреба");
        var stand=ResidentRoutines.adjacent(l,at);
        require(stand!=null && stand.closerThan(p.staff().work(),ResidentRoutinePolicy.get().maxRouteDistance),
                "Оставьте проход рядом с головкой в пределах пути от рабочего сундука");
    }

    private static void describe(CompoundTag out,Plan p) {
        out.putLong("Floor",p.floor().asLong());
        out.putUUID("WheelOrder",p.wheel());
    }
    static void page(Context c,LandBook.Request q,CompoundTag out,FactoriaCoreMenu menu,Offer offer,UUID worker) {
        var l=c.level();
        var b=get(l);
        require(!b.quarantined(),"Сверьте журнал погреба");
        var s=MilkRoute.staff(c,worker);
        require(q.first().equals(s.work()),CHANGE);
        out.putBoolean("Cellar",true);
        var last=b.jobs.get(worker);
        if (q.action()==CHEESE_LIST) {
            require(q.id().equals(LandBook.NONE) && q.revision()==0 && q.last().equals(q.first()),CHANGE);
            if (last!=null) {
                require(last.plan.staff().equals(s),CHANGE);
                last.report(c,out);
            } else {
                try {source(c,s,true);}
                catch (IllegalArgumentException | IllegalStateException issue) {out.putString("Reason",String.valueOf(issue.getMessage()));}
            }
            return;
        }
        require(q.id().equals(worker) && last==null && b.jobs.size()<LIMIT,"Сверьте предыдущую партию в погребе");
        var a=source(c,s,true);
        var p=new Plan(s,a.wheel(),q.last());
        var stock=a.chest().getItem(3);
        for (var other:b.jobs.values()) require(!other.plan.wheel().equals(p.wheel())
                && !other.plan.staff().work().equals(s.work()) && !Plan.uses(other.plan.staff().work(),p.floor())
                && !Plan.uses(s.work(),other.plan.floor()) && !Plan.uses(p.floor(),other.plan.floor())
                && !Plan.uses(p.floor().above(),other.plan.floor()),"Место или головка уже заняты");
        for (var entry:b.services.values()) require(!Plan.uses(entry.staff.work(),p.floor()),CHANGE);
        site(c,a,p,stock,false);
        var state=l.getBlockState(p.floor());
        describe(out,p);
        long now=l.getGameTime();
        if (q.action()==CHEESE_QUOTE) {
            require(q.revision()==0,CHANGE);
            long nonce;
            do nonce=UUID.randomUUID().getLeastSignificantBits(); while (nonce==0);
            menu.cellarOffer=new Offer(p,nonce,now+1200,new WeakReference<>(a.npc()),new WeakReference<>(a.chest()),state,stock.copy());
            out.putLong("Signature",nonce);
            out.putString("Estimate","Взять головку гауды из четвёртой ячейки. Поставить над полом "
                    +p.floor().toShortString()+". Оставьте дверь открытой. После установки проверьте охлаждение в погребе. "
                    +"При первом срезе созревание прекратится.");
            return;
        }
        require(q.action()==CHEESE_ASSIGN && offer!=null && offer.nonce()==q.revision() && now<offer.expires()
                && offer.plan().equals(p) && offer.npc().get()==a.npc() && offer.chest().get()==a.chest()
                && state==offer.support() && ItemStack.matches(stock,offer.stock()),CHANGE);
        var d=b.new Delivery(UUID.randomUUID(),p,Phase.PICKUP);
        b.jobs.put(worker,d);
        d.move(a.chest(),Phase.PICKUP);
        d.report(c,out);
    }

    final class Delivery {
        final UUID id;
        final Plan plan;
        Phase phase;
        int remaining=4;
        private ItemStack cargo=ItemStack.EMPTY;
        private String reason;
        Delivery(UUID id,Plan plan,Phase phase) {
            require(!id.equals(LandBook.NONE) && !id.equals(plan.wheel()),CHANGE);
            this.id=id;
            this.plan=plan;
            this.phase=phase;
        }
        private void move(ChestBlockEntity chest,Phase next) {
            var tag=chest.getPersistentData();
            tag.putUUID(MARK,id);
            tag.putString(STEP,next.name());
            chest.setChanged();
            phase=next;
            setDirty();
        }
        boolean stamped(ChestBlockEntity chest) {
            var tag=chest.getPersistentData();
            return tag.hasUUID(MARK) && id.equals(tag.getUUID(MARK)) && phase.name().equals(tag.getString(STEP));
        }
        private String status(Context c) {
            if (phase==Phase.HELD) return "Сверьте переноску головки и место в погребе. Повтор остановлен";
            if (phase==Phase.RIPEN) {
                if (!DairyAccess.site(c,plan.floor()) || !DairyAccess.site(c,plan.floor().above())
                        || !DairyAccess.permissions(c.level(),c.actor(),null,null,plan.floor(),plan.floor().above()))
                    return "Загрузите погреб и проверьте доступ";
                return CheeseCellar.status(c.level(),plan.floor(),id);
            }
            if (reason!=null) return reason;
            return phase==Phase.PICKUP?"Сыровар заберёт головку из четвёртой ячейки":"Сыровар несёт головку в погреб";
        }
        private void report(Context c,CompoundTag out) {
            describe(out,plan);
            out.putUUID("Order",id);
            out.putString("Phase",phase.name());
            if (phase==Phase.RIPEN) {
                var review=CellarReview.observe(c,this);
                if (review.missing()) out.putBoolean("Lost",true);
                out.putInt("Remaining",remaining);
                if (review.status()!=null) {
                    out.putString("Status",review.status());
                    return;
                }
            }
            out.putString("Status",status(c));
        }

        private Access resolve(ServerLevel l,boolean route) {
            if (phase!=Phase.PICKUP && phase!=Phase.PLACE) return null;
            var s=plan.staff();
            var owner=l.players().stream().filter(p->s.owner().equals(p.getUUID())).findFirst().orElse(null);
            if (owner==null) {reason="Владелец должен быть рядом с поселением";return null;}
            try {
                var c=LandFoundation.context(owner,s.core());
                var a=source(c,s,phase==Phase.PICKUP);
                require(a.wheel().equals(plan.wheel()) && stamped(a.chest()),"Проверьте метку партии на рабочем сундуке");
                site(c,a,plan,phase==Phase.PICKUP?a.chest().getItem(3):cargo,route && phase==Phase.PLACE);
                reason=null;
                return a;
            } catch (IllegalStateException | IllegalArgumentException issue) {
                reason=String.valueOf(issue.getMessage());
                return null;
            }
        }
        BlockPos target(ServerLevel l) {
            if (resolve(l,true)==null) return null;
            return phase==Phase.PICKUP?plan.staff().work():plan.floor().above();
        }
        boolean arrive(ServerLevel l,BlockPos focus) {
            var a=resolve(l,false);
            if (a==null || !focus.equals(phase==Phase.PICKUP?plan.staff().work():plan.floor().above())) return false;
            var target=phase==Phase.PICKUP?Vec3.atCenterOf(focus):Vec3.atBottomCenterOf(focus);
            var npc=a.npc();
            if (npc.distanceToSqr(target)>9) return false;
            var hit=l.clip(new ClipContext(npc.getEyePosition(),target,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,npc));
            if (hit.getType()!=HitResult.Type.MISS && !hit.getBlockPos().equals(phase==Phase.PICKUP?focus:plan.floor())) {
                reason="Освободите проход к месту работы";
                return false;
            }
            var prev=phase;
            phase=Phase.HELD;
            setDirty();
            if (prev==Phase.PICKUP) {
                cargo=a.chest().removeItemNoUpdate(3);
                a.chest().setChanged();
                if (!CheeseJob.head(cargo) || !a.chest().getItem(3).isEmpty()) return false;
                move(a.chest(),Phase.PLACE);
            } else {
                try {
                    if (!CheeseCellar.place(l,plan.floor(),cargo,plan.staff().worker(),id)) {
                        if (CheeseJob.head(cargo) && l.getBlockState(focus).isAir()) {
                            phase=Phase.PLACE;
                            reason="Проверьте доступ сыровара к верхней грани пола";
                        }
                        return false;
                    }
                    if (!cargo.isEmpty() || !CheeseCellar.intact(l,plan.floor(),id)) return false;
                    move(a.chest(),Phase.RIPEN);
                } catch (IllegalStateException | IllegalArgumentException ambiguous) {
                    return false;
                }
            }
            return true;
        }

        CompoundTag save() {
            var t=new CompoundTag();
            var s=plan.staff();
            t.putUUID("Town",s.town());
            t.putUUID("Owner",s.owner());
            t.putUUID("Worker",s.worker());
            t.putUUID("Vacancy",s.vacancy());
            t.putLong("Core",s.core().asLong());
            t.putLong("Work",s.work().asLong());
            describe(t,plan);
            t.putUUID("Order",id);
            t.putString("Phase",phase.name());
            if (remaining!=4) t.putInt("Remaining",remaining);
            if (!cargo.isEmpty()) t.put("Cargo",cargo.save(lookup));
            return t;
        }
    }

    static CellarJob load(CompoundTag root,HolderLookup.Provider lookup) {
        var b=new CellarJob(lookup);
        try {
            header(root);
            var used=new HashSet<BlockPos>();
            var orders=new HashSet<UUID>();
            for (var tag:rows(root,"Batches",LIMIT)) {
                var t=(CompoundTag)tag;
                var s=new Staff(t.getUUID("Town"),t.getUUID("Owner"),BlockPos.of(number(t,"Core")),
                        t.getUUID("Worker"),t.getUUID("Vacancy"),BlockPos.of(number(t,"Work")));
                var p=new Plan(s,t.getUUID("WheelOrder"),BlockPos.of(number(t,"Floor")));
                var d=b.new Delivery(t.getUUID("Order"),p,Phase.valueOf(t.getString("Phase")));
                require(orders.add(d.id) && orders.add(p.wheel()) && used.add(s.work())
                        && used.add(p.floor()) && used.add(p.floor().above()) && b.jobs.putIfAbsent(s.worker(),d)==null,CHANGE);
                if (t.contains("Remaining")) {
                    d.remaining=t.getInt("Remaining");
                    require(d.phase==Phase.RIPEN && d.remaining>=1 && d.remaining<4,CHANGE);
                }
                if (t.contains("Cargo")) {
                    d.cargo=ItemStack.parse(lookup,t.get("Cargo")).orElseThrow();
                    require(CheeseJob.head(d.cargo),CHANGE);
                }
                require((d.phase==Phase.HELD || (d.phase==Phase.PLACE)==!d.cargo.isEmpty()) && t.equals(d.save()),CHANGE);
            }
            if (root.contains("Service")) {
                var stations=new HashSet<BlockPos>();
                for (var entry:rows(root,"Service",LIMIT)) {
                    var service=CheeseService.read(b,(CompoundTag)entry,lookup);
                    var s=service.staff;
                    require(b.services.putIfAbsent(s.worker(),service)==null && stations.add(s.work())
                            && (!used.contains(s.work()) || b.jobs.containsKey(s.worker())),CHANGE);
                }
            }
            for (var d:b.jobs.values()) require(d.remaining==4 || b.services.containsKey(d.plan.staff().worker()),CHANGE);
        } catch (RuntimeException invalid) {b.quarantine(root,invalid);}
        return b;
    }
    @Override CompoundTag encode(CompoundTag root) {
        var list=new ListTag();
        for (var d:jobs.values()) list.add(d.save());
        root.put("Batches",list);
        if (!services.isEmpty()) {
            var service=new ListTag();
            for (var value:services.values()) service.add(value.save(lookup));
            root.put("Service",service);
        }
        return root;
    }
}
