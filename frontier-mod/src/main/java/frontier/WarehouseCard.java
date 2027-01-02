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
        var card=new CompoundTag();
        card.putUUID("Id",booking.id());
        card.putLong("Corner",plan.corner.asLong());
        card.putString("Front",plan.front.name());
        card.putLong("Door",WarehousePlan.at(plan.corner,plan.front,2,0,0).asLong());
        card.putLong("Lane",WarehousePlan.at(plan.corner,plan.front,2,0,-2).asLong());
        card.putBoolean("Started",plan.started());
        var faults=new LinkedHashMap<BlockPos,String>();
        boolean signed=plan.wood()!=null;
        if (signed) {
            var report=WarehouseBuildInspection.inspect(c,booking.id(),plan,plan.wood());
            card.putInt("Samples",report.samples());
            card.putInt("Installed",report.installed());
            card.putInt("Logs",report.logs());
            card.putInt("Planks",report.planks());
            card.putInt("Chests",report.chests());
            card.putBoolean("Ready",report.ready());
            for (var issue:report.conflicts()) faults.putIfAbsent(issue.pos(),issue.use());
        } else {
            var states=new ArrayList<CompoundTag>(WarehousePlan.SIZE);
            var site=WarehouseSite.inspect(c,plan.corner,plan.front,booking.id(),states);
            card.putInt("Samples",states.size());
            for (var issue:site.conflicts()) faults.putIfAbsent(issue.pos(),issue.use());
            // Only a complete snapshot has matching indices for the unsigned layout.
            if (states.size()==WarehousePlan.SIZE) for (int i=0;i<states.size();i++) if (!plan.matches(i,states.get(i)))
                faults.putIfAbsent(site.cells().get(i).pos(),"Отличается от снимка при бронировании");
        }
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
        WarehouseAgreement.review(actor,core,booking,card);
        out.put("Warehouse",card);
        // Show only actionable differences on the owner's drawing, not the 174 cells of the title itself.
        out.putLongArray("Overlaps",faults.keySet().stream().mapToLong(p->p.atY(0).asLong()).distinct().toArray());
        out.remove("Spot");
        if (signed) {
            if (card.getBoolean("Ready")) return "Собраны все 39 блоков. Оба сундука доступны";
            return "Проверка навеса · зачтено "+card.getInt("Installed")+"/39 · помех "+faults.size();
        }
        if (!plan.started() && card.getInt("Samples")==WarehousePlan.SIZE && faults.isEmpty())
            out.putUUID("Booking",booking.id());
        return faults.isEmpty()?"Площадка забронирована. Откройте карточку навеса"
                :"Осмотрите площадку. Требуют проверки "+faults.size()+" клеток";
    }
}
