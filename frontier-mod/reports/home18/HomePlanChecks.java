package frontier;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** No game bootstrap. Tests geometry, item accounting and the territory file, not live block placement. */
public final class HomePlanChecks {
    private static final UUID town=new UUID(18,1),owner=new UUID(18,2),guest=new UUID(18,3);
    private static final BlockPos corner=new BlockPos(10,80,10);
    private static int assertions;

    private static void check(boolean ok,String label) {
        assertions++;
        if (!ok) throw new AssertionError(label);
    }

    private static void denied(Runnable operation) {
        try {
            operation.run();
            throw new AssertionError("approved invalid request");
        } catch (IllegalArgumentException | IllegalStateException expected) { assertions++; }
    }

    private static void shape(HomePlan plan) {
        var cells=new HashSet<BlockPos>();
        for (var c:plan.layout()) check(cells.add(c.pos()),"cell overlap");
        check(cells.size()==189,"reserved volume");
        String w=plan.wood();
        check(plan.bill().equals(Map.of("tfc:wood/planks/"+w,69,"tfc:wood/planks/"+w+"_stairs",23,
            "tfc:wood/log/"+w,8,"tfc:wood/door/"+w,1,"minecraft:white_bed",1,"minecraft:glass",4)),"bill");
        var installed=new HashSet<BlockPos>();
        var pieces=plan.drawing();
        check(pieces.size()==106 && pieces.getLast().pos().equals(plan.door()),"order size");
        for (var piece:pieces) {
            var p=piece.pos();
            var support=p.relative(piece.face().getOpposite());
            check(installed.contains(support) || support.getY()==corner.getY()-1 && cells.contains(support),"missing support "+piece);
            check(cells.contains(p) && installed.add(p),"placement");
            if (piece.item().equals("minecraft:white_bed")) {
                check(piece.properties().get("facing").equals(plan.front().getOpposite().getSerializedName())
                        && p.relative(plan.front().getOpposite()).equals(plan.head()) && installed.contains(plan.head().below())
                        && installed.add(plan.head()),"head");
            }
        }
        check(installed.add(plan.door().above()) && installed.size()==108,"paired pieces");
        check(plan.approach().relative(plan.front().getOpposite(),4).above().equals(plan.door())
                && plan.entry().equals(plan.door().relative(plan.front())),"road orientation");
        check(!installed.contains(plan.approach()) && !installed.contains(plan.approach().above()),"outside");
        for (int d=-3;d<=3;d++) {
            var p=plan.door().relative(plan.front(),-d);
            check(installed.contains(p.below()) && (d==0 || !installed.contains(p) && !installed.contains(p.above())),"aisle");
        }
        var access=new HashSet<BlockPos>();
        for (var d:Direction.Plane.HORIZONTAL) {
            var p=plan.head().relative(d);
            if (!installed.contains(p) && !installed.contains(p.above())) access.add(p);
        }
        check(access.equals(Set.of(plan.room())),"room access");
    }

    private static Territory founded() {
        var t=new Territory(null);
        t.found(town,BlockPos.ZERO,new BlockPos(20,0,20));
        t.found(guest,new BlockPos(21,0,0),new BlockPos(40,0,20));
        return t;
    }

    private static CompoundTag saved(Territory t) { return t.save(new CompoundTag(),null); }

    private static Territory reload(Territory t) {
        var n=saved(t);
        var again=Territory.load(null,n.copy());
        check(!again.quarantined() && !again.isDirty() && n.equals(saved(again)),"NBT round trip");
        return again;
    }

    private static void plot(HomePlan plan) {
        var conflict=founded();
        denied(()->conflict.reserveHome(guest,guest,plan));
        conflict.field(town,owner,guest,List.of(plan.approach().below()),null,true);
        denied(()->conflict.reserveHome(town,owner,plan));
        check(conflict.at(plan.corner())==null,"partial reservation");
        var land=founded();
        var id=land.reserveHome(town,owner,plan);
        check(land.home(id).equals(plan) && land.homes(town,guest).isEmpty(),"ownership");
        denied(()->land.cancelHome(id,guest));
        denied(()->land.activate(id,owner));
        denied(()->land.cancelUnstarted(id,owner));
        denied(()->land.chest(town,owner,plan.entry(),true));
        denied(()->land.reserveHome(town,owner,plan));
        var free=reload(land);
        free.cancelHome(id,owner);
        check(free.home(id)==null && free.at(plan.head())==null && free.at(plan.approach())==null,"release");
        var job=new HomeBuild.Order(town,owner,BlockPos.ZERO,corner.east(8),
                new WarehouseVisit.Call(id,guest,new UUID(18,4),0),new HomeSupply(List.of()),106);
        for (var item:List.of("tfc:wood/planks/oak","minecraft:glass")) {
            var over=new HomeSupply.Trip(new UUID(18,5),new UUID(18,6),corner.west(8),new UUID(18,7),3,item,5,5);
            var invalid=new HomeBuild.Order(town,owner,job.core,job.chest,job.call,new HomeSupply(List.of(over)),106);
            denied(()->land.homeOrder(id,invalid));
        }
        land.homeOrder(id,job);
        denied(()->land.homeOrder(id,job));
        denied(()->land.cancelHome(id,owner));
        job.done=51;
        var active=reload(land);
        check(active.homeOrder(id).done()==51 && active.home(id).equals(plan),"partial progress");
        denied(()->active.acceptHome(id,owner));
        active.homeOrder(id).done=106;
        denied(()->active.acceptHome(id,guest));
        active.acceptHome(id,owner);
        denied(()->active.acceptHome(id,owner));
        var accepted=reload(active);
        check(accepted.homeOrder(id).complete() && accepted.at(plan.door()).state()==Territory.State.ACTIVE,"acceptance");
        for (var token:List.of("Home","HomeOrder","Drawing")) {
            var bad=saved(accepted);
            var row=bad.getList("Parcels",Tag.TAG_COMPOUND).getCompound(0);
            if (token.equals("Drawing")) row.getCompound("Home").putString(token,"unsupported");
            else row.remove(token);
            var locked=Territory.load(null,bad.copy());
            check(locked.quarantined() && saved(locked).equals(bad),"preserve malformed receipt");
        }
    }

    public static void main(String[] args) {
        denied(()->new HomePlan(corner,Direction.UP,"oak"));
        denied(()->new HomePlan(corner,Direction.NORTH,"../oak"));
        for (var d:Direction.Plane.HORIZONTAL) {
            shape(new HomePlan(corner,d,"oak"));
            var plan=new HomePlan(corner,d,"birch");
            shape(plan);
            plot(plan);
        }
        System.out.println("FRONTIER HOME18 PLAN PASS checks="+assertions+" directions=4 woods=2 steps=106");
    }
}
