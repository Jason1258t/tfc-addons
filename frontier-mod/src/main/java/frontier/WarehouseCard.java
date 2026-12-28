package frontier;

import frontier.materials.BlockPalette;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;

/** Read-only survey of the exact reservation, including sites already marked as started.
 * Keep PLAN's normal report about conflicts with a new project separate from this inspection. */
final class WarehouseCard {
    private WarehouseCard() {}

    static String inspect(ServerPlayer actor,BlockPos core,WarehousePlan.Booking booking,CompoundTag out) {
        var c=WarehousePlan.access(actor,core);
        var plan=Territory.get(c.level()).warehouse(c.town().id(),actor.getUUID(),booking.id());
        var states=new ArrayList<CompoundTag>(WarehousePlan.SIZE);
        // Ignore only this title. Keep all other checks, including access and loaded chunks.
        var site=WarehouseSite.inspect(c,plan.corner,plan.front,booking.id(),states);
        var card=new CompoundTag();
        card.putUUID("Id",booking.id());
        card.putLong("Corner",plan.corner.asLong());
        card.putString("Front",plan.front.name());
        card.putLong("Door",WarehousePlan.at(plan.corner,plan.front,2,0,0).asLong());
        card.putLong("Lane",WarehousePlan.at(plan.corner,plan.front,2,0,-2).asLong());
        card.putBoolean("Started",plan.started());
        card.putInt("Samples",states.size());
        var faults=new LinkedHashMap<BlockPos,String>();
        for (var issue:site.conflicts()) faults.putIfAbsent(issue.pos(),issue.use());
        // Samples are in layout order only for a complete site. Never compare a shifted suffix.
        boolean complete=states.size()==WarehousePlan.SIZE;
        if (complete) for (int i=0;i<states.size();i++) if (!plan.matches(i,states.get(i)))
            faults.putIfAbsent(site.cells().get(i).pos(),"Отличается от снимка при бронировании");
        var rows=new ListTag();
        faults.forEach((p,reason)->{
            var row=new CompoundTag();
            row.putLong("Pos",p.asLong());
            row.putString("Reason",reason);
            rows.add(row);
        });
        card.put("Faults",rows);
        // The layout on screen uses exactly the same drawing as the material estimate.
        var drawing=WarehouseCanopy.drawing(plan.corner,plan.front);
        for (var slot:List.of("posts","bins","cover"))
            card.putLongArray(slot,drawing.stream().filter(cell->cell.slot().equals(slot))
                    .mapToLong(cell->BlockPalette.at(plan.corner,cell.pos()).asLong()).toArray());
        if (complete) WarehouseCanopy.describe(actor,plan.corner,plan.front,card);
        out.put("Warehouse",card);
        // Show only actionable differences on the owner's drawing, not the 174 cells of the title itself.
        out.putLongArray("Overlaps",faults.keySet().stream().mapToLong(p->p.atY(0).asLong()).distinct().toArray());
        out.remove("Spot");
        if (!plan.started() && complete && faults.isEmpty()) out.putUUID("Booking",booking.id());
        return faults.isEmpty()?"Площадка забронирована. Откройте карточку навеса"
                :"Осмотрите площадку. Требуют проверки "+faults.size()+" клеток";
    }
}
