package frontier;

import java.util.LinkedHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

import static frontier.Territory.require;

/** The client chooses a corner and an orientation. Geometry and conflicts come from the server. */
final class LandPlans {
    private static final Direction[] FRONT={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private LandPlans() {}

    private static WarehousePlan.Booking at(ServerPlayer actor,BlockPos core,BlockPos pos) {
        var here=Territory.get(actor.serverLevel()).at(pos);
        if (here!=null && here.state()==Territory.State.RESERVED && here.kind()==Territory.Kind.STORAGE
                && here.owner().equals(actor.getUUID()))
            for (var b:WarehousePlan.bookings(actor,core)) if (b.id().equals(here.id())) return b;
        return null;
    }

    private static boolean same(WarehousePlan.Booking b,BlockPos corner,Direction front) {
        return b!=null && b.corner().equals(corner) && b.front()==front;
    }

    static String warehouse(ServerPlayer actor,BlockPos core,LandBook.Request q,CompoundTag out) {
        var a=q.first();
        require(q.choice()>=0 && q.choice()<FRONT.length,"Выберите сторону входа");
        var front=FRONT[q.choice()];
        if (q.action()==LandBook.Action.WITHDRAW) {
            // The book signs the displayed drawing, unlike an explicit cancellation by record number.
            var booking=at(actor,core,a);
            require(same(booking,a,front) && booking.id().equals(q.id()),
                    "Бронь изменилась или выбран другой проект. Снова примерьте склад");
            var land=Territory.get(actor.serverLevel());
            require(land.warehouse(land.at(a).town(),actor.getUUID(),q.id()).wood()==null,
                    "Смета навеса уже подписана. Снятие обычной брони недоступно");
            WarehousePlan.cancel(actor,core,q.id());
            return "Бронь склада снята";
        }
        if (q.action()==LandBook.Action.BOOK) {
            WarehousePlan.reserve(actor,core,a,front);
            return "Бронь создана без списаний. Примерьте склад повторно для осмотра";
        }
        var result=WarehousePlan.preview(actor,core,a,front);
        var footprint=new LinkedHashSet<Long>();
        var overlaps=new LinkedHashSet<Long>();
        for (var cell:result.cells()) footprint.add(cell.pos().atY(0).asLong());
        for (var issue:result.conflicts()) overlaps.add(issue.pos().atY(0).asLong());
        out.putLongArray("Footprint",footprint.stream().mapToLong(Long::longValue).toArray());
        out.putLongArray("Overlaps",overlaps.stream().mapToLong(Long::longValue).toArray());
        out.putInt("Issues",result.conflicts().size());
        if (result.clear()) return result.summary();
        int i=Math.floorMod(q.revision(),result.conflicts().size());
        var issue=result.conflicts().get(i);
        out.putInt("Issue",i);
        out.putLong("Spot",issue.pos().asLong());
        if (issue.owner()!=null) out.putUUID("Holder",issue.owner());
        var booking=at(actor,core,a);
        if (same(booking,a,front))
            return WarehouseCard.inspect(actor,core,booking,out);
        if (booking!=null) {
            var overlap=Territory.get(actor.serverLevel()).at(issue.pos());
            if (overlap!=null && booking.id().equals(overlap.id())) {
                var arrow=switch (booking.front()) {
                    case NORTH -> "↑"; case EAST -> "→"; case SOUTH -> "↓"; case WEST -> "←";
                    default -> throw new IllegalStateException("Нет фасада склада");
                };
                return "Здесь ваша бронь. Для осмотра выберите угол "+booking.corner().toShortString()+" и вход "+arrow;
            }
        }
        return issue.pos().toShortString()+" · "+issue.part()+" · "+issue.use();
    }
}
