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
    static String warehouse(ServerPlayer actor,BlockPos core,LandBook.Request q,CompoundTag out) {
        var a=q.first();
        require(q.choice()>=0 && q.choice()<FRONT.length,"Выберите сторону входа");
        var front=FRONT[q.choice()];
        if (q.action()==LandBook.Action.WITHDRAW) {
            WarehousePlan.cancel(actor,core,q.id());
            return "Бронь склада снята";
        }
        if (q.action()==LandBook.Action.BOOK) {
            WarehousePlan.reserve(actor,core,a,front);
            return "Площадка и въезд забронированы. Материалы не списаны";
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
        var here=Territory.get(actor.serverLevel()).at(a);
        if (here!=null && here.state()==Territory.State.RESERVED && here.kind()==Territory.Kind.STORAGE
                && here.owner().equals(actor.getUUID())) {
            for (var b:WarehousePlan.bookings(actor,core)) if (b.id().equals(here.id()) && !b.touched()) {
                out.putUUID("Booking",b.id());
                break;
            }
        }
        return issue.pos().toShortString()+" · "+issue.part()+" · "+issue.use();
    }
}
