package frontier;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import static frontier.CourierChecks.*;

/** Offline: real territory, job, chest and order codecs. Simulated arrivals, no loaded TFC or NPC. */
public final class HomeBuildChecks {
    private static final UUID BUILDER=id(41), JOB=id(42), SEAL=id(43);
    private static final HomeSupply.Trip TRIP=new HomeSupply.Trip(WORKER,VACANCY,WORK,SEAL,3,"minecraft:glass",4,6);
    private static final HomeSupply SUPPLY=new HomeSupply(List.of(TRIP));

    static void reach() {
        int tested=0;
        for (var face:Direction.Plane.HORIZONTAL) {
            var plan=new HomePlan(CORE,face,"oak");
            var stands=HomeBuild.perimeter(plan);
            for (var cell:plan.layout()) {
                var p=cell.pos();
                if (p.getY()<CORE.getY() || p.equals(plan.approach())) continue;
                // A superset of every built position including both halves of each fixture.
                var part=new HomePlan.Part(p,Blocks.STONE.defaultBlockState());
                var step=new HomePlan.Step("minecraft:stone",List.of(part),Direction.UP);
                check(stands.stream().anyMatch(pos->!pos.equals(p) &&
                        HomeBuild.safeStop(Vec3.atBottomCenterOf(pos).add(0,1.60,0),step)),"unreachable "+face+" "+p);
                tested++;
            }
            for (var pair:List.of(List.of(plan.head().relative(face),plan.head()),List.of(plan.door(),plan.door().above()))) {
                var step=new HomePlan.Step("fixture",pair.stream().map(p->new HomePlan.Part(p,Blocks.STONE.defaultBlockState())).toList(),Direction.UP);
                check(stands.stream().anyMatch(pos->HomeBuild.safeStop(Vec3.atBottomCenterOf(pos).add(0,1.60,0),step)),
                        "no stand covers both halves "+face+" "+pair);
            }
        }
        System.out.println("PASS reach: four directions, "+tested+" cell checks and 8 double fixtures at eye height 1.60 with 0.4+0.01 walk tolerance");
    }

    static void contract() {
        var t=new Territory(null);
        t.found(TOWN,CORE.offset(-16,0,-16),CORE.offset(28,0,20));
        var home=new HomePlan(CORE.offset(2,0,2),Direction.NORTH,"oak");
        var id=t.reserveHome(TOWN,OWNER,home);
        var call=new WarehouseVisit.Call(id,BUILDER,JOB,101);
        var r=new HomeBuild.Order(TOWN,OWNER,CORE,DEST,call,SUPPLY,106);
        t.homeOrder(id,r);
        denied(()->t.homeOrder(id,r));
        denied(()->t.cancelHome(id,OWNER));
        denied(()->t.acceptHome(id,OWNER));
        var wrong=r.save();
        wrong.putInt("Done",1);
        denied(()->HomeBuild.Order.load(wrong));
        denied(()->new HomeSupply(List.of(TRIP,TRIP)));
        denied(()->new HomeSupply.Trip(WORKER,VACANCY,WORK,SEAL,3,"minecraft:diamond",1,1));
        r.shipped=1;
        r.done=2;
        var image=t.save(new CompoundTag(),lookup);
        var resumed=Territory.load(null,image.copy());
        var next=resumed.homeOrder(id);
        check(next.done()==2 && next.worker().equals(BUILDER) && !next.waiting() && !next.complete()
                && next.save().equals(r.save()) && image.equals(resumed.save(new CompoundTag(),lookup)),"order reload");
        next.done=106;
        denied(()->resumed.acceptHome(id,OTHER));
        resumed.acceptHome(id,OWNER);
        denied(()->resumed.acceptHome(id,OWNER));
        var finished=Territory.load(null,resumed.save(new CompoundTag(),lookup));
        check(finished.homeOrder(id).complete() && finished.parcel(id).state()==Territory.State.ACTIVE,"title accepted once");
        System.out.println("PASS order: duplicate/foreign/cancel/incomplete refused, progress 2/106 roundtrip, simulated completion 106/106");
    }

    static void freight(boolean panes) {
        var glass=panes?Items.GLASS_PANE:Items.GLASS;
        var wrong=panes?Items.GLASS:Items.GLASS_PANE;
        var trip=new HomeSupply.Trip(WORKER,VACANCY,WORK,SEAL,3,BuiltInRegistries.ITEM.getKey(glass).toString(),4,6);
        var supply=new HomeSupply(List.of(trip));
        check(!HomeSupply.allowed("tfc:poured_glass"),"unfinished glass");
        check(!HomeSupply.plain(new ItemStack(wrong),trip.item()),"wrong glass");
        var call=new WarehouseVisit.Call(ORDER,BUILDER,JOB,101);
        var order=new HomeBuild.Order(TOWN,OWNER,CORE,DEST,call,supply,106);
        var source=chest(WORK);
        var dest=chest(DEST);
        source.data().putUUID(WarehouseSupply.KEY,SEAL);
        source.items().setItem(3,new ItemStack(glass,6));
        dest.items().setItem(0,new ItemStack(Items.IRON_AXE));
        order.stamp((ChestBlockEntity)dest.items());
        var manifest=trip.manifest(ORDER,BUILDER,JOB);
        var legacy=new CourierOrder.Supply(ORDER,BUILDER,JOB,SEAL,3,true);
        check(!legacy.write().contains("Material") && legacy.equals(CourierOrder.Supply.read(legacy.write())),"legacy codec");
        check(manifest.equals(CourierOrder.Supply.read(manifest.write())) && !legacy.stamped(source.data(),dest.data(),B),
                "separate contracts");
        var id=supply.order(ORDER,0);
        var ledger=new CourierJob(lookup);
        denied(()->ledger.reserve(id,B,3,source,dest,null,null,manifest));
        denied(()->ledger.reserve(OTHER,B,4,source,dest,null,null,manifest));
        ledger.reserve(id,B,4,source,dest,null,null,manifest);
        source.items().removeItem(3,1);
        ledger.visit(ledger.owned(OWNER,id),source,dest,WORK);
        check(ledger.owned(OWNER,id).phase()==CourierJob.Phase.RESERVED,"stock changed");
        source.items().setItem(3,new ItemStack(glass,6));
        ledger.visit(ledger.owned(OWNER,id),source,dest,WORK);
        check(ledger.owned(OWNER,id).phase()==CourierJob.Phase.CARRYING && source.items().countItem(glass)==2,"pickup");
        var saved=ledger.save(new CompoundTag(),lookup);
        var loaded=CourierJob.load(saved,lookup);
        var a=read(WORK,save(source));
        var b=read(DEST,save(dest));
        var o=loaded.owned(OWNER,id);
        check(o.phase()==CourierJob.Phase.CARRYING && o.view(OWNER).cargo().getCount()==4,"cargo reload");
        for (int i=0;i<5;i++) loaded.visit(o,a,b,DEST);
        check(o.phase()==CourierJob.Phase.DONE && a.items().countItem(glass)==2 && b.items().getItem(2).is(glass) && b.items().getItem(2).getCount()==4
                && b.items().getItem(0).is(Items.IRON_AXE) && b.items().getItem(1).isEmpty()
                && b.data().getCompound(HomeBuild.STAMP).equals(order.save()),"receipt, slots and replay");
        System.out.println("PASS courier "+trip.item()+": 6→2+4, warehouse slot 4 to work slot 3, tamper refused, NBT while carrying, 5 visits, legacy stamp isolated");
    }

    public static void main(String[] args) {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.server.Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        reach();
        contract();
        freight(false);
        freight(true);
    }
}
