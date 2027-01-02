package frontier;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import static frontier.MailRoutes.*;
import static frontier.Territory.require;

/** One additional sealed stop. Only the leading ticket owns a movement goal or a rescue marker. */
final class MailBag {
    private MailBag() {}
    private static final String TFC="net.dries007.tfc.";

    record Load(int weight,long lifetime) {}
    static boolean fits(Load first,Load next,int steps) {
        return fits(first,next,steps,new MailKit.Capacity(MailKit.Kind.BAG,64),20);
    }
    static boolean fits(Load first,Load next,int steps,MailKit.Capacity kit,int skill) {
        long margin=MailKit.margin(steps,skill);
        return steps>0 && first.weight>0 && next.weight>0 && (long)first.weight+next.weight<=kit.units()
                && first.lifetime>margin && next.lifetime>margin;
    }
    static boolean passes(List<BlockPos> path,BlockPos first) {
        return path.stream().anyMatch(p->p.getY()==first.getY() && p.distManhattan(first)==1);
    }
    private static Load measure(ServerLevel l,ItemStack original,boolean meal) throws ReflectiveOperationException {
        var stack=KitchenReadiness.detached(l,original);
        var sizes=TFC+"common.component.size.";
        var size=Class.forName(sizes+"ItemSizeManager").getMethod("get",ItemStack.class).invoke(null,stack);
        var weight=Class.forName(sizes+"IItemSize").getMethod("getWeight",ItemStack.class).invoke(size,stack);
        int limit=Class.forName(sizes+"Weight").getField("stackSize").getInt(weight);
        if (limit<=0) return new Load(0,0);
        int units=Math.ceilDiv(64*stack.getCount(),limit);
        var state=CourierFood.inspect(stack,CourierFood.NONE);
        if (!meal && state==CourierFood.State.OTHER) return new Load(units,Long.MAX_VALUE);
        if (state!=CourierFood.State.FRESH) return new Load(units,0);
        var food=Class.forName(TFC+"common.component.food.FoodCapability").getMethod("get",ItemStack.class).invoke(null,stack);
        long date=(long)Class.forName(TFC+"common.component.food.IFood").getMethod("getRottenDate").invoke(food);
        var clock=Class.forName(TFC+"util.calendar.Calendars").getField("SERVER").get(null);
        long now=(long)Class.forName(TFC+"util.calendar.ICalendar").getMethod("getTicks").invoke(clock);
        return new Load(units,date>now?date-now:0);
    }

    static Trip companion(MailRoutes book,Trip lead) {
        for (var t:book.trips.values()) if (lead.id.equals(t.follows)) return t;
        return null;
    }

    static void validate(MailRoutes book,Trip next) {
        if (next.follows==null) return;
        var lead=book.trips.get(next.follows);
        require(lead!=null && lead.follows==null && companion(book,lead)==null && lead.slot()==next.slot()
                && lead.phase!=Phase.WAIT && lead.phase!=Phase.COLLECT && !lead.cargo.isEmpty()
                && (lead.worker!=null || lead.phase==Phase.RESCUE || lead.phase==Phase.HELD)
                && next.worker==null && next.job==null && next.seal==null
                && (next.phase==Phase.OUT || next.phase==Phase.BACK || next.phase==Phase.HELD)
                && book.boxes.get(lead.to).town.equals(book.boxes.get(next.to).town)
                && lead.source(book).getY()==next.source(book).getY()
                && (next.ticket==null || lead.ticket.menu().point().equals(next.ticket.menu().point())),
                "Сверьте обе квитанции сумки");
    }

    static void promote(MailRoutes book,Trip lead) {
        var next=companion(book,lead);
        if (next==null) return;
        require(lead.worker!=null && lead.job!=null,"Проверьте курьера второй посылки");
        next.follows=null;
        next.worker=lead.worker;
        next.job=lead.job;
        if (lead.seal!=null) {
            var s=lead.seal;
            next.seal=new MailRescue.Seal(s.lost(),s.marker(),s.site(),s.cause(),next.phase==Phase.BACK);
            next.watch=lead.watch;
            next.risk=lead.risk;
        }
    }

    static Trip next(MailRoutes book,Trip lead) {
        if (lead.phase!=Phase.OUT || lead.retryAt!=0 || lead.worker==null || lead.seal!=null || companion(book,lead)!=null) return null;
        var town=book.boxes.get(lead.to).town;
        boolean after=false;
        for (var t:book.trips.values()) {
            if (t==lead) { after=true; continue; }
            if (!t.queued() || !town.equals(book.boxes.get(t.to).town)) continue;
            // A second meal from the same pickup is checked on the actual tray below.
            if (t.ticket!=null && !t.readyForPickup && (!after || lead.ticket==null)) continue;
            if (t.phase==Phase.COLLECT) return null;
            if (t.phase==Phase.WAIT) return after && t.slot()==lead.slot()?t:null;
        }
        return null;
    }

    static void tryLoad(ServerLevel l,MailRoutes book,Trip lead,CourierAccess access) {
        var extra=next(book,lead);
        if (extra==null) return;
        var mob=access.mob();
        var pickup=extra.source(book);
        var first=book.boxes.get(lead.to);
        var last=book.boxes.get(extra.to);
        if (!mob.onGround() || mob.blockPosition().getY()!=pickup.getY()
                || mob.distanceToSqr(pickup.getCenter())>2.25 || !l.hasChunkAt(pickup)
                || !last.intact(l) || !book.allowed(extra)) return;
        if (extra.ticket!=null && !lead.ticket.menu().point().equals(extra.ticket.menu().point())) return;
        if (extra.ticket==null && !book.boxes.get(extra.from).intact(l)) return;
        var hit=l.clip(new ClipContext(mob.getEyePosition(),Vec3.atCenterOf(pickup),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,mob));
        if (hit.getType()!=HitResult.Type.BLOCK || !pickup.equals(hit.getBlockPos())) return;
        var approach=MailCourier.best(l,access,last.pos);
        if (approach.stand()==null || !passes(PostRoute.preview(l,mob,access.binding().core().atY(pickup.getY()),
                approach.stand()),first.pos)) return;
        PizzaOrders.Run order=null;
        net.minecraft.world.level.block.entity.ChestBlockEntity box=null;
        ItemStack cargo=extra.cargo;
        try {
            if (extra.ticket!=null) {
                box=MailCourier.till(l,extra);
                order=PizzaOrders.get(l).find(extra.ticket);
                if (order==null || !order.onTray(box) || order.expired(l,box)) return;
                cargo=order.serving(box);
            }
            var kit=MailKit.inspect(mob,KitchenReadiness.detached(l,lead.cargo),KitchenReadiness.detached(l,cargo));
            if (kit.units()==0 || !fits(measure(l,lead.cargo,lead.ticket!=null),measure(l,cargo,extra.ticket!=null),
                    approach.steps(),kit,MailKit.skill(mob.getPersistentData()))) return;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) {
            return; // A missing weight or lifetime only rules out this combination.
        }
        if (order!=null) {
            extra.worker=lead.worker; extra.job=lead.job;
            try { order.dispatch(l,box,mob,extra); }
            catch (RuntimeException | LinkageError changed) {
                if (extra.phase==Phase.HELD) extra.status="Сверьте выдачу второго заказа";
                return;
            } finally { extra.worker=null; extra.job=null; }
        }
        extra.phase=Phase.OUT;
        extra.follows=lead.id;
        extra.status="";
        book.changed();
    }
}
