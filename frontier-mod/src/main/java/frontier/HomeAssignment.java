package frontier;

import frontier.HomeBuild.Order;
import frontier.SettlementRoster.Resident;
import frontier.SettlementRoster.Town;
import frontier.WarehouseVisit.Call;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

import static frontier.Territory.require;

/** One signed project, one stock address. Changing the worker never transfers a contract or coins. */
final class HomeAssignment {
    private HomeAssignment() {}

    static @Nullable Resident successor(Town town, SettlementPayroll book, Order r,long today) {
        if (r.complete || r.paused || r.installing || r.waiting() || book.quarantined()
                || !town.id().equals(r.town) || !town.owner().equals(r.owner) || town.core()!=r.core.asLong()
                || town.resident(r.worker())!=null || book.held(town.core()) || !book.closed(town.core(),r.worker())) return null;
        var job=town.vacancy(r.call.job());
        if (job==null || !"builder".equals(job.role()) || !"minecraft:chest".equals(job.workBlock())) return null;
        for (var person:town.residents())
            if (town.municipal(person.npc(),job.id()) && person.missingSince()<0
                    && WarehouseVisit.paid(book.account(person.npc()),town.core(),today)) return person;
        return null;
    }

    private static Order revise(Order r,Call next,boolean paused) {
        require(!r.complete && !r.installing && !r.waiting() && r.revision<Long.MAX_VALUE,
                "Сначала сверьте доставку и последнюю установку");
        var copy=new Order(r.town,r.owner,r.core,r.chest,next,r.supply,r.total,r.origin,r.revision+1,paused);
        copy.shipped=r.shipped;
        copy.done=r.done;
        return copy;
    }

    static Order reassign(Order r,UUID worker,UUID job,long tick) {
        require(!worker.equals(r.worker()) && tick>=r.call.start(),"Обновите выбор строителя");
        return revise(r,new Call(r.id(),worker,job,tick),false);
    }

    static Order pause(Order r,boolean paused) {
        require(r.paused!=paused,"Режим работы уже изменился");
        return revise(r,new Call(r.id(),r.worker(),r.call.job(),r.call.start()),paused);
    }
}
