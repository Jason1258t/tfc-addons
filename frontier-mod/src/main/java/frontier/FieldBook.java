package frontier;

import frontier.SettlementService.Context;
import frontier.Territory.Parcel;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import static frontier.Territory.require;

/** The map provides a field cell, never a farmer ID. The same farmer can own several registered fields. */
final class FieldBook {
    private FieldBook() {}

    private static boolean owned(Context c,Parcel field) {
        return field!=null && field.kind()==Territory.Kind.FIELD && field.state()==Territory.State.ACTIVE
                && field.town().equals(c.town().id()) && field.owner().equals(c.actor().getUUID());
    }

    private static String review(Context c,Parcel field,BlockPos pos,CompoundTag card) {
        var level=c.level();
        if (!level.hasChunkAt(pos) || !level.mayInteract(c.actor(),pos)
                || !CourierAccess.permitted(level,c.actor(),new BlockPos[]{pos}))
            return "Проверьте доступ к полю и загрузку участка";
        var farmer=c.town().independent(field.operator());
        if (farmer==null || !field.operator().equals(farmer.lotOwner()))
            return "У поля нет действующего фермера";
        var sites=new ArrayList<LandReview.Site>(1);
        Earthworks.visitSites(level,s->{
            var p=s.plot();
            if (s.farmer().equals(farmer.npc()) && p.owner().equals(field.owner()) && p.town().equals(field.town())
                    && p.core().equals(c.core().getBlockPos())) sites.add(s);
        });
        if (sites.size()!=1) return "Для этого поля нет поручения по уходу";
        var site=sites.getFirst();
        if (!field.cells().containsAll(Territory.columns(site.beds())))
            return "Поручение фермера относится к другому полю";
        card.putInt("Beds",site.beds().size());
        var outlet=site.outlet();
        if (outlet==null) return "В поручении не отмечена точка подачи воды";
        var npc=level.getEntity(farmer.npc());
        if (npc==null || !npc.isAlive() || npc.isRemoved()) return "Фермер недоступен. Проверьте загрузку его участка";
        if (!level.hasChunkAt(outlet) || !level.mayInteract(c.actor(),outlet)
                || !CourierAccess.permitted(level,c.actor(),new BlockPos[]{outlet}))
            return "Проверьте доступ к точке подачи воды";
        card.putLong("Outlet",outlet.asLong());
        // Read the existing instruction only. No forecast, consent, stop timer or pump action on inspection.
        var inlet=Territory.get(level).at(outlet);
        if (inlet!=null && inlet.kind()==Territory.Kind.WATER && inlet.state()==Territory.State.ACTIVE
                && inlet.town().equals(field.town()) && inlet.owner().equals(field.owner())) {
            var status=level.getBlockEntity(outlet) instanceof IrrigationValve valve && !valve.isRemoved()
                    ?valve.status(c.actor(),site.order()):"Автополив недоступен · на водозаборе нет вентиля";
            card.putString("Irrigation",status);
        }
        return "";
    }

    static void inspect(Context c,Parcel field,BlockPos pos,CompoundTag out) {
        if (!owned(c,field)) return;
        var card=new CompoundTag();
        card.putLong("Pos",pos.asLong());
        card.putInt("Beds",0);
        try {
            card.putString("Reason",review(c,field,pos,card));
        } catch (IllegalArgumentException|IllegalStateException unavailable) {
            // An unavailable maintenance ledger must not prevent ordinary land inspection.
            card.putString("Reason","Сначала сверьте поручение по уходу за полем");
        }
        out.put("FieldCare",card);
    }

    static void forecast(Context c,LandBook.Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu menu && menu.containerId==q.menu()
                && menu.corePos().equals(c.core().getBlockPos()) && menu.stillValid(c.actor())
                && SettlementService.hiringOpen(c.core()),"Откройте книгу действующей фактории");
        require(q.first().equals(q.last()) && (q.choice()==0 || q.choice()==1),"Выберите одну точку и культуру");
        var field=Territory.get(c.level()).at(q.first());
        require(owned(c,field) && field.id().equals(q.id()) && field.version()==q.revision(),
                "Участок изменился. Снова осмотрите своё действующее поле");
        inspect(c,field,q.first(),out);
        String reason=out.getCompound("FieldCare").getString("Reason");
        require(reason.isEmpty(),reason);
        var crop=q.choice()==0?FieldCrop.CABBAGE:FieldCrop.CARROT;
        String forecast=Earthworks.forecast(c.actor(),c.core().getBlockPos(),field.operator(),crop);
        out.putUUID("Parcel",field.id());
        out.putLong("Version",field.version());
        out.putLong("Pos",q.first().asLong());
        out.putInt("Choice",q.choice());
        out.putString("Forecast",forecast);
    }
}
