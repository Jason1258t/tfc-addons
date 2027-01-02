package frontier;

import frontier.KitchenAccess.Binding;
import frontier.KitchenTfc.Fire;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Dimension-wide receipts and live orders. Equipment and cargo are exclusive to one run at a time. */
public final class KitchenJob extends SettlementData {
    enum Phase { PICKUP, LOAD, IGNITE, COOK, RETURN, DONE, CANCELLED, HELD }
    public record View(UUID order, UUID cook, String phase, int served, String reason) {}
    private record Receipt(Binding binding, Phase phase) {}
    private static final String KEY = "FrontierKitchen";
    private static final int LIMIT = 8192;
    static final String FULL="Журнал кухни заполнен ("+LIMIT+" заказа). Новые заказы недоступны";
    private final HolderLookup.Provider lookup;
    private final LinkedHashMap<UUID,Receipt> closed = new LinkedHashMap<>();
    private final java.util.Map<UUID,Integer> issued = new LinkedHashMap<>(), discarded = new LinkedHashMap<>();
    private final PotLedger pots=new PotLedger();
    private final Map<UUID,KitchenAccess.Witness> counters = new LinkedHashMap<>();
    private final LinkedHashMap<UUID,Run> running=new LinkedHashMap<>();
    private final Map<UUID,Run> cooks=new HashMap<>(), vacancies=new HashMap<>(), diners=new HashMap<>();
    private final Map<BlockPos,Run> stations=new HashMap<>();
    private final HashSet<UUID> tickets=new HashSet<>();
    // Only prevents re-entry from synchronous inventory and interaction callbacks.
    private boolean busy;

    private Run counter(BlockPos store) {
        var run=stations.get(store);
        return run!=null && run.binding.store().equals(store) ? run : null;
    }

    private boolean occupied(Binding b) {
        return cooks.containsKey(b.cook()) || vacancies.containsKey(b.vacancy())
                || stations.containsKey(b.store()) || stations.containsKey(b.pot())
                || b.reservation()!=null && b.reservation().worker() && diners.containsKey(b.reservation().first().buyer());
    }

    private void indexTickets(Binding b) {
        var seats=b.reservation();
        if (seats==null) return;
        for (int i=0;i<seats.count();i++) if (tickets.contains(seats.at(i).receipt()))
            throw new IllegalArgumentException("Номер чека уже использован");
        for (int i=0;i<seats.count();i++) tickets.add(seats.at(i).receipt());
    }

    private Run start(Binding b,Phase phase) {
        if (running.containsKey(b.order()) || closed.containsKey(b.order()) || occupied(b))
            throw new IllegalStateException("Кухня занята или номер уже использован");
        if (phase!=Phase.HELD) pots.authorize(b);
        indexTickets(b);
        var run=new Run(b,phase);
        running.put(b.order(),run);
        cooks.put(b.cook(),run);
        vacancies.put(b.vacancy(),run);
        stations.put(b.pot(),run);
        stations.put(b.store(),run);
        if (b.reservation()!=null && b.reservation().worker()) diners.put(b.reservation().first().buyer(),run);
        return run;
    }

    private void finish(Run run) {
        var b=run.binding;
        if (!running.remove(b.order(),run)) throw new IllegalStateException("Заказ уже завершён");
        cooks.remove(b.cook(),run);
        vacancies.remove(b.vacancy(),run);
        stations.remove(b.pot(),run);
        stations.remove(b.store(),run);
        if (b.reservation()!=null && b.reservation().worker()) diners.remove(b.reservation().first().buyer(),run);
        closed.put(b.order(),new Receipt(b,run.phase));
    }

    KitchenJob(HolderLookup.Provider lookup) { this.lookup=lookup; }

    private static KitchenJob get(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Нужен серверный поток");
        return get(level, "frontier_kitchen", () -> new KitchenJob(level.registryAccess()), KitchenJob::load);
    }

    private void available() {
        mutable();
        if (busy) throw new IllegalStateException("Повар занят");
    }

    public static int remainingOrders(ServerLevel level) {
        return get(level).remainingOrders();
    }

    int remainingOrders() {
        available();
        return LIMIT-closed.size()-running.size();
    }

    private static View view(Binding b, Phase phase, int served, String reason) {
        return new View(b.order(), b.cook(), phase.name(), served, reason);
    }

    View owned(UUID owner, UUID order) {
        available();
        var last=closed.get(order);
        if (last!=null && last.binding.owner().equals(owner))
            return view(last.binding,last.phase,last.phase==Phase.DONE ? last.binding.count() : 0,"");
        var run=running.get(order);
        if (run==null || !run.binding.owner().equals(owner))
            throw new IllegalArgumentException("Нет доступа к заказу");
        return view(run.binding,run.phase,run.served(),run.phase==Phase.HELD ? "Нужна сверка сохранения кухни" : run.reason);
    }

    static Binding completed(ServerLevel level, UUID meal) {
        var job=get(level);
        job.available();
        var receipt=job.closed.get(meal);
        if (receipt==null || receipt.phase()!=Phase.DONE) throw new IllegalArgumentException("Партия ещё не готова");
        return receipt.binding();
    }

    static boolean current(ServerLevel level, Binding batch, KitchenAccess access) {
        var job=get(level);
        return job.matches(access.store().getPersistentData(),batch,Phase.DONE)
                && job.confirmReserve(level,batch,access)
                && job.counters.computeIfAbsent(batch.order(),ignored->new KitchenAccess.Witness()).observe(level,access);
    }

    static List<Binding> latest(ServerLevel level, UUID owner, UUID town, BlockPos core) {
        var job=get(level);
        job.available();
        var stores=new LinkedHashMap<BlockPos,Binding>();
        for (var entry:job.closed.values()) {
            var b=entry.binding();
            if (b.owner().equals(owner) && b.town().equals(town) && b.core().equals(core)) {
                if (entry.phase()==Phase.DONE) stores.put(b.store(),b);
                else stores.remove(b.store());
            }
        }
        for (var run:job.running.values()) stores.remove(run.binding.store());
        return List.copyOf(stores.values());
    }

    static boolean witnessed(ServerLevel level, Binding batch, KitchenAccess access) {
        var job=get(level);
        var seen=job.counters.get(batch.order());
        return job.matches(access.store().getPersistentData(),batch,Phase.DONE)
                && job.confirmReserve(level,batch,access)
                && (seen==null || seen.matches(level,access));
    }

    static UUID activeOrder(ServerPlayer actor,UUID town,BlockPos store) {
        var job=get(actor.serverLevel());
        job.available();
        var run=job.counter(store);
        if (run==null) return null;
        var b=run.binding;
        return b.reservation()!=null && b.town().equals(town) && b.owner().equals(actor.getUUID()) ? b.order() : null;
    }

    private boolean confirmReserve(ServerLevel level,Binding b,KitchenAccess a) {
        if (!b.single()) return true;
        if (pots.held(b.order())) return false;
        if (!b.equals(pots.find(b.store()))) return !PotReserve.present(a);
        var state=PotReserve.inspect(level,b,a);
        return state!=null && state.order().equals(b.order());
    }

    /** A torn save can retain the kitchen reservation without its matching personal row. */
    static boolean hasReplacement(ServerLevel level,UUID original) {
        var job=get(level);
        job.available();
        for (var run:job.running.values()) if (run.binding.reservation()!=null
                && original.equals(run.binding.reservation().replacementFor())) return true;
        for (var r:job.closed.values()) {
            var b=r.binding();
            if (r.phase()==Phase.DONE && b.reservation()!=null && original.equals(b.reservation().replacementFor())
                    && job.discarded.getOrDefault(b.order(),0)==0) return true;
        }
        return false;
    }

    static boolean known(ServerLevel level,UUID order) {
        var job=get(level);
        job.available();
        return job.closed.containsKey(order) || job.running.containsKey(order);
    }

    static Binding ownedBinding(ServerPlayer actor,UUID order) {
        return ownedBinding(actor.serverLevel(),actor.getUUID(),order);
    }

    static Binding ownedBinding(ServerLevel level,UUID owner,UUID order) {
        var job=get(level);
        job.owned(owner,order);
        var receipt=job.closed.get(order);
        return receipt==null ? job.running.get(order).binding : receipt.binding();
    }

    /** Missing payroll evidence for an earlier kitchen reservation must not create another purchase. */
    static void checkLunchHistory(ServerLevel level,UUID town,UUID worker,LunchLedger book,boolean keeper) {
        get(level).checkLunchHistory(town,worker,book,keeper);
    }

    void checkLunchHistory(UUID town,UUID worker,LunchLedger book) {
        checkLunchHistory(town,worker,book,false);
    }

    void checkLunchHistory(UUID town,UUID worker,LunchLedger book,boolean keeper) {
        available();
        if (diners.containsKey(worker)) throw new IllegalStateException("У работника уже есть заказ на кухне");
        var paid=new java.util.HashMap<UUID,LunchLedger.Receipt>();
        for (var r:book.receipts()) if (r.reserved()) paid.put(r.meal(),r);
        for (var entry:closed.values()) {
            var b=entry.binding();
            var seats=b.reservation();
            if (entry.phase()!=Phase.DONE || seats==null || !seats.worker() || !b.town().equals(town)
                    || !seats.first().buyer().equals(worker) || discarded.getOrDefault(b.order(),0)!=0) continue;
            var r=paid.remove(b.order());
            if (seats.keeper()!=keeper || issued.getOrDefault(b.order(),0)!=1 || r==null
                    || !java.util.Objects.equals(seats.replacementFor(),r.replacementFor())
                    || !seats.first().receipt().equals(r.id()))
                throw new IllegalStateException("Сверьте прежнюю бронь кухни и расходы работника");
        }
        if (!paid.isEmpty()) throw new IllegalStateException("Не найдена прежняя покупка работника");
    }

    static Binding ordered(ServerPlayer actor,UUID order) {
        var b=ownedBinding(actor,order);
        if (b.reservation()==null) throw new IllegalArgumentException("Это не адресный заказ");
        return b;
    }

    static int issued(ServerLevel level,UUID order) {
        var job=get(level);
        job.available();
        return job.issued.getOrDefault(order,0);
    }

    public static int discarded(ServerLevel level,UUID order) {
        var job=get(level);
        job.available();
        return job.discarded.getOrDefault(order,0);
    }

    private int resolved(UUID order) {
        return issued.getOrDefault(order,0)|discarded.getOrDefault(order,0);
    }

    static void recordDiscard(ServerLevel level,Binding b,int previous,int next) {
        get(level).resolveTicket(b,previous,next,true);
    }

    static void recordSale(ServerLevel level,Binding b,int previous,int next) {
        get(level).recordSale(b,previous,next);
    }

    void recordSale(Binding b,int previous,int next) {
        resolveTicket(b,previous,next,false);
    }

    void resolveTicket(Binding b,int previous,int next,boolean spoiled) {
        available();
        var rows=spoiled ? discarded : issued;
        var done=closed.get(b.order());
        if (done==null || done.phase()!=Phase.DONE || !done.binding().equals(b) || b.reservation()==null
                || rows.getOrDefault(b.order(),0)!=previous || (previous|next)!=next
                || Integer.bitCount(previous^next)!=1 || next<1 || next>b.reservation().mask() || (resolved(b.order())&(previous^next))!=0)
            throw new IllegalStateException("Сверьте запись выдачи");
        rows.put(b.order(),next);
        setDirty();
    }

    static List<Binding> orders(ServerLevel level,UUID owner,UUID town,BlockPos core) {
        var job=get(level);
        job.available();
        var rows=new ArrayList<Binding>();
        for (var entry:job.closed.values()) {
            var b=entry.binding();
            if (entry.phase()==Phase.DONE && b.reservation()!=null && b.owner().equals(owner)
                    && b.town().equals(town) && b.core().equals(core)) rows.add(b);
        }
        return rows.reversed();
    }

    static boolean free(ServerLevel level,KitchenAccess a,Binding kitchen) {
        var job=get(level);
        if (job.remainingOrders()==0) throw new IllegalStateException(FULL);
        if (job.occupied(kitchen) || PizzaOrders.locked(level,kitchen.cook(),kitchen.store())) return false;
        job.replaceable(level,a);
        job.validatePrevious(a.store().getPersistentData(),a.store().getBlockPos(),kitchen.owner());
        return true;
    }

    static boolean superseded(ServerLevel level,Binding b) {
        var job=get(level);
        if (job.counter(b.store())!=null) return true;
        for (var entry:job.closed.reversed().values())
            if (entry.binding().store().equals(b.store())) return !entry.binding().equals(b);
        return false;
    }

    /** A replaced tray no longer identifies the counter. Verify the successor, including cancellation. */
    static boolean sameCounter(ServerLevel level,Binding old,KitchenAccess a) {
        var job=get(level);
        job.available();
        var data=a.store().getPersistentData();
        var seen=job.counters.get(old.order());
        if (!KitchenAccess.titled(old,data) || seen!=null && !seen.matches(level,a)) return false;
        Receipt current=null;
        var run=job.counter(old.store());
        if (run!=null) {
            if (run.phase==Phase.HELD || !run.witness.matches(level,a)) return false;
            current=new Receipt(run.binding,run.phase);
        } else for (var entry:job.closed.reversed().values()) {
            if (entry.binding().store().equals(old.store())) {
                current=entry;
                break;
            }
        }
        if (current==null) return false;
        var next=current.binding();
        if (old.order().equals(next.order()) || !old.sameKitchen(next)
                || !job.matches(data,next,current.phase())) return false;
        if (current.phase()!=Phase.DONE) {
            var rest=job.pots.find(old.store());
            if (rest!=null && current.phase()!=Phase.RETURN) job.inspectPot(level,rest,a);
            return !data.contains(RestaurantCounter.KEY);
        }
        if (!witnessed(level,next,a)) return false;
        var till=Restaurant.till(level,next,a.store());
        if (next.reservation()==null) return true;
        till.inspect(item->KitchenReadiness.detached(level,item));
        return till.soldMask()==issued(level,next.order()) && till.discardedMask()==discarded(level,next.order());
    }

    static UUID reserveAt(ServerPlayer owner,BlockPos core,UUID cook,BlockPos store) {
        var job=get(owner.serverLevel());
        job.available();
        var b=job.pots.find(store);
        return b!=null && b.owner().equals(owner.getUUID()) && b.core().equals(core)
                && b.cook().equals(cook) ? b.order() : null;
    }

    static boolean refill(ServerLevel level,Binding kitchen,KitchenAccess a) {
        var job=get(level);
        job.available();
        var original=job.pots.at(kitchen.pot(),kitchen.store());
        if (original==null) {
            if (PotReserve.present(a)) throw new IllegalStateException("Нет квитанции остатка в журнале кухни");
            return false;
        }
        if (!original.sameKitchen(kitchen) || job.pots.held(original.order()))
            throw new IllegalStateException("Сверьте кухню и остаток супа");
        var state=job.inspectPot(level,original,a);
        if (state.rotten()) throw new IllegalStateException("Сначала спишите испорченную порцию из котелка");
        return true;
    }

    private PotReserve.State inspectPot(ServerLevel level,Binding original,KitchenAccess a) {
        var seen=counters.get(original.order());
        if (a==null || seen!=null && !seen.matches(level,a) || pots.held(original.order()))
            throw new IllegalStateException("Сверьте место работы и остаток");
        var data=a.store().getPersistentData();
        var run=counter(original.store());
        if (run!=null) {
            if (!original.order().equals(run.binding.fromPot()) || run.phase==Phase.HELD
                    || !matches(data,run.binding,run.phase) || !run.witness.matches(level,a))
                throw new IllegalStateException("Проверьте незавершённый заказ");
        } else for (var entry:closed.reversed().values()) {
            if (!original.store().equals(entry.binding().store())) continue;
            if (!original.sameKitchen(entry.binding()) || !matches(data,entry.binding(),entry.phase()))
                throw new IllegalStateException("Сверьте последнюю квитанцию прилавка");
            break;
        }
        var state=PotReserve.inspect(level,original,a);
        if (state==null || !state.order().equals(original.order())) throw new IllegalStateException("Остаток не найден");
        return state;
    }

    static String remainder(ServerPlayer owner,UUID order) {
        var level=owner.serverLevel();
        var job=get(level);
        var b=ordered(owner,order);
        if (!b.single() || b.fromPot()!=null) return "NONE";
        if (job.pots.discarded(order)) return "DISCARDED";
        if (job.pots.held(order)) return "HELD";
        var done=job.closed.get(order);
        var run=job.counter(b.store());
        if (done==null || done.phase()!=Phase.DONE)
            return run!=null && run.phase==Phase.HELD && b.equals(run.binding) ? "HELD" : "NONE";
        if (!b.equals(job.pots.find(b.store()))) return "USED";
        boolean claimed=run!=null && order.equals(run.binding.fromPot());
        if (claimed && run.phase==Phase.RETURN) return "USED";
        try {
            var a=KitchenAccess.check(level,b,owner,true);
            var state=job.inspectPot(level,b,a);
            return state.rotten() ? "ROTTEN" : claimed ? "CLAIMED" : "FRESH";
        } catch (IllegalArgumentException|IllegalStateException mismatch) {
            return "HELD";
        }
    }

    static String discardRemainder(ServerPlayer owner,UUID order,boolean commit) {
        var level=owner.serverLevel();
        var job=get(level);
        var b=ordered(owner,order);
        if (job.pots.discarded(order)) return "REPLAY";
        var run=job.counter(b.store());
        if (!b.equals(job.pots.find(b.store())) || run!=null && (!order.equals(run.binding.fromPot())
                || run.phase!=Phase.PICKUP && run.phase!=Phase.LOAD))
            throw new IllegalStateException("Нет свободной порции для списания");
        if (owner.distanceToSqr(Vec3.atCenterOf(b.store()))>36 || owner.distanceToSqr(Vec3.atCenterOf(b.pot()))>25)
            throw new IllegalArgumentException("Для списания встаньте рядом с котелком и прилавком");
        var a=KitchenAccess.check(level,b,owner,!commit);
        if (!job.inspectPot(level,b,a).rotten()) throw new IllegalArgumentException("В котелке свежая порция");
        var plan=PotLedger.Disposal.plan(level,a,run!=null && run.phase==Phase.LOAD ? run.cargo.getFirst() : null);
        if (!commit) return "AVAILABLE";
        job.busy=true;
        boolean done;
        try {
            done=plan.apply(owner,b,a);
            if (done) {
                if (run!=null) {
                    run.cargo.clear();
                    run.advance(a.store().getPersistentData(),Phase.CANCELLED);
                }
                job.pots.discard(b);
                job.setDirty();
            }
        } catch (RuntimeException failure) {
            if (run!=null) run.hold();
            job.pots.hold(b);
            job.setDirty();
            throw new IllegalStateException("Сверьте котелок и испорченную порцию",failure);
        } finally {
            job.busy=false;
        }
        if (!done) throw new IllegalArgumentException("Взаимодействие с котелком отменено");
        return "OK";
    }

    public static View status(ServerPlayer owner, UUID order) {
        return get(owner.serverLevel()).owned(owner.getUUID(),order);
    }

    /** For book and chat only. An absent cook or closed route may prevent Run.arrive from updating reason. */
    public static String pause(ServerPlayer owner,UUID order) {
        var level=owner.serverLevel();
        var job=get(level);
        var state=job.owned(owner.getUUID(),order);
        var run=job.running.get(order);
        if (run==null || run.phase==Phase.HELD) return state.reason();
        var b=run.binding;
        if (!(level.getEntity(b.cook()) instanceof net.minecraft.world.entity.Mob npc)
                || !npc.isAlive() || npc.isRemoved() || npc.isPassenger() || !EasyNpcBridge.availability().available())
            return "Повар недоступен. Проверьте его и загрузку участка";
        if (CourierJob.active(level,b.cook()) || LandDevelopment.pending(level,b.cook())
                || WarehouseVisit.pending(level,b.cook()) || MunicipalLunch.pending(level,b.cook()))
            return "Повар занят. Заказ сохранён";
        var access=KitchenAccess.check(level,b,owner,true);
        if (access==null) return "Проверьте договор повара и доступ к кухне";
        if (!run.witness.matches(level,access) || !job.matches(access.store().getPersistentData(),b,run.phase))
            return "Нужна сверка сохранения кухни";
        var phase=ResidentRoutinePolicy.get().phase(level.getDayTime());
        if (phase.activity()!=ResidentRoutinePolicy.Activity.WORK
                && !(b.single() && phase.activity()==ResidentRoutinePolicy.Activity.FOOD))
            return b.single()?"Повар продолжит в рабочее время или в обед":"Повар продолжит в рабочее время";
        var focus=run.focus();
        if (run.fuel.store() && ResidentRoutines.adjacent(level,b.pot())==null)
            return "Освободите подход к котелку";
        if (ResidentRoutines.adjacent(level,focus)==null)
            return focus.equals(b.store())?"Освободите подход к сундуку":"Освободите подход к котелку";
        var observation=ResidentRoutineData.get(level).observation(b.cook());
        if (observation!=null && observation.core()==b.core().asLong() && observation.owner().equals(b.owner())
                && phase.equals(observation.phase()) && observation.target()!=null
                && BlockPos.of(observation.target()).distManhattan(focus)==1
                && observation.state()==ResidentRoutinePolicy.State.UNREACHABLE)
            return "Повар не может пройти. Проверьте двери и проходы";
        if (run.phase==Phase.COOK && state.served()==0 && DairyTfc.read(access.pot(),"getOutput")==null) {
            if (b.local() && run.ingredients!=null) return run.fuel.note(level,access,run.ingredients);
            if (!KitchenTfc.lit(access.pot())) return "Огонь погас. Проверьте котелок и разожгите огонь вручную";
        }
        return state.reason().equals("Идёт варка") || state.reason().equals("Проверьте огонь и топливо")
                || state.reason().equals(ACCESS) ? "" : state.reason();
    }

    private static final String ACCESS="Проверьте присутствие владельца, договор и доступ к кухне";

    public static View assign(ServerPlayer owner, BlockPos core, UUID order, UUID cook, BlockPos store) {
        return assign(owner,core,order,cook,store,false,null);
    }

    public static View local(ServerPlayer owner, BlockPos core, UUID order, UUID cook, BlockPos store) {
        return assign(owner,core,order,cook,store,true,null);
    }

    static View reserved(ServerPlayer owner,BlockPos core,UUID order,UUID cook,BlockPos store,Supper.Reservation seats) {
        return assign(owner,core,order,cook,store,true,seats);
    }

    static View chosen(ServerPlayer owner,BlockPos core,UUID order,UUID cook,BlockPos store,Supper.Reservation seats) {
        if (!seats.worker()) throw new IllegalArgumentException("Нужен билет жителя");
        return assign(owner,core,order,cook,store,true,seats,true);
    }

    private static View assign(ServerPlayer owner, BlockPos core, UUID order, UUID cook, BlockPos store, boolean local,
                               Supper.Reservation seats) {
        return assign(owner,core,order,cook,store,local,seats,false);
    }

    private static View assign(ServerPlayer owner, BlockPos core, UUID order, UUID cook, BlockPos store, boolean local,
                               Supper.Reservation seats,boolean autonomous) {
        var level=owner.serverLevel();
        var job=get(level);
        job.available();
        if (job.closed.containsKey(order) || job.running.containsKey(order)) {
            var old=job.closed.containsKey(order) ? job.closed.get(order).binding() : job.running.get(order).binding;
            if (local!=old.local() || (seats==null)!=(old.reservation()==null)) throw new IllegalArgumentException("Другой способ снабжения");
            if (seats!=null && (seats.worker()!=old.reservation().worker()
                    || seats.keeper()!=old.reservation().keeper() || seats.count()!=old.count()
                    || !java.util.Objects.equals(seats.replacementFor(),old.reservation().replacementFor())
                    || !seats.first().buyer().equals(old.reservation().first().buyer())
                    || seats.worker() && !seats.first().receipt().equals(old.reservation().first().receipt())))
                throw new IllegalArgumentException("Для этого заказа назначен другой покупатель или число порций");
            return job.replay(owner.getUUID(),core,order,cook,store);
        }
        if (local && !autonomous && owner.distanceToSqr(Vec3.atCenterOf(store))>36)
            throw new IllegalArgumentException("Подойдите к своему кухонному сундуку");
        var town=SettlementService.context(owner,core,true).town();
        var worker=town.resident(cook);
        var role=worker==null ? null : town.vacancy(worker.vacancy());
        if (role==null) throw new IllegalArgumentException("Нужен повар по городскому договору");
        if (seats!=null && seats.worker()) {
            var diner=town.resident(seats.first().buyer());
            if (seats.replacementFor()!=null) {
                var debt=MealClaims.require(owner,seats.first().buyer(),seats.replacementFor());
                if (!autonomous || !debt.replaceable() || debt.keeper()!=seats.keeper() || !debt.cook().equals(cook)
                        || !debt.store().equals(store) || MealRefund.locked(level,debt.id()))
                    throw new IllegalStateException("Нет требования к этому прилавку");
            }
            if (seats.keeper()) {
                if (!autonomous || diner!=null || !KeeperLunch.eligible(level,town,seats.first().buyer(),seats.replacementFor()!=null))
                    throw new IllegalArgumentException("Проверьте частный договор и занятость кладовщика");
            } else if (diner==null || diner.phase()!=SettlementRoster.Phase.HIRED || diner.missingSince()!=-1)
                throw new IllegalArgumentException("Нет действующего договора получателя обеда");
            if (autonomous && !DiningRoom.open(level,town.id(),cook,store))
                throw new IllegalArgumentException("Прилавок закрыт для новых заказов");
        }
        var pot=BlockPos.of(role.work());
        var reserve=job.pots.at(pot,store);
        var b=new Binding(order,town.id(),owner.getUUID(),cook,role.id(),core,pot,store,local,seats,
                reserve==null ? null : reserve.order());
        if (job.occupied(b) || PizzaOrders.locked(level,cook,store)) throw new IllegalArgumentException("Повар, рабочее место или прилавок уже заняты");
        var a=KitchenAccess.check(level,b,owner);
        if (a==null) throw new IllegalArgumentException(local
                ? "Нужны повар и свой именной сундук без договора или брони. Установите его через private-place"
                : "Проверьте повара, права и завершённую доставку на склад");
        if (reserve==null && (PotReserve.present(a) || !KitchenTfc.ready(a.pot(),local)))
            throw new IllegalArgumentException(local?"Освободите котелок и проверьте воду и топливо"
                    :"Нужен незажжённый пустой котелок с ведром пресной воды");
        job.replaceable(level,a);
        if (seats!=null) {
            var readiness=KitchenReadiness.orders(owner,core,cook,store,b.count());
            if (!readiness.canPrepare() || !readiness.route()) throw new IllegalArgumentException(readiness.reason());
        }
        var seen=new KitchenAccess.Witness();
        if (!seen.observe(level,a)) throw new IllegalArgumentException("Кухня недоступна");
        var tray=a.store().getPersistentData().getCompound(RestaurantCounter.KEY);
        if (tray.hasUUID("Meal") && KeeperLunch.serving(level,town,tray.getUUID("Meal")))
            throw new IllegalStateException("Дождитесь возврата миски работником");
        job.begin(b,a.store().getPersistentData()).witness=seen;
        a.store().setChanged();
        // Like every subsequent kitchen leg, the new pickup has its own bounded path budget.
        // Preserve the previous target so the routine can stop the old path. Replays return above.
        var routines=ResidentRoutineData.get(level);
        var prior=routines.observation(cook);
        if (prior!=null && prior.core()==core.asLong() && prior.owner().equals(b.owner())) {
            long now=level.getGameTime();
            var policy=ResidentRoutinePolicy.get();
            var phase=policy.phase(level.getDayTime());
            routines.observe(new ResidentRoutineData.Observation(cook,prior.core(),prior.owner(),phase,
                    ResidentRoutinePolicy.State.UNOBSERVED,prior.food(),prior.target(),policy.retry(phase,null,now),now));
        }
        return job.owned(b.owner(),order);
    }

    // A missing tray, changed stamp or split save must not release an order via a legacy kitchen command.
    private void replaceable(ServerLevel level,KitchenAccess a) {
        var store=a.store().getBlockPos();
        var data=a.store().getPersistentData();
        for (var entry:closed.reversed().values()) {
            var old=entry.binding();
            if (!old.store().equals(store)) continue;
            if (entry.phase()==Phase.DONE && old.reservation()!=null) {
                if (!witnessed(level,old,a) || resolved(old.order())!=old.reservation().mask())
                    throw new IllegalStateException("Выдайте обе порции или спишите испорченные");
                var till=Restaurant.till(level,old,a.store());
                till.inspect(item->KitchenReadiness.detached(level,item));
                if (till.soldMask()!=issued(level,old.order()) || till.discardedMask()!=discarded(level,old.order()))
                    throw new IllegalStateException("Сверьте выдачу и списание");
            }
            break;
        }
        if (data.getCompound(RestaurantCounter.KEY).contains("Reservation") && !data.contains(KEY))
            throw new IllegalStateException("Проверьте бронь прилавка");
    }

    private void validatePrevious(CompoundTag data,BlockPos store,UUID owner) {
        if (data.contains(KEY)) {
            var stamp=data.getCompound(KEY);
            var prior=stamp.hasUUID("Order") ? closed.get(stamp.getUUID("Order")) : null;
            if (prior==null || !prior.binding.owner().equals(owner) || !prior.binding.store().equals(store)
                    || prior.phase()==Phase.DONE && prior.binding().reservation()!=null
                    && resolved(prior.binding().order())!=prior.binding().reservation().mask()
                    || !matches(data,prior.binding,prior.phase))
                throw new IllegalStateException("Не совпадает квитанция кухни");
        }
    }

    Run begin(Binding b, CompoundTag data) {
        if (remainingOrders()==0) throw new IllegalStateException(FULL);
        validatePrevious(data,b.store(),b.owner());
        var run=start(b,Phase.PICKUP);
        data.remove(RestaurantCounter.KEY);
        run.advance(data,Phase.PICKUP);
        return run;
    }

    View replay(UUID owner, BlockPos core, UUID order, UUID cook, BlockPos store) {
        var result=owned(owner,order);
        var prior=closed.get(order);
        var b=prior==null ? running.get(order).binding : prior.binding;
        if (!b.core().equals(core) || !b.cook().equals(cook) || !b.store().equals(store))
            throw new IllegalArgumentException("Номер использован для другого поручения");
        return result;
    }

    public static View cancel(ServerPlayer owner, UUID order) {
        var level=owner.serverLevel();
        var job=get(level);
        var result=job.owned(owner.getUUID(),order);
        if (result.phase.equals("CANCELLED")) return result;
        if (!result.phase.equals("PICKUP")) throw new IllegalArgumentException("Отмена возможна до получения ингредиентов");
        var run=job.running.get(order);
        var a=run.resolve(level);
        if (a==null) throw new IllegalStateException("Нужен доступ к прежней кухне");
        run.advance(a.store().getPersistentData(),Phase.CANCELLED);
        a.store().setChanged();
        return job.owned(owner.getUUID(),order);
    }

    static boolean pending(ServerLevel level, UUID npc) {
        var job=get(level);
        var pizza=PizzaOrders.get(level);
        return job.quarantined() || job.cooks.containsKey(npc) || job.pots.pending(npc)
                || pizza.quarantined() || pizza.byCook(npc)!=null || pizza.owes(npc) || MailRoutes.get(level).owes(npc);
    }

    static boolean cooking(ServerLevel level,UUID cook,BlockPos store) {
        return soupActive(level,cook,store) || PizzaOrders.locked(level,cook,store);
    }

    static boolean soupActive(ServerLevel level,UUID cook,BlockPos store) {
        var job=get(level);
        job.available();
        return job.cooks.containsKey(cook) || job.stations.containsKey(store);
    }

    static @Nullable Run active(ServerLevel level, UUID npc) {
        var job=get(level);
        return job.quarantined() ? null : job.cooks.get(npc);
    }

    private CompoundTag marker(Binding b, Phase p) {
        var data=new CompoundTag();
        data.putUUID("Order",b.order());
        if (b.reservation()!=null) data.put("Reservation",b.reservation().write());
        if (b.fromPot()!=null) data.putUUID("FromPot",b.fromPot());
        data.putLong("Pot",b.pot().asLong());
        data.putString("Phase",p.name());
        var run=running.get(b.order());
        if (run!=null) run.writeBatch(data);
        data.putInt("Served",p==Phase.COOK ? running.get(b.order()).served() : p==Phase.RETURN || p==Phase.DONE ? b.count() : 0);
        return data;
    }

    boolean matches(CompoundTag data, Binding b, Phase p) {
        return marker(b,p).equals(data.get(KEY));
    }

    private Run marked(CompoundTag data) {
        var stamp=data.getCompound(KEY);
        return stamp.hasUUID("Order") ? running.get(stamp.getUUID("Order")) : null;
    }

    void advance(CompoundTag data,Phase next) {
        var run=marked(data);
        if (run==null) throw new IllegalStateException("Нет квитанции заказа");
        run.advance(data,next);
    }

    boolean collect(Container store,CompoundTag data,BiPredicate<ItemStack,String> valid) {
        var run=marked(data);
        return run!=null && run.collect(store,data,valid,null);
    }

    boolean deliver(Container store,CompoundTag data) {
        var run=marked(data);
        return run!=null && run.deliver(store,data);
    }

    /** The routine holds a run, not a cursor into a shared active order. */
    final class Run {
        private final Binding binding;
        private final ArrayList<ItemStack> cargo=new ArrayList<>();
        private Phase phase;
        private @Nullable ListTag ingredients;
        private KitchenFuel fuel=new KitchenFuel();
        private KitchenWater water=KitchenWater.FULL;
        private Fire fire=Fire.ADD;
        private KitchenAccess.Witness witness=new KitchenAccess.Witness();
        private String reason="";

        private Run(Binding binding,Phase phase) {
            this.binding=binding;
            this.phase=phase;
        }

        boolean mealtime() { return binding.single(); }

        private int served() {
            return switch (phase) {
                case RETURN, DONE -> binding.count();
                case COOK -> KitchenTfc.is(cargo.getLast(),KitchenTfc.SOUP) ? 1 : 0;
                default -> 0;
            };
        }

        private void writeBatch(CompoundTag data) {
            if (ingredients!=null) data.put("Ingredients",ingredients.copy());
            fuel.write(data,lookup);
            water.write(data,lookup);
            if (fire!=Fire.ADD) data.putString("InitialFire",fire.name());
        }

        void advance(CompoundTag data, Phase next) {
            if (running.get(binding.order())!=this) throw new IllegalStateException("Нет действующего заказа");
            phase=next;
            if (next==Phase.RETURN || next==Phase.COOK && served()>0) {
                ingredients=null;
                fuel=new KitchenFuel();
            }
            data.put(KEY,marker(binding,next));
            if (phase==Phase.DONE || phase==Phase.CANCELLED) {
                if (phase==Phase.DONE) {
                    pots.completed(binding);
                    counters.put(binding.order(),witness);
                }
                finish(this);
            }
            reason="";
            setDirty();
        }

        private @Nullable KitchenAccess resolve(ServerLevel level) {
            if (running.get(binding.order())!=this || busy || quarantined() || phase==Phase.HELD) return null;
            var owner=level.players().stream().filter(p->p.getUUID().equals(binding.owner())).findFirst().orElse(null);
            var a=KitchenAccess.check(level,binding,owner);
            if (a==null) {
                reason=ACCESS;
                return null;
            }
            if (!witness.observe(level,a) || !matches(a.store().getPersistentData(),binding,phase)) {
                phase=Phase.HELD;
                setDirty();
                return null;
            }
            return a;
        }

        private BlockPos focus() {
            return phase==Phase.PICKUP || phase==Phase.RETURN || fuel.store() ? binding.store() : binding.pot();
        }

        @Nullable BlockPos target(ServerLevel level) {
            return resolve(level)==null ? null : focus();
        }

        /** Includes the observed arrival check in ResidentRoutines plus a second check at the actual block. */
        boolean arrive(ServerLevel level, BlockPos expected) {
            var activity=ResidentRoutinePolicy.get().phase(level.getDayTime()).activity();
            if (activity!=ResidentRoutinePolicy.Activity.WORK && !(mealtime() && activity==ResidentRoutinePolicy.Activity.FOOD))
                return false;
            var a=resolve(level);
            if (a==null || !focus().equals(expected)) return false;
            var point=Vec3.atCenterOf(expected);
            var npc=a.npc();
            var hit=level.clip(new ClipContext(npc.getEyePosition(),point,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,npc));
            if (!npc.onGround() || npc.distanceToSqr(point)>9 || hit.getType()!=HitResult.Type.MISS && !expected.equals(hit.getBlockPos())) {
                reason="Нужен свободный подход";
                return false;
            }
            var data=a.store().getPersistentData();
            busy=true;
            try {
                switch (phase) {
                    case PICKUP -> {
                        if (binding.fromPot()!=null) {
                            if (pots.inspect(level,binding,a).rotten()) return waitFor("Испорченный остаток должен списать владелец");
                        } else if (!KitchenTfc.ready(a.pot(),binding.local())) return waitFor("Проверьте котелок, воду и топливо");
                        if (!collect(a.store(),data,(s,id)->KitchenTfc.is(s,id)
                                && (!id.startsWith("tfc:food/") || KitchenTfc.fresh(KitchenReadiness.detached(level,s))),a))
                            return false;
                    }
                    case LOAD -> {
                        if (binding.fromPot()!=null) {
                            if (pots.inspect(level,binding,a).rotten()) return waitFor("Испорченный остаток должен списать владелец");
                            hold();
                            boolean taken=PotReserve.serve(level,pots.source(binding),a,cargo,false);
                            advance(data,taken ? Phase.RETURN : Phase.LOAD);
                            return taken || waitFor("Взаимодействие с миской отменено");
                        }
                        if (!water.fits(a.pot())) return waitFor("Объём воды изменился. Верните в котелок "+water.potBefore()+" мБ");
                        if (!KitchenTfc.recipe(level,a.pot(),cargo,water,fire,binding.local()))
                            return waitFor("Проверьте продукты, топливо и рецепт котелка");
                        var proof=binding.local()?KitchenTfc.ingredients(level,cargo):null;
                        hold();
                        water.pour(a.pot());
                        KitchenTfc.load(level,a.pot(),cargo,fire);
                        ingredients=proof;
                        boolean hot=fire==Fire.HOT;
                        fire=Fire.ADD;
                        advance(data,hot?Phase.COOK:Phase.IGNITE);
                    }
                    case IGNITE -> {
                        if (ingredients!=null && !KitchenTfc.lit(a.pot())) {
                            var issue=KitchenTfc.batchProblem(level,a.pot(),ingredients);
                            if (!issue.isEmpty()) return waitFor(issue);
                            if (level.isRainingAt(binding.pot())) return waitFor("Укройте котелок от дождя");
                        }
                        if (!KitchenTfc.light(a.pot())) return waitFor("Ожидается розжиг. Проверьте полено");
                        advance(data,Phase.COOK);
                    }
                    case COOK -> {
                        int portions=KitchenTfc.servings(a.pot());
                        if (served()==0 && ingredients!=null && binding.local() && (portions==0 || fuel.pending())) {
                            if (fuel.arrive(level,a,ingredients,this::hold)) {
                                advance(data,Phase.COOK);
                                return true;
                            }
                            if (fuel.pending()) return waitFor("Проверьте полено и подход к котелку");
                        }
                        if (portions==0 && served()==0)
                            return waitFor(KitchenTfc.lit(a.pot()) ? "Идёт варка" : "Проверьте огонь и топливо");
                        if (portions!=2-served()) {
                            hold();
                            return false;
                        }
                        hold();
                        var served=KitchenTfc.serve(level,a,cargo);
                        if (served && binding.single()) PotReserve.mark(level,binding,a,cargo.getFirst());
                        advance(data,served && (portions==1 || binding.single()) ? Phase.RETURN : Phase.COOK);
                        if (!served) return waitFor("Взаимодействие с миской отменено");
                    }
                    case RETURN -> {
                        if (binding.fromPot()!=null && PotReserve.present(a)) throw new IllegalStateException("Проверьте разлив");
                        if (binding.single() && binding.fromPot()==null) {
                            var state=PotReserve.inspect(level,binding,a);
                            if (state==null || !state.order().equals(binding.order())) throw new IllegalStateException("Нет остатка");
                        }
                        if (!deliver(a.store(),data)) return waitFor(water.carried()?"Освободите место для мисок и ведра":"Освободите место для мисок");
                    }
                    default -> throw new IllegalStateException("Неверное состояние кухни");
                }
                return true;
            } catch (IllegalStateException|IllegalArgumentException unsafe) {
                if (running.get(binding.order())!=this || !binding.single()) throw unsafe;
                hold();
                return false;
            } finally {
                try { a.store().setChanged(); }
                finally { busy=false; }
            }
        }

        private boolean waitFor(String message) { reason=message; return false; }
        private void hold() { phase=Phase.HELD; setDirty(); }

        private boolean atStore(Container store,CompoundTag data) {
            return running.get(binding.order())==this && (!(store instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest)
                    || binding.store().equals(chest.getBlockPos()) && data==chest.getPersistentData());
        }

        // Plan the entire basket against a detached image before mutating a single real slot.
        boolean collect(Container store,CompoundTag data,BiPredicate<ItemStack,String> valid,@Nullable KitchenAccess access) {
            if (phase!=Phase.PICKUP || !atStore(store,data) || !matches(data,binding,phase)) return waitFor("Сверьте заказ и сундук кухни");
            int n=store.getContainerSize();
            var image=FarmInventory.copy(store,n,ignored->-1);
            boolean localBatch=access!=null && binding.local() && binding.fromPot()==null;
            var level=localBatch?(ServerLevel)access.pot().getLevel():null;
            var heat=localBatch?KitchenTfc.fire(access.pot(),level):Fire.ADD;
            var basket=basket(image,n,binding.local(),binding.count(),binding.fromPot()!=null,valid,heat);
            if (!basket.missing().isEmpty()) return waitFor(KitchenReadiness.shortage(basket.missing()));
            KitchenWater plan=KitchenWater.FULL;
            if (localBatch) {
                try { plan=KitchenWater.take(access.pot(),image,n); }
                catch (IllegalArgumentException unavailable) { return waitFor(unavailable.getMessage()); }
                if (!KitchenTfc.recipe(level,access.pot(),basket.items(),plan,heat,true))
                    return waitFor("Проверьте рецепт, воду, топливо и защиту котелка от дождя");
            }
            var changes=image.changes(store,lookup);
            hold();
            image.apply(store,changes,lookup);
            water=plan;
            fire=heat;
            cargo.addAll(basket.items());
            advance(data,Phase.LOAD);
            return true;
        }

        boolean deliver(Container store, CompoundTag data) {
            if (phase!=Phase.RETURN || !atStore(store,data) || !matches(data,binding,phase)) return false;
            int n=store.getContainerSize();
            var image=FarmInventory.copy(store,n,ignored->-1);
            int next=0,index=0;
            for (var serving:cargo) {
                while (next<n && (!image.get(next).isEmpty() || !store.canPlaceItem(next,serving))) next++;
                if (next==n) return false;
                var prepared=serving.copy();
                if (binding.reservation()!=null) RestaurantCounter.identify(prepared,binding.reservation().at(index++));
                image.put(prepared,next,next+1);
                next++;
            }
            var plates=image.changes(store,lookup);
            var changes=plates;
            if (water.carried()) {
                while (next<n && (!image.get(next).isEmpty() || !store.canPlaceItem(next,water.bucket()))) next++;
                if (next==n) return false;
                image.put(water.bucket().copy(),next,next+1);
                changes=image.changes(store,lookup);
            }
            hold();
            image.apply(store,changes,lookup);
            RestaurantCounter.prepare(data,binding.order(),plates,binding.reservation());
            water=KitchenWater.FULL;
            cargo.clear();
            advance(data,Phase.DONE);
            return true;
        }

        private boolean valid() {
            if (phase==Phase.HELD) return true;
            if (cargo.stream().anyMatch(s->s.getCount()!=1)) return false;
            return switch (phase) {
                case PICKUP -> cargo.isEmpty();
                case LOAD -> {
                    if (binding.fromPot()!=null) yield cargo.size()==1 && KitchenTfc.plainBowl(cargo.getFirst());
                    if (cargo.size()!=(fire==Fire.ADD?4:3)+binding.count()) yield false;
                    if (binding.single() && !KitchenTfc.plainBowl(cargo.getLast())) yield false;
                    for (int i=0;i<cargo.size();i++) {
                        int input=fire!=Fire.ADD && i>=3?i+1:i;
                        if (!KitchenTfc.is(cargo.get(i),KitchenTfc.INPUTS.get(input))) yield false;
                    }
                    yield true;
                }
                case IGNITE,COOK,RETURN -> binding.single() ? cargo.size()==1 && (phase==Phase.RETURN
                        ? KitchenTfc.is(cargo.getFirst(),KitchenTfc.SOUP)
                        : binding.fromPot()==null && KitchenTfc.plainBowl(cargo.getFirst())) : cargo.size()==2
                        && KitchenTfc.is(cargo.getFirst(),phase==Phase.RETURN ? KitchenTfc.SOUP : KitchenTfc.BOWL)
                        && (KitchenTfc.is(cargo.getLast(),phase==Phase.IGNITE ? KitchenTfc.BOWL : KitchenTfc.SOUP)
                        || phase==Phase.COOK && KitchenTfc.is(cargo.getLast(),KitchenTfc.BOWL));
                default -> false;
            };
        }
    }

    record Basket(List<ItemStack> items,List<String> missing) {}

    static Basket basket(FarmInventory image,int n,boolean local,int count,boolean refill,
                         BiPredicate<ItemStack,String> valid) {
        return basket(image,n,local,count,refill,valid,Fire.ADD);
    }

    static Basket basket(FarmInventory image,int n,boolean local,int count,boolean refill,
                         BiPredicate<ItemStack,String> valid,Fire fire) {
        var result=new ArrayList<ItemStack>();
        var missing=new ArrayList<String>();
        var inputs=KitchenTfc.INPUTS.subList(refill ? 4 : 0,4+count);
        for (String id:inputs) {
            if (fire!=Fire.ADD && id.equals(KitchenTfc.INPUTS.get(3))) continue;
            ItemStack item;
            if (local && id.startsWith("tfc:food/")) item=KitchenVessel.ingredient(image,n,id,valid);
            else {
                int i=0;
                while (i<n && (!valid.test(image.get(i),id)
                        || count==1 && id.equals(KitchenTfc.BOWL) && !KitchenTfc.plainBowl(image.get(i)))) i++;
                item=i<n?image.takeGoods(i,1):ItemStack.EMPTY;
            }
            if (item.getCount()!=1 || !valid.test(item,id)) missing.add(id);
            else result.add(item);
        }
        // A partial plan is diagnostic only. Never hand off its items as a complete basket.
        return missing.isEmpty()?new Basket(result,List.of()):new Basket(List.of(),missing);
    }

    private static CompoundTag write(Binding b, Phase p) {
        var t=new CompoundTag();
        t.putUUID("Order",b.order());
        t.putUUID("Town",b.town());
        t.putUUID("Owner",b.owner());
        t.putUUID("Cook",b.cook());
        t.putUUID("Vacancy",b.vacancy());
        t.putLong("Core",b.core().asLong());
        t.putLong("Pot",b.pot().asLong());
        t.putLong("Store",b.store().asLong());
        if (b.local()) t.putBoolean("Local",true);
        if (b.fromPot()!=null) t.putUUID("FromPot",b.fromPot());
        if (b.reservation()!=null) t.put("Reservation",b.reservation().write());
        t.putString("Phase",p.name());
        return t;
    }

    @Override CompoundTag encode(CompoundTag root) {
        var jobs=new ListTag();
        for (var r : closed.values()) {
            var row=write(r.binding,r.phase);
            int mask=issued.getOrDefault(r.binding.order(),0);
            if (mask!=0) row.putInt("Issued",mask);
            int waste=discarded.getOrDefault(r.binding.order(),0);
            if (waste!=0) row.putInt("Discarded",waste);
            pots.write(r.binding,row);
            jobs.add(row);
        }
        for (var run:running.values()) {
            var row=write(run.binding,run.phase);
            run.writeBatch(row);
            var list=new ListTag();
            for (var s:run.cargo) list.add(s.save(lookup));
            row.put("Cargo",list);
            jobs.add(row);
        }
        root.put("Orders",jobs);
        return root;
    }

    static KitchenJob load(CompoundTag root, HolderLookup.Provider lookup) {
        var job=new KitchenJob(lookup);
        try {
            header(root);
            for (var entry : rows(root,"Orders",LIMIT)) {
                var t=(CompoundTag)entry;
                var b=new Binding(t.getUUID("Order"),t.getUUID("Town"),t.getUUID("Owner"),t.getUUID("Cook"),
                        t.getUUID("Vacancy"),BlockPos.of(number(t,"Core")),BlockPos.of(number(t,"Pot")),BlockPos.of(number(t,"Store")),t.getBoolean("Local"),
                        t.contains("Reservation") ? Supper.Reservation.read(t.getCompound("Reservation")) : null,
                        t.hasUUID("FromPot") ? t.getUUID("FromPot") : null);
                var phase=Phase.valueOf(t.getString("Phase"));
                if (t.contains("Issued")) {
                    int mask=t.getInt("Issued");
                    if (mask<1 || b.reservation()==null || mask>b.reservation().mask() || phase!=Phase.DONE)
                        throw new IllegalArgumentException("invalid kitchen sale");
                    job.issued.put(b.order(),mask);
                }
                if (t.contains("Discarded")) {
                    int mask=t.getInt("Discarded");
                    if (mask<1 || b.reservation()==null || mask>b.reservation().mask() || phase!=Phase.DONE || (job.resolved(b.order())&mask)!=0)
                        throw new IllegalArgumentException("invalid kitchen write-off");
                    job.discarded.put(b.order(),mask);
                }
                if (job.running.containsKey(b.order()) || job.closed.containsKey(b.order())) throw new IllegalArgumentException("duplicate order");
                if (b.fromPot()!=null) {
                    var original=job.closed.get(b.fromPot());
                    if (original==null || !original.binding().single() || original.binding().fromPot()!=null
                            || original.phase()!=Phase.DONE || !b.sameKitchen(original.binding())
                            || job.resolved(b.fromPot())!=1)
                        throw new IllegalArgumentException("unproven kitchen remainder");
                }
                if (phase==Phase.DONE || phase==Phase.CANCELLED) {
                    if (!job.running.isEmpty()) throw new IllegalArgumentException("closed order after active order");
                    job.indexTickets(b);
                    if (phase==Phase.DONE) job.pots.restore(b,t);
                    job.closed.put(b.order(),new Receipt(b,phase));
                } else {
                    var run=job.start(b,phase);
                    if (t.contains("Ingredients")) {
                        if (!b.local() || b.fromPot()!=null || phase!=Phase.IGNITE && phase!=Phase.COOK && phase!=Phase.HELD
                                || !(t.get("Ingredients") instanceof ListTag inputs) || !KitchenTfc.validIngredients(inputs))
                            throw new IllegalArgumentException("invalid kitchen batch");
                        run.ingredients=inputs.copy();
                    }
                    for (var item:rows(t,"Cargo",44)) run.cargo.add(ItemStack.parse(lookup,item).orElseThrow());
                    if (t.contains("Water") || t.contains("InitialFire")) {
                        if (!b.local() || b.fromPot()!=null) throw new IllegalArgumentException("invalid local supplies");
                        if (t.contains("Water")) run.water=KitchenWater.read(t.getCompound("Water"),lookup,phase);
                        if (t.contains("InitialFire")) {
                            if (phase!=Phase.LOAD && phase!=Phase.HELD) throw new IllegalArgumentException("invalid fire stage");
                            run.fire=Fire.valueOf(t.getString("InitialFire"));
                        }
                    }
                    if (!run.valid()) throw new IllegalArgumentException("invalid cargo");
                    if (t.contains("FuelStep")) {
                        if (run.ingredients==null || phase!=Phase.HELD && (phase!=Phase.COOK || run.served()!=0))
                            throw new IllegalArgumentException("unexpected fuel trip");
                        run.fuel.read(t,lookup);
                    }
                }
            }
            if (!job.save(new CompoundTag(),lookup).equals(root)) throw new IllegalArgumentException("noncanonical kitchen receipt");
        } catch (RuntimeException error) {
            job.quarantine(root,error);
        }
        return job;
    }
}
