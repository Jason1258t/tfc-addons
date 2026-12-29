package frontier;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.AABB;
import static frontier.CourierBedExit.landing;

/** Actual saved rota and payment flags, with the recorded body position and explicit collision fixtures. */
final class PairBedChecks {
    private static int checks;
    private static void test(boolean ok) {
        if (!ok) throw new AssertionError("case "+checks);
        checks++;
    }

    private static CompoundTag read(Path path,String file) throws Exception {
        return NbtIo.readCompressed(path.resolve("frontier_"+file+".dat"),NbtAccounter.create(1<<20)).getCompound("data");
    }

    private static CourierAccess.Binding binding(CompoundTag order,UUID worker,UUID job) {
        var c=order.getCompound("Counter");
        var owner=c.getUUID("Owner");
        return new CourierAccess.Binding(c.getUUID("Town"),owner,BlockPos.of(order.getLong("Core")),owner,worker,
                SettlementResidency.Form.MUNICIPAL,job,BlockPos.of(c.getLong("Store")),
                BlockPos.of(order.getCompound("Quote").getLong("Work")));
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var path=Path.of(args[0],"20261229-115544-1ec9","world","data");
        var roster=SettlementRoster.load(read(path,"settlement_roster"),lookup);
        var book=read(path,"kitchen_purchase");
        var order=book.getList("Orders",10).getCompound(0);
        test(!roster.quarantined() && order.getUUID("Order").equals(UUID.fromString("da358c41-ce4b-45d7-ab4f-d71416a3e67c")));
        test(order.getBoolean("Cancelled") && order.getBoolean("Delivered") && !order.getBoolean("Funded")
                && !order.getBoolean("Reserved") && !order.getBoolean("Bought")
                && book.getList("Targets",10).getCompound(0).getBoolean("Paused"));
        var worker=order.getUUID("Worker");
        var job=order.getUUID("Job");
        var cook=order.getCompound("Counter").getUUID("Cook");
        var otherJob=order.getCompound("Counter").getUUID("Vacancy");
        var head=CourierBedExit.head(roster,binding(order,worker,job));
        test(new BlockPos(1613,200,1602).equals(head));
        test(CourierBedExit.head(roster,binding(order,cook,job))==null);
        test(CourierBedExit.head(roster,binding(order,worker,otherJob))==null);
        test(CourierBedExit.head(roster,binding(order,cook,otherJob))==null);

        var foot=head.west();
        double z=1602.168998640205;
        var body=new AABB(1613.2,200.5625,z-.3,1613.8,202.3625,z+.3);
        var north=head.north();
        Predicate<BlockPos> clear=p->true;
        Predicate<AABB> empty=box->true;
        test(north.equals(landing(head,foot,body,clear,empty)));
        test(north.west().equals(landing(head,foot,body.move(-1,0,0),clear,empty)));
        test(north.equals(landing(head,foot,body.move(0,0,-.25),clear,empty))); // heels on bed
        test(landing(head,foot,body.move(0,0,-.5),clear,empty)==null);
        test(landing(head,foot,body.move(0,-.0625,0),clear,empty)==null);
        test(landing(head,foot,body.move(0,.4375,0),clear,empty)==null);
        test(landing(head,foot,body,p->false,empty)==null); // no floor / closed doors
        test(landing(head,foot,body,p->p.equals(foot),empty)==null);
        test(landing(head,foot,body,clear,box->false)==null);
        test(head.east().equals(landing(head,foot,body,head.east()::equals,empty)));
        var ceiling=new AABB(north.above(2));
        var threshold=new AABB(1613,200,1601,1614,200.25,1602);
        test(landing(head,foot,body,north::equals,box->!box.intersects(ceiling))==null);
        test(landing(head,foot,body,north::equals,box->!box.intersects(threshold))==null);
        System.out.println("PASS pair saved keeper, cancellation, bed sides, blocked, height and descent checks="+checks);
    }
}
