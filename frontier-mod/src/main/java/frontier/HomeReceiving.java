package frontier;

import frontier.CourierOrder.Port;
import frontier.SettlementRoster.Town;
import frontier.SettlementRoster.Vacancy;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import org.jetbrains.annotations.Nullable;
import static frontier.Territory.require;

/** The owner may fill the existing builder vacancy while its signed load is in the keeper's hands.
 * Neither recruitment nor advance changes who signed the order or acknowledges delivery. */
final class HomeReceiving {
    private static final String BLOCKED="Сначала завершите доставку или верните груз";
    private HomeReceiving() {}

    static void recruit(ServerLevel level,Town town,Vacancy job,@Nullable ServerPlayer actor) {
        require(actor!=null && actor.serverLevel()==level,"Для найма во время доставки нужен владелец у книги");
        var c=WarehousePlan.access(actor,BlockPos.of(town.core()));
        var ledger=CourierJob.book(level);
        var shipment=ledger.inbound(town.id(),town.owner(),BlockPos.of(job.work()));
        require(c.town()==town && shipment!=null && shipment.phase()==CourierJob.Phase.CARRYING
                && shipment.supply!=null && shipment.supply.material()!=null,BLOCKED);
        var order=Territory.get(level).homeOrder(shipment.supply.build());
        require(order!=null && SettlementService.checkEvidence(level,town,false),BLOCKED);
        var dest=HomeAssignment.stock(c,order);
        var source=WarehouseSupply.connected(actor,town.id(),shipment.b.source());
        check(town,job,SettlementPayroll.get(level),order,ledger,source,dest);
    }

    static void check(Town town,Vacancy job,SettlementPayroll payroll,HomeBuild.Order order,
                      CourierJob ledger,ChestBlockEntity source,ChestBlockEntity dest) {
        require(job.equals(town.vacancy(job.id())) && "builder".equals(job.role()) && "minecraft:chest".equals(job.workBlock())
                && order.town.equals(town.id()) && order.owner.equals(town.owner()) && order.core.asLong()==town.core()
                && order.chest.asLong()==job.work() && order.chest.equals(dest.getBlockPos())
                && job.id().equals(order.call.job()) && order.origin.save().equals(order.call.save())
                && order.waiting() && !order.complete && !order.paused && !order.installing
                && town.resident(order.worker())==null && !payroll.quarantined() && !payroll.held(town.core())
                && payroll.closed(town.core(),order.worker()),BLOCKED);
        HomeAssignment.verifyReceipt(order,dest.getPersistentData());
        var trip=HomeDelivery.current(order,dest,ledger);
        require(trip!=null && trip.phase()==CourierJob.Phase.CARRYING
                && trip.b.form()==SettlementResidency.Form.MUNICIPAL && town.municipal(trip.b.worker(),trip.b.job())
                && "warehouse_keeper".equals(town.vacancy(trip.b.job()).role())
                && trip.b.source().equals(source.getBlockPos()) && trip.confirmed(new Port(source),new Port(dest)),BLOCKED);
        var cargo=trip.view(town.owner()).cargo();
        require(cargo.getCount()==trip.count && trip.supply.accepts(cargo),BLOCKED);
    }
}
