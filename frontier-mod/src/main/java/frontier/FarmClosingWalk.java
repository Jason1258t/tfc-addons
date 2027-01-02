package frontier;

import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.Vec3;

/** Temporary movement only. The ordinary F2 tick still authorizes and executes CLOSE at the chest. */
final class FarmClosingWalk extends Goal {
    private final ServerLevel level;
    private final Mob farmer;
    private final Attempts attempts=new Attempts();
    private PostRoute route;
    private BlockPos counter;

    // One budget per loaded farmer. An inaccessible counter cannot trigger a path search every turn.
    static final class Attempts {
        private long period=-1,next;
        private int spent;
        boolean request(long tick) {
            if (tick<0) return false;
            if (period!=tick/24000L) {
                period=tick/24000L;
                spent=0;
            }
            if (tick<next || spent>=3) return false;
            spent++;
            next=tick+(spent==1?100:1200);
            return true;
        }
    }

    private FarmClosingWalk(ServerLevel level,Mob farmer) {
        this.level=level;
        this.farmer=farmer;
        setFlags(EnumSet.of(Flag.MOVE,Flag.JUMP));
    }

    private static boolean idle(ServerLevel level,Mob mob) {
        var id=mob.getUUID();
        var fields=FieldLedger.get(level);
        var job=fields.jobs.get(id);
        return mob.isAlive() && !mob.isPassenger() && !mob.isVehicle() && !mob.isLeashed()
                && !fields.quarantined() && !fields.busy && (job==null || job.plan.done())
                && !SowingJob.busy(level,id) && !Earthworks.blocks(level,id,p->false);
    }

    static void request(ServerLevel level,FarmAccess.Site site) {
        if (!(site.farmer() instanceof Mob mob) || !idle(level,mob)) return;
        FarmClosingWalk walk=null;
        for (var entry:mob.goalSelector.getAvailableGoals()) {
            if (entry.getGoal() instanceof FarmClosingWalk existing) walk=existing;
            if (entry.getGoal() instanceof PostRoute other && other.canUse()) return;
        }
        if (walk==null) {
            walk=new FarmClosingWalk(level,mob);
            mob.goalSelector.addGoal(0,walk);
        }
        if (walk.level!=level || walk.canUse() || !walk.attempts.request(level.getGameTime())) return;
        var work=site.work();
        var directions=Direction.Plane.HORIZONTAL.stream()
                .sorted(java.util.Comparator.comparingDouble(d->mob.distanceToSqr(Vec3.atBottomCenterOf(work.relative(d)))))
                .toList();
        for (var d:directions) {
            var feet=work.relative(d);
            if (!level.hasChunkAt(feet) || !level.isEmptyBlock(feet) || !level.isEmptyBlock(feet.above())
                    || !level.getBlockState(feet.below()).isFaceSturdy(level,feet.below(),Direction.UP)
                    || !FieldAccess.unclaimed(level,new BlockPos[]{feet})) continue;
            var path=new PostRoute(level,mob,work);
            if (!path.request(feet,40)) continue;
            walk.counter=work;
            walk.route=path;
            return;
        }
    }

    @Override public boolean canUse() {return route!=null && route.canUse();}
    @Override public boolean requiresUpdateEveryTick() {return true;}
    @Override public void start() {route.start();}
    @Override public void stop() {
        if (route!=null) route.stop();
        route=null;
    }
    @Override public void tick() {
        // Walk slightly inside the six-block service radius, so a bystander nudging the
        // farmer between ticks does not immediately require another trip.
        if (!idle(level,farmer) || farmer.distanceToSqr(Vec3.atCenterOf(counter))<=16
                || level.getGameTime()%20==0 && (!FreeFarmCounter.canApproach(level,farmer.getUUID(),counter)
                || !FieldAccess.unclaimed(level,route.path().toArray(BlockPos[]::new)))) {
            stop();
            return;
        }
        route.tick();
    }
}
