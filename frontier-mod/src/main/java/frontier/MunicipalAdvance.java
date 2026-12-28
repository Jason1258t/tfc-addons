package frontier;

import frontier.SettlementService.Context;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;

/** A single explicit prepayment on the hiring day, charged to the ordinary municipal wage. */
public final class MunicipalAdvance {
    private MunicipalAdvance() {}

    /** available is eligibility, not a quote for a particular combination of coins. */
    public record View(int wage,int advanced,int remaining,boolean available) {}

    private static View describe(SettlementPayroll.Account a,long day) {
        int wage=SettlementRoles.get().dailyWageSpur;
        int remaining=a.rev()==0 || a.advancePending() ? wage-a.advance() : 0;
        return new View(wage,a.advance(),remaining,a.canAdvance(day));
    }

    public static View view(Context c,UUID worker) {
        var level=c.level();
        var actor=c.actor();
        var town=c.town();
        if (!level.getServer().isSameThread() || actor.serverLevel()!=level || !actor.isAlive() || !actor.mayBuild()
                || !actor.getUUID().equals(town.owner()) || worker==null)
            throw new IllegalArgumentException("Нужен владелец поселения");
        var live=SettlementService.context(actor,BlockPos.of(town.core()),true);
        if (live.town()!=town || live.roster()!=c.roster() || live.core()!=c.core())
            throw new IllegalArgumentException("Обновите ведомость");
        var book=SettlementPayroll.get(level);
        if (book.quarantined() || book.held(town.core()) || c.roster().quarantined())
            throw new IllegalStateException("Требуется сверка ведомости");
        var resident=town.resident(worker);
        var a=book.account(worker);
        if (resident==null || resident.phase()!=SettlementRoster.Phase.HIRED || a==null || a.core()!=town.core()
                || a.status()!=SettlementPayroll.Status.OPEN || a.reason()!=SettlementPayroll.Reason.NONE)
            throw new IllegalArgumentException("Нужен действующий муниципальный договор");
        return describe(a,SettlementService.day(level));
    }

    public static View issue(Context c,UUID worker,int amount) {
        var offer=view(c,worker);
        if (!offer.available()) throw new IllegalArgumentException("Аванс доступен один раз в день найма");
        if (amount<1 || amount>offer.wage())
            throw new IllegalArgumentException("Укажите сумму от 1 до "+offer.wage()+" spur");
        var level=c.level();
        var town=c.town();
        var resident=town.resident(worker);
        var v=town.vacancy(resident.vacancy());
        if (v==null || resident.missingSince()>=0 || !SettlementRoles.get().contains(v.role())
                || !SettlementService.available(level,v))
            throw new IllegalStateException("Проверьте жильё и рабочее место");
        var found=EasyNpcBridge.find(worker,level);
        if (!found.ok() || found.handle()==null || !EasyNpcBridge.owned(SettlementService.identity(level,town,worker),level,found.handle())
                || !(EasyNpcBridge.entity(found.handle()) instanceof LivingEntity living) || !living.isAlive() || living.isRemoved())
            throw new IllegalStateException("Работник недоступен");
        SettlementService.debitAdvance(c,resident,amount);
        return describe(SettlementPayroll.get(level).account(worker),SettlementService.day(level));
    }
}
