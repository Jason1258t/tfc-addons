package frontier;

import java.lang.ref.WeakReference;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Transient D1 movement goal anchored at the C3 chest floor. The hired-only routine is never activated. */
final class FieldRoute {
    private WeakReference<Mob> actor = new WeakReference<>(null);
    private WeakReference<PostRoute> route = new WeakReference<>(null);
    private BlockPos destination;
    private int attempt;

    void stop() {
        var goal = route.get();
        var mob = actor.get();
        if (goal != null && mob != null) mob.goalSelector.removeGoal(goal);
        route.clear();
        actor.clear();
    }

    static boolean reached(double distanceSquared, boolean visible, boolean grounded) {
        return distanceSquared <= 3.24 && visible && grounded;
    }

    boolean approach(ServerLevel level, FieldLedger.Job job, Mob mob, BlockPos target) {
        var point = Vec3.atCenterOf(target);
        double distance = mob.distanceToSqr(point);
        if (distance <= 3.24) {
            var hit = level.clip(new ClipContext(mob.getEyePosition(), point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mob));
            if (reached(distance, hit.getType() == HitResult.Type.MISS || target.equals(hit.getBlockPos()), mob.onGround())) {
                stop();
                return true;
            }
        }
        var goal = route.get();
        if (goal != null && actor.get() == mob && target.equals(destination) && goal.canUse()) {
            job.status = "MOVING";
            return false;
        }
        boolean blocked = goal != null && goal.state() == PostRoute.State.BLOCKED;
        stop();
        if (blocked) {
            attempt++;
            job.status = "UNREACHABLE";
            return false;
        }
        var base = target.equals(job.plot.soil()) ? target.above() : target;
        var dirs = Direction.Plane.HORIZONTAL.stream().toList();
        for (int i = 0; i < dirs.size(); i++) {
            var feet = base.relative(dirs.get((attempt + i) % dirs.size()));
            if (!level.hasChunkAt(feet) || !level.getBlockState(feet).isAir() || !level.getBlockState(feet.above()).isAir()
                    || !level.getBlockState(feet.below()).isFaceSturdy(level, feet.below(), Direction.UP)) continue;
            var walk = new PostRoute(level, mob, job.plot.work());
            if (!walk.request(feet, 40)) continue;
            destination = target;
            actor = new WeakReference<>(mob);
            route = new WeakReference<>(walk);
            mob.goalSelector.addGoal(0, walk);
            job.status = "MOVING";
            return false;
        }
        job.status = "UNREACHABLE";
        return false;
    }
}
