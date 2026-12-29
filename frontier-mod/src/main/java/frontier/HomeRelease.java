package frontier;

import frontier.HomeBuild.Order;
import frontier.SettlementService.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import static frontier.Territory.require;

/** One signed relinquishment. The house, road, inventory and completed freight remain in the world. */
final class HomeRelease {
    private HomeRelease() {}
    record Consent(CompoundTag order,boolean registered,List<BlockState> blocks,
                   ChestBlockEntity chest,CompoundTag receipt,boolean erase) {}

    static String reservation(SettlementRoster.Town town,long bed) {
        for (var p:town.settlers()) if (p.bed()==bed)
            return p.form()==SettlementResidency.Form.INDEPENDENT?"Койка закреплена за прибывающим фермером":
                    "Койка закреплена за частным работником до завершения перехода";
        return "Койка закреплена за вакансией. Сначала закройте её или переселите работника";
    }

    static boolean vacant(SettlementRoster.Town town,HomePlan plan) {
        long head=plan.head().asLong();
        require(HomeResidence.occupant(town,plan.head())==null,"Сначала переселите жильца");
        boolean registered=town.homes().contains(head);
        if (registered && !town.freeHome(head)) throw new IllegalArgumentException(reservation(town,head));
        return registered;
    }

    static void stopped(Order order,CourierJob ledger) {
        require(!order.installing,"Сначала сверьте последнюю установку");
        require(!ledger.pendingHome(order.id()),"Завершите рейс или верните груз на склад");
        if (order.complete()) return;
        require(!ledger.occupied(order.chest),"Дождитесь закрытия рейса у рабочего сундука");
        // Before the first placement PAUSE is unavailable while supplies are queued. Unissued
        // trips are only estimates. A cancelled trip must not force a replacement delivery.
        if (order.waiting()) {
            var trip=HomeDelivery.shipment(order,ledger);
            require(trip==null || trip.phase()==CourierJob.Phase.CANCELLED,"Сначала сверьте приёмку груза");
        } else require(order.paused,"Сначала поставьте стройку на паузу");
    }

    /** Do not erase a later house's receipt, even at the same stock address. */
    static boolean erase(Order order,CompoundTag data) {
        if (order.complete() && !data.contains(HomeBuild.STAMP)) return false;
        var stamp=data.getCompound(HomeBuild.STAMP);
        if (order.complete() && stamp.hasUUID("Order") && !stamp.getUUID("Order").equals(order.id())) return false;
        HomeAssignment.verifyReceipt(order,data);
        return true;
    }

    static Consent review(Context c,UUID id) {
        var level=c.level();
        var land=Territory.get(level);
        var order=land.homeOrder(id);
        var plan=land.home(id);
        require(plan!=null && order!=null && order.owner.equals(c.actor().getUUID())
                && order.town.equals(c.town().id()) && order.core.asLong()==c.town().core(),"Выберите свой подписанный дом");
        boolean registered=vacant(c.town(),plan);
        stopped(order,CourierJob.book(level));
        var cells=plan.layout();
        var site=WarehouseSite.claims(c,cells,id,registered?plan.head():null);
        var positions=site.accessible(c,cells);
        var report=site.report(cells);
        require(report.clear(),report.summary());
        var states=new ArrayList<BlockState>();
        for (var pos:positions) {
            require(land.at(pos)==land.parcel(id),"Изменились границы дома");
            var state=level.getBlockState(pos);
            require(!(state.getBlock() instanceof BedBlock && state.getValue(BedBlock.OCCUPIED)),"На кровати спят");
            states.add(state);
        }
        if (!order.complete() && order.done()>0) {
            for (var part:plan.steps().get(order.done()-1).parts())
                require(level.getBlockState(part.pos())==part.state(),"Проверьте последнюю установку · "+part.pos().toShortString());
        }
        require(level.hasChunkAt(order.chest),"Загрузите место рабочего сундука · "+order.chest.toShortString());
        var stock=level.getBlockEntity(order.chest) instanceof ChestBlockEntity box?box:null;
        var data=stock==null?new CompoundTag():stock.getPersistentData();
        boolean clear=erase(order,data);
        if (clear) {
            require(stock!=null && !stock.isRemoved() && level.mayInteract(c.actor(),order.chest)
                    && CourierAccess.permitted(level,c.actor(),new BlockPos[]{order.chest}),"Проверьте доступ к рабочему сундуку");
            if (!order.complete()) HomeAssignment.stock(c,order);
        }
        return new Consent(order.save(),registered,List.copyOf(states),stock,data.getCompound(HomeBuild.STAMP).copy(),clear);
    }

    static void apply(Context c,UUID id,Consent signed) {
        require(signed!=null && signed.equals(review(c,id)),"Дом или заказ изменился. Обновите указ");
        var land=Territory.get(c.level());
        land.releaseHome(land.homeOrder(id),c.actor().getUUID(),c.roster(),c.town(),CourierJob.book(c.level()));
        if (signed.erase()) {
            signed.chest().getPersistentData().remove(HomeBuild.STAMP);
            signed.chest().setChanged();
        }
    }
}
