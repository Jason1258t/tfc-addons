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
    public record Wallet(long wages,long owed,long surveys,long wageSpent,long surveySpent,long refunds) {
        public Wallet(long wages,long owed,long surveys,long wageSpent,long surveySpent) {
            this(wages,owed,surveys,wageSpent,surveySpent,0);
        }
        public long balance() { return wages+surveys-wageSpent-surveySpent+refunds; }
    }
    public record View(UUID worker,UUID meal,UUID receipt,String phase,Wallet wallet) {}
    private MunicipalLunch() {}

    public static boolean pending(ServerLevel level,UUID worker) {
        return SettlementPayroll.get(level).wallet(worker).lunches().pending();
    }

    static KeeperLunch.Diner active(ServerLevel level,Town town,UUID worker) {
        return pending(level,worker) ? new Guest(level,town,worker) : null;
    }

    static KeeperLunch.Diner diner(ServerPlayer owner,UUID worker) { return owned(owner,worker); }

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
            return new View(worker,meal,receipt,r.spoiled()?"SPOILED":phase.name(),guest.view());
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
        SettlementJournal.get(level).requireMealBooking();
        guest.replace(book.begin(receipt,meal,window,menu.price(),guest.balance()));
        return new View(worker,meal,receipt,Phase.WALKING.name(),guest.view());
    }

    private static View view(Guest guest,WorkerMeal meal) {
        return new View(guest.npc(),meal.meal(),meal.receipt(),meal.phase(),guest.view());
    }

    public static View status(ServerPlayer owner,UUID worker,UUID order) {
        var guest=owned(owner,worker);
        return view(guest,WorkerMeal.status(owner,guest,order));
    }

    /** Called by resident hunger policy only. The caller cannot specify an order, seller, price or purse. */
    public static View choose(ServerPlayer owner,UUID worker) {
        var guest=owned(owner,worker);
        return view(guest,WorkerMeal.choose(owner,guest));
    }

    /** Reserve exactly one serving. No charge until the NPC arrives at the counter. */
    public static View order(ServerPlayer owner,BlockPos core,UUID order,UUID worker,UUID cook,BlockPos store,int price) {
        var guest=owned(owner,worker);
        return view(guest,WorkerMeal.place(owner,guest,core,order,cook,store,price,false));
    }

    public static View cancel(ServerPlayer owner,UUID worker,UUID order) {
        var guest=owned(owner,worker);
        return view(guest,WorkerMeal.cancel(owner,guest,order));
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

        public Town town() { return town; }
        public boolean privatePayer() { return false; }
        public UUID npc() { return worker; }
        public UUID employer() { return town.owner(); }
        public LunchLedger lunches() { return wallet.lunches(); }

        private SettlementRoster.Vacancy workplace() {
            var r=town.resident(worker);
            var v=r==null ? null : town.vacancy(r.vacancy());
            if (v==null || r.phase()!=SettlementRoster.Phase.HIRED || r.missingSince()!=-1
                    || !LunchChoice.eligible(v.role(),v.workBlock()))
                throw new IllegalArgumentException("Нужен ремесленник, строитель или винокур с жильём и рабочим сундуком");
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

        public CourierAccess access(ServerPlayer owner,UUID townId,BlockPos store,ChestBlockEntity chest) {
            var v=workplace();
            var pos=BlockPos.of(v.work());
            if (!owner.getUUID().equals(employer()) || !townId.equals(town.id())
                    || !SettlementService.available(level,v) || LandDevelopment.pending(level,worker)
                    || WarehouseVisit.pending(level,worker) || CourierJob.pending(level,worker)
                    || !Territory.get(level).inside(town.id(),pos))
                throw new IllegalArgumentException("Проверьте место работы и завершите выезд");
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
