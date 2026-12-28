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
        // A three-wide strip has no dry adjacent cell at its centre. Stop aligned on the side
        // track before reaching over a planted row. Keep sight, drop reach and pickup checks.
        boolean strip = job.plan != null && job.plan.drilled && target.equals(job.plot.plant());
        int centre = strip ? job.plan.beds.get(1).plot.soil().getX() : 0;
        boolean onTrack = strip && Math.abs(mob.getBlockX() - centre) == 2
                && Math.abs(mob.getZ() - point.z) <= .2;
        if (strip ? onTrack && distance <= 5.2 : distance <= 3.24) {
            var hit = level.clip(new ClipContext(mob.getEyePosition(), point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mob));
            boolean visible = hit.getType() == HitResult.Type.MISS || target.equals(hit.getBlockPos());
            if (strip ? visible && mob.onGround() : reached(distance, visible, mob.onGround())) {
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
        var dirs = strip ? java.util.List.of(Direction.WEST, Direction.EAST) : Direction.Plane.HORIZONTAL.stream().toList();
        for (int i = 0; i < dirs.size(); i++) {
            var dir = dirs.get((attempt + i) % dirs.size());
            var feet = strip ? new BlockPos(centre + 2 * dir.getStepX(), base.getY(), base.getZ()) : base.relative(dir);
            if (strip && Math.abs(feet.getX() - base.getX()) > 2) continue;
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
