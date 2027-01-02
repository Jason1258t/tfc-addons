package frontier;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import frontier.CourierAccess.Binding;
import frontier.CourierOrder.Port;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** Dimension-local receipts. Closed IDs are never recycled. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class CourierJob extends SettlementData {
    public enum Phase { RESERVED, CARRYING, RETURNING, DONE, CANCELLED, HELD }
    public record View(UUID order, UUID worker, BlockPos source, BlockPos receiver, int count,
                       Phase phase, ItemStack cargo, String reason) {}

    private static final int MAX_ORDERS = 4096, MAX_PENDING = 32;
    private final Map<UUID,CourierOrder> orders = new LinkedHashMap<>();
    private final Map<UUID,CourierOrder> open = new LinkedHashMap<>();
    private final HolderLookup.Provider lookup;
    private boolean busy;

    CourierJob(HolderLookup.Provider lookup) { this.lookup = lookup; }

    static CourierJob book(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Нужен серверный поток");
        return get(level, "frontier_courier", () -> new CourierJob(level.registryAccess()), CourierJob::load);
    }

    public static boolean active(ServerLevel level, UUID worker) {
        var job = book(level);
        var order = job.open.get(worker);
        return MailRoutes.walking(level,worker) || KitchenPurchase.walking(level,worker) || !job.quarantined() && order != null
                && order.onDuty(ResidentRoutinePolicy.get().phase(level.getDayTime()).activity());
    }

    public static boolean pending(ServerLevel level, UUID worker) {
        var job = book(level);
        return job.quarantined() || job.open.containsKey(worker) || KitchenPurchase.pending(level,worker) || MailRoutes.pending(level,worker);
    }

    // Read-only during advance(). This exception cannot reserve a new shipment.
    boolean returningHome(CourierAccess.Binding b,CourierOrder.Supply manifest,UUID expected) {
        var order=open.get(b.worker());
        return !quarantined() && order!=null && order.phase()==Phase.RETURNING && manifest.material()!=null
                && order.id.equals(expected) && order.b.equals(b) && manifest.equals(order.supply);
    }

    boolean pendingHome(UUID booking) {
        available();
        return open.values().stream().anyMatch(o->o.supply!=null && o.supply.material()!=null
                && booking.equals(o.supply.build()));
    }

    boolean occupied(BlockPos pos) {
        available();
        return open.values().stream().anyMatch(o->o.b.source().equals(pos) || o.b.receiver().equals(pos));
    }

    // The book only shows the last municipal receipt for this address and settlement.
    CourierOrder inbound(UUID town,UUID founder,BlockPos receiver) {
        available();
        CourierOrder last=null;
        for (var o:orders.values()) {
            if (o.b.form()!=SettlementResidency.Form.MUNICIPAL || !o.b.town().equals(town)
                    || !o.b.owner().equals(founder) || !o.b.receiver().equals(receiver)) continue;
            if (o.pending()) return o;
            last=o;
        }
        return last;
    }

    public static View assign(ServerPlayer actor, BlockPos core, UUID order, UUID worker, BlockPos receiver, int count) {
        var level = actor.serverLevel();
        var job = book(level);
        job.available();
        if (job.orders.containsKey(order))
            return job.replay(actor.getUUID(), core, order, worker, receiver, count);
        job.busy = true;
        try {
            var a = CourierAccess.resolve(level, actor, core, worker, receiver);
            if (a == null) throw new IllegalArgumentException("Проверьте наём, владельца, доступ и адреса складов");
            boolean canopy=WarehouseSupply.at(level,receiver)!=null;
            if (canopy) {
                var stack=a.source().getItem(0);
                if (stack.isEmpty() || count<1 || count>stack.getCount()
                        || CourierOrder.space(a.receiver(),false,stack.copyWithCount(count),job.lookup)<0)
                    throw new IllegalArgumentException("Для партии нет подходящей ячейки в сундуке TFC");
            }
            var result=job.reserve(order, a.binding(), count, new Port(a.source()), new Port(a.receiver()));
            if (!canopy) TerritoryGuard.storage(actor,a.binding().town(),receiver,true);
            return result;
        } finally {
            job.busy = false;
        }
    }

    /** Internal route for one accepted irrigation delivery. Ordinary commands cannot target a workplace. */
    static View assignSupply(ServerPlayer actor,BlockPos core,UUID order,UUID worker,BlockPos source,
                             BlockPos receiver,int count,CourierOrder.Supply supply) {
        var level=actor.serverLevel();
        var job=book(level);
        job.available();
        if (supply==null || supply.build().equals(LandBook.NONE) || order.equals(LandBook.NONE))
            throw new IllegalArgumentException("Нужен подтверждённый монтаж");
        if (job.orders.containsKey(order)) {
            var o=job.owned(actor.getUUID(),order);
            if (!supply.equals(o.supply) || !o.b.source().equals(source) || !o.b.core().equals(core)
                    || !o.b.worker().equals(worker) || !o.b.receiver().equals(receiver) || count!=o.count)
                throw new IllegalArgumentException("UUID уже назначен другому заказу");
            return o.view(actor.getUUID());
        }
        job.busy=true;
        try {
            var a=CourierAccess.supply(level,actor,core,worker,source,receiver,supply);
            if (a==null) throw new IllegalArgumentException("Проверьте наём, оплату, склад и поручение строителя");
            return job.reserve(order,a.binding(),count,new Port(a.source()),new Port(a.receiver()),null,null,supply);
        } finally {
            job.busy=false;
        }
    }

    /** Attach before the first walking tick. A failed new request must never depart on foot. */
    public static View assignFreight(ServerPlayer actor, BlockPos core, UUID order, UUID worker, BlockPos receiver,
                                     int count, UUID horse, UUID cart) {
        var job = book(actor.serverLevel());
        boolean created = !job.orders.containsKey(order);
        assign(actor, core, order, worker, receiver, count);
        try {
            return FreightOrder.hitch(actor, order, horse, cart);
        } catch (RuntimeException failure) {
            if (created) cancel(actor, order);
            throw failure;
        }
    }

    public static View status(ServerPlayer actor, UUID order) {
        return book(actor.serverLevel()).owned(actor.getUUID(), order).view(actor.getUUID());
    }

    public static View cancel(ServerPlayer actor, UUID order) {
        var level = actor.serverLevel();
        var job = book(level);
        var o = job.owned(actor.getUUID(), order);
        if (o.freight != null && o.phase() == Phase.RESERVED && !o.freight.release(level, order))
            throw new IllegalStateException("Дождитесь загрузки упряжки для снятия брони");
        return job.cancelOwned(actor.getUUID(), order);
    }

    private void available() {
        mutable();
        if (busy) throw new IllegalStateException("Доставка занята");
    }

    CourierOrder owned(UUID owner, UUID id) {
        available();
        var o = orders.get(id);
        if (o == null || !owner.equals(o.b.owner())) throw new IllegalArgumentException("Заказ недоступен");
        return o;
    }

    View replay(UUID owner, BlockPos core, UUID id, UUID worker, BlockPos receiver, int count) {
        var o = owned(owner, id);
        if (o.supply!=null || !o.b.core().equals(core) || !o.b.worker().equals(worker) || !o.b.receiver().equals(receiver)
                || o.count != count) throw new IllegalArgumentException("UUID уже назначен другому заказу");
        return o.view(owner);
    }

    View cancelOwned(UUID owner, UUID id) {
        var o = owned(owner, id);
        o.cancel();
        if (!o.pending()) open.remove(o.b.worker(), o);
        setDirty();
        o.walk.stop();
        return o.view(owner);
    }

    void writeOffHome(UUID owner,UUID id,Phase expected,Port source) {
        var o=owned(owner,id);
        if (o.phase()!=expected || open.get(o.b.worker())!=o)
            throw new IllegalStateException("Рейс изменился. Обновите страницу");
        o.writeOffHome(source);
        open.remove(o.b.worker(),o);
        setDirty();
        o.walk.stop();
    }

    private void checkCapacity(CourierOrder o) {
        if (orders.size() >= MAX_ORDERS || orders.containsKey(o.id))
            throw new IllegalStateException("Журнал заполнен или UUID занят");
        if (o.pending()) {
            if (open.size() >= MAX_PENDING || open.containsKey(o.b.worker()))
                throw new IllegalStateException("Кладовщик занят или нет свободного маршрута");
            for (var other : open.values()) {
                for (var pos : new BlockPos[]{o.b.source(), o.b.receiver()})
                    if (other.b.source().equals(pos) || other.b.receiver().equals(pos))
                        throw new IllegalStateException("Склад занят другой доставкой");
            }
        }
    }

    private void index(CourierOrder o) {
        checkCapacity(o);
        if (o.pending()) open.put(o.b.worker(), o);
        orders.put(o.id, o);
    }

    private void reusable(Port port, UUID actor, BlockPos pos) {
        if (!port.data().contains(CourierOrder.KEY)) return;
        var marker = port.data().getCompound(CourierOrder.KEY);
        var last = marker.hasUUID("Order") ? orders.get(marker.getUUID("Order")) : null;
        if (last == null || last.pending() || !actor.equals(last.b.owner())
                || !(last.b.source().equals(pos) || last.b.receiver().equals(pos)))
            throw new IllegalArgumentException("Чужая или неподтверждённая метка склада");
    }

    // A replay never reruns seller selection or touches the buyer inventory.
    View supply(UUID buyer, BlockPos core, UUID id, UUID worker, BlockPos receiver, int count, String item,
                long ceiling, java.util.function.Supplier<View> create) {
        available();
        var old = orders.get(id);
        if (old != null) {
            var view = replay(buyer, core, id, worker, receiver, count);
            if (old.purchase == null || !old.purchase.item().equals(item) || old.purchase.ceiling() != ceiling)
                throw new IllegalArgumentException("UUID уже назначен другому заказу");
            return view;
        }
        busy = true;
        try {
            return create.get();
        } finally {
            busy = false;
        }
    }

    View reserve(UUID id, Binding b, int count, Port source, Port receiver) {
        return reserve(id, b, count, source, receiver, null, null);
    }

    View reserve(UUID id, Binding b, int count, Port source, Port receiver,
                 SupplyOrder.Purchase purchase, Runnable deposit) {
        return reserve(id,b,count,source,receiver,purchase,deposit,null);
    }

    View reserve(UUID id,Binding b,int count,Port source,Port receiver,
                 SupplyOrder.Purchase purchase,Runnable deposit,CourierOrder.Supply supply) {
        mutable();
        if (source.items() == receiver.items() || source.data() == receiver.data())
            throw new IllegalArgumentException("Для доставки нужны разные склады");
        reusable(source, b.owner(), b.source());
        reusable(receiver, b.owner(), b.receiver());
        var o = new CourierOrder(id, b, count);
        if (supply!=null) {
            supply.check(b,count);
            o.supply=supply;
            if (purchase!=null || deposit!=null || !o.authorized(source,receiver))
                throw new IllegalArgumentException("Нет квитанции на монтаж");
        }
        if (!o.sameChests(source, receiver)) throw new IllegalStateException("Склад выгружен");
        checkCapacity(o);
        if (purchase != null) {
            o.purchase = purchase;
            deposit.run();
        }
        o.reserve(source, lookup);
        if (supply!=null && !o.ready(source,receiver,lookup)) throw new IllegalArgumentException(o.reason);
        index(o);
        setDirty();
        source.mark(id,"Reserved",o.receipt());
        receiver.mark(id,"Open",o.receipt());
        return o.view(b.owner());
    }

    void visit(CourierOrder o, Port source, Port receiver, BlockPos reached) {
        mutable();
        if (open.get(o.b.worker()) != o || !o.moving()) return;
        if (!o.target().equals(reached)) {
            o.reason = "Ожидается прибытие, проверьте проход";
            return;
        }
        var before = o.phase();
        try {
            o.arrive(source, receiver, lookup);
        } finally {
            if (o.phase() != before) setDirty();
            if (!o.pending()) open.remove(o.b.worker(), o);
        }
    }

    private void advance(ServerLevel level, CourierOrder o) {
        if (!o.moving()) return;
        // The temporary horse goal is not serialized. Restore it even before the employer reconnects.
        var team = o.freight == null ? null : o.freight.secure(level, o);
        if (o.freight != null && team == null) {
            o.walk.stop();
            o.reason = "Проверьте лошадь, повозку и сцепку";
            return;
        }
        if (!o.onDuty(ResidentRoutinePolicy.get().phase(level.getDayTime()).activity())) {
            o.walk.stop();
            o.reason = "Вне рабочего времени";
            return;
        }
        var b = o.b;
        var owner = level.players().stream().filter(p -> b.owner().equals(p.getUUID())).findFirst().orElse(null);
        var access = o.supply==null ? CourierAccess.returning(level,owner,o)
                : CourierAccess.supply(level,owner,b.core(),b.worker(),b.source(),b.receiver(),o.supply);
        if (access==null && o.supply==null) access=CourierAccess.resolve(level, owner, b.core(), b.worker(), b.receiver());
        if (access == null || !access.binding().equals(b)) {
            o.walk.stop();
            o.reason = "Проверьте владельца, наём, загрузку и доступ к складам";
            return;
        }
        var source = new Port(access.source());
        var receiver = access.receiver()==null ? null : new Port(access.receiver());
        if (!o.confirmed(source, receiver)) {
            o.walk.stop();
            o.reason = "Изменилась метка склада, нужна сверка";
            return;
        }
        if (o.freight != null) {
            var before = o.phase();
            try {
                o.freight.advance(owner, o, access, source, receiver, team);
            } finally {
                if (before != o.phase()) setDirty();
                if (!o.pending()) open.remove(o.b.worker(), o);
            }
            return;
        }
        if (!o.ready(source, receiver, lookup)) {
            o.walk.stop();
            return;
        }
        var target = o.target();
        visit(o, source, receiver, o.walk.arrived(level, access, target) ? target : null);
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var job = book(level);
        if (job.quarantined() || job.busy || job.open.isEmpty()) return;
        job.busy = true;
        try {
            for (var o : java.util.List.copyOf(job.open.values())) {
                if (o.freight == null && level.getGameTime() % 20 != 0) continue;
                try {
                    job.advance(level, o);
                } catch (RuntimeException failure) {
                    o.walk.stop();
                    o.reason = "Ошибка доставки, требуется проверка";
                    org.slf4j.LoggerFactory.getLogger("frontier").warn("Courier order {}", o.id, failure);
                }
            }
        } finally {
            job.busy = false;
        }
    }

    @Override CompoundTag encode(CompoundTag root) {
        var list = new ListTag();
        for (var o : orders.values()) list.add(o.write(lookup));
        root.put("Orders", list);
        return root;
    }

    static CourierJob load(CompoundTag root, HolderLookup.Provider lookup) {
        var job = new CourierJob(lookup);
        try {
            header(root);
            var canonical = root.copy();
            for (var row : rows(canonical, "Orders", MAX_ORDERS)) job.index(CourierOrder.read((CompoundTag)row, lookup));
            if (!canonical.equals(job.save(new CompoundTag(), lookup))) throw new IllegalArgumentException("courier schema");
            if (!root.equals(canonical)) job.setDirty();
        } catch (RuntimeException invalid) {
            job.quarantine(root, invalid);
        }
        return job;
    }
}
