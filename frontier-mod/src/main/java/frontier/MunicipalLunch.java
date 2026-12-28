package frontier;

import frontier.LunchLedger.Phase;
import frontier.SettlementRoster.Town;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** Municipal workers spend their own paid wages and earned field fees at the local counter. */
public final class MunicipalLunch {
    public record Wallet(long wages,long owed,long surveys,long wageSpent,long surveySpent) {
        public long balance() { return wages+surveys-wageSpent-surveySpent; }
    }
    public record View(UUID worker,UUID meal,UUID receipt,String phase,Wallet wallet) {}
    private MunicipalLunch() {}

    public static boolean pending(ServerLevel level,UUID worker) {
        return SettlementPayroll.get(level).wallet(worker).lunches().pending();
    }

    static KeeperLunch.Diner active(ServerLevel level,Town town,UUID worker) {
        return pending(level,worker) ? new Guest(level,town,worker) : null;
    }

    private static Guest owned(ServerPlayer owner,UUID worker) {
        var level=owner.serverLevel();
        if (!level.getServer().isSameThread() || owner.isSpectator() || !owner.isAlive() || !owner.mayBuild())
            throw new IllegalArgumentException("Нужен владелец");
        var roster=SettlementRoster.get(level);
        roster.mutable();
        var town=roster.townOf(worker);
        if (town==null || !town.owner().equals(owner.getUUID())
                || SettlementService.context(owner,BlockPos.of(town.core()),true).town()!=town)
            throw new IllegalArgumentException("Нужен ваш муниципальный работник");
        var guest=new Guest(level,town,worker);
        guest.workplace();
        guest.verify();
        return guest;
    }

    public static Wallet wallet(ServerPlayer owner,UUID worker) {
        return owned(owner,worker).view();
    }

    public static View request(ServerPlayer owner,UUID meal,UUID worker,UUID receipt) {
        var guest=owned(owner,worker);
        var level=owner.serverLevel();
        var book=guest.lunches();
        for (var r:book.receipts()) if (r.id().equals(receipt)) {
            if (r.reserved() || !r.meal().equals(meal)) throw new IllegalArgumentException("Другой заказ");
            var phase=r==book.receipts().getLast() ? book.phase() : Phase.DONE;
            return new View(worker,meal,receipt,phase.name(),guest.view());
        }
        if (KeeperLunch.find(owner,receipt)!=null || guest.payroll.claimed(receipt))
            throw new IllegalArgumentException("Номер покупки занят");
        long window=KeeperLunch.window(level);
        if (window<0) throw new IllegalArgumentException("Дождитесь перерыва на еду");
        var counter=Restaurant.counter(owner,meal,true,false);
        if (counter.binding().reservation()!=null) throw new IllegalArgumentException("Обе порции забронированы");
        guest.approach(owner,counter);
        var menu=counter.till().inspect(item->KitchenReadiness.detached(level,item));
        if (menu.available()<1) throw new IllegalArgumentException("Нет свежей порции");
        guest.replace(book.begin(receipt,meal,window,menu.price(),guest.balance()));
        return new View(worker,meal,receipt,Phase.WALKING.name(),guest.view());
    }

    private static long bookingWindow(ServerLevel level) {
        var phase=ResidentRoutinePolicy.get().phase(level.getDayTime());
        if (phase.activity()!=ResidentRoutinePolicy.Activity.FOOD && phase.activity()!=ResidentRoutinePolicy.Activity.WORK)
            throw new IllegalArgumentException("Оформите заказ в рабочее время или в перерыв на еду");
        return phase.day()*24000+phase.index();
    }

    private static LunchLedger.Receipt ticket(Guest guest,UUID order) {
        for (var r:guest.lunches().receipts()) if (r.reserved() && r.meal().equals(order)) return r;
        return null;
    }

    private static KitchenAccess.Binding binding(ServerPlayer owner,Guest guest,UUID order) {
        var b=KitchenJob.ordered(owner,order);
        if (!b.town().equals(guest.town.id())
                || !Supper.matchesWorker(owner,order,guest.npc(),b.reservation().first().receipt()))
            throw new IllegalArgumentException("Заказ не принадлежит этому работнику");
        return b;
    }

    private static boolean cancelled(Supper.View v) {
        return v.phase().equals("CANCELLED") || v.discarded()>0 && v.sold()==0;
    }

    /** The worker never walks to an unfinished order or collects a stale ticket as public stock. */
    static String waiting(ServerPlayer owner,UUID worker,LunchLedger.Receipt r) {
        if (!Supper.matchesWorker(owner,r.meal(),worker,r.id())) return "HELD";
        var job=Supper.status(owner,r.meal());
        if (cancelled(job)) return "CANCELLED";
        if (job.sold()!=0) return "HELD";
        if (!job.phase().equals("DONE")) return job.phase();
        return KeeperLunch.window(owner.serverLevel())>=r.window() ? "WALKING" : "WAITING";
    }

    private static View state(ServerPlayer owner,Guest guest,KitchenAccess.Binding b) {
        var job=Supper.status(owner,b.order());
        var r=ticket(guest,b.order());
        String phase;
        if (r==null) phase=cancelled(job) ? "CANCELLED" : "HELD";
        else if (!job.first().equals(r.id())) phase="HELD";
        else {
            var book=guest.lunches();
            var step=r==book.receipts().getLast() ? book.phase() : Phase.DONE;
            phase=step==Phase.WALKING ? waiting(owner,guest.npc(),r) : step.name();
        }
        return new View(guest.npc(),b.order(),job.first(),phase,guest.view());
    }

    public static View status(ServerPlayer owner,UUID worker,UUID order) {
        var guest=owned(owner,worker);
        return state(owner,guest,binding(owner,guest,order));
    }

    /** Called by resident hunger policy only. The caller cannot specify an order, seller, price or purse. */
    public static View choose(ServerPlayer owner,UUID worker) {
        var guest=owned(owner,worker);
        var level=owner.serverLevel();
        var town=guest.town;
        var book=guest.lunches();
        long window=bookingWindow(level);
        if (book.pending()) {
            var r=book.receipts().getLast();
            if (!r.reserved()) throw new IllegalStateException("Дождитесь окончания обеда");
            return state(owner,guest,binding(owner,guest,r.meal()));
        }
        var order=LunchChoice.order(town.id(),worker,window);
        var core=BlockPos.of(town.core());
        if (KitchenJob.known(level,order)) {
            var original=binding(owner,guest,order);
            return place(owner,guest,core,order,original.cook(),original.store(),Supper.EACH,true);
        }
        if (ticket(guest,order)!=null) throw new IllegalStateException("Сверьте билет с журналом кухни");
        if (guest.balance()<Supper.EACH) throw new IllegalArgumentException("Не хватает заработка на обед");
        if (book.receipts().size()>=LunchLedger.LIMIT || !book.receipts().isEmpty()
                && book.receipts().getLast().window()>=window)
            throw new IllegalArgumentException("Проверьте журнал и время последнего обеда");
        KitchenJob.checkLunchHistory(level,town.id(),worker,book);
        var counter=LunchChoice.find(owner,town,worker,chest->guest.access(owner,town.id(),chest.getBlockPos(),chest));
        return place(owner,guest,core,order,counter.cook(),counter.store(),Supper.EACH,true);
    }

    /** Reserve exactly one serving. No charge until the NPC arrives at the counter. */
    public static View order(ServerPlayer owner,BlockPos core,UUID order,UUID worker,UUID cook,BlockPos store,int price) {
        return place(owner,owned(owner,worker),core,order,cook,store,price,false);
    }

    private static View place(ServerPlayer owner,Guest guest,BlockPos core,UUID order,UUID cook,
                              BlockPos store,int price,boolean autonomous) {
        var worker=guest.npc();
        var level=owner.serverLevel();
        if (price!=RestaurantCounter.PRICE || !BlockPos.of(guest.town.core()).equals(core))
            throw new IllegalArgumentException("Проверьте поселение и цену одного обеда");
        boolean known=KitchenJob.known(level,order);
        UUID id;
        if (known) {
            var b=binding(owner,guest,order);
            if (!b.cook().equals(cook) || !b.store().equals(store))
                throw new IllegalArgumentException("Проверьте повара и адрес заказа");
            var job=Supper.status(owner,order);
            if (ticket(guest,order)!=null || cancelled(job) || job.sold()!=0) return state(owner,guest,b);
            // An uncollected kitchen ticket may have survived without the worker's request.
            // Reattach the same ticket on explicit replay. Never recreate stock or pay on replay.
            id=job.first();
        } else {
            if (ticket(guest,order)!=null) throw new IllegalStateException("Нет записи кухни для этого билета");
            id=UUID.randomUUID();
        }
        if (KeeperLunch.find(owner,id)!=null || guest.payroll.claimed(id))
            throw new IllegalArgumentException("Номер покупки занят");
        var next=guest.lunches().begin(id,order,bookingWindow(level),price,guest.balance(),true);
        if (!level.hasChunkAt(store) || !(level.getBlockEntity(store) instanceof ChestBlockEntity chest))
            throw new IllegalArgumentException("Прилавок недоступен");
        guest.access(owner,guest.town.id(),store,chest);
        if (!known) Supper.forWorker(owner,core,order,cook,store,worker,id,price,autonomous);
        var b=binding(owner,guest,order);
        if (!b.reservation().first().receipt().equals(id)) throw new IllegalStateException("Проверьте билет кухни");
        guest.replace(next);
        return state(owner,guest,b);
    }

    public static View cancel(ServerPlayer owner,UUID worker,UUID order) {
        var guest=owned(owner,worker);
        var b=binding(owner,guest,order);
        var book=guest.lunches();
        var r=ticket(guest,order);
        var job=Supper.status(owner,order);
        if (r!=null && (r!=book.receipts().getLast() || book.phase()!=Phase.WALKING || !job.first().equals(r.id())))
            throw new IllegalArgumentException("Покупка уже начата");
        if (!cancelled(job)) {
            if (job.phase().equals("PICKUP")) Supper.cancel(owner,order);
            else if (job.sold()==0 && Supper.discardable(owner,order,1)) Supper.discard(owner,order,1);
            else throw new IllegalArgumentException("Отмена возможна до получения ингредиентов или при подтверждённой порче");
            if (!cancelled(Supper.status(owner,order))) throw new IllegalStateException("Проверьте отмену заказа");
        }
        if (r!=null) {
            KeeperLunch.stop(guest.town,worker);
            guest.replace(book.cancel());
        }
        return state(owner,guest,b);
    }

    private static final class Guest implements KeeperLunch.Diner {
        private final ServerLevel level;
        private final Town town;
        private final UUID worker;
        private final SettlementPayroll payroll;
        private MunicipalWallet wallet;

        Guest(ServerLevel level,Town town,UUID worker) {
            this.level=level;
            this.town=town;
            this.worker=worker;
            this.payroll=SettlementPayroll.get(level);
            this.wallet=payroll.wallet(worker);
        }

        public UUID npc() { return worker; }
        public UUID employer() { return town.owner(); }
        public LunchLedger lunches() { return wallet.lunches(); }

        private SettlementRoster.Vacancy workplace() {
            var r=town.resident(worker);
            var v=r==null ? null : town.vacancy(r.vacancy());
            if (v==null || r.phase()!=SettlementRoster.Phase.HIRED || r.missingSince()!=-1
                    || !LunchChoice.eligible(v.role(),v.workBlock()))
                throw new IllegalArgumentException("Нужен нанятый ремесленник или винокур с жильём и рабочим сундуком");
            return v;
        }

        private void verify() {
            if (!SettlementService.checkEvidence(level,town,false))
                throw new IllegalStateException("Нет подтверждения выплат из казны");
        }

        private SettlementPayroll.Account contract() {
            var a=payroll.account(worker);
            if (a==null || a.core()!=town.core() || payroll.quarantined() || payroll.held(town.core())
                    || wallet!=payroll.wallet(worker) || Territory.get(level).quarantined())
                throw new IllegalStateException("Проверьте ведомость и журнал обходов");
            return a;
        }

        private int surveys() { return Territory.get(level).earnings(town.id(),worker); }
        Wallet view() { return wallet.view(contract(),surveys()); }
        public long balance() {
            verify();
            return view().balance();
        }

        public void replace(LunchLedger next) {
            payroll.updateLunch(contract(),wallet,surveys(),next);
            wallet=payroll.wallet(worker);
        }

        public CourierAccess approach(ServerPlayer owner,Restaurant.Counter counter) {
            var access=access(owner,counter.binding().town(),counter.binding().store(),counter.store());
            if (lunches().phase()!=Phase.WALKING && lunches().pending())
                counter.till().inspect(item->KitchenReadiness.detached(level,item));
            return access;
        }

        private CourierAccess access(ServerPlayer owner,UUID townId,BlockPos store,ChestBlockEntity chest) {
            var v=workplace();
            var pos=BlockPos.of(v.work());
            if (!owner.getUUID().equals(employer()) || !townId.equals(town.id())
                    || !SettlementService.available(level,v) || LandDevelopment.pending(level,worker)
                    || CourierJob.pending(level,worker) || !Territory.get(level).inside(town.id(),pos))
                throw new IllegalArgumentException("Проверьте место работы и завершите выезд землемера");
            view();
            var id=SettlementService.identity(level,town,worker);
            var found=EasyNpcBridge.find(worker,level);
            if (!found.ok() || found.handle()==null || !EasyNpcBridge.owned(id,level,found.handle())
                    || !(EasyNpcBridge.entity(found.handle()) instanceof Mob mob) || !mob.isAlive()
                    || mob.isRemoved() || level.getEntity(worker)!=mob || mob.isPassenger())
                throw new IllegalArgumentException("Работник недоступен");
            var b=new CourierAccess.Binding(town.id(),employer(),BlockPos.of(town.core()),employer(),worker,
                    SettlementResidency.Form.MUNICIPAL,v.id(),pos,store);
            var source=SettlementService.farmChest(level,pos,owner);
            if (PrivateEmployment.marked(source) || !level.mayInteract(owner,pos)
                    || !level.mayInteract(owner,mob.blockPosition()) || !CourierAccess.permitted(level,owner,
                    new BlockPos[]{mob.blockPosition(),pos,b.receiver()}))
                throw new IllegalArgumentException("Проверьте доступ к прилавку и рабочему месту");
            return new CourierAccess(b,mob,source,chest);
        }
    }
}
