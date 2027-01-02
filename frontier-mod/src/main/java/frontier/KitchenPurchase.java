package frontier;

import frontier.DiningRoom.Counter;
import frontier.KitchenTrade.Quote;
import frontier.KitchenTarget.Plan;
import frontier.KitchenTarget.Balance;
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
    private final Map<BlockPos,Plan> plans=new LinkedHashMap<>();
    private final Map<BlockPos,String> notes=new LinkedHashMap<>();
    private int rotation;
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

    private static long claims(Context c,Counter point) {
        return MealClaims.town(c.actor(),point.town()).stream()
                .filter(claim->claim.store().equals(point.store())).mapToLong(MealClaims.Claim::amount).sum();
    }

    private static long cash(ChestBlockEntity till) {
        return FarmInventory.copy(till,till.getContainerSize(),KitchenTrade::spur).balance(0);
    }

    private static void budget(Context c,Counter point,Quote quote,ChestBlockEntity till) {
        long claims=claims(c,point);
        if (claims==0) return;
        long coins=cash(till);
        require(covered(coins,quote.total(),claims),"На возвраты нужны ещё "+claims+" spur. Пополните кассу");
    }

    private Plan checked(Counter point,ChestBlockEntity till) {
        var plan=plans.get(point.store());
        var stamp=till.getPersistentData().get(KitchenTarget.KEY);
        require(plan==null?stamp==null:plan.point().equals(point) && plan.save().equals(stamp),KitchenTarget.HELD);
        return plan;
    }

    private void replace(Plan plan,ChestBlockEntity till) {
        var store=plan.point().store();
        if (plan.enabled()) {
            require(plans.containsKey(store) || plans.size()<LIMIT,"Список кухонь заполнен");
            plans.put(store,plan);
            plan.stamp(till);
        } else {
            plans.remove(store);
            till.getPersistentData().remove(KitchenTarget.KEY);
            till.setChanged();
        }
        notes.remove(store);
        changed();
    }

    static void retire(ServerLevel l,BlockPos store) {
        var b=get(l);
        if (b.plans.remove(store)!=null) {
            b.notes.remove(store);
            b.changed();
        }
    }

    // One counter has at most one open trip. Rolling over counts an unpaid reservation
    // against the new period until it is bought or released. A return is never a sale.
    Balance balance(Counter point,long period) {
        long spent=0,reserved=0;
        for (var r:orders.values()) if (r.point().equals(point)) {
            if (r.paidPeriod==period && r.wallet.bought()) spent+=r.wallet.quote().total();
            if (r.wallet.reserved()) reserved+=r.wallet.quote().total();
        }
        return new Balance(period,spent,reserved);
    }

    static void target(Context c,Counter point,FactoriaCoreMenu menu,LandBook.Request q,CompoundTag out) {
        var l=c.level();
        var b=get(l);
        b.mutable();
        var previous=menu.targetOffer;
        menu.targetOffer=null;
        require(!b.busy && q.id().equals(LandBook.NONE),KitchenTarget.CHANGED);
        var till=kitchen(c,point).store();
        var plan=b.checked(point,till);
        var stock=KitchenStockTarget.inspect(l,till);
        long now=l.getGameTime();
        var balance=b.balance(point,now/24000L);
        if (q.action()==LandBook.Action.FARM_TARGET_SET) {
            require(previous!=null && previous.matches(q,point,plan,now,till),KitchenTarget.CHANGED);
            var proposed=KitchenTarget.decode(point,menu.corePos(),q.choice());
            require(!proposed.enabled() || balance.reserved()==0
                    || balance.spent()+balance.reserved()<=proposed.limit(),
                    "Сначала отзовите рейс или выберите лимит с учётом брони");
            b.replace(proposed,till);
            plan=proposed.enabled()?proposed:null;
        } else {
            require(q.action()==LandBook.Action.FARM_TARGET_VIEW && q.choice()==0 && q.revision()==0,KitchenTarget.CHANGED);
            long nonce=UUID.randomUUID().getLeastSignificantBits();
            menu.targetOffer=new KitchenTarget.Offer(point,plan,balance.period(),nonce,now+1200,
                    new java.lang.ref.WeakReference<>(till));
            out.putLong("Signature",nonce);
        }
        out.putLong("Period",balance.period());
        out.putInt("Batches",plan==null?0:plan.batches());
        out.putInt("Limit",plan==null?0:plan.limit());
        out.putBoolean("Paused",plan!=null && plan.paused());
        out.putInt("Carrots",stock.carrots());
        out.putInt("Cabbages",stock.cabbages());
        out.putLong("Spent",balance.spent());
        out.putLong("Reserved",balance.reserved());
        String reason;
        if (active(c,point)!=null) reason=status(c,point);
        else if (plan==null) reason="Автозакупки отключены";
        else if (plan.paused()) reason="Пауза. Проверьте проход и возобновите пополнение";
        else if (stock.batches()>=plan.batches()) reason="Запас собран";
        else if (balance.available(plan)<FreeFarmCounter.TERMS.unitSpur()) reason=KitchenTarget.OVER;
        else if (!shift(l)) reason="Ждём рабочей смены";
        else reason=b.notes.getOrDefault(point.store(),"Повар проверит предложения фермеров");
        out.putString("Status",reason);
    }

    private String replenish(ServerLevel l,Plan plan) {
        var point=plan.point();
        var last=latest.get(point.store());
        if (last!=null && last.open()) return "";
        var actor=l.players().stream().filter(a->a.getUUID().equals(point.owner())).findFirst().orElse(null);
        if (actor==null) return "Ждём владельца";
        var c=WarehousePlan.access(actor,plan.core());
        var till=kitchen(c,point).store();
        require(plan.equals(checked(point,till)),KitchenTarget.HELD);
        var stock=KitchenStockTarget.inspect(l,till);
        if (stock.batches()>=plan.batches()) return "Запас собран";
        if (stock.spaces()==0) return "Освободите место в прилавке";
        long limit=balance(point,l.getGameTime()/24000L).available(plan);
        if (stock.affordable(plan.batches(),Long.MAX_VALUE)==0) return "Нужно место под овощи для одной варки";
        if (stock.affordable(plan.batches(),limit)==0) return KitchenTarget.OVER;
        long available=Math.min(limit,cash(till)-claims(c,point));
        if (stock.affordable(plan.batches(),available)==0) return "Пополните кассу монетами spur сверх суммы возвратов";
        var lots=KitchenStockTarget.offers(c,point,stock,plan.batches(),available);
        String reason="Ждём подходящую партию овощей";
        for (var quote:lots) {
            UUID worker;
            try {worker=select(c,point,quote);}
            catch (IllegalArgumentException unavailable) {reason=unavailable.getMessage();continue;}
            send(c,UUID.randomUUID(),point,quote,worker,plan.batches());
            return "";
        }
        return reason;
    }

    private void restock(ServerLevel l) {
        // Bound scans of physical inventories and F2 ledgers, alternating kitchens if they share a keeper.
        var active=plans.values().stream().filter(p->!p.paused()).toList();
        if (active.isEmpty()) return;
        int n=Math.min(4,active.size());
        for (int i=0;i<n;i++) {
            var plan=active.get((rotation+i)%active.size());
            var store=plan.point().store();
            try {notes.put(store,replenish(l,plan));}
            catch (RuntimeException unavailable) {
                if (quarantined()) return;
                String reason=unavailable instanceof IllegalArgumentException || unavailable instanceof IllegalStateException
                        ? unavailable.getMessage() : null;
                notes.put(store,reason==null?"Проверьте доступ к кухне":reason);
            }
        }
        rotation=(rotation+(n==active.size()?1:n))%active.size();
    }

    static UUID select(Context c,Counter point,Quote quote) {
        require(!PizzaOrders.locked(c.level(),point.cook(),point.store()),"Дождитесь выдачи пиццы");
        var b=get(c.level());
        b.mutable();
        require(!b.busy && b.orders.size()<LIMIT && b.workers.size()<OPEN,"Журнал закупок занят или заполнен");
        var a=kitchen(c,point);
        var previous=b.latest.get(point.store());
        var stamp=a.store().getPersistentData().get(KEY);
        require(previous==null || !previous.open(),"Дождитесь завершения закупки");
        require(stamp==null?previous==null || !point.equals(previous.point()):previous!=null && previous.proof().equals(stamp),HELD);
        var plan=b.checked(point,a.store());
        require(b.balance(point,c.level().getGameTime()/24000L).available(plan)>=quote.total(),KitchenTarget.OVER);
        require(shift(c.level()),"Закажите закупку в рабочую смену");
        require(farm(c,quote) && quote.equals(KitchenTrade.quote(c.level(),point,quote.farmer(),quote.lot(),quote.count())),CHANGED);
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
        send(c,order,point,quote,worker,0);
    }

    private static void send(Context c,UUID order,Counter point,Quote quote,UUID worker,int target) {
        var b=get(c.level());
        require(!LandBook.NONE.equals(order) && !b.orders.containsKey(order)
                && select(c,point,quote).equals(worker) && SettlementService.checkEvidence(c.level(),c.town(),false),CHANGED);
        var a=kitchen(c,point);
        var r=new Run(KitchenTrade.create(order,point,quote),worker,c.town().resident(worker).vacancy(),c.core().getBlockPos());
        r.target=target;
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
            var plan=b.checked(point,till);
            if (r.target!=0 && plan!=null && plan.enabled() && !plan.paused()) b.replace(plan.pause(),till);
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
        int attempts,target;
        long paidPeriod=-1;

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
            if (target!=0) n.putInt("Target",target);
            if (paidPeriod>=0) n.putLong("PaidPeriod",paidPeriod);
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
            if (w.reserved() && ++r.attempts>=60) {
                // A blocked aisle must not generate a new reservation every minute.
                if (r.target!=0) {
                    var plan=checked(p,till);
                    if (plan!=null && !plan.paused()) replace(plan.pause(),till);
                }
                release(c,r,till,"Нет прохода. Освободите путь");
            }
            return;
        }
        require(access.mob().onGround() && access.mob().distanceToSqr(Vec3.atCenterOf(target))<=2.25
                && SettlementService.checkEvidence(l,c.town(),false),"Проверьте подход и оплату кладовщика");
        if (w.reserved()) {
            var plan=checked(p,till);
            var balance=balance(p,l.getGameTime()/24000L);
            if (plan!=null && plan.enabled() && balance.spent()+balance.reserved()>plan.limit()) {
                release(c,r,till,KitchenTarget.OVER);
                return;
            }
            if (r.target!=0) {
                int batches=plan!=null && plan.enabled()?Math.min(r.target,plan.batches()):r.target;
                var stock=KitchenStockTarget.inspect(l,till);
                long available=cash(till)+(w.funded()?w.quote().total():0)-claims(c,p);
                if (plan!=null) available=Math.min(available,plan.limit()-balance.spent());
                // The second ingredient may have disappeared while the keeper was walking.
                // Keep its share of the budget and an empty slot even at the last handover.
                if (!KitchenStockTarget.rank(p.store(),stock,batches,available,java.util.List.of(w.quote())).contains(w.quote())) {
                    release(c,r,till,"Запасы или место на кухне изменились");
                    return;
                }
            }
        }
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
            r.paidPeriod=result.receipt().period();
            require(r.paidPeriod==l.getGameTime()/24000L,HELD);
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
        if (b.quarantined() || b.busy) return;
        if (l.getGameTime()%100==0 && !b.plans.isEmpty() && shift(l)) b.restock(l);
        if (b.workers.isEmpty()) return;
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
        if (!plans.isEmpty()) {
            var targets=new ListTag();
            for (var plan:plans.values()) targets.add(plan.save());
            root.put("Targets",targets);
        }
        return root;
    }

    static KitchenPurchase load(CompoundTag root,HolderLookup.Provider lookup) {
        var b=new KitchenPurchase(lookup);
        try {
            header(root);
            if (root.contains("Targets")) for (var n:rows(root,"Targets",LIMIT)) {
                var plan=Plan.read((CompoundTag)n);
                require(plan.enabled() && b.plans.putIfAbsent(plan.point().store(),plan)==null,HELD);
            }
            for (var n:rows(root,"Orders",LIMIT)) {
                var t=(CompoundTag)n;
                var r=new Run(KitchenTrade.read(t.getCompound("Wallet"),lookup),t.getUUID("Worker"),t.getUUID("Job"),
                        BlockPos.of(number(t,"Core")));
                r.target=t.getInt("Target");
                require(r.target>=0 && r.target<=16,HELD);
                if (t.contains("PaidPeriod")) {
                    r.paidPeriod=number(t,"PaidPeriod");
                    require(r.wallet.bought() && r.paidPeriod>=0,HELD);
                }
                require(r.target==0 || !r.wallet.bought() || r.paidPeriod>=0,HELD);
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
