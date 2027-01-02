package frontier;

import frontier.KeeperLunch.Diner;
import frontier.LunchLedger.Receipt;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** A returned serving creates one claim against its actual till. Its ID is the original sale receipt. */
final class MealClaims {
    record Claim(UUID id,UUID worker,boolean keeper,UUID town,UUID meal,UUID cook,BlockPos store,
                 UUID till,int amount,boolean replaceable) {}
    static final String TILL="FrontierMealTill";
    static String proof(UUID id) { return "FrontierSpoiled_"+id; }
    private MealClaims() {}

    static UUID till(ChestBlockEntity store) {
        var tag=store.getPersistentData();
        if (!tag.contains(TILL)) return null;
        if (!tag.hasUUID(TILL)) throw new IllegalStateException("Сверьте номер кассы");
        return tag.getUUID(TILL);
    }

    private static Diner guest(ServerPlayer owner,UUID worker) {
        var town=SettlementRoster.get(owner.serverLevel()).townOf(worker);
        if (town==null || !town.owner().equals(owner.getUUID())) throw new IllegalArgumentException("Чужой работник");
        return town.privateAccounts.containsKey(worker) ? KeeperLunch.owned(owner,worker) : MunicipalLunch.diner(owner,worker);
    }

    static List<Claim> list(ServerPlayer owner,UUID worker) {
        var guest=guest(owner,worker);
        return claims(owner,guest.town().id(),worker,guest.privatePayer(),guest.lunches());
    }

    static List<Claim> town(ServerPlayer owner,UUID town) {
        var level=owner.serverLevel();
        var t=SettlementRoster.get(level).town(town);
        if (t==null || !t.owner().equals(owner.getUUID()) || !owner.isAlive() || owner.isSpectator() || !owner.mayBuild()
                || SettlementService.context(owner,BlockPos.of(t.core()),true).town()!=t)
            throw new IllegalArgumentException("Нужен владелец поселения");
        var result=new ArrayList<Claim>();
        for (var r:t.residents())
            result.addAll(claims(owner,town,r.npc(),false,SettlementPayroll.get(level).wallet(r.npc()).lunches()));
        for (var a:t.privateAccounts.values()) if (owner.getUUID().equals(a.employer()))
            result.addAll(claims(owner,town,a.npc(),true,a.lunches()));
        return List.copyOf(result);
    }

    private static List<Claim> claims(ServerPlayer owner,UUID town,UUID worker,boolean keeper,LunchLedger book) {
        var result=new ArrayList<Claim>();
        var level=owner.serverLevel();
        for (var row:book.claims()) {
            var r=row.original();
            var other=row.replacement();
            var b=KitchenJob.completed(level,r.meal());
            if (!b.owner().equals(owner.getUUID()) || !b.town().equals(town) || r.reserved()!=(b.reservation()!=null)
                    || r.reserved() && !Supper.matchesWorker(owner,r.meal(),worker,r.id(),keeper))
                throw new IllegalStateException("Сверьте должника и исходную покупку");
            result.add(new Claim(r.id(),worker,keeper,town,r.meal(),b.cook(),b.store(),r.till(),r.price(),
                    other==null && b.local()));
        }
        return List.copyOf(result);
    }

    static void requireCookDismissal(ServerLevel level,SettlementRoster.Town town,UUID cook) {
        Predicate<UUID> served=meal->{
            var b=KitchenJob.ownedBinding(level,town.owner(),meal);
            if (!town.id().equals(b.town())) throw new IllegalStateException("Сверьте поселение и билет повара");
            return cook.equals(b.cook());
        };
        var pay=SettlementPayroll.get(level);
        for (var r:town.residents()) if (r.phase()==SettlementRoster.Phase.HIRED)
            requireCookDismissal(pay.wallet(r.npc()).lunches(),served);
        for (var a:town.privateAccounts.values()) if (a.state()==PrivatePayroll.State.ACTIVE)
            requireCookDismissal(a.lunches(),served);
    }

    static void requireCookDismissal(LunchLedger book,Predicate<UUID> served) {
        if (book.pending() && served.test(book.receipts().getLast().meal()))
            throw new IllegalArgumentException("Сначала дождитесь возврата миски этому повару.");
        for (var row:book.claims()) if (served.test(row.original().meal()))
            throw new IllegalArgumentException("До увольнения повара рассчитайтесь с работником за испорченный обед.");
    }

    static boolean pending(Claim claim,ServerLevel level) {
        var town=SettlementRoster.get(level).town(claim.town());
        if (town==null) throw new IllegalArgumentException("Нет поселения");
        if (claim.keeper()!=town.privateAccounts.containsKey(claim.worker()))
            throw new IllegalStateException("Договор работника изменился");
        var book=claim.keeper() ? town.privateAccounts.get(claim.worker()).lunches()
                : SettlementPayroll.get(level).wallet(claim.worker()).lunches();
        var other=book.replacement(claim.id());
        if (other==null) return KitchenJob.hasReplacement(level,claim.id());
        return other==book.receipts().getLast() && (book.phase()==LunchLedger.Phase.WALKING || book.phase()==LunchLedger.Phase.PAYING);
    }

    private static void verify(ServerLevel level,ChestBlockEntity store,UUID worker,Receipt r) {
        var data=store.getPersistentData();
        if (!r.till().equals(till(store)) || !data.hasUUID(proof(r.id())) || !data.getUUID(proof(r.id())).equals(r.meal()))
            throw new IllegalStateException("Нет отметки о возврате в кассу");
        RestaurantCounter.verifiedReturn(Restaurant.journal(level),r.meal(),r.portion(),worker,r.id(),r.till());
        if (r.reserved() && KitchenJob.issued(level,r.meal())!=1)
            throw new IllegalStateException("Нет отметки о выдаче заказа");
    }

    private static void evidence(ServerPlayer owner,Diner guest,Claim claim) {
        var level=owner.serverLevel();
        var b=KitchenJob.completed(level,claim.meal());
        var a=KitchenAccess.check(level,b,owner,true);
        boolean superseded=KitchenJob.superseded(level,b);
        if (a==null || !a.store().canOpen(owner) || !(superseded
                ? KitchenJob.sameCounter(level,b,a) : KitchenJob.witnessed(level,b,a)))
            throw new IllegalStateException("Сверьте прежний прилавок");
        if (!superseded) Restaurant.till(level,b,a.store()).inspect(item->KitchenReadiness.detached(level,item));
        SettlementJournal.get(level).requireMealPayment(a.store().getPersistentData().getCompound(RestaurantCounter.KEY));
        var book=guest.lunches();
        var original=book.receipts().stream().filter(r->r.id().equals(claim.id())).findFirst().orElseThrow();
        verify(level,a.store(),guest.npc(),original);
        var other=book.replacement(claim.id());
        if (other!=null && other.spoiled()) {
            var next=KitchenJob.completed(level,other.meal());
            if (!b.sameKitchen(next) || !Supper.matchesWorker(owner,other.meal(),guest.npc(),other.id(),guest.privatePayer())
                    || !claim.id().equals(next.reservation().replacementFor()))
                throw new IllegalStateException("Нет подтверждения возврата замены");
            verify(level,a.store(),guest.npc(),other);
        }
    }

    static Claim require(ServerPlayer owner,UUID worker,UUID id) {
        var guest=guest(owner,worker);
        var claim=claims(owner,guest.town().id(),worker,guest.privatePayer(),guest.lunches()).stream()
                .filter(c->c.id().equals(id)).findFirst().orElseThrow(()->new IllegalArgumentException("Нет такого требования"));
        if (guest.lunches().pending() || pending(claim,owner.serverLevel()))
            throw new IllegalStateException("Сначала завершите текущую выдачу");
        evidence(owner,guest,claim);
        return claim;
    }

    static void credit(ServerPlayer owner,Claim claim) {
        var level=owner.serverLevel();
        if (!claim.equals(require(owner,claim.worker(),claim.id())) || !MealRefund.debited(level,claim))
            throw new IllegalStateException("Нет подтверждённого списания из кассы");
        var guest=guest(owner,claim.worker());
        guest.replace(guest.lunches().refund(claim.id()));
    }

    /** False is a pre-order refusal only. Never turn a failed write into a cash payment. */
    static boolean tryReplace(ServerPlayer owner,Claim claim) {
        var level=owner.serverLevel();
        if (!claim.replaceable() || !claim.equals(require(owner,claim.worker(),claim.id()))
                || MealRefund.locked(level,claim.id())) throw new IllegalStateException("Замена недоступна");
        var guest=guest(owner,claim.worker());
        var town=guest.town();
        var worker=guest.npc();
        var book=guest.lunches();
        KitchenJob.checkLunchHistory(level,town.id(),worker,book,guest.privatePayer());
        if (book.receipts().size()>=LunchLedger.LIMIT || KitchenJob.remainingOrders(level)==0) return false;
        try {
            LunchChoice.find(owner,town,worker,store->guest.access(owner,town.id(),store.getBlockPos(),store),claim);
        } catch (IllegalArgumentException noCounter) {
            return false;
        }
        WorkerMeal.place(owner,guest,BlockPos.of(town.core()),UUID.randomUUID(),claim.cook(),claim.store(),
                claim.amount(),true,claim.id());
        return true;
    }

    static void checkIssue(ServerPlayer owner,Diner guest,Receipt r,Restaurant.Counter sale) {
        var seats=sale.binding().reservation();
        if (!java.util.Objects.equals(r.replacementFor(),seats==null ? null : seats.replacementFor()))
            throw new IllegalStateException("Сверьте назначение замены");
        if (r.replacementFor()==null) return;
        var level=owner.serverLevel();
        var previous=guest.lunches().receipts().stream().filter(old->old.id().equals(r.replacementFor())).findFirst()
                .orElseThrow(()->new IllegalStateException("Нет исходной покупки"));
        var original=KitchenJob.completed(level,previous.meal());
        if (!original.sameKitchen(sale.binding()) || previous.refunded() || !previous.spoiled()
                || previous.reserved()!=(original.reservation()!=null)
                || previous.reserved() && !Supper.matchesWorker(owner,previous.meal(),guest.npc(),previous.id(),guest.privatePayer())
                || MealRefund.locked(level,previous.id()))
            throw new IllegalStateException("Проверьте долг за порцию");
        verify(level,sale.store(),guest.npc(),previous);
    }
}
