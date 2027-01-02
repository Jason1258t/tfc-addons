package frontier;

import frontier.FieldAccess.Plot;
import frontier.FieldLedger.Job;
import frontier.FieldLedger.Phase;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** Detached plans and NBT only. Real pickup, restarts with a loaded worker and the sale require the stand. */
public final class StripChecks {
    static HolderLookup.Provider lookup;
    static final UUID ORDER = new UUID(8,6), FARMER = new UUID(8,7);
    static final BlockPos FIRST = new BlockPos(1628,199,1604), WORK = new BlockPos(1607,200,1604);
    static final BlockPos CORE = new BlockPos(1606,201,1611);

    static void check(boolean ok, String name) { if (!ok) throw new AssertionError(name); }
    static void denied(Runnable operation) {
        try { operation.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("unexpected pass");
    }

    static FarmPlan create(Direction direction, int length) {
        var lane = new SowingLane(ORDER,new UUID(8,1),new UUID(8,2),FARMER,new UUID(8,3),new UUID(8,4),
                CORE,WORK,FIRST,direction,length);
        var soils = SownStrip.soils(lane);
        check(soils.size()==3*length && soils.getFirst().equals(FIRST.west())
                && soils.getLast().equals(FIRST.east().relative(direction,length-1)),"drill mask order");
        var jobs = soils.stream().map(soil -> {
            var j = new Job(new Plot(ORDER,lane.town(),lane.owner(),FARMER,CORE,WORK,soil,true));
            j.crop = FieldCrop.CABBAGE;
            j.phase = Phase.GROW;
            return j;
        }).toList();
        return new FarmPlan(jobs,1,true);
    }

    static void save(Path path) throws Exception {
        for (var dir:List.of(Direction.NORTH,Direction.SOUTH)) for (int rows=2;rows<=12;rows++) {
            var sample = create(dir,rows);
            check(!sample.done() && sample.growing(FieldCrop.CABBAGE)==3*rows,"full lane");
            denied(() -> new FarmPlan(sample.beds,2,true));
            denied(() -> new FarmPlan(sample.beds.subList(1,sample.beds.size()),1,true));
        }
        var plan = create(Direction.SOUTH,12);
        var root = plan.beds.getFirst();
        var marker = new CompoundTag();
        check(!SownStrip.matches(root.plot,marker),"no mark");
        marker.putUUID("FrontierDrillOrder",UUID.randomUUID());
        check(!SownStrip.matches(root.plot,marker),"another pass");
        marker.putUUID("FrontierDrillOrder",ORDER);
        check(SownStrip.matches(root.plot,marker),"confirmed pass");
        var book = new FieldLedger(lookup);
        book.register(plan);
        denied(() -> book.register(create(Direction.SOUTH,12)));
        denied(() -> book.accept(root.plot));
        var chest = new ChestBlockEntity(WORK,Blocks.CHEST.defaultBlockState());
        var previous = new CompoundTag();
        previous.putInt("other",7);
        chest.setComponents(net.minecraft.core.component.DataComponentMap.builder()
                .set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.of(previous)).build());
        SownStrip.stamp(chest,ORDER);
        var saved=chest.saveWithoutMetadata(lookup);
        saved.remove("NeoForgeData");
        var restored=new ChestBlockEntity(WORK,Blocks.CHEST.defaultBlockState());
        restored.loadWithComponents(saved,lookup);
        var checkMarker=SownStrip.marker(restored);
        check(checkMarker.getInt("other")==7 && SownStrip.matches(root.plot,checkMarker),"component reload");
        try {
            SownStrip.stamp(restored,UUID.randomUUID());
            throw new AssertionError("stamp replaced");
        } catch (IllegalStateException expected) { /* cannot relabel a plant */ }
        System.out.println("PASS marker via component codec without NeoForgeData, foreign data retained, rewrite denied");
        chest.getPersistentData().putUUID("FrontierFarmOwner",FARMER);
        root.stamp(chest,Phase.SKIPPED);
        var stale = chest.getPersistentData().copy();
        var second = plan.beds.get(1);
        second.stamp(chest,Phase.HARVEST);
        check(plan.next()==second && !root.matches(stale),"skip and receipt");
        second.stamp(chest,second.deposited());
        var third = plan.beds.get(2);
        var snapshot = new CompoundTag();
        snapshot.putString("id","tfc:food/cabbage");
        third.drops.add(new FieldLedger.Drop(new UUID(8,11),snapshot));
        third.stamp(chest,Phase.PICKUP);
        check(plan.view().completed()==1 && plan.growing(FieldCrop.CABBAGE)==33 && plan.next()==third,"selection");
        var image = new CompoundTag();
        image.put("Fields",book.save(new CompoundTag(),lookup));
        image.put("Store",chest.saveCustomOnly(lookup));
        NbtIo.writeCompressed(image,path);
        System.out.println("PASS JVM1 all 22 strips, marker, replay, skipped and mixed 36-bed pickup saved");
    }

    static void load(Path path) throws Exception {
        var image = NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap());
        var tag = image.getCompound("Fields");
        var book = FieldLedger.load(tag,lookup);
        var chest = new ChestBlockEntity(WORK,Blocks.CHEST.defaultBlockState());
        chest.loadCustomOnly(image.getCompound("Store"),lookup);
        var root = book.jobs.get(FARMER);
        var plan = root.plan;
        var job = plan.next();
        check(!book.quarantined() && plan.drilled && plan.beds.size()==36 && root.matches(chest.getPersistentData())
                && tag.equals(book.save(new CompoundTag(),lookup)), "loaded receipt");
        check(job.phase==Phase.PICKUP && job.drops.getFirst().id().equals(new UUID(8,11)),"drop priority");
        job.drops.clear();
        while (plan.runnable()) {
            var next=plan.next();
            check(next.phase==Phase.PICKUP || next.phase==Phase.GROW,"no fetch or replant");
            next.stamp(chest,next.deposited());
        }
        check(plan.done() && plan.view().completed()==35 && root.phase==Phase.SKIPPED,"skip without credit");
        denied(() -> book.register(create(Direction.SOUTH,12)));
        var fresh = new Plot(new UUID(8,32),root.plot.town(),root.plot.owner(),FARMER,CORE,WORK,FIRST,true);
        book.accept(fresh);
        check(book.jobs.get(FARMER).phase==Phase.SCOUT,"new explicit order");
        for (int i=0;i<10;i++) {
            var bad=tag.copy();
            var first=bad.getList("Jobs",10).getCompound(0);
            var child=first.getList("OtherBeds",10).getCompound(6);
            switch (i) {
                case 0 -> first.remove("Drilled");
                case 1 -> first.putInt("Cycles",2);
                case 2 -> child.putString("Phase","FETCH");
                case 3 -> child.putString("Crop","CARROT");
                case 4 -> first.putInt("Food",1);
                case 5 -> child.putLong("Soil",FIRST.above().asLong());
                case 6 -> child.putBoolean("Drilled",true);
                case 7 -> first.putBoolean("Drilled",false);
                case 8 -> first.getList("OtherBeds",10).remove(1);
                case 9 -> child.putUUID("Town",new UUID(8,12));
            }
            var invalid = FieldLedger.load(bad,lookup);
            check(invalid.quarantined() && bad.equals(invalid.save(new CompoundTag(),lookup)),"bad image "+i);
        }
        System.out.println("PASS JVM2 pending pickup restored, no replant, skipped counted separately, 10 malformed plans isolated");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if (args[0].equals("stripSave")) save(Path.of(args[1])); else load(Path.of(args[1]));
    }
}
