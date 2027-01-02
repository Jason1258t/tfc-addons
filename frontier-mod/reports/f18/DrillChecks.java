package frontier;

import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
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

    private static void sale(Direction dir) {
        var plan=create(dir,2);
        var original=plan.receipt();
        plan.surplus=true;
        plan.beds.getFirst().age=5; // Already mature before this harvest order.
        var ledger=new FieldLedger(lookup);
        ledger.register(plan);
        var image=ledger.save(new CompoundTag(),lookup);
        var restored=FieldLedger.load(image.copy(),lookup);
        var late=restored.jobs.get(FARMER);
        check(!restored.quarantined() && late.plan.drilled && late.plan.surplus && late.plan.cycles==1
                && late.age==5 && late.plan.receipt().equals("S/"+original)
                && late.plan.beds.stream().allMatch(b->b.plot.market() && b.crop==FieldCrop.CABBAGE)
                && restored.save(new CompoundTag(),lookup).equals(image),"late strip sale");
        var stamp=new CompoundTag();
        stamp.putUUID("FrontierFarmOwner",FARMER);
        stamp.putUUID("FrontierFieldOrder",ORDER);
        stamp.putString("FrontierFieldStep",original);
        check(!late.matches(stamp),"old stamp reused");
        stamp.putString("FrontierFieldStep",late.plan.receipt());
        check(late.matches(stamp),"sale stamp");
        if (dir!=Direction.SOUTH) return;
        for (int i=0;i<4;i++) {
            var bad=image.copy();
            var job=bad.getList("Jobs",10).getCompound(0);
            var beds=job.getList("OtherBeds",10);
            switch (i) {
                case 0 -> {
                    job.putString("Crop","BARLEY");
                    for (var bed:beds) ((CompoundTag)bed).putString("Crop","BARLEY");
                }
                case 1 -> {
                    job.putBoolean("Market",false);
                    for (var bed:beds) ((CompoundTag)bed).putBoolean("Market",false);
                }
                case 2 -> beds.getCompound(0).putBoolean("Surplus",true);
                case 3 -> job.putByte("Surplus",(byte)2);
            }
            var held=FieldLedger.load(bad.copy(),lookup);
            check(held.quarantined() && held.save(new CompoundTag(),lookup).equals(bad),"invalid sale "+i);
        }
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
        for (int row=-3;row<=lane.length()+3;row++) for (int x=-2;x<=2;x++) {
            var p=lane.soil(x,row);
            if (!beds.contains(p) && !plan.paths().contains(p)) return false;
        }
        return true;
    }

    private static void savedSite(FieldLayout.Plan plan) {
        var site=new CompoundTag();
        site.putUUID("Order",ORDER);
        site.putUUID("Farmer",FARMER);
        site.putUUID("Owner",SowingChecks.id(2));
        site.putUUID("Town",SowingChecks.id(1));
        site.putLong("Core",CORE.asLong());
        site.putLong("Work",WORK.asLong());
        // FieldCareBook enumerates the contour from the northwest even on a northbound pass.
        var beds=BlockPos.betweenClosedStream(plan.first(),plan.last()).filter(plan.beds()::contains)
                .map(BlockPos::immutable).toList();
        check(FieldLayout.restore(plan.code(),beds).equals(plan),"restore from map order");
        site.putLong("First",beds.getFirst().asLong());
        site.putLongArray("Beds",beds.stream().mapToLong(BlockPos::asLong).toArray());
        site.putInt("Layout",plan.code());
        if (plan.dry()) site.putBoolean("Dry",true);
        else site.putLong("Outlet",plan.valve().asLong());
        site.putInt("Min",10);
        site.putInt("Max",70);
        site.putBoolean("Ready",true);
        var root=new CompoundTag();
        root.putInt("Schema",1);
        root.putBoolean("Quarantined",false);
        var sites=new ListTag();
        sites.add(site);
        root.put("Sites",sites);
        var loaded=Earthworks.load(root.copy());
        check(!loaded.quarantined() && loaded.save(new CompoundTag(),lookup).equals(root),"site "+plan.code());
        if (plan.code()!=33) return;
        for (int id:new int[]{34,35,37}) {
            site.putInt("Layout",id);
            var held=Earthworks.load(root.copy());
            check(held.quarantined() && held.save(new CompoundTag(),lookup).equals(root),"inconsistent site "+id);
        }
    }

    private static void corridor(FieldLayout.Plan plan) {
        var dir=plan.heading();
        var start=plan.drillStart();
        var lane=SowingChecks.lane(3,start,dir,2);
        check(fits(plan,lane) && plan.beds().equals(SownStrip.soils(lane)),"drill mask order");
        check(plan.paths().stream().filter(lane::covers).count()==39,"all margins");
        var work=start.above();
        check(plan.serves(WORK) && !plan.serves(start) && !plan.serves(work.above()),"chest height");
        check(plan.serves(work.west(39)) && !plan.serves(work.west(40))
                && plan.serves(work.relative(dir,41)) && !plan.serves(work.relative(dir,42))
                && plan.serves(work.relative(dir,-39)) && !plan.serves(work.relative(dir,-40)),"corner reach");
        check(SowingLane.inRange(start,work.east(43)) && !SowingLane.inRange(start,work.east(44)),"hitch radius");
        check(!fits(plan,SowingChecks.lane(3,lane.soil(0,1),dir.getOpposite(),2)),"reverse overrun");
        check(!fits(plan,SowingChecks.lane(3,start,dir,3)),"extra row");
        if (plan.dry()) {
            check(plan.paths().size()==39 && plan.anchor().equals(lane.soil(0,2)),"dry corridor");
        } else {
            var rear=dir==Direction.SOUTH?Direction.EAST:Direction.WEST;
            check(plan.valve().equals(start.relative(rear,3)) && plan.facing()==rear.getOpposite()
                    && plan.pipes().equals(List.of(start.relative(rear,4))),"side valve");
            for (int pipes=1;pipes<=16;pipes++) {
                var tank=plan.valve().relative(rear,pipes+1);
                check(!lane.covers(tank) && (tank.getX()<plan.first().getX() || tank.getX()>plan.last().getX()),"external tank");
            }
        }
    }

    private static void footprints() {
        for (var design:FieldLayout.Design.values()) {
            int rectangles=0,clear=0;
            for (int turns=0;turns<4;turns++) for (boolean dry:List.of(true,false)) {
                var layout=FieldLayout.place(FieldLayout.code(design,turns,dry),FIRST);
                if (layout.turns()!=turns) continue;
                savedSite(layout);
                if (design==FieldLayout.Design.DRILL) corridor(layout);
                for (var start:layout.beds()) for (var dir:List.of(Direction.NORTH,Direction.SOUTH))
                    for (int rows=2;rows<=12;rows++) {
                        var lane=SowingChecks.lane(3,start,dir,rows);
                        if (!layout.beds().containsAll(SownStrip.soils(lane))) continue;
                        rectangles++;
                        if (fits(layout,lane)) clear++;
                    }
            }
            check(clear==(design==FieldLayout.Design.DRILL?4:0),"clear approaches "+design);
            System.out.println("Layout "+design+" rectangles="+rectangles+" clearApproaches="+clear);
        }
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        for (var dir:List.of(Direction.NORTH,Direction.SOUTH)) for(int length=2;length<=12;length++) pass(dir,length);
        for (var dir:List.of(Direction.NORTH,Direction.SOUTH)) sale(dir);
        footprints();
        System.out.println("PASS drill 22 lanes legacy cabbage + barley, mixed and unsupported rejected, skipped preserved, late cabbage sale saved");
    }
}
