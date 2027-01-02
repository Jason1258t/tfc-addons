package frontier;

import frontier.HomeBuild.Order;
import frontier.SettlementService.Context;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.Territory.require;

/** The parcel is authoritative. Only an observed fresh placement may replace a lost receipt. */
final class HomeRepair {
    static final String KEY="FrontierHomeReplacement";
    private HomeRepair() {}

    static Order active(Territory land,BlockPos pos) {
        for (var order:land.homeOrders().values())
            if (!order.complete() && order.chest.equals(pos)) return order;
        return null;
    }

    static boolean protectedChest(Territory land,BlockPos pos,CompoundTag data) {
        // If a ledger is unreadable, protect only chests with evidence of a construction order.
        if (land.quarantined()) return data.contains(HomeBuild.STAMP) || data.contains(KEY);
        return active(land,pos)!=null;
    }

    static void owner(Order r,SettlementRoster.Town town,UUID actor) {
        var job=town==null?null:town.vacancy(r.origin.job());
        require(job!=null && r.owner.equals(actor) && r.owner.equals(town.owner()) && r.town.equals(town.id())
                && r.core.asLong()==town.core() && job.work()==r.chest.asLong() && "builder".equals(job.role())
                && "minecraft:chest".equals(job.workBlock()),"Проверьте исходное рабочее место стройки");
    }

    static void placed(ServerPlayer actor,Order r) {
        var level=actor.serverLevel();
        var town=SettlementRoster.get(level).town(r.town);
        owner(r,town,actor.getUUID());
        require(!actor.isSpectator() && actor.mayBuild() && level.mayInteract(actor,r.chest)
                && Territory.get(level).inside(r.town,r.chest)
                && CourierAccess.permitted(level,actor,new BlockPos[]{r.chest.below(),r.chest,r.chest.above()}),
                "Нет прав на восстановление сундука");
        var stock=TerritoryGuard.warehouse(actor,town,r.chest);
        require(stock.isEmpty() && stock.getPersistentData().isEmpty(),"Поставьте новый пустой одиночный сундук");
        stock.getPersistentData().putUUID(KEY,r.id());
        stock.setChanged();
    }

    record Offer(ChestBlockEntity source,CompoundTag order,CourierJob.Phase phase,UUID shipment,ChestBlockEntity bin) {
        boolean loss() { return bin!=null; }
    }

    static Offer inspect(Order r,ChestBlockEntity chest,boolean occupied,CourierJob.Phase phase) {
        require(!r.complete() && !r.installing,"Сначала сверьте последнюю установку");
        require(!occupied && (phase==null || phase==CourierJob.Phase.CANCELLED),
                "Сначала сверьте исходный сундук и доставку");
        return empty(r,chest,phase,null,null);
    }

    private static Offer empty(Order r,ChestBlockEntity chest,CourierJob.Phase phase,UUID shipment,ChestBlockEntity bin) {
        var data=chest.getPersistentData();
        require(!chest.isRemoved() && chest.getBlockPos().equals(r.chest)
                && data.size()==1 && data.hasUUID(KEY) && r.id().equals(data.getUUID(KEY)),
                "Нужен новый сундук владельца · "+r.chest.toShortString());
        require(chest.isEmpty(),"До подтверждения освободите новый сундук · "+r.chest.toShortString());
        return new Offer(chest,r.save(),phase,shipment,bin);
    }

    static Offer review(Context c,Order r) {
        owner(r,c.town(),c.actor().getUUID());
        var l=c.level();
        var ledger=CourierJob.book(l);
        var stock=HomeBuild.source(c,r.chest);
        var shipment=HomeDelivery.shipment(r,ledger);
        // An uncollected reservation has no cargo. Cancel it separately before signing a replacement.
        if (shipment!=null && shipment.phase()==CourierJob.Phase.RESERVED && !r.installing && !r.complete())
            return empty(r,stock,shipment.phase(),shipment.id,null);
        if (shipment!=null && (shipment.phase()==CourierJob.Phase.CARRYING || shipment.phase()==CourierJob.Phase.RETURNING)) {
            var bin=WarehouseSupply.connected(c.actor(),r.town,shipment.b.source());
            return loss(r,ledger,stock,bin);
        }
        var offer=inspect(r,stock,ledger.occupied(r.chest),shipment==null?null:shipment.phase());
        HomePlan.check(c.actor(),r.core,r.id(),r.done());
        require(SettlementService.checkEvidence(l,c.town(),false),"Проверьте ведомость поселения");
        return offer;
    }

    static Offer loss(Order r,CourierJob ledger,ChestBlockEntity replacement,ChestBlockEntity bin) {
        var o=HomeDelivery.shipment(r,ledger);
        require(o!=null && !r.complete() && !r.installing && !r.paused && bin!=replacement
                && r.supply.authorized(o,r.shipped,bin) && o.canWriteOffHome(new CourierOrder.Port(bin)),
                "Сверьте накладную и груз на исходном складе");
        return empty(r,replacement,o.phase(),o.id,bin);
    }

    static void writeOff(Order r,CourierJob ledger,Offer expected,Offer current) {
        require(current.loss() && current.equals(expected) && current.equals(loss(r,ledger,current.source(),current.bin())),
                "Условия списания изменились. Обновите страницу");
        // Close only the shipment. The replacement stays empty and unconfirmed until a separate RESTORE.
        ledger.writeOffHome(r.owner,current.shipment(),current.phase(),new CourierOrder.Port(current.bin()));
    }

    static void restore(Order r,Offer expected,Offer current) {
        require(current!=null && current.shipment()==null && current.equals(expected)
                && current.order().equals(r.save()),"Обновите подтверждение восстановления");
        var chest=current.source();
        require(expected.equals(inspect(r,chest,false,current.phase())),"Обновите подтверждение восстановления");
        // Never continue a walk that started with the old chest or skip the next shortage check.
        r.call.route().stop(null);
        r.entrance=r.goal=null;
        chest.getPersistentData().remove(KEY);
        r.stamp(chest);
        r.retry=0;
        r.note="";
    }
}
