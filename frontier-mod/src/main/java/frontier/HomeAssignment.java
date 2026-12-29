package frontier;

import frontier.HomeBuild.Order;
import frontier.HomeRequest.Action;
import frontier.SettlementService.Context;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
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
        return r.waiting()?null:replacement(town,book,r,today);
    }

    private static @Nullable Resident replacement(Town town,SettlementPayroll book,Order r,long today) {
        if (r.complete || r.paused || r.installing || book.quarantined()
                || !town.id().equals(r.town) || !town.owner().equals(r.owner) || town.core()!=r.core.asLong()
                || town.resident(r.worker())!=null || book.held(town.core()) || !book.closed(town.core(),r.worker())) return null;
        var job=town.vacancy(r.call.job());
        var storage=town.vacancy(r.origin.job());
        if (storage==null || storage.work()!=r.chest.asLong() || !"builder".equals(storage.role())) return null;
        if (job==null || !"builder".equals(job.role()) || !"minecraft:chest".equals(job.workBlock())) return null;
        for (var person:town.residents())
            if (town.municipal(person.npc(),job.id()) && person.missingSince()<0
                    && WarehouseVisit.paid(book.account(person.npc()),town.core(),today)) return person;
        return null;
    }

    /** The supplier keeps the signed manifest until every physical delivery has been acknowledged.
     * Only the original job's paid successor can stand in for its absent worker during that interval. */
    static @Nullable Call receiving(Context c,CourierOrder.Supply manifest,CourierAccess.Binding b) {
        var l=c.level();
        var r=Territory.get(l).homeOrder(manifest.build());
        require(r!=null && !r.complete && !r.paused && !r.installing && r.waiting()
                && r.worker().equals(manifest.builder()) && r.call.job().equals(manifest.vacancy())
                && r.chest.equals(b.receiver()),"Нет открытой поставки дома");
        var trip=r.supply.trips().get(r.shipped);
        require(trip.keeper().equals(b.worker()) && trip.job().equals(b.job()) && trip.from().equals(b.source())
                && trip.manifest(r.id(),r.worker(),r.call.job()).equals(manifest),"Изменился рейс стройки");
        stock(c,r);
        if (c.town().resident(r.worker())!=null) return r.call;
        var book=SettlementPayroll.get(l);
        require(book.closed(c.town().core(),r.worker()),"Сверьте договор прежнего строителя");
        if (CourierJob.book(l).returningHome(b,manifest,r.supply.order(r.id(),r.shipped))) return null;
        var candidate=replacement(c.town(),book,r,SettlementService.day(l));
        require(candidate!=null,"Наймите и оплатите преемника на той же вакансии");
        var next=new Call(r.id(),candidate.npc(),candidate.vacancy(),l.getGameTime());
        available(c,next);
        return next;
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

    /** Index zero is automatic selection for a new house and the current worker thereafter. */
    static List<Resident> choices(Town town,@Nullable Order order) {
        return town.residents().stream().filter(r->{
            var v=town.vacancy(r.vacancy());
            return r.phase()==SettlementRoster.Phase.HIRED && v!=null && "builder".equals(v.role())
                    && (order==null || !r.npc().equals(order.worker()));
        }).sorted(Comparator.comparing(Resident::npc)).toList();
    }

    static void available(Context c,Call call) {
        var l=c.level();
        WarehouseVisit.employee(c,call);
        require(!WarehouseVisit.pending(l,call.worker()) && !CourierJob.pending(l,call.worker())
                && !LandDevelopment.pending(l,call.worker()),"Строитель занят другим поручением");
    }

    static ChestBlockEntity stock(Context c,Order order) {
        var town=c.town();
        var job=town.vacancy(order.origin.job());
        require(order.town.equals(town.id()) && order.core.asLong()==town.core() && order.owner.equals(c.actor().getUUID())
                && job!=null && "builder".equals(job.role()) && "minecraft:chest".equals(job.workBlock())
                && job.work()==order.chest.asLong(),"Проверьте исходное рабочее место стройки");
        var stock=HomeBuild.source(c,order.chest);
        verifyReceipt(order,stock.getPersistentData());
        return stock;
    }

    static void verifyReceipt(Order order,net.minecraft.nbt.CompoundTag data) {
        require(data.getCompound(HomeBuild.STAMP).equals(order.save()),
                "Утеряна или изменена квитанция исходного сундука · "+order.chest.toShortString());
    }

    // Keep an immutable offer. The live Order mutates on each placement.
    record Change(Action action,long revision,UUID from,UUID worker,UUID job,ChestBlockEntity source,
                  long day,int progress,String tool) {}

    static Change review(Context c,Order order,@Nullable Resident selected,Action action) {
        require(!order.complete && !order.installing && !order.waiting(),"Сначала сверьте доставку и последнюю установку");
        var source=stock(c,order);
        var l=c.level();
        require(!CourierJob.book(l).occupied(order.chest),"Дождитесь завершения доставки");
        if (action==Action.PAUSE || action==Action.RESUME) {
            require(selected==null && order.paused==(action==Action.RESUME),"Обновите режим стройки");
            // Stopping does not spend anything and must remain possible while the builder is walking.
            return new Change(action,order.revision,order.worker(),order.worker(),order.call.job(),source,0,-1,"");
        }
        require(action==Action.REASSIGN && selected!=null && c.town().municipal(selected.npc(),selected.vacancy()),
                "Выберите нанятого строителя");
        var next=reassign(order,selected.npc(),selected.vacancy(),l.getGameTime());
        var land=Territory.get(l);
        available(c,next.call);
        land.checkHomeCrew(next);
        HomePlan.check(c.actor(),order.core,order.id(),order.done);
        require(SettlementService.checkEvidence(l,c.town(),false),"Проверьте ведомость строителя");
        String tool="";
        if (order.done<order.total) {
            tool=HomeBuild.hammer(source).save(l.registryAccess()).toString();
            var missing=HomeBuild.shortage(source,land.home(order.id()).steps(),order.done);
            require(missing.isEmpty(),"Донесите материалы в исходный сундук · "+HomeBuild.shortage(missing));
        }
        return new Change(action,order.revision,order.worker(),selected.npc(),selected.vacancy(),source,
                SettlementService.day(l),order.done,tool);
    }

    static void apply(Context c,Order order,@Nullable Resident selected,Change expected) {
        require(order!=null && expected!=null && expected.equals(review(c,order,selected,expected.action())),
                "Заказ изменился. Обновите страницу или приостановите стройку перед сменой");
        var next=expected.action()==Action.REASSIGN?
                reassign(order,expected.worker(),expected.job(),c.level().getGameTime()):
                pause(order,expected.action()==Action.PAUSE);
        Territory.get(c.level()).replaceHomeOrder(order,next);
        next.stamp(expected.source());
        order.call.route().stop(c.level().getEntity(order.worker()) instanceof Mob mob?mob:null);
    }

    /** Called only when the old resident has disappeared from the roster. A sick or unpaid worker keeps the job. */
    static void automatic(Context c,Order r) {
        var next=successor(c.town(),SettlementPayroll.get(c.level()),r,SettlementService.day(c.level()));
        require(next!=null,"Наймите и оплатите нового строителя на прежней вакансии или выберите другого в книге");
        var offer=review(c,r,next,Action.REASSIGN);
        apply(c,r,next,offer);
        c.actor().displayClientMessage(net.minecraft.network.chat.Component.literal(
                "Стройку продолжит "+next.npc().toString().substring(0,8)+" · готово "+r.done+"/"+r.total),false);
    }
}
