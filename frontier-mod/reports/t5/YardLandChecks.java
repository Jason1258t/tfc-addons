package frontier;

import frontier.TradePost.Layout;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Exercise the map transaction after the readiness gate. No fake live world or permissions. */
public final class YardLandChecks {
    private static final UUID OWNER=new UUID(11,1), TOWN=new UUID(11,2), OTHER=new UUID(11,3);
    private static int assertions;
    private static void check(boolean ok) {
        assertions++;
        if (!ok) throw new AssertionError("T5 assertion "+assertions);
    }
    private static void rejects(Runnable action) {
        try { action.run(); }
        catch (IllegalArgumentException | IllegalStateException expected) { assertions++; return; }
        throw new AssertionError("unexpected title");
    }
    private static Territory empty() {
        var land=new Territory(null);
        land.found(TOWN,new BlockPos(-20,0,-20),new BlockPos(20,0,20));
        return land;
    }
    private static LandSurvey.Finding storage(BlockPos pos) {
        return new LandSurvey.Finding(UUID.randomUUID(),TOWN,1,LandSurvey.Use.STORAGE,pos,pos,Set.of(pos),false);
    }
    private static LandSurvey surveyed(BlockPos selected,BlockPos neighbour) {
        var nbt=new LandSurvey().save(new CompoundTag(),null);
        var list=new ListTag();
        for (var p:List.of(selected,neighbour)) {
            var row=new CompoundTag();
            row.putUUID("Id",UUID.randomUUID());
            row.putUUID("Town",TOWN);
            row.putLong("Revision",1);
            row.putString("Use","STORAGE");
            row.putLong("Low",p.asLong()); row.putLong("High",p.asLong());
            row.putBoolean("Reviewed",false);
            row.putLongArray("Traces",new long[]{p.asLong()});
            list.add(row);
        }
        nbt.put("Findings",list);
        return LandSurvey.load(nbt);
    }
    private static YardLand.Permit fixture(Layout layout,LandSurvey survey,BlockPos pos) throws Exception {
        var ctor=YardLand.Permit.class.getDeclaredConstructor(UUID.class,UUID.class,Layout.class,Map.class);
        ctor.setAccessible(true);
        return ctor.newInstance(TOWN,OWNER,layout,Map.of(pos,survey.at(pos)));
    }
    private static void checkTurn(Direction front) throws Exception {
        var layout=new Layout(new BlockPos(0,80,0),front);
        var cells=Set.copyOf(YardInspection.extension(layout));
        var book=layout.at(2,1,1);
        var intake=layout.at(6,1,10);
        var outside=layout.at(-1,1,10);
        check(cells.size()==1521 && cells.contains(intake) && !cells.contains(book));
        check(YardLand.automatic(storage(intake),TOWN,intake));
        check(!YardLand.automatic(storage(intake),OTHER,intake));
        check(!YardLand.automatic(storage(outside),TOWN,intake));
        check(!YardLand.automatic(new LandSurvey.Finding(OWNER,TOWN,2,LandSurvey.Use.STORAGE,
                intake,intake,Set.of(intake),true),TOWN,intake));
        check(!YardLand.automatic(new LandSurvey.Finding(OWNER,TOWN,1,LandSurvey.Use.PRIVATE,
                intake,intake,Set.of(intake),false),TOWN,intake));
        var survey=surveyed(intake,outside);
        var original=survey.save(new CompoundTag(),null);
        var proof=fixture(layout,survey,intake);
        var other=survey.at(outside);
        for (var kind:Territory.Kind.values()) {
            var blocked=empty();
            blocked.register(TOWN,OTHER,kind,List.of(layout.at(14,10,8)),true);
            var prior=blocked.save(new CompoundTag(),null);
            rejects(()->survey.handoverYard(proof,blocked));
            check(prior.equals(blocked.save(new CompoundTag(),null)) && original.equals(survey.save(new CompoundTag(),null)));
        }
        var pending=empty();
        pending.reserve(TOWN,OWNER,Territory.Kind.STORAGE,List.of(layout.at(7,10,0)));
        rejects(()->survey.handoverYard(proof,pending));
        var partial=new Territory(null);
        partial.found(TOWN,layout.anchor(),layout.at(13,0,14));
        rejects(()->survey.handoverYard(proof,partial));
        var fresh=empty();
        var stale=fixture(layout,surveyed(intake,outside),intake);
        rejects(()->survey.handoverYard(stale,fresh));
        check(fresh.yard(book)==null && original.equals(survey.save(new CompoundTag(),null)));
        var id=survey.handoverYard(proof,fresh);
        check(fresh.yard(book).equals(id) && fresh.yardLayout(id).equals(layout));
        check(survey.at(intake)==null && survey.at(outside).equals(other));
        check(fresh.parcel(id).cells().equals(cells) && fresh.parcel(id).kind()==Territory.Kind.BUILDING);
        for (int x=0;x<7;x++) for (int z=0;z<7;z++) for (int y=0;y<6;y++)
            check(fresh.at(layout.at(x,y,z))==null);
        rejects(()->fresh.reserve(TOWN,OWNER,Territory.Kind.ROAD,List.of(layout.at(14,10,8))));
        rejects(()->fresh.begin(id,OWNER));
        var saved=fresh.save(new CompoundTag(),null);
        var restored=Territory.load(null,saved.copy());
        check(!restored.quarantined() && id.equals(restored.yard(book)) && layout.equals(restored.yardLayout(id)));
        check(restored.parcel(id).equals(fresh.parcel(id)));
        for (var key:List.of("Front","Anchor","Revision")) {
            var bad=saved.copy();
            bad.getList("Parcels",Tag.TAG_COMPOUND).getCompound(0).getCompound("Yard").remove(key);
            var locked=Territory.load(null,bad.copy());
            check(locked.quarantined() && bad.equals(locked.save(new CompoundTag(),null)));
        }
    }

    public static void main(String[] args) throws Exception {
        for (var front:Direction.Plane.HORIZONTAL) checkTurn(front);
        System.out.println("FRONTIER T5 OFFLINE PASS turns=4 assertions="+assertions);
    }
}
