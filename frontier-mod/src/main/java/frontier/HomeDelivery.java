package frontier;

import frontier.CourierJob.Phase;
import frontier.HomeBuild.Order;
import frontier.SettlementService.Context;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import static frontier.Territory.require;

/** The home bill is a view of the existing order, physical stock and courier ledger. */
final class HomeDelivery {
    private HomeDelivery() {}
    record Recall(UUID id,Phase phase,ChestBlockEntity chest) {}

    static Recall review(Context c,Order order,HomePlan plan,ListTag bill,CompoundTag out) {
        var chest=HomeAssignment.stock(c,order);
        var shipment=current(order,chest,CourierJob.book(c.level()));
        var phase=shipment==null?null:shipment.phase();
        if (shipment!=null) {
            out.putUUID("ShipmentId",shipment.id);
            out.putString("ShipmentPhase",phase.name());
            String route=switch (phase) {
                case RESERVED -> "Груз забронирован";
                case CARRYING -> "Кладовщик несёт груз";
                case RETURNING -> "Возврат на склад";
                case CANCELLED -> shipment.homeLoss()?"Груз списан без возврата. Внесите недостающее вручную":
                        "Рейс отменён. Внесите недостающее вручную";
                case DONE -> "Сверка приёмки";
                case HELD -> "Груз задержан";
            };
            var trip=order.supply.trips().get(order.shipped);
            out.putString("Status",route+" · "+trip.count()+" шт. · склад "+trip.from().toShortString()
                    +(shipment.reason.isBlank()?"":" · "+shipment.reason));
        }
        boolean needsReceiver=shipment==null && order.waiting() && HomeAssignment.needsReceiver(c.town(),
                SettlementPayroll.get(c.level()),order,SettlementService.day(c.level()));
        if (needsReceiver) out.putString("Status","Наймите и оплатите строителя на прежней вакансии"
                +" или внесите остаток вручную, затем смените строителя");
        remaining(order,plan,chest,phase,bill,needsReceiver);
        try {
            var hammer=HomeBuild.hammer(chest);
            out.putInt("Durability",hammer.getMaxDamage()-hammer.getDamageValue());
        } catch (IllegalArgumentException|IllegalStateException broken) {
            out.putInt("Durability",0);
        }
        return recall(shipment,chest);
    }

    static CourierOrder shipment(Order r,CourierJob ledger) {
        if (!r.waiting()) return null;
        var id=r.supply.order(r.id(),r.shipped);
        CourierOrder o;
        try { o=ledger.owned(r.owner,id); }
        catch (IllegalArgumentException unassigned) { return null; }
        var t=r.supply.trips().get(r.shipped);
        require(t.manifest(r.id(),r.worker(),r.call.job()).equals(o.supply)
                && t.keeper().equals(o.b.worker()) && t.job().equals(o.b.job()) && t.from().equals(o.b.source())
                && r.chest.equals(o.b.receiver()) && r.town.equals(o.b.town()) && r.owner.equals(o.b.founder())
                && r.core.equals(o.b.core()) && t.count()==o.count,"Сверьте накладную доставки дома");
        return o;
    }

    static CourierOrder current(Order r,ChestBlockEntity chest,CourierJob ledger) {
        var o=shipment(r,ledger);
        if (o==null) return null;
        var id=o.id;
        if (o.phase()==Phase.RESERVED || o.phase()==Phase.CARRYING) {
            var port=new CourierOrder.Port(chest);
            require(port.matches(id,"Open") && o.receipt().equals(port.data().getCompound(CourierOrder.KEY).get("Irrigation")),
                    "Проверьте накладную в сундуке строителя");
        }
        return o;
    }

    static Recall recall(CourierOrder shipment,ChestBlockEntity chest) {
        if (shipment==null || shipment.phase()!=Phase.CARRYING && shipment.phase()!=Phase.RESERVED) return null;
        return new Recall(shipment.id,shipment.phase(),chest);
    }

    static void cancel(Context c,Order r,Recall offer) {
        var chest=HomeAssignment.stock(c,r);
        require(offer!=null && offer.equals(recall(current(r,chest,CourierJob.book(c.level())),chest)),
                "Состояние рейса изменилось. Обновите страницу");
        CourierJob.cancel(c.actor(),offer.id());
    }

    // Transit means still covered by the signed trips, including batches awaiting their turn.
    static void remaining(Order r,HomePlan plan,ChestBlockEntity chest,Phase phase,ListTag bill) {
        remaining(r,plan,chest,phase,bill,false);
    }

    static void remaining(Order r,HomePlan plan,ChestBlockEntity chest,Phase phase,ListTag bill,boolean needsReceiver) {
        Map<String,Integer> need=new HashMap<>(),pending=new HashMap<>();
        var drawing=plan.drawing();
        for (int i=r.done;i<drawing.size();i++) need.merge(drawing.get(i).item(),1,Integer::sum);
        var shortage=new HashMap<>(need);
        HomeBuild.deductStock(chest,shortage);
        var blocked=new HashSet<String>();
        if (r.waiting() && (phase==Phase.CANCELLED || phase==Phase.RETURNING || phase==Phase.HELD))
            blocked.add(r.supply.trips().get(r.shipped).item());
        for (int i=r.shipped;!needsReceiver && i<r.supply.trips().size();i++) {
            var t=r.supply.trips().get(i);
            if (blocked.contains(t.item()) || i==r.shipped && phase==Phase.DONE) continue;
            // arrived() cannot skip an oversized batch until this item's entire shortage is filled.
            int uncovered=shortage.getOrDefault(t.item(),0)-pending.getOrDefault(t.item(),0);
            if (uncovered>=t.count() || i==r.shipped && phase!=null)
                pending.merge(t.item(),t.count(),Integer::sum);
            else blocked.add(t.item());
        }
        for (var entry:bill) {
            var row=(CompoundTag)entry;
            var item=row.getString("Item");
            int remaining=need.getOrDefault(item,0),missing=shortage.getOrDefault(item,0);
            int transit=Math.min(missing,pending.getOrDefault(item,0));
            row.putInt("Remaining",remaining);
            row.putInt("Stock",remaining-missing);
            row.putInt("Transit",transit);
            row.putInt("Missing",missing-transit);
        }
    }
}
