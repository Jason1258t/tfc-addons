package frontier;

import frontier.SettlementRoster.Town;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** One filling soup per resident-day in this pilot. The live lunch ledger is the sole
 * persistent source of satiety. An abandoned walk, a price quote or wages are not food. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class ResidentDining {
    enum Need { HUNGRY, ORDERED, FED, SHORT, FULL_LEDGER }
    private record Choice(Town town,UUID worker,boolean municipal) {}
    private record Note(long tick,String reason) {}
    private static final class Turns {
        int cursor;
        final Map<UUID,Note> last=new HashMap<>();
    }
    private static final Map<ServerLevel,Turns> TURNS=new WeakHashMap<>();
    private ResidentDining() {}

    /** Read the last signed ticket without triggering a purchase, including after consumption. */
    public static UUID latest(ServerPlayer owner,UUID worker) {
        MunicipalLunch.wallet(owner,worker);
        var receipts=SettlementPayroll.get(owner.serverLevel()).wallet(worker).lunches().receipts();
        return receipts.isEmpty() ? null : receipts.getLast().meal();
    }

    static Need need(LunchLedger book,long day,long money) {
        if (book.pending()) return Need.ORDERED;
        if (!book.receipts().isEmpty() && Math.floorDiv(book.receipts().getLast().window(),24000L)>=day)
            return Need.FED;
        if (book.receipts().size()>=LunchLedger.LIMIT) return Need.FULL_LEDGER;
        return money<RestaurantCounter.PRICE ? Need.SHORT : Need.HUNGRY;
    }

    private static String explain(Need need) {
        return switch(need) {
            case HUNGRY -> "хочет поесть";
            case ORDERED -> "занят обедом";
            case FED -> "сегодня уже поел";
            case SHORT -> "хочет поесть, не хватает денег";
            case FULL_LEDGER -> "журнал обедов заполнен";
        };
    }

    static String report(ServerPlayer owner,UUID worker) {
        var level=owner.serverLevel();
        var funds=MunicipalLunch.wallet(owner,worker);
        var book=SettlementPayroll.get(level).wallet(worker).lunches();
        var phase=ResidentRoutinePolicy.get().phase(level.getDayTime());
        var need=need(book,phase.day(),funds.balance());
        var state=explain(need);
        if (need==Need.HUNGRY) {
            var turns=TURNS.get(level);
            var note=turns==null ? null : turns.last.get(worker);
            if (note!=null && note.tick()+200>=level.getGameTime() && !note.reason().isBlank())
                state+=" · "+note.reason();
        }
        return state;
    }

    // Only the existing public, unreserved K2 tray is available to private keepers.
    private static void visitOpenTray(ServerPlayer owner,Town town,UUID worker) {
        var level=owner.serverLevel();
        var account=town.privateAccounts.get(worker);
        if (account==null || !account.available() || account.lunches().pending()
                || CourierJob.pending(level,worker)) return;
        for (var b:KitchenJob.latest(level,owner.getUUID(),town.id(),BlockPos.of(town.core()))) {
            if (b.reservation()!=null || !DiningRoom.open(level,town.id(),b.cook(),b.store())) continue;
            try {
                KeeperLunch.request(owner,b.order(),worker,UUID.randomUUID());
                return;
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                if (town.privateAccounts.get(worker)!=account) return;
            }
        }
    }

    private static void decide(ServerLevel level,Choice choice,ResidentRoutinePolicy.Phase phase) {
        var town=choice.town();
        var worker=choice.worker();
        if (level.getEntity(worker)==null || LandDevelopment.pending(level,worker)
                || CourierJob.pending(level,worker)) return;
        var core=BlockPos.of(town.core());
        var owner=level.players().stream().filter(p->town.owner().equals(p.getUUID())
                && p.isAlive() && !p.isSpectator() && p.mayBuild() && p.distanceToSqr(Vec3.atCenterOf(core))<=4096)
                .findFirst().orElse(null);
        if (owner==null) return;
        if (choice.municipal()) {
            var book=SettlementPayroll.get(level).wallet(worker).lunches();
            if (book.pending() || need(book,phase.day(),MunicipalLunch.wallet(owner,worker).balance())!=Need.HUNGRY) return;
            MunicipalLunch.choose(owner,worker);
        } else {
            var account=town.privateAccounts.get(worker);
            if (account!=null && need(account.lunches(),phase.day(),account.balance())==Need.HUNGRY)
                visitOpenTray(owner,town,worker);
        }
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime()%20!=0 || level.players().isEmpty()) return;
        var phase=ResidentRoutinePolicy.get().phase(level.getDayTime());
        boolean meal=phase.activity()==ResidentRoutinePolicy.Activity.FOOD;
        if (!meal && phase.activity()!=ResidentRoutinePolicy.Activity.WORK) return;
        var roster=SettlementRoster.get(level);
        if (roster.quarantined() || SettlementPayroll.get(level).quarantined()) return;
        var turns=TURNS.computeIfAbsent(level,unused->new Turns());
        long now=level.getGameTime();
        if (now%200==0) turns.last.values().removeIf(note->now-note.tick()>200);
        var workers=new ArrayList<Choice>();
        for (var town:roster.towns()) {
            if (DiningRoom.list(level,town.id()).isEmpty()) continue;
            for (var r:town.residents()) {
                var job=town.vacancy(r.vacancy());
                if (job!=null && r.phase()==SettlementRoster.Phase.HIRED && r.missingSince()==-1
                        && LunchChoice.eligible(job.role(),job.workBlock()))
                    workers.add(new Choice(town,r.npc(),true));
            }
            if (meal) for (var account:town.privateAccounts.values())
                if (account.available()) workers.add(new Choice(town,account.npc(),false));
        }
        // At most one resident considers a route per second, with a five-second retry delay.
        for (int i=0;i<workers.size();i++) {
            var candidate=workers.get(Math.floorMod(turns.cursor++,workers.size()));
            var last=turns.last.get(candidate.worker());
            if (last!=null && now-last.tick()<100) continue;
            String reason="";
            try { decide(level,candidate,phase); }
            catch (IllegalArgumentException | IllegalStateException denied) {
                reason=denied.getMessage()==null ? "нужна сверка" : denied.getMessage();
            }
            turns.last.put(candidate.worker(),new Note(now,reason));
            break;
        }
    }
}
