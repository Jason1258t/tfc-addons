package frontier;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Transient movement only. The order never infers arrival from an elapsed timer. */
final class CourierWalk {
    private WeakReference<Mob> actor = new WeakReference<>(null);
    private PostRoute route;
    private int mailSkill=-1;
    void mailSkill(int value) {
        mailSkill=value;
        if (route!=null) route.mailPace(value);
    }
    private VisitorIdentity identity;
    private BlockPos stand;
    private int attempts;
    private long retryAt;
    private java.util.function.Predicate<BlockPos> guard;
    void guard(java.util.function.Predicate<BlockPos> check) {
        guard=check;
        if (route!=null) route.guard(check);
    }

    void stop() {
        var mob = actor.get();
        if (route != null && mob != null) mob.goalSelector.removeGoal(route);
        if (identity != null && mob != null && mob.level() instanceof ServerLevel level && level.getEntity(identity.npc()) == mob)
            EasyNpcBridge.deactivateRoutine(identity, level);
        identity = null;
        actor.clear();
        route = null;
        stand = null;
        attempts = 0;
        retryAt = 0;
    }

    static boolean clear(ServerLevel level, BlockPos p) {
        return level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p)
                && level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4) != null
                && level.getBlockState(p.below()).isFaceSturdy(level, p.below(), Direction.UP)
                && level.getBlockState(p).isAir() && level.getBlockState(p.above()).isAir();
    }

    boolean arrived(ServerLevel level, CourierAccess access, BlockPos target) {
        return arrived(level, access, target, null);
    }

    boolean arrived(ServerLevel level, CourierAccess access, BlockPos target, BlockPos required) {
        return visit(level,access,target,required,false);
    }

    boolean meet(ServerLevel level,CourierAccess access,BlockPos target,BlockPos stand) {
        return visit(level,access,target,stand,true);
    }

    private boolean visit(ServerLevel level,CourierAccess access,BlockPos target,BlockPos required,boolean hand) {
        var mob = access.mob();
        var center = access.binding().core().atY(target.getY());
        if (actor.get() != mob || route != null && mob.goalSelector.getAvailableGoals().stream()
                .noneMatch(goal -> goal.getGoal() == route)) {
            stop();
            var b = access.binding();
            var id = new VisitorIdentity(b.worker(), b.founder(), level.dimension().location().toString(), b.core());
            if (!EasyNpcBridge.enableCourierTravel(id, level, mob)) return false;
            identity = id;
            actor = new WeakReference<>(mob);
        }
        if (route != null && stand != null && route.canUse()) {
            if (route.state() != PostRoute.State.WAITING) return false;
            if (stand.distManhattan(target) == 1 && clear(level, stand) && mob.onGround()
                    && mob.distanceToSqr(Vec3.atBottomCenterOf(stand)) < .16) {
                // Hand delivery still needs a live buyer and unobstructed sight at transfer.
                if (hand) { stop(); return true; }
                var point = Vec3.atCenterOf(target);
                var hit = level.clip(new ClipContext(mob.getEyePosition(), point, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, mob));
                if (hit.getType() == HitResult.Type.BLOCK && target.equals(hit.getBlockPos())) {
                    mob.getLookControl().setLookAt(point.x, point.y, point.z);
                    stop();
                    return true;
                }
            }
            route.stop();
        }
        if (level.getGameTime() < retryAt) return false;
        retryAt = level.getGameTime() + 60;
        var choices = new ArrayList<BlockPos>();
        for (var dir : Direction.Plane.HORIZONTAL) {
            var p = target.relative(dir);
            if (required != null && !required.equals(p)) continue;
            if (p.distManhattan(center) <= 48 && clear(level, p)) choices.add(p);
        }
        if (choices.isEmpty()) return false;
        choices.sort(Comparator.comparingDouble(p -> mob.distanceToSqr(Vec3.atBottomCenterOf(p))));
        stand = choices.get(Math.floorMod(attempts++, choices.size()));
        if (route == null) {
            route = new PostRoute(level, mob, center, access.binding());
            route.guard(guard);
            if (mailSkill>=0) route.mailPace(mailSkill);
            mob.goalSelector.addGoal(0, route);
        }
        route.request(stand, 60);
        return false;
    }
}
