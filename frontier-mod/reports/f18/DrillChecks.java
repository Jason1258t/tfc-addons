package frontier;

import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.Bootstrap;
import static frontier.StripChecks.*;

public final class DrillChecks {
    private static CompoundTag record(SowingLane lane) {
        var root=new CompoundTag();
        root.putInt("Schema",1);
        root.putBoolean("Quarantined",false);
        var rows=new ListTag();
        rows.add(SowingChecks.record(lane));
        root.put("Orders",rows);
        return root;
    }

    private static void pass(Direction dir,int length) {
        var lane=SowingChecks.lane(3,FIRST,dir,length);
        var legacy=record(lane);
        var old=SowingJob.load(legacy.copy());
        check(!old.quarantined() && old.save(new CompoundTag(),lookup).equals(legacy),"old pass");
        check(lane.crop()==FieldCrop.CABBAGE && new SowingJob.Run(lane).view().crop().equals("cabbage"),"old crop");
        var grain=legacy.copy();
        grain.getList("Orders",10).getCompound(0).putString("Crop","BARLEY");
        var drill=SowingJob.load(grain.copy());
        check(!drill.quarantined() && drill.save(new CompoundTag(),lookup).equals(grain),"barley pass");
        var planted=create(dir,length).beds;
        planted.forEach(j->j.crop=FieldCrop.BARLEY);
        planted.getFirst().phase=FieldLedger.Phase.SKIPPED;
        var plan=new FarmPlan(planted,1,true);
        var ledger=new FieldLedger(lookup);
        ledger.register(plan);
        var image=ledger.save(new CompoundTag(),lookup);
        var loaded=FieldLedger.load(image.copy(),lookup);
        check(!loaded.quarantined() && loaded.jobs.get(FARMER).plan.growing(FieldCrop.BARLEY)==3*length-1
                && loaded.save(new CompoundTag(),lookup).equals(image),"harvest pass");
        denied(()->new FarmPlan(planted,2,true));
        planted.getLast().crop=FieldCrop.CABBAGE;
        denied(()->new FarmPlan(planted,1,true));
        planted.forEach(j->j.crop=FieldCrop.CARROT);
        denied(()->new FarmPlan(planted,1,true));
        if (dir!=Direction.SOUTH || length!=2) return;
        var conflicting=image.copy();
        conflicting.getList("Jobs",10).getCompound(0).getList("OtherBeds",10).getCompound(0)
                .putString("Crop","CABBAGE");
        var wrong=FieldLedger.load(conflicting.copy(),lookup);
        check(wrong.quarantined() && wrong.save(new CompoundTag(),lookup).equals(conflicting),"mixed save");
        for (String crop:List.of("CARROT","UNKNOWN","")) {
            var damaged=grain.copy();
            var row=damaged.getList("Orders",10).getCompound(0);
            if (crop.isEmpty()) row.putInt("Crop",1);
            else row.putString("Crop",crop);
            var held=SowingJob.load(damaged.copy());
            check(held.quarantined() && damaged.equals(held.save(new CompoundTag(),lookup)),"bad sowing crop");
        }
    }

    // A footprint can only rule out a pass. Ground, title, weather and headroom need a live world.
    private static boolean fits(FieldLayout.Plan plan,SowingLane lane) {
        var beds=SownStrip.soils(lane);
        if (!plan.beds().containsAll(beds) || !plan.dry() && lane.covers(plan.valve())
                || plan.pipes().stream().anyMatch(lane::covers)) return false;
        return plan.beds().stream().noneMatch(p->lane.covers(p) && !beds.contains(p));
    }

    private static void footprints() {
        for (var design:FieldLayout.Design.values()) {
            int rectangles=0,clear=0;
            for (int turns=0;turns<4;turns++) for (boolean dry:List.of(true,false)) {
                var layout=FieldLayout.place(FieldLayout.code(design,turns,dry),FIRST);
                for (var start:layout.beds()) for (var dir:List.of(Direction.NORTH,Direction.SOUTH))
                    for (int rows=2;rows<=12;rows++) {
                        var lane=SowingChecks.lane(3,start,dir,rows);
                        if (!layout.beds().containsAll(SownStrip.soils(lane))) continue;
                        rectangles++;
                        if (fits(layout,lane)) clear++;
                    }
            }
            System.out.println("Layout "+design+" rectangles="+rectangles+" clearApproaches="+clear);
        }
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        for (var dir:List.of(Direction.NORTH,Direction.SOUTH)) for(int length=2;length<=12;length++) pass(dir,length);
        footprints();
        System.out.println("PASS drill 22 lanes legacy cabbage + barley, mixed and unsupported rejected, skipped preserved");
    }
}
