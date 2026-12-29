package frontier;

import frontier.DiningRoom.Counter;
import frontier.KitchenTrade.Quote;
import frontier.KitchenTrade.Wallet;
import frontier.SettlementService.Context;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import static frontier.Territory.require;

/** One signed counter, one municipal carrier and one farm lot. Only the wallet holds cargo.
 * The counter stamp identifies the last transition. A torn transition requires reconciliation. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
final class KitchenPurchase extends SettlementData {
    static final String KEY="FrontierKitchenPurchase";
    private static final String HELD="Закупка · нужна сверка кассы, заказа и журнала фермера";
    private static final String CHANGED="Условия закупки изменились. Снова проверьте смету";
    private static final int LIMIT=4096,OPEN=32;
    private final HolderLookup.Provider lookup;
    private final Map<UUID,Run> orders=new LinkedHashMap<>(),workers=new LinkedHashMap<>();
    private final Map<BlockPos,Run> latest=new LinkedHashMap<>();
    private boolean busy;

    private KitchenPurchase(HolderLookup.Provider lookup) {this.lookup=lookup;}

    private static KitchenPurchase get(ServerLevel level) {
        require(level.getServer().isSameThread(),"Нужен серверный поток");
        return get(level,"frontier_kitchen_purchase",()->new KitchenPurchase(level.registryAccess()),KitchenPurchase::load);
    }

    static boolean pending(ServerLevel level,UUID worker) {
        var b=get(level);
        return b.quarantined() || b.workers.containsKey(worker);
    }

    static boolean walking(ServerLevel level,UUID worker) {
        var b=get(level);
        var r=b.workers.get(worker);
        return !b.quarantined() && r!=null && r.onDuty(level);
    }

    static boolean locked(ServerLevel level,UUID resident) {
        var b=get(level);
        return b.quarantined() || b.workers.containsKey(resident)
                || b.workers.values().stream().anyMatch(r->r.point().cook().equals(resident));
    }

    private static void owner(Context c,Counter point) {
        require(c.town().id().equals(point.town()) && c.town().owner().equals(point.owner())
                && c.actor().getUUID().equals(point.owner()) && c.actor().serverLevel()==c.level()
                && c.town().core()==c.core().getBlockPos().asLong(),"Нужен владелец прилавка");
    }

    private static Run visible(Context c,Counter point) {
        owner(c,point);
        var b=get(c.level());
        b.mutable();
        var r=b.latest.get(point.store());
        return r!=null && point.equals(r.point())?r:null;
    }

    static UUID active(Context c,Counter point) {
        var r=visible(c,point);
        return r!=null && r.open()?r.wallet.order():null;
    }

    static boolean cancellable(Context c,Counter point) {
        var r=visible(c,point);
        return r!=null && r.cancellable();
    }

    static String status(Context c,Counter point) {
        if (get(c.level()).quarantined()) return HELD;
        var r=visible(c,point);
        if (r==null) return "";
        if (r.held || r.changing || r.wallet.held()) return HELD;
        var q=r.wallet.quote();
        String phase=r.wallet.delivered()?(r.wallet.bought()?"Доставлено":"Отменено")
                :r.wallet.bought()?"Везёт покупку":r.wallet.cancelled()?"Возвращает деньги"
                :r.cancel?"Снимает бронь":r.wallet.funded()?"Идёт к фермеру":"Бронь · идёт за деньгами";
        var crop="tfc:food/carrot".equals(q.item())?FieldCrop.CARROT:FieldCrop.CABBAGE;
        return phase+" · "+crop.label+" × "+q.count()+" · "+q.total()+" spur"
                +(r.reason.isBlank()?"":" · "+r.reason);
    }

    private static KitchenAccess kitchen(Context c,Counter point) {
        owner(c,point);
        var l=c.level();
        var b=new KitchenAccess.Binding(point.seal(),point.town(),point.owner(),point.cook(),point.vacancy(),
                c.core().getBlockPos(),point.pot(),point.store(),true);
        require(point.equals(DiningRoom.registered(l,point.store()))
                && DiningRoom.open(l,point.town(),point.cook(),point.store()),"Откройте прежний именной прилавок");
        var a=KitchenAccess.check(l,b,c.actor(),true);
        require(a!=null && a.store().canOpen(c.actor()),"Проверьте повара, кухню и доступ к кассе");
        return a;
    }

    private static boolean farm(Context c,Quote q) {
        var person=c.town().independent(q.farmer());
        var l=c.level();
        var p=q.work();
        return person!=null && person.work()==p.asLong() && q.farmer().equals(person.lotOwner())
                && l.hasChunkAt(p) && l.getWorldBorder().isWithinBounds(p) && l.mayInteract(c.actor(),p)
                && CourierAccess.permitted(l,c.actor(),new BlockPos[]{p})
                && l.getBlockEntity(p) instanceof ChestBlockEntity box && !box.isRemoved()
                && SettlementImmigration.owns(box.getPersistentData(),q.farmer());
    }

    private static boolean shift(ServerLevel l) {
        return ResidentRoutinePolicy.get().phase(l.getDayTime()).activity()==ResidentRoutinePolicy.Activity.WORK;
    }

    private static CourierAccess carrier(Context c,Counter point,Quote q,UUID worker,UUID job,ChestBlockEntity till) {
        var l=c.level();
        var t=c.town();
        var v=t.vacancy(job);
        var payroll=SettlementPayroll.get(l);
        require(t.municipal(worker,job) && t.resident(worker).missingSince()==-1 && v!=null
                && "warehouse_keeper".equals(v.role()) && SettlementService.available(l,v)
                && !payroll.quarantined() && !payroll.held(t.core()) && !MunicipalLunch.pending(l,worker)
                && WarehouseVisit.paid(payroll.account(worker),t.core(),SettlementService.day(l)),
                "Нужен свободный муниципальный кладовщик с оплаченной сменой");
        TerritoryGuard.workplace(c,BlockPos.of(v.work()));
        var found=EasyNpcBridge.find(worker,l);
        require(found.ok() && found.handle()!=null && EasyNpcBridge.owned(SettlementService.identity(l,t,worker),l,found.handle())
                && EasyNpcBridge.entity(found.handle()) instanceof Mob,"Проверьте кладовщика");
        var mob=(Mob)EasyNpcBridge.entity(found.handle());
        var pos=mob.blockPosition();
        require(l.getEntity(worker)==mob && mob.isAlive() && !mob.isPassenger() && !mob.isRemoved()
                && pos.getY()==point.store().getY() && l.mayInteract(c.actor(),pos)
                && CourierAccess.permitted(l,c.actor(),new BlockPos[]{pos}),"Нужен доступ к кладовщику на уровне прилавка");
        var binding=new CourierAccess.Binding(t.id(),t.owner(),c.core().getBlockPos(),t.owner(),worker,
                SettlementResidency.Form.MUNICIPAL,job,point.store(),q.work());
        // CourierWalk uses identity and the core. It gets no inventory authority over the farmer's private chest.
        return new CourierAccess(binding,mob,till,null);
    }

    // Already returned meals have first claim on the actual till, even while a replacement is possible.
    static boolean covered(long coins,long purchase,long claims) {
        return purchase>0 && claims>=0 && coins>=purchase && coins-purchase>=claims;
    }

    private static void budget(Context c,Counter point,Quote quote,ChestBlockEntity till) {
        long claims=MealClaims.town(c.actor(),point.town()).stream()
                .filter(claim->claim.store().equals(point.store())).mapToLong(MealClaims.Claim::amount).sum();
        if (claims==0) return;
        long coins=FarmInventory.copy(till,till.getContainerSize(),stack->{
            int d=Restaurant.denomination(stack);
            return d>=0 && PayrollPlan.VALUES[d]==1 ? d : -1;
        }).balance(0);
        require(covered(coins,quote.total(),claims),"На возвраты нужны ещё "+claims+" spur. Пополните кассу");
    }

    static UUID select(Context c,Counter point,Quote quote) {
        var b=get(c.level());
        b.mutable();
        require(!b.busy && b.orders.size()<LIMIT && b.workers.size()<OPEN,"Журнал закупок занят или заполнен");
        var a=kitchen(c,point);
        var previous=b.latest.get(point.store());
        var stamp=a.store().getPersistentData().get(KEY);
        require(previous==null || !previous.open(),"Дождитесь завершения закупки");
        require(stamp==null?previous==null || !point.equals(previous.point()):previous!=null && previous.proof().equals(stamp),HELD);
        require(shift(c.level()),"Закажите закупку в рабочую смену");
        require(farm(c,quote) && quote.equals(KitchenTrade.quote(c.level(),point,quote.farmer(),quote.count())),CHANGED);
        KitchenTrade.funds(a.store(),quote);
        budget(c,point,quote,a.store());
        String problem="Наймите муниципального кладовщика";
        for (var r:c.town().residents().stream().sorted(Comparator.comparing(SettlementRoster.Resident::npc)).toList()) {
            var v=c.town().vacancy(r.vacancy());
            if (v==null || !"warehouse_keeper".equals(v.role())) continue;
            try {
                require(!CourierJob.pending(c.level(),r.npc()) && !b.workers.containsKey(r.npc()),"Кладовщик занят");
                carrier(c,point,quote,r.npc(),v.id(),a.store());
                return r.npc();
            } catch (IllegalArgumentException|IllegalStateException unavailable) {problem=unavailable.getMessage();}
        }
        throw new IllegalArgumentException(problem);
    }

    static void send(Context c,UUID order,Counter point,Quote quote,UUID worker) {
        var b=get(c.level());
        require(!LandBook.NONE.equals(order) && !b.orders.containsKey(order)
                && select(c,point,quote).equals(worker) && SettlementService.checkEvidence(c.level(),c.town(),false),CHANGED);
        var a=kitchen(c,point);
        var r=new Run(KitchenTrade.create(order,point,quote),worker,c.town().resident(worker).vacancy(),c.core().getBlockPos());
        require(r.seen.observe(c.level(),a),CHANGED);
        b.busy=true;
        try {
            var old=b.latest.get(point.store());
            var priorStamp=a.store().getPersistentData().get(KEY);
            b.add(r);
            b.begin(r,a.store());
            var result=r.wallet.reserve(c.level());
            if (!r.wallet.reserved() && !r.wallet.held() && !"HELD".equals(result.status())) {
                // A definite refusal made no transfer. Restore the prior closed receipt.
                b.orders.remove(order);
                b.workers.remove(worker);
                b.latest.remove(point.store());
                if (old!=null) b.latest.put(point.store(),old);
                if (priorStamp==null) a.store().getPersistentData().remove(KEY);
                else a.store().getPersistentData().put(KEY,priorStamp);
                a.store().setChanged();
                b.changed();
                throw new IllegalArgumentException("Партия недоступна. Обновите смету");
            }
            require(r.wallet.reserved() && accepted(result),HELD);
            b.commit(r,a.store());
        } catch (RuntimeException error) {
            if (b.orders.containsKey(order)) b.hold(r);
            throw error;
        } finally {b.busy=false;}
    }

    static void cancel(Context c,Counter point,UUID order) {
        var b=get(c.level());
        var r=visible(c,point);
        require(!b.busy && r!=null && r.wallet.order().equals(order) && r.cancellable(),
                "Отмена возможна только до выкупа");
        b.busy=true;
        try {
            var till=b.confirm(c,r);
            b.release(c,r,till,"Отмена владельцем");
        } finally {b.busy=false;}
    }

    private static boolean accepted(FarmMarket.Result result) {
        return "OK".equals(result.status()) || "REPLAY".equals(result.status());
    }

    private static final class Run {
        final Wallet wallet;
        final UUID worker,job;
        final BlockPos core;
        final KitchenAccess.Witness seen=new KitchenAccess.Witness();
        final CourierWalk walk=new CourierWalk();
        boolean changing,cancel,held,verified;
        String reason="";
        int attempts;

        Run(Wallet wallet,UUID worker,UUID job,BlockPos core) {
            this.wallet=wallet;
            this.worker=worker;
            this.job=job;
            this.core=core.immutable();
            require(!worker.equals(point().cook()) && !worker.equals(wallet.quote().farmer())
                    && !worker.equals(LandBook.NONE) && !job.equals(LandBook.NONE)
                    && !core.equals(point().store()) && !job.equals(point().vacancy()),HELD);
            // Reject invalid horizontal route geometry on load too.
            new CourierAccess.Binding(point().town(),point().owner(),core,point().owner(),worker,
                    SettlementResidency.Form.MUNICIPAL,job,point().store(),wallet.quote().work());
        }

        Counter point() {return wallet.point();}
        boolean open() {return held || changing || wallet.held() || !wallet.delivered();}
        boolean onDuty(ServerLevel l) {
            if (held || changing || wallet.held() || wallet.delivered() || cancel && wallet.reserved()) return false;
            var phase=ResidentRoutinePolicy.get().phase(l.getDayTime()).activity();
            return phase==ResidentRoutinePolicy.Activity.WORK || phase==ResidentRoutinePolicy.Activity.FOOD
                    && (wallet.bought() || wallet.cancelled());
        }
        boolean cancellable() {return !held && !changing && !cancel && !wallet.held() && wallet.reserved() && !wallet.bought();}
        CompoundTag proof() {
            var n=new CompoundTag();
            n.putUUID("Order",wallet.order());
            n.putUUID("Worker",worker);
            n.putUUID("Job",job);
            n.putLong("Core",core.asLong());
            n.put("Counter",point().write());
            n.put("Quote",wallet.quote().save());
            n.putBoolean("Changing",changing);
            n.putBoolean("Cancel",cancel);
            n.putBoolean("Reserved",wallet.reserved());
            n.putBoolean("Funded",wallet.funded());
            n.putBoolean("Bought",wallet.bought());
            n.putBoolean("Cancelled",wallet.cancelled());
            n.putBoolean("Delivered",wallet.delivered());
            return n;
        }
        void stamp(ChestBlockEntity box) {
            box.getPersistentData().put(KEY,proof());
            box.setChanged();
        }

        CompoundTag save(HolderLookup.Provider lookup) {
            var n=proof();
            n.put("Wallet",wallet.save(lookup));
            n.putBoolean("Held",held);
            return n;
        }
    }

    private void add(Run r) {
        var old=latest.get(r.point().store());
        require(orders.size()<LIMIT && (old==null || !old.open()) && !orders.containsKey(r.wallet.order()),HELD);
        if (r.open()) {
            require(workers.size()<OPEN && !workers.containsKey(r.worker),HELD);
            workers.put(r.worker,r);
        }
        orders.put(r.wallet.order(),r);
        latest.put(r.point().store(),r);
    }

    private void hold(Run r) {
        r.walk.stop();
        r.held=true;
        changed();
    }

    private ChestBlockEntity confirm(Context c,Run r) {
        var a=kitchen(c,r.point());
        if (!r.seen.observe(c.level(),a) || !r.proof().equals(a.store().getPersistentData().get(KEY))) {
            hold(r);
            throw new IllegalStateException(HELD);
        }
        return a.store();
    }

    private void begin(Run r,ChestBlockEntity till) {
        r.changing=true;
        r.stamp(till);
        changed();
    }

    private void commit(Run r,ChestBlockEntity till) {
        require(!r.wallet.held() && !till.isRemoved(),HELD);
        r.changing=false;
        r.stamp(till);
        r.attempts=0;
        if (!r.open()) workers.remove(r.worker);
        changed();
    }

    private void release(Context c,Run r,ChestBlockEntity till,String reason) {
        r.walk.stop();
        r.cancel=true;
        r.reason=reason;
        begin(r,till);
        try {
            var result=r.wallet.cancel(c.level());
            require(!"HELD".equals(result.status()) && (accepted(result)?r.wallet.cancelled():r.wallet.reserved()),HELD);
            if (!r.wallet.cancelled()) r.reason="Проверьте доступ к фермерской лавке для снятия брони";
            commit(r,till);
        } catch (RuntimeException dispute) {
            hold(r);
            throw dispute;
        }
    }

    private void advance(ServerLevel l,Run r) {
        if (r.held || r.changing || r.wallet.held()) return;
        var p=r.point();
        var w=r.wallet;
        var owner=l.players().stream().filter(a->a.getUUID().equals(p.owner())).findFirst().orElse(null);
        if (owner==null) {
            r.walk.stop();
            r.reason="Ждём владельца";
            return;
        }
        var c=WarehousePlan.access(owner,r.core);
        var till=confirm(c,r);
        if (!r.verified) {
            try {w.check(l);}
            catch (IllegalStateException disputed) {hold(r);return;}
            r.verified=true;
        }
        if (w.reserved() && (r.cancel || !farm(c,w.quote()) || l.getGameTime()%100==0 && !w.available(l))) {
            if (!r.cancel || l.getGameTime()%100==0)
                release(c,r,till,r.cancel?r.reason:"Лавка или свежая партия недоступна");
            return;
        }
        if (!r.onDuty(l)) {
            r.walk.stop();
            r.reason="Ждём рабочей смены";
            return;
        }
        var access=carrier(c,p,w.quote(),r.worker,r.job,till);
        boolean buying=w.reserved() && w.funded();
        var target=buying?w.quote().work():p.store();
        r.reason="";
        if (!r.walk.arrived(l,access,target)) {
            if (w.reserved() && ++r.attempts>=60) release(c,r,till,"Нет прохода. Освободите путь");
            return;
        }
        require(access.mob().onGround() && access.mob().distanceToSqr(Vec3.atCenterOf(target))<=2.25
                && SettlementService.checkEvidence(l,c.town(),false),"Проверьте подход и оплату кладовщика");
        if (w.reserved() && !w.funded()) {
            try {budget(c,p,w.quote(),till);}
            catch (IllegalArgumentException | IllegalStateException unavailable) {
                release(c,r,till,"Проверьте возвраты из кассы");
                return;
            }
        }
        // Wallet operations recheck the farm journal before any transfer.
        begin(r,till);
        if (buying) {
            var result=w.buy(l,access.mob());
            require(!"HELD".equals(result.status()),HELD);
            if (!accepted(result)) {
                require(w.reserved() && !w.bought(),HELD);
                commit(r,till);
                release(c,r,till,"Не удалось выкупить партию");
                return;
            }
            require(w.bought() && !w.reserved(),HELD);
        } else if (w.reserved()) {
            try {w.withdraw(till);}
            catch (IllegalArgumentException refused) {
                require(!w.funded(),HELD);
                commit(r,till);
                release(c,r,till,"Не хватило точной суммы в кассе");
                return;
            }
            require(w.funded(),HELD);
        } else {
            try {w.deposit(till);}
            catch (IllegalArgumentException noRoom) {
                require(!w.delivered(),HELD);
                r.reason="Освободите место в прилавке";
            }
        }
        commit(r,till);
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post e) {
        if (!(e.getLevel() instanceof ServerLevel l) || l.getGameTime()%20!=0) return;
        var b=get(l);
        if (b.quarantined() || b.busy || b.workers.isEmpty()) return;
        b.busy=true;
        try {
            for (var r:java.util.List.copyOf(b.workers.values())) {
                try {b.advance(l,r);}
                catch (RuntimeException problem) {
                    r.walk.stop();
                    if (r.changing || r.wallet.held()) b.hold(r);
                    r.reason=problem.getMessage()==null?"Проверьте доступ":problem.getMessage();
                }
            }
        } finally {b.busy=false;}
    }

    @Override CompoundTag encode(CompoundTag root) {
        var list=new ListTag();
        for (var r:orders.values()) list.add(r.save(lookup));
        root.put("Orders",list);
        return root;
    }

    static KitchenPurchase load(CompoundTag root,HolderLookup.Provider lookup) {
        var b=new KitchenPurchase(lookup);
        try {
            header(root);
            for (var n:rows(root,"Orders",LIMIT)) {
                var t=(CompoundTag)n;
                var r=new Run(KitchenTrade.read(t.getCompound("Wallet"),lookup),t.getUUID("Worker"),t.getUUID("Job"),
                        BlockPos.of(number(t,"Core")));
                r.held=t.getBoolean("Held");
                r.changing=t.getBoolean("Changing");
                r.cancel=t.getBoolean("Cancel");
                // Wallet.read validates and canonicalises TFC food images independently.
                var canonical=t.copy();
                canonical.put("Wallet",r.wallet.save(lookup));
                require(r.save(lookup).equals(canonical) && (!r.cancel || !r.wallet.bought())
                        && (r.held || r.changing || r.wallet.held() || r.wallet.reserved()
                        || r.wallet.bought() || r.wallet.cancelled() && r.cancel),HELD);
                if (r.changing || r.wallet.held()) r.held=true;
                b.add(r);
            }
        } catch (RuntimeException invalid) {b.quarantine(root,invalid);}
        return b;
    }
}
