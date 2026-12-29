package frontier;

import com.google.gson.Gson;
import frontier.materials.BlockPalette;
import frontier.materials.Materials;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.IronBarsBlock;

/** Offline. Vanilla block states and matrix resources, no running world or TFC block placements. */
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
        int road=plan.road(), extra=3*(road-3);
        check(cells.size()==153+12*road && cells.size()<=Territory.MAX_CELLS,"reserved volume");
        String w=plan.wood();
        check(plan.bill().equals(Map.of("tfc:wood/planks/"+w,69+extra,"tfc:wood/planks/"+w+"_stairs",23,
            "tfc:wood/log/"+w,8,"tfc:wood/door/"+w,1,"minecraft:white_bed",1,plan.panes()?"minecraft:glass_pane":"minecraft:glass",4)),"bill");
        var installed=new HashSet<BlockPos>();
        var pieces=plan.drawing();
        check(pieces.size()==106+extra && pieces.getLast().pos().equals(plan.door()),"order size");
        var windows=new ArrayList<Integer>();
        for (var piece:pieces) {
            var p=piece.pos();
            var support=p.relative(piece.face().getOpposite());
            check(installed.contains(support) || support.getY()==corner.getY()-1 && cells.contains(support),"missing support "+piece);
            check(cells.contains(p) && installed.add(p),"placement");
            if (piece.item().startsWith("minecraft:glass")) {
                windows.add(pieces.indexOf(piece)-extra);
                if (plan.panes()) {
                    var state=BlockPalette.state(new Materials.State(piece.item(),piece.properties(),null));
                    check(!state.getValue(IronBarsBlock.WATERLOGGED),"dry window");
                    for (var side:Direction.Plane.HORIZONTAL) {
                        var neighbour=p.relative(side);
                        boolean expected=side.getAxis()==plan.front().getAxis();
                        check(installed.contains(neighbour)==expected,"both jambs before each pane");
                        check(piece.properties().get(side.getSerializedName()).equals(Boolean.toString(expected)),"pane rotation");
                        check(cells.contains(neighbour) || !expected,"no external jamb");
                    }
                }
            }
            if (piece.item().equals("minecraft:white_bed")) {
                check(piece.properties().get("facing").equals(plan.front().getOpposite().getSerializedName())
                        && p.relative(plan.front().getOpposite()).equals(plan.head()) && installed.contains(plan.head().below())
                        && installed.add(plan.head()),"head");
            }
        }
        check(windows.equals(plan.panes()?List.of(61,62,63,64):List.of(55,56,59,60)),"saved window step indexes");
        check(installed.add(plan.door().above()) && installed.size()==108+extra,"paired pieces");
        check(plan.approach().relative(plan.front().getOpposite(),road+1).above().equals(plan.door())
                && plan.entry().equals(plan.door().relative(plan.front())),"road orientation");
        check(!installed.contains(plan.approach()) && !installed.contains(plan.approach().above()),"outside");
        check(HomePlan.roadTo(corner,plan.front(),plan.end())==road
                && plan.end().relative(plan.front()).equals(plan.approach()),"ordered endpoint");
        for (int d=1;d<=road;d++) for (int x=-1;x<=1;x++) {
            var p=plan.door().below().relative(plan.front(),d).relative(plan.front().getClockWise(),x);
            var piece=pieces.get(25+3*(d-1)+x+1);
            check(piece.pos().equals(p) && piece.face()==Direction.UP,"deck step order");
            check(piece.item().equals("tfc:wood/planks/"+w+(d==road?"_stairs":"")),"deck material");
            if (d==road) check(plan.front().getOpposite().getSerializedName().equals(piece.properties().get("facing")),
                    "step faces inward");
            for (int dy=-1;dy<=2;dy++) check(cells.contains(p.above(dy)) && installed.contains(p.above(dy))==(dy==0),
                    "road support or clearance");
        }
        for (int d=-road;d<=3;d++) {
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
        t.found(town,new BlockPos(-5,0,-5),new BlockPos(25,0,25));
        t.found(guest,new BlockPos(26,0,0),new BlockPos(40,0,20));
        return t;
    }

    private static CompoundTag saved(Territory t) { return t.save(new CompoundTag(),null); }

    private static Territory reload(Territory t) {
        var n=saved(t);
        var again=Territory.load(null,n.copy());
        check(!again.quarantined() && !again.isDirty() && n.equals(saved(again)),"NBT round trip");
        return again;
    }

    private static void bounds(Direction d) {
        var threshold=corner.relative(d.getClockWise(),2);
        denied(()->HomePlan.roadTo(corner,d,null));
        denied(()->HomePlan.roadTo(corner,d,threshold.relative(d,4).below()));
        denied(()->HomePlan.roadTo(corner,d,threshold.relative(d,4).relative(d.getClockWise())));
        for (int bad:List.of(-12,-3,0,1,2,13,99)) {
            denied(()->HomePlan.roadTo(corner,d,threshold.relative(d,bad)));
            denied(()->new HomePlan(corner,d,"oak",false,bad));
        }
        var plan=new HomePlan(corner,d,"oak",false,12);
        var land=new Territory(null);
        var far=corner.relative(d,-4).relative(d.getClockWise(),4);
        land.found(town,corner.relative(d,12),far);
        check(land.inside(town,plan.end()) && !land.inside(town,plan.approach()),"approach outside boundary");
        denied(()->land.reserveHome(town,owner,plan));
        check(land.at(corner)==null && land.at(plan.end())==null,"no partial claim outside boundary");
        land.expand(town,plan.approach(),plan.approach());
        var id=land.reserveHome(town,owner,plan);
        check(land.at(plan.approach()).id().equals(id) && land.area(town)==86,"single extra column");
    }

    private static void plot(HomePlan plan) {
        int road=plan.road(), extra=3*(road-3), total=106+extra;
        var tag=new CompoundTag();
        tag.putString("Drawing",plan.panes()?"frontier:home/cottage_panes_v1":"frontier:home/cottage_v1");
        tag.putLong("Corner",corner.asLong());
        tag.putString("Front",plan.front().name());
        tag.putString("Wood",plan.wood());
        if (road!=3) tag.putInt("Road",road);
        check(tag.equals(plan.save()),"drawing save contract");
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
        denied(()->land.field(town,owner,guest,List.of(plan.end().below()),null,true));
        var free=reload(land);
        free.cancelHome(id,owner);
        check(free.home(id)==null && free.at(plan.head())==null && free.at(plan.approach())==null,"release");
        var job=new HomeBuild.Order(town,owner,BlockPos.ZERO,corner.east(8),
                new WarehouseVisit.Call(id,guest,new UUID(18,4),0),new HomeSupply(List.of()),total);
        for (var item:List.of("tfc:wood/planks/oak","minecraft:glass")) {
            var over=new HomeSupply.Trip(new UUID(18,5),new UUID(18,6),corner.west(8),new UUID(18,7),3,item,5,5);
            var invalid=new HomeBuild.Order(town,owner,job.core,job.chest,job.call,new HomeSupply(List.of(over)),total);
            denied(()->land.homeOrder(id,invalid));
        }
        if (plan.panes()) {
            var blocks=new HomeSupply.Trip(new UUID(18,5),new UUID(18,6),corner.west(8),new UUID(18,7),3,"minecraft:glass",4,4);
            denied(()->land.homeOrder(id,new HomeBuild.Order(town,owner,job.core,job.chest,job.call,new HomeSupply(List.of(blocks)),total)));
        }
        var payroll=new SettlementPayroll();
        long core=job.core.asLong();
        payroll.open(core,job.worker(),1);
        check(!WarehouseVisit.paid(payroll.account(job.worker()),core,1),"no free shift");
        payroll.advance(core,job.worker(),1,64);
        check(WarehouseVisit.paid(payroll.account(job.worker()),core,1),"funded shift");
        denied(()->land.homeOrder(id,new HomeBuild.Order(town,owner,job.core,job.chest,job.call,job.supply,total-3)));
        land.homeOrder(id,job);
        denied(()->land.homeOrder(id,job));
        denied(()->land.cancelHome(id,owner));
        job.done=25+3*(road-1); // Travel has reached the last row, none of the stairs are installed yet.
        var deck=reload(land);
        check(deck.homeOrder(id).done()==job.done && deck.homeOrder(id).total==total
                && deck.home(id).drawing().get(job.done+1).pos().equals(plan.end()),"road progress");
        var restored=SettlementPayroll.load(payroll.save(new CompoundTag(),null),null);
        check(!restored.quarantined() && restored.paidTotal(core)==64
                && WarehouseVisit.paid(restored.account(deck.homeOrder(id).worker()),core,1),"preserved paid shift");
        denied(()->restored.advance(core,job.worker(),1,64));
        check(restored.settle(core,job.worker(),2,64,2,0L)==SettlementPayroll.Outcome.PAID
                && restored.paidTotal(core)==64 && WarehouseVisit.paid(restored.account(job.worker()),core,2),
                "advance counted once");
        job.done=extra+(plan.panes()?62:56); // Reload immediately after the first window.
        var active=reload(land);
        check(active.homeOrder(id).done()==job.done && active.home(id).equals(plan)
                && active.home(id).drawing().equals(plan.drawing()),"partial progress");
        denied(()->active.acceptHome(id,owner));
        active.homeOrder(id).done=total;
        denied(()->active.acceptHome(id,guest));
        active.acceptHome(id,owner);
        denied(()->active.acceptHome(id,owner));
        var accepted=reload(active);
        check(accepted.homeOrder(id).complete() && accepted.at(plan.door()).state()==Territory.State.ACTIVE,"acceptance");
        if (plan.front()!=Direction.NORTH || road!=3 && road!=12) return;
        for (var token:List.of("Home","HomeOrder","Drawing","Road","Range")) {
            var bad=saved(accepted);
            var row=bad.getList("Parcels",Tag.TAG_COMPOUND).getCompound(0);
            if (token.equals("Drawing")) row.getCompound("Home").putString(token,"unsupported");
            else if (token.equals("Road")) row.getCompound("Home").putInt("Road",8);
            else if (token.equals("Range")) row.getCompound("Home").putInt("Road",13);
            else row.remove(token);
            var locked=Territory.load(null,bad.copy());
            check(locked.quarantined() && saved(locked).equals(bad),"preserve malformed receipt");
        }
    }

    private static void materials() throws Exception {
        try (var in=new InputStreamReader(HomePlanChecks.class.getResourceAsStream(
                "/data/frontier/materials/matrix.json"),StandardCharsets.UTF_8)) {
            var groups=new Gson().fromJson(in,Materials.Group[].class);
            var matrix=new Materials(List.of(groups),(tag,id)->true);
            for (var shape:List.of("glass","glass_pane")) {
                var group=matrix.group("minecraft:"+shape);
                check(group.shape().equals(shape) && group.roles().contains("window")
                        && group.tag().equals("frontier:building/"+shape),"matrix group");
            }
        }
        var pane=(IronBarsBlock)Blocks.GLASS_PANE;
        for (var block:List.of(Blocks.AIR,Blocks.OAK_LOG,Blocks.BIRCH_PLANKS,Blocks.GLASS_PANE,Blocks.IRON_BARS)) {
            var state=block.defaultBlockState();
            boolean sturdy=state.isFaceSturdy(EmptyBlockGetter.INSTANCE,corner,Direction.NORTH);
            check(pane.attachsTo(state,sturdy)==(block!=Blocks.AIR),"vanilla pane connections");
        }
    }

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.server.Bootstrap.bootStrap();
        materials();
        denied(()->new HomePlan(corner,Direction.UP,"oak"));
        denied(()->new HomePlan(corner,Direction.NORTH,"../oak"));
        denied(()->HomePlan.roadTo(corner,Direction.UP,corner.above()));
        for (var d:Direction.Plane.HORIZONTAL) {
            bounds(d);
            for (var wood:List.of("oak","birch")) {
                var legacy=new HomePlan(corner,d,wood);
                var panels=new HomePlan(corner,d,wood,true);
                check(legacy.equals(new HomePlan(corner,d,wood,false)) && !legacy.equals(panels),"legacy constructor");
                check(legacy.layout().equals(panels.layout()),"same land volume");
                for (int road=3;road<=12;road++) for (var base:List.of(legacy,panels)) {
                    var plan=new HomePlan(corner,d,wood,base.panes(),road);
                    check(plan.equals(base)==(road==3),"legacy road");
                    shape(plan);
                    if (wood.equals("birch")) plot(plan);
                }
            }
        }
        System.out.println("FRONTIER HOME18 PLAN PASS checks="+assertions+" directions=4 woods=2 glazing=2 roads=3..12 steps=106..133");
    }
}
