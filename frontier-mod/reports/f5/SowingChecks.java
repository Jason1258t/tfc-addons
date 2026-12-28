package frontier;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;

public final class SowingChecks {
    static final BlockPos FIRST=new BlockPos(1626,199,1604), WORK=new BlockPos(1607,200,1604), CORE=new BlockPos(1606,201,1611);
    static UUID id(int n) { return new UUID(7,n); }
    static SowingLane lane(int i, BlockPos p, Direction d, int length) {
        return new SowingLane(id(i),id(1),id(2),id(i+10),id(i+20),id(i+30),CORE,WORK,p,d,length);
    }
    static void check(boolean ok,String label) { if (!ok) throw new AssertionError(label); }
    static void denied(Direction d,int length) {
        try { lane(3,FIRST,d,length); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("accepted "+d+" length "+length);
    }

    static CompoundTag record(SowingLane lane) {
        var t=new CompoundTag();
        t.putUUID("Order",lane.order()); t.putUUID("Owner",lane.owner()); t.putUUID("Town",lane.town());
        t.putUUID("Farmer",lane.farmer()); t.putUUID("Horse",lane.horse()); t.putUUID("Drill",lane.drill());
        t.putLong("Core",lane.core().asLong()); t.putLong("Work",lane.work().asLong()); t.putLong("First",lane.first().asLong());
        t.putString("Heading",lane.heading().name()); t.putInt("Length",lane.length());
        t.putString("Phase","TOWING"); t.putString("Status","WALK");
        t.putLong("Mask",7L); t.putInt("Remaining",lane.total()-3);
        return t;
    }

    static void save(Path path) throws Exception {
        var a=lane(3,FIRST,Direction.SOUTH,4);
        var b=lane(4,FIRST.south(3),Direction.NORTH,4);
        var c=lane(5,FIRST.east(5),Direction.SOUTH,4);
        denied(Direction.WEST,4); denied(Direction.NORTH,13); denied(Direction.SOUTH,1);
        check(a.total()==12 && a.covers(FIRST.east(2)) && !a.covers(FIRST.east(3))
                && !a.covers(FIRST.above()) && a.overlaps(b) && b.overlaps(a) && !a.overlaps(c),"strip");
        var run=new SowingJob.Run(a);
        check(run.observe(0,12) && run.observe(7,9) && run.observe(7,9),"first row and replay");
        check(!run.observe(3,10) && !run.observe(15,9) && !run.observe(7|(1L<<12),8)
                && run.view().planted()==3 && run.view().remaining()==9,"disputed count");
        check(run.observe(4095,0) && run.view().planted()==12,"complete");
        var root=new CompoundTag();
        root.putInt("Schema",1);
        root.putBoolean("Quarantined",false);
        var rows=new ListTag(); rows.add(record(a)); rows.add(record(c)); root.put("Orders",rows);
        var job=SowingJob.load(root);
        check(!job.quarantined(),"two separate strips");
        var registry=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var image=job.save(new CompoundTag(),registry);
        check(image.equals(root),"roundtrip");
        NbtIo.writeCompressed(image,path);
        System.out.println("PASS JVM1 allowed width, overlapping lanes, direction and length, mask, inventory conservation, two strips saved");
    }

    static void load(Path path) throws Exception {
        var tag=NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap());
        var job=SowingJob.load(tag);
        var registry=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        check(!job.quarantined() && tag.equals(job.save(new CompoundTag(),registry)), "loaded");
        for (int i=0;i<8;i++) {
            var changed=tag.copy();
            var row=changed.getList("Orders",10).getCompound(1);
            switch (i) {
                case 0 -> row.putLong("First",FIRST.asLong());
                case 1 -> row.putUUID("Horse",id(23));
                case 2 -> row.putUUID("Drill",id(33));
                case 3 -> row.putInt("Remaining",8);
                case 4 -> row.putLong("Mask",1L<<12);
                case 5 -> row.putString("Phase","DONE");
                case 6 -> row.putUUID("Farmer",id(13));
                case 7 -> row.putUUID("Order",id(3));
            }
            var invalid=SowingJob.load(changed);
            check(invalid.quarantined() && changed.equals(invalid.save(new CompoundTag(),registry)), "reject "+i);
        }
        System.out.println("PASS JVM2 order identities, two in-progress lanes, eight changed records quarantined without rewriting");
    }
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        if (args[0].equals("sowingSave")) save(Path.of(args[1])); else load(Path.of(args[1]));
    }
}
