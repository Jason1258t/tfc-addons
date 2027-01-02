package frontier;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.UUID;
import frontier.CourierJob.Phase;
import frontier.CourierOrder.Port;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.phys.Vec3;

/** One straight, level haul. The keeper walks the inner edge. Only the horse drives the cart. */
public final class FreightOrder {
    final UUID horse, cart;
    final Direction side;
    private static final int OFFSET = 3;

    FreightOrder(UUID horse, UUID cart, Direction side) {
        if (horse.equals(cart) || !side.getAxis().isHorizontal()) throw new IllegalArgumentException("Неверная упряжка");
        this.horse = horse;
        this.cart = cart;
        this.side = side;
    }

    private static UUID team(UUID order) {
        return UUID.nameUUIDFromBytes(("frontier:freight/" + order).getBytes(StandardCharsets.UTF_8));
    }

    private static Direction heading(CourierAccess.Binding b) {
        var a = b.source();
        var z = b.receiver();
        int length = a.distManhattan(z);
        if (b.form() != SettlementResidency.Form.PRIVATE || length < 6 || length > 32
                || a.getX() != z.getX() && a.getZ() != z.getZ())
            throw new IllegalArgumentException("Нужны частный договор и прямая дорога длиной от 6 до 32 блоков");
        if (a.getX() != z.getX()) return a.getX() < z.getX() ? Direction.EAST : Direction.WEST;
        return a.getZ() < z.getZ() ? Direction.SOUTH : Direction.NORTH;
    }

    CompoundTag write() {
        var tag = new CompoundTag();
        tag.putUUID("Horse", horse);
        tag.putUUID("Cart", cart);
        tag.putString("Side", side.name());
        return tag;
    }

    static FreightOrder read(CompoundTag tag, CourierAccess.Binding b) {
        Direction side = Direction.valueOf(tag.getString("Side"));
        if (heading(b).getAxis() == side.getAxis()) throw new IllegalArgumentException("Полоса вдоль дороги");
        return new FreightOrder(tag.getUUID("Horse"), tag.getUUID("Cart"), side);
    }

    record Team(AbstractHorse horse, Entity cart, Container inventory) {}

    private static Team find(ServerLevel level, UUID horseId, UUID cartId) {
        var cart = level.getEntity(cartId);
        if (!(level.getEntity(horseId) instanceof AbstractHorse horse) || !(cart instanceof Container inventory)
                || !horse.isAlive() || !cart.isAlive() || cart.isVehicle() || cart.isPassenger()
                || inventory.getContainerSize() == 0) return null;
        var key = BuiltInRegistries.ENTITY_TYPE.getKey(cart.getType());
        if (!key.getNamespace().equals("tfcastikorcarts") || !key.getPath().startsWith("supply_cart/")) return null;
        return new Team(horse, cart, inventory);
    }

    private static boolean near(Entity e, BlockPos feet) {
        return e.distanceToSqr(Vec3.atBottomCenterOf(feet)) <= .64;
    }

    // One lane for the walker, three for the wheels, including the lead horse overrun.
    private boolean clear(ServerPlayer owner, BlockPos origin, Direction forward, int first, int last) {
        var level = owner.serverLevel();
        var points = new ArrayList<BlockPos>();
        for (int step = first; step <= last; step++) {
            for (int i = 1; i <= 4; i++) {
                var p = origin.relative(forward, step).relative(side, i);
                if (!level.isInWorldBounds(p) || !level.getWorldBorder().isWithinBounds(p)
                        || level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4) == null
                        || !level.mayInteract(owner, p) || !level.getBlockState(p.below()).isFaceSturdy(level, p.below(), Direction.UP)
                        || !level.getBlockState(p).isAir() || !level.getBlockState(p.above()).isAir()
                        || !level.getBlockState(p.above(2)).isAir()) return false;
                points.add(p);
            }
        }
        return CourierAccess.permitted(level, owner, points.toArray(BlockPos[]::new));
    }

    /** Upgrade an existing reservation, including one made by SupplyOrder. Never upgrade cargo in transit. */
    public static CourierJob.View hitch(ServerPlayer owner, UUID order, UUID horseId, UUID cartId) {
        var level = owner.serverLevel();
        var book = CourierJob.book(level);
        var o = book.owned(owner.getUUID(), order);
        if (o.freight != null) {
            if (!o.freight.horse.equals(horseId) || !o.freight.cart.equals(cartId))
                throw new IllegalArgumentException("У заказа другая упряжка");
            return o.view(owner.getUUID());
        }
        var b = o.b;
        var forward = heading(b);
        var a = CourierAccess.resolve(level, owner, b.core(), b.worker(), b.receiver());
        var t = find(level, horseId, cartId);
        if (o.phase() != Phase.RESERVED || a == null || !a.binding().equals(b) || t == null
                || owner.distanceToSqr(t.cart) > 36 || owner.distanceToSqr(t.horse) > 36 || !t.inventory.isEmpty()
                || !o.confirmed(new Port(a.source()), new Port(a.receiver()))
                || !o.ready(new Port(a.source()), new Port(a.receiver()), level.registryAccess()))
            throw new IllegalStateException("Нужны свободная грузовая повозка, лошадь и действующая бронь у склада");
        for (var side : new Direction[]{forward.getClockWise(), forward.getCounterClockWise()}) {
            var dock = b.source().relative(side, OFFSET);
            var hitch = dock.relative(forward, 2);
            if (!near(t.cart, dock) || !near(t.horse, hitch)) continue;
            var freight = new FreightOrder(horseId, cartId, side);
            if (!freight.clear(owner, b.source(), forward, -1, b.source().distManhattan(b.receiver()) + 4)
                    || !HorseTeam.claim(owner, team(order), t.horse, t.cart, hitch))
                throw new IllegalStateException("Проверьте полосу, права и занятость упряжки");
            o.freight = freight;
            book.setDirty();
            o.walk.stop();
            return o.view(owner.getUUID());
        }
        throw new IllegalArgumentException("Поставьте повозку в трёх блоках сбоку от склада и лошадь на два блока впереди");
    }

    boolean release(ServerLevel level, UUID order) {
        var t = find(level, horse, cart);
        return t != null && HorseTeam.release(team(order), t.horse, t.cart);
    }

    private static double along(Vec3 delta, Direction forward) {
        return delta.x * forward.getStepX() + delta.z * forward.getStepZ();
    }

    private static void waitFor(CourierOrder o, String reason) {
        o.walk.stop();
        o.reason = reason;
    }

    Team secure(ServerLevel level, CourierOrder o) {
        var t = find(level, horse, cart);
        var forward = heading(o.b);
        var hitch = o.b.source().relative(side, OFFSET).relative(forward, 2);
        return t != null && HorseTeam.secureFreight(team(o.id), o.b.owner(), t.horse, t.cart, hitch, forward) ? t : null;
    }

    // Check an extra column ahead of the team. The obstacle that stopped a loaded trip
    // must not also block backing away from it. Keep the original bounds of the dock.
    record Span(int first, int last) {}
    static Span span(Phase phase, int length, double axle, double lead) {
        int first = (int)Math.round(axle) - 1;
        int last = (int)Math.round(lead) + 1;
        if (phase == Phase.RETURNING && first > -1) first--;
        if (phase == Phase.CARRYING && last < length + 4) last++;
        return new Span(first, last);
    }

    void advance(ServerPlayer owner, CourierOrder o, CourierAccess a, Port source, Port receiver, Team t) {
        var level = owner.serverLevel();
        var key = team(o.id);
        if (!o.freightReady(source, receiver, t.inventory, level.registryAccess())) {
            o.walk.stop();
            return;
        }
        var forward = heading(o.b);
        var start = o.b.source();
        int length = start.distManhattan(o.b.receiver());
        var dock = Vec3.atBottomCenterOf(start.relative(side, OFFSET));
        var axle = t.cart.position().subtract(dock);
        var lead = t.horse.position().subtract(dock);
        double x = along(axle, forward);
        double hx = along(lead, forward);
        var span = span(o.phase(), length, x, hx);
        if (Math.abs(along(axle,side)) > .45 || Math.abs(along(lead,side)) > .45 || Math.abs(axle.y) > .3
                || Math.abs(lead.y) > .3 || x < -.7 || x > length + .7 || hx < x + .8 || hx > x + 3.5
                || !clear(owner, start, forward, span.first(), span.last())) {
            waitFor(o, "Освободите и проверьте полосу движения");
            return;
        }
        boolean loading = o.phase() == Phase.RESERVED;
        var target = o.target();
        double remaining = o.phase() == Phase.CARRYING ? length - x : x;
        var direction = o.phase() == Phase.RETURNING ? forward.getOpposite() : forward;
        boolean parked = remaining <= .25 || loading;
        if (parked && !near(t.cart, target.relative(side, OFFSET))) {
            waitFor(o,"Подведите повозку к месту перегрузки");
            return;
        }
        double leadKeeper = along(a.mob().position().subtract(t.cart.position()), direction);
        if (!parked && leadKeeper > 3) o.walk.stop();
        else if (o.walk.arrived(level, a, target, target.relative(side)) && parked
                && a.mob().distanceToSqr(t.cart) <= 9) {
            o.transferFreight(source, receiver, t.inventory, level.registryAccess());
            if (!o.pending()) {
                if (!HorseTeam.release(key, t.horse, t.cart)) o.reason = "Груз принят. Проверьте снятие брони";
            }
            return;
        }
        if (!parked && a.mob().distanceToSqr(t.cart) <= 25 && leadKeeper > -2.5) {
            o.reason = HorseTeam.drive(key, t.horse, t.cart, forward, o.phase() == Phase.RETURNING) ? "В пути" : "Проверьте упряжку";
        } else o.reason = "Ожидается кладовщик";
    }
}
