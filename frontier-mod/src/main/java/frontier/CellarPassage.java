package frontier;

import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.pathfinder.Path;

/** Narrow retry for a cheesemaker when ordinary Easy NPC navigation rejects even an open cellar door. */
final class CellarPassage {
    private static final ResourceLocation DOOR=ResourceLocation.parse("firmalife:sealed_brick_door");
    private CellarPassage() {}

    // A worker who overshoots the approach by one block is still inside the normal 1.5 block
    // arrival radius. Keep the route until both feet and the whole body clear the wheel cell.
    static boolean atStand(BlockPos stand,BlockPos wheel,BlockPos feet,net.minecraft.world.phys.AABB body) {
        return stand.equals(feet) && !body.intersects(new net.minecraft.world.phys.AABB(wheel));
    }

    // RIPEN no longer owns the worker's routine. The first return for a knife is a work
    // commute starting inside the cellar, even with no standing order or active cut.
    static boolean leaving(ServerLevel level,CheeseJob.Staff staff) {
        var book=CellarJob.get(level);
        var delivery=book.jobs.get(staff.worker());
        var npc=level.getEntity(staff.worker());
        return !book.quarantined() && delivery!=null && npc!=null
                && returning(delivery.phase,delivery.plan,staff,npc.blockPosition());
    }

    static boolean returning(CellarJob.Phase phase,CellarJob.Plan plan,CheeseJob.Staff staff,BlockPos feet) {
        var wheel=plan.floor().above();
        return phase==CellarJob.Phase.RIPEN && plan.staff().equals(staff)
                && feet.getY()==wheel.getY() && feet.distSqr(wheel)<=4;
    }

    static boolean allowed(Path path,BlockPos target,Block door,Function<BlockPos,BlockState> read,
                           Predicate<BlockPos> permitted) {
        if (path==null || !path.canReach() || !target.equals(path.getTarget())) return false;
        BlockPos entry=null;
        for (int i=0;i<path.getNodeCount();i++) {
            var p=path.getNodePos(i);
            var low=read.apply(p);
            if (low==null) return false;
            if (!(low.getBlock() instanceof DoorBlock)) continue;
            if (entry!=null || !low.is(door) || !low.getValue(DoorBlock.OPEN)
                    || low.getValue(DoorBlock.HALF)!=DoubleBlockHalf.LOWER) return false;
            var upper=read.apply(p.above());
            if (upper==null || !upper.is(door) || !upper.getValue(DoorBlock.OPEN)
                    || upper.getValue(DoorBlock.HALF)!=DoubleBlockHalf.UPPER
                    || upper.getValue(DoorBlock.FACING)!=low.getValue(DoorBlock.FACING)
                    || upper.getValue(DoorBlock.HINGE)!=low.getValue(DoorBlock.HINGE)
                    || !permitted.test(p)) return false;
            entry=p;
        }
        return entry!=null;
    }

    static Path retry(ServerLevel level,VisitorIdentity id,Mob worker,GroundPathNavigation nav,
                      BlockPos target,int distance) {
        var door=BuiltInRegistries.BLOCK.getOptional(DOOR).orElse(null);
        var owner=level.players().stream().filter(p->id.owner().equals(p.getUUID())).findFirst().orElse(null);
        if (!(door instanceof DoorBlock) || owner==null || nav.canPassDoors()) return null;
        var town=LandFoundation.context(owner,id.core());
        boolean pass=nav.canPassDoors(),unlock=nav.canOpenDoors();
        try {
            nav.setCanOpenDoors(false);
            nav.setCanPassDoors(true);
            var path=nav.createPath(target,0,distance);
            return allowed(path,target,door,p->level.hasChunkAt(p) && level.getWorldBorder().isWithinBounds(p)
                    ?level.getBlockState(p):null,p->DairyAccess.site(town,p) && DairyAccess.site(town,p.above())
                    && DairyAccess.permissions(level,owner,worker,null,p,p.above()))?path:null;
        } finally {
            nav.setCanPassDoors(pass);
            nav.setCanOpenDoors(unlock);
        }
    }
}
