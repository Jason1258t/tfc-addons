package frontier;

import java.util.HashMap;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;

/** Same doorway coordinates as 164346-abef. Only filter logic, no navigation simulation. */
public class CellarPassageChecks {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),java.util.Map.of());
        Bootstrap.bootStrap();
        var p=new BlockPos(1617,200,1608);
        var dest=p.south();
        var wheel=dest.south();
        var stuck=new net.minecraft.world.phys.Vec3(1617.4165927428915,200,1610.2284910823257);
        var body=net.minecraft.world.phys.AABB.ofSize(stuck.add(0,0.9,0),0.6,1.8,0.6);
        if (stuck.distanceToSqr(net.minecraft.world.phys.Vec3.atBottomCenterOf(dest))>2.25
                || CellarPassage.atStand(dest,wheel,BlockPos.containing(stuck),body)
                || CellarPassage.atStand(dest,wheel,dest,body.move(0,0,-0.4))
                || CellarPassage.atStand(dest,wheel,p,body.move(0,0,-2))
                || !CellarPassage.atStand(dest,wheel,dest,body.move(0,0,-0.75)))
            throw new AssertionError("PLACE must clear wheel after 095818-b0c6 overshoot");
        // 110709-274b reached RIPEN but never got back through the door for the knife.
        var id=java.util.UUID.randomUUID();
        var work=new BlockPos(1612,200,1601);
        var staff=new CheeseJob.Staff(id,id,work.west(6),id,id,work);
        var other=new CheeseJob.Staff(id,id,staff.core(),id,java.util.UUID.randomUUID(),work);
        var plan=new CellarJob.Plan(staff,id,wheel.below());
        var feet=BlockPos.containing(1617.381062383382,200,1609.300000011921);
        if (!CellarPassage.returning(CellarJob.Phase.RIPEN,plan,staff,feet)
                || !CellarPassage.returning(CellarJob.Phase.RIPEN,plan,staff,p)
                || CellarPassage.returning(CellarJob.Phase.RIPEN,plan,other,feet)
                || CellarPassage.returning(CellarJob.Phase.RIPEN,plan,staff,feet.above())
                || CellarPassage.returning(CellarJob.Phase.RIPEN,plan,staff,p.north())
                || CellarPassage.returning(CellarJob.Phase.PLACE,plan,staff,feet)
                || CellarPassage.returning(CellarJob.Phase.HELD,plan,staff,feet))
            throw new AssertionError("return to the assigned work chest only after placement");
        var reverse=new Path(List.of(new Node(1617,200,1609),new Node(1617,200,1608),new Node(1617,200,1607)),p.north(),true);
        var path=new Path(List.of(new Node(1617,200,1607),new Node(1617,200,1608),new Node(1617,200,1609)),dest,true);
        var door=Blocks.IRON_DOOR;
        int ok=0;
        for (int i=0;i<256;i++) {
            var world=new HashMap<BlockPos,BlockState>();
            var low=door.defaultBlockState().setValue(DoorBlock.FACING,Direction.NORTH).setValue(DoorBlock.OPEN,(i&1)==0);
            var high=low.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER).setValue(DoorBlock.OPEN,(i&2)==0);
            world.put(p,(i&4)==0?low:Blocks.OAK_DOOR.defaultBlockState());
            world.put(p.above(),(i&8)==0?high:high.setValue(DoorBlock.FACING,Direction.SOUTH));
            if ((i&16)!=0) world.put(dest,low);
            int flags=i;
            var accepted=CellarPassage.allowed(path,(i&32)==0?dest:p,door,
                    q->(flags&64)!=0 && q.equals(p.above())?null:world.getOrDefault(q,Blocks.AIR.defaultBlockState()),
                    q->(flags&128)==0);
            var back=CellarPassage.allowed(reverse,(i&32)==0?p.north():p,door,
                    q->(flags&64)!=0 && q.equals(p.above())?null:world.getOrDefault(q,Blocks.AIR.defaultBlockState()),
                    q->(flags&128)==0);
            if (back!=accepted) throw new AssertionError("direction "+i);
            if (accepted!=(i==0)) throw new AssertionError(i);
            if (accepted) ok++;
        }
        System.out.println("PASS CellarPassage both directions, each accepted="+ok+" rejected="+(256-ok));
    }
}
