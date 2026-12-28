package frontier;

import frontier.MealClaims.Claim;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import static frontier.Territory.require;

/** One restaurant, one original sale. No player, treasury or unrelated inventory is a funding source. */
final class MealRefund {
    private MealRefund() {}
    private record Payment(ServerLevel level,Claim claim) {}
    private static final ThreadLocal<Payment> PAYMENT=new ThreadLocal<>();
    private static RefundJournal journal(ServerLevel level,UUID id) {
        return new RefundJournal(Restaurant.journal(level),id);
    }

    static boolean locked(ServerLevel level,UUID id) {return journal(level,id).locked();}
    static boolean debited(ServerLevel level,Claim claim) {
        var proof=PAYMENT.get();
        return proof!=null && proof.level==level && proof.claim.equals(claim) && level.getServer().isSameThread();
    }

    private static String signature(Claim c) {
        return c.town()+" "+c.worker()+" "+c.keeper()+" "+c.meal()+" "+c.id()+" "+c.till()
                +" "+c.store().asLong()+" "+c.amount();
    }

    private static ChestBlockEntity till(ServerPlayer owner,Claim c) {
        var level=owner.serverLevel();
        var pos=c.store();
        var roster=SettlementRoster.get(level);
        var town=roster.town(c.town());
        var b=KitchenJob.completed(level,c.meal());
        require(level.getServer().isSameThread() && !roster.quarantined() && town!=null
                && c.amount()==RestaurantCounter.PRICE && c.till()!=null && town.owner().equals(owner.getUUID())
                && c.town().equals(b.town()) && town.core()==b.core().asLong() && owner.getUUID().equals(b.owner())
                && pos.equals(b.store()) && c.cook().equals(b.cook()) && !roster.claimed(pos.asLong())
                && (town.treasury()==null || town.treasury()!=pos.asLong())
                && level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null
                && level.mayInteract(owner,pos) && CourierAccess.permitted(level,owner,new BlockPos[]{pos}),
                "Проверьте права на кассу ресторана");
        TerritoryGuard.site(owner,c.town(),pos,false);
        var chest=SettlementService.farmChest(level,pos,owner);
        var access=KitchenAccess.check(level,b,owner,true);
        require(access!=null && access.store()==chest && c.till().equals(MealClaims.till(chest)),
                "Нужна исходная касса ресторана");
        return chest;
    }

    private static boolean refund(ServerPlayer owner,Claim request) {
        var level=owner.serverLevel();
        var claim=MealClaims.require(owner,request.worker(),request.id());
        require(PAYMENT.get()==null && claim.equals(request) && !MealClaims.pending(claim,level),
                "Сверьте состояние замены");
        var store=till(owner,claim);
        var seller=new FarmStore.Port(store,store.getPersistentData(),store::setChanged);
        return RefundTill.settle(journal(level,claim.id()),signature(claim),seller,level.registryAccess(),
                Restaurant::denomination,()->{
                    PAYMENT.set(new Payment(level,claim));
                    try {MealClaims.credit(owner,claim);}
                    finally {PAYMENT.remove();}
                });
    }

    static boolean outstanding(LunchLedger book) {
        return book.outstanding();
    }

    static String describe(ServerLevel level,Claim c) {
        if (MealClaims.pending(c,level)) return "Готовится замена без доплаты";
        var guard=journal(level,c.id());
        if (guard.held()) return "Сверьте возврат денег и запись в ведомости";
        if (!guard.locked() && c.replaceable()) return "Ожидает замены или возврата";
        return "Долг ресторана · "+c.amount()+" spur. Пополните прежнюю кассу мелкими монетами";
    }

    /** Called by the resident, never from a command, a page preview or a wallet query. */
    static boolean settle(ServerPlayer owner,SettlementRoster.Town town,UUID worker) {
        var level=owner.serverLevel();
        for (var claim:MealClaims.list(owner,worker)) {
            require(town.id().equals(claim.town()) && worker.equals(claim.worker()),"Чужая заявка на возврат");
            if (MealClaims.pending(claim,level)) return true;
            var guard=journal(level,claim.id());
            if (guard.held()) throw new IllegalStateException("Сверьте выплату из кассы ресторана");
            try { till(owner,claim); }
            catch (IllegalStateException|IllegalArgumentException unavailable) {
                // A missing/unloaded till may not consume the resident's next meal window.
                // No access, evidence or payment is inferred. Keep the claim for the next visit.
                continue;
            }
            if (claim.replaceable() && !guard.locked()
                    && DiningRoom.open(level,town.id(),claim.cook(),claim.store())) {
                // A short queue is not a refusal. A missing ingredient or a closed counter is.
                if (KitchenJob.cooking(level)) return true;
                var ready=KitchenReadiness.orders(owner,BlockPos.of(town.core()),claim.cook(),claim.store());
                if (ready.canPrepare() && ready.route()) {
                    MealClaims.replace(owner,claim);
                    return true;
                }
            }
            // A confirmed unpaid debt does not freeze the worker's other money.
            if (refund(owner,claim)) return true;
        }
        return false;
    }
}
