package frontier.devtest;

import frontier.EasyNpcBridge;
import frontier.MarketZone;
import frontier.MarketZoneRegistry;
import frontier.ResidentRoutinePolicy;
import frontier.VisitorIdentity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.Vec3;

import static frontier.devtest.SupplyTest.*;
import static frontier.EasyNpcBridge.RoutineMotion.*;

/** Exercise the real hired NPC navigator, with no production order and no manual movement. */
final class CellarGateT18 {
    static boolean probe(BlockPos door) throws Exception {
        var mob=(Mob)level.getEntity(worker);
        if (!mob.onGround() || Math.abs(mob.getY()-door.getY())>.01 || mob.getZ()>=door.getZ()) return false;
        var id=new VisitorIdentity(worker,OWNER,level.dimension().location().toString(),CORE);
        var nav=(GroundPathNavigation)mob.getNavigation();
        var end=door.south();
        var start=mob.position();
        int max=ResidentRoutinePolicy.get().maxRouteDistance;
        if (!start.closerThan(Vec3.atBottomCenterOf(end),max)) return false;
        nav.stop();
        require(!nav.canPassDoors() && !nav.canOpenDoors(),"different NPC door policy");
        // Test an absent destination within the actual route budget, before any navigation preview.
        BlockPos absent=null;
        for (var side:Direction.Plane.HORIZONTAL) {
            var p=mob.blockPosition().relative(side,max-2);
            if (missing(p)) { absent=p; break; }
        }
        require(absent!=null && start.closerThan(Vec3.atBottomCenterOf(absent),max),"no absent target in range");
        require(route(id,absent,max)==UNREACHABLE && missing(absent) && nav.isDone(),"loaded absent target");
        var low=level.getBlockState(door);
        var high=level.getBlockState(door.above());
        int flags=Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE;
        try {
            level.setBlock(door,low.setValue(DoorBlock.OPEN,false),flags);
            level.setBlock(door.above(),high.setValue(DoorBlock.OPEN,false),flags);
            require(route(id,end,max)==UNREACHABLE && nav.isDone()
                    && !level.getBlockState(door).getValue(DoorBlock.OPEN)
                    && !level.getBlockState(door.above()).getValue(DoorBlock.OPEN),"closed door accepted");
            restored(nav);
        } finally {
            level.setBlock(door,low,flags);
            level.setBlock(door.above(),high,flags);
        }
        // A temporary market protects the door, leaving the stand on its south side unclaimed.
        var zones=MarketZoneRegistry.get(level);
        var key=door.east(4);
        require(zones.zoneAt(key)==null,"occupied zone key");
        zones.claim(key,MarketZone.fromCorners(door,door.offset(3,0,-3),key));
        try {
            require(route(id,end,max)==UNREACHABLE && nav.isDone(),"protected doorway accepted");
            restored(nav);
        } finally { zones.release(key); }
        try {
            require(route(id,end,max)==MOVING,"open control unavailable");
            var path=nav.getPath();
            require(path!=null && path.canReach() && end.equals(path.getTarget()),"wrong open route");
            boolean crosses=false;
            for (int i=0;i<path.getNodeCount();i++) crosses|=door.equals(path.getNodePos(i));
            require(crosses && mob.position().equals(start) && level.getBlockState(door).equals(low)
                    && level.getBlockState(door.above()).equals(high),"wrong door or movement during planning");
            restored(nav);
        } finally { EasyNpcBridge.stopRoutine(id,level,end); }
        return true;
    }

    private static boolean missing(BlockPos p) {
        return level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)==null;
    }

    private static void restored(GroundPathNavigation nav) {
        require(!nav.canPassDoors() && !nav.canOpenDoors(),"door flags leaked");
    }

    private static EasyNpcBridge.RoutineMotion route(VisitorIdentity id,BlockPos end,int max) throws Exception {
        var request=EasyNpcBridge.class.getDeclaredMethod("requestRoutine",VisitorIdentity.class,ServerLevel.class,
                BlockPos.class,int.class,BlockPos.class,boolean.class);
        request.setAccessible(true);
        return (EasyNpcBridge.RoutineMotion)request.invoke(null,id,level,end,max,null,true);
    }
}
