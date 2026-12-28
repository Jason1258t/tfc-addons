package frontier;

import frontier.Territory.Kind;
import frontier.Territory.State;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

public final class TerritoryChecks {
    private static final UUID town=new UUID(8,1),owner=new UUID(8,2),farmer=new UUID(8,3),guest=new UUID(8,4);
    private static final BlockPos soil=new BlockPos(3,99,3),out=soil.east(3);
    private static int assertions;
    private static void check(boolean ok,String message) {
        assertions++;
        if (!ok) throw new AssertionError(message);
    }
    private static String denies(Runnable operation) {
        try {
            operation.run();
            throw new AssertionError("accepted invalid request");
        } catch (IllegalArgumentException | IllegalStateException denied) {
            assertions++;
            return denied.getMessage();
        }
    }
    private static CompoundTag saved(Territory land) { return land.save(new CompoundTag(),null); }
    private static Territory reload(Territory land) {
        var before=saved(land);
        var restored=Territory.load(null,before.copy());
        check(!restored.quarantined() && !restored.isDirty() && before.equals(saved(restored)),"NBT round trip");
        return restored;
    }
    private static void corrupt(Territory land,Consumer<CompoundTag> change) {
        var broken=saved(land);
        change.accept(broken);
        var locked=Territory.load(null,broken.copy());
        check(locked.quarantined() && !locked.isDirty() && saved(locked).equals(broken),"preserve malformed record");
        denies(()->locked.at(soil));
        denies(()->locked.chest(town,owner,soil,true));
    }
    private static void boundaries() {
        var map=new Territory(null);
        denies(()->map.chest(town,owner,soil,true));
        denies(()->map.found(town,BlockPos.ZERO,new BlockPos(64,0,64)));
        denies(()->map.found(town,new BlockPos(Integer.MIN_VALUE,0,0),new BlockPos(Integer.MAX_VALUE,0,0)));
        map.found(town,new BlockPos(9,-20,9),BlockPos.ZERO);
        check(map.area(town)==100 && map.inside(town,soil),"ownership XZ");
        denies(()->map.found(town,soil,out));
        denies(()->map.found(guest,soil.above(150),out.above(150)));
        var end=new BlockPos(11,0,11);
        check(map.previewExpand(town,new BlockPos(8,0,8),end,112)==112 && map.area(town)==100,"preview intersection");
        denies(()->map.expand(town,new BlockPos(8,0,8),end,111));
        check(map.area(town)==100,"refusal leaves boundary");
        map.expand(town,new BlockPos(8,0,8),end,112);
        map.expand(town,new BlockPos(-90,0,-80),new BlockPos(-89,0,-79));
        map.found(guest,new BlockPos(-50,0,-50),new BlockPos(-45,0,-45));
        denies(()->map.expand(town,new BlockPos(-53,0,-53),new BlockPos(-48,0,-48)));
        var again=reload(map);
        check(again.area(town)==116 && !again.inside(town,new BlockPos(-45,0,-45))
                && again.inside(town,new BlockPos(-89,10,-79)),"disconnected territory");
        var rng=new Random(130);
        for (int i=0;i<20;i++) {
            var book=new Territory(null);
            var expected=new HashSet<BlockPos>();
            for (int j=0;j<20;j++) {
                var a=new BlockPos(rng.nextInt(50)-25,0,rng.nextInt(50)-25);
                var b=a.offset(rng.nextInt(8),0,rng.nextInt(8));
                int old=expected.size();
                for (var p:BlockPos.betweenClosed(a,b)) expected.add(p.immutable());
                if (old==0) book.found(town,a,b);
                else if (old==expected.size()) denies(()->book.expand(town,a,b));
                else book.expand(town,a,b);
                check(book.area(town)==expected.size(),"union double count");
            }
            var restored=reload(book);
            check(expected.stream().allMatch(pos->restored.inside(town,pos)),"irregular border lost");
        }
    }
    private static void project() {
        var book=new Territory(null);
        book.found(town,BlockPos.ZERO,new BlockPos(10,0,10));
        var project=book.reserve(town,owner,Kind.STORAGE,List.of(soil,out));
        var map=reload(book);
        denies(()->map.reserve(town,owner,Kind.BUILDING,List.of(out,soil.south())));
        denies(()->map.chest(town,owner,out,true));
        denies(()->map.activate(project,guest));
        denies(()->map.cancelUnstarted(project,guest));
        check(map.at(soil.south())==null && map.at(soil).state()==State.RESERVED,"no leaked reservation");
        map.activate(project,owner);
        denies(()->map.cancelUnstarted(project,owner));
        denies(()->map.begin(project,owner));
        var road=map.reserve(town,owner,Kind.ROAD,List.of(soil.west()));
        map.cancelUnstarted(road,owner);
        check(map.at(soil.west())==null && map.at(soil).state()==State.ACTIVE,"project lifecycle");
        denies(()->map.field(town,owner,farmer,List.of(soil.south()),out,true));
        check(map.at(soil.south())==null,"outlet rejected atomically");
        denies(()->map.register(town,owner,Kind.BUILDING,List.of(soil.north(),soil.north(4)),true));
        check(map.at(soil.north())==null,"outside corner");
    }
    private static void plots() {
        var land=new Territory(null);
        land.found(town,BlockPos.ZERO,new BlockPos(40,0,40));
        var soils=List.of(soil,soil.east());
        check(land.field(town,owner,farmer,soils,out,false)==null && land.at(soil)==null && land.at(out)==null,"no preview writes");
        var id=land.field(town,owner,farmer,soils,out,true);
        var map=reload(land);
        check(map.field(town,owner,farmer,List.of(soil.east()),null,true).equals(id),"reuse own bed");
        var water=map.at(out);
        check(!water.id().equals(id) && water.kind()==Kind.WATER,"water separate");
        var second=map.field(town,owner,guest,List.of(soil.south()),out,true);
        check(map.at(out).equals(water) && !second.equals(id),"shared outlet");
        denies(()->map.field(town,owner,guest,soils,out,true));
        denies(()->map.field(town,owner,farmer,List.of(soil,soil.west()),null,true));
        denies(()->map.chest(town,owner,soil.above(),true));
        denies(()->map.reserve(town,owner,Kind.BUILDING,List.of(soil.below())));
        var result=denies(()->map.reserve(town,owner,Kind.BUILDING,List.of(soil,soil.above(),out)));
        check(result.contains(soil.toShortString()) && result.contains(soil.above().toShortString())
                && result.contains(out.toShortString()) && result.contains(owner.toString()),"all conflicts");
        map.register(town,owner,Kind.ROAD,List.of(soil.below(5)),true);
        denies(()->map.begin(id,guest));
        denies(()->map.delegate(id,guest,farmer));
        map.delegate(id,owner,guest);
        var decree=map.begin(id,guest);
        var pending=reload(map);
        denies(()->pending.field(town,owner,farmer,soils,null,true));
        denies(()->pending.chest(town,owner,soil.above(),true));
        pending.delegate(id,owner,null);
        var revoked=reload(pending);
        denies(()->revoked.release(decree,guest));
        revoked.cancel(decree,owner);
        denies(()->revoked.release(decree,guest));
        check(revoked.parcel(id).state()==State.ACTIVE && revoked.at(out).equals(water),"cancel keeps title");
        var next=revoked.begin(id,owner);
        var cleared=reload(revoked);
        cleared.release(next,owner);
        var storage=cleared.chest(town,owner,soil.above(),true);
        denies(()->cleared.release(next,owner));
        check(cleared.at(soil).id().equals(storage) && cleared.at(out).equals(water)
                && cleared.at(soil.south()).id().equals(second),"stale decree cannot hit replacement");
        corrupt(cleared,t->t.remove("Schema"));
        corrupt(cleared,t->t.putString("Dimension","elsewhere"));
        corrupt(cleared,t->t.getList("Regions",Tag.TAG_COMPOUND).clear());
        corrupt(cleared,t->t.getList("Parcels",Tag.TAG_COMPOUND).getCompound(0).remove("Owner"));
        corrupt(cleared,t->t.getList("Parcels",Tag.TAG_COMPOUND).getCompound(0).putLong("Version",0));
        corrupt(cleared,t->t.getList("Parcels",Tag.TAG_COMPOUND).getCompound(0).putString("State","CLEARING"));
        corrupt(cleared,t->t.getList("Parcels",Tag.TAG_COMPOUND).getCompound(0).putLongArray("Cells",new long[]{1,1}));
        corrupt(cleared,t->{
            var list=t.getList("Parcels",Tag.TAG_COMPOUND);
            list.add(list.getCompound(0).copy());
        });
    }
    public static void main(String[] args) {
        boundaries();
        project();
        plots();
        System.out.println("FRONTIER T1 OFFLINE PASS assertions="+assertions+" randomUnions=400 corrupt=8");
    }
}
