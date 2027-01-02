package frontier;

import frontier.SettlementService.Context;
import frontier.WarehousePlan.Cell;
import frontier.WarehousePlan.Conflict;
import frontier.WarehousePlan.Preview;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;

/** Report each position in a fixed-size drawing. No tickets, placement, inventory or employment changes. */
final class WarehouseSite {
    private final Map<BlockPos,Cell> drawing=new HashMap<>();
    private final LinkedHashSet<Conflict> conflicts=new LinkedHashSet<>();

    WarehouseSite(List<Cell> cells) {
        for (var c:cells) drawing.put(c.pos(),c);
    }

    void add(BlockPos p,String use,UUID owner) {
        var c=drawing.get(p);
        if (c!=null) conflicts.add(new Conflict(p,c.part(),use,owner));
    }
    private void column(BlockPos soil,String reason,UUID owner) {
        for (int dy=-1;dy<=1;dy++) add(soil.above(dy),reason,owner);
    }

    // A town border does not convey title to a surveyed building.
    private static String label(LandSurvey.Use use) {
        return switch (use) {
            case FIELD -> "поле"; case STORAGE -> "склад"; case HOME -> "жильё";
            case WORKSHOP -> "мастерская"; case MILL -> "мельница"; case WATER -> "водозабор";
            case ROAD -> "дорога"; case PRIVATE -> "личное хозяйство"; case UNKNOWN -> "неизвестный объект";
        };
    }

    void map(Territory land,LandSurvey survey,SettlementRoster roster,UUID town,List<Cell> cells,UUID own) {
        for (var c:cells) {
            var p=c.pos();
            var parcel=land.at(p);
            if (parcel!=null && !parcel.id().equals(own)) {
                var stage=switch (parcel.state()) {
                    case RESERVED -> "бронь · "; case ACTIVE -> ""; case CLEARING -> "освобождение · ";
                };
                add(p,stage+parcel.kind().label+" "+parcel.id(),parcel.owner());
            }
            var f=survey.at(p);
            if (f!=null) add(p,"находка · "+label(f.use())+" "+f.id(),null);
            if (!land.inside(town,p)) {
                var other=land.townAt(p);
                var t=other==null?null:roster.town(other);
                add(p,other==null?"вне границы":"территория другого поселения "+other,t==null?null:t.owner());
            }
        }
    }

    private void works(ServerLevel level) {
        var fields=FieldLedger.get(level);
        fields.mutable();
        for (var job:fields.jobs.values()) if (!job.plan.done())
            for (var b:job.plan.beds) column(b.plot.soil(),"полевое поручение",b.plot.owner());
        Earthworks.visitSites(level,s->{
            for (var p:s.beds()) column(p,"уход за полем",s.plot().owner());
            if (s.outlet()!=null) column(s.outlet(),"водозабор хозяйства",s.plot().owner());
        });
        SowingJob.visitActive(level,lane->{
            for (var p:drawing.keySet()) {
                int y=p.getY()-lane.first().getY();
                if (y>=-1 && y<=3 && lane.covers(p.atY(lane.first().getY()))) add(p,"полоса сеялки",lane.owner());
            }
        });
    }

    private void occupied(Context c,List<Cell> cells,BlockPos releasedBed) {
        var roster=c.roster();
        var stalls=MarketStallRegistry.get(c.level());
        var zones=MarketZoneRegistry.get(c.level());
        var routines=ResidentRoutineData.get(c.level());
        routines.mutable();
        var accounted=new java.util.HashSet<BlockPos>();
        for (var t:roster.towns()) {
            var core=BlockPos.of(t.core());
            var zone=zones.zoneAt(core);
            if (zone!=null) for (var cell:cells) {
                var p=cell.pos();
                if (p.getX()>=zone.minX() && p.getX()<=zone.maxX() && p.getZ()>=zone.minZ() && p.getZ()<=zone.maxZ()
                        && p.getY()>=zone.y() && p.getY()<=zone.y()+2) {
                    add(p,"проход рынка",t.owner());
                    accounted.add(p);
                }
            }
            add(core,"книга поселения",t.owner());
            if (t.treasury()!=null) add(BlockPos.of(t.treasury()),"казна",t.owner());
            for (var bed:t.homes()) if (t!=c.town() || !BlockPos.of(bed).equals(releasedBed))
                add(BlockPos.of(bed),"жильё",t.owner());
            for (var v:t.vacancies()) add(BlockPos.of(v.work()),"рабочее место",t.owner());
            for (var person:t.settlers()) {
                var privateFarm=person.form()==SettlementResidency.Form.INDEPENDENT;
                add(BlockPos.of(person.work()),privateFarm?"личное хозяйство":"личная мастерская",
                        privateFarm?person.npc():person.contract().employer());
            }
            for (var a:t.privateAccounts.values()) if (a.retainsCash())
                add(BlockPos.of(a.cash()),"личная касса",a.employer());
            var places=routines.places(t.core(),t.owner());
            if (places.food()!=null) add(BlockPos.of(places.food().pos()),"питание",t.owner());
            if (places.leisure()!=null) add(BlockPos.of(places.leisure().pos()),"досуг",t.owner());
        }
        for (var cell:cells) {
            var p=cell.pos();
            var stall=stalls.claimAt(p);
            if (stall!=null) add(p,"лавка",stall.owner());
            if (!accounted.contains(p) && zones.protectedAt(p)) add(p,"проход рынка",null);
            if (!p.equals(releasedBed) && roster.claimed(p.asLong()) && conflicts.stream().noneMatch(r->r.pos().equals(p)))
                add(p,"точка поселения",null);
        }
    }

    List<BlockPos> accessible(Context c,List<Cell> cells) {
        var l=c.level();
        var actor=c.actor();
        var accessible=new ArrayList<BlockPos>();
        for (var cell:cells) {
            var p=cell.pos();
            if (!l.isInWorldBounds(p) || !l.getWorldBorder().isWithinBounds(p)) add(p,"за границей мира",null);
            else if (l.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)==null) add(p,"чанк не загружен",null);
            else if (!l.mayInteract(actor,p)) add(p,"нет права строительства",null);
            else accessible.add(p);
        }
        if (!CourierAccess.permitted(l,actor,accessible.toArray(BlockPos[]::new))) {
            accessible.removeIf(p->{
                if (CourierAccess.permitted(l,actor,new BlockPos[]{p})) return false;
                add(p,"приват или доступ не подтверждён",null);
                return true;
            });
        }
        return accessible;
    }

    private void physical(Context c,BlockPos corner,List<Cell> cells,List<CompoundTag> samples) {
        var l=c.level();
        for (var p:accessible(c,cells)) {
            var state=l.getBlockState(p);
            if (samples!=null) samples.add(NbtUtils.writeBlockState(state));
            boolean support=p.getY()<corner.getY();
            if (support?FieldGround.solid(l,p):state.isAir()) continue;
            UUID title=null;
            if (state.hasBlockEntity() && l.getBlockEntity(p) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest) {
                var data=chest.getPersistentData();
                if (data.hasUUID(SettlementImmigration.OWNER)) title=data.getUUID(SettlementImmigration.OWNER);
                var tag=data.getCompound(PrivateEmployment.KEY);
                if (tag.hasUUID("Owner")) title=tag.getUUID("Owner");
            }
            var reason=support?"нет прочной свободной опоры":"препятствие";
            add(p,reason+" · "+BuiltInRegistries.BLOCK.getKey(state.getBlock()),title);
        }
    }

    Preview report(List<Cell> cells) { return new Preview(cells,List.copyOf(conflicts)); }

    static WarehouseSite claims(Context c,List<Cell> cells,UUID own) {
        return claims(c,cells,own,null);
    }

    static WarehouseSite claims(Context c,List<Cell> cells,UUID own,BlockPos releasedBed) {
        if (releasedBed!=null) Territory.require(c.town().freeHome(releasedBed.asLong()),"Койка ещё занята");
        var site=new WarehouseSite(cells);
        site.map(Territory.get(c.level()),LandSurvey.get(c.level()),c.roster(),c.town().id(),cells,own);
        site.occupied(c,cells,releasedBed);
        site.works(c.level());
        return site;
    }

    static Preview inspect(Context c,BlockPos corner,Direction front,UUID own,List<CompoundTag> samples) {
        var cells=WarehousePlan.layout(corner,front);
        var site=claims(c,cells,own);
        site.physical(c,corner,cells,samples);
        return site.report(cells);
    }
}
