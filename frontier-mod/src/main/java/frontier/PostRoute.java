package frontier;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Short, flat service walks. Own MOVE during both the walk and the dwell so
 * RANDOM_STROLL_AROUND_HOME cannot replace a finished navigation path.
 * No chunk tickets, block edits, motion injection or position writes.
 */
public final class PostRoute extends Goal {
    public enum State { WALKING, WAITING, BLOCKED, DONE }
    private final ServerLevel level;
    private final Mob mob;
    private final BlockPos book;
    private final CourierAccess.Binding courier;
    private final Deque<BlockPos> steps = new ArrayDeque<>();
    private BlockPos target;
    private java.util.function.Predicate<BlockPos> guard;
    void guard(java.util.function.Predicate<BlockPos> check) { guard=check; }
    private State state = State.DONE;
    private int dwell, remaining, still, plans;
    private double pace=.72;
    void mailPace(int experience) { pace=MailKit.pace(experience); }
    private long deadline;

    PostRoute(ServerLevel level, Mob mob, BlockPos book) {
        this(level, mob, book, null);
    }

    PostRoute(ServerLevel level, Mob mob, BlockPos book, CourierAccess.Binding courier) {
        this.courier = courier;
        this.level = level;
        this.mob = mob;
        this.book = book;
        setFlags(EnumSet.of(Flag.MOVE, Flag.JUMP));
    }

    public State state() { return state; }
    public int plans() { return plans; }
    public List<BlockPos> path() { return List.copyOf(steps); }

    /** Probe the real planner without installing a goal, starting movement or changing the mob. */
    static boolean reaches(ServerLevel level,Mob mob,BlockPos center,BlockPos destination) {
        var probe=new PostRoute(level,mob,center);
        return probe.request(destination,60) && probe.plan();
    }

    static List<BlockPos> preview(ServerLevel level,Mob mob,BlockPos centre,BlockPos destination) {
        var probe=new PostRoute(level,mob,centre);
        return probe.request(destination,60) && probe.plan()?probe.path():List.of();
    }

    static int distance(ServerLevel level,Mob mob,BlockPos centre,BlockPos destination) {
        var probe=new PostRoute(level,mob,centre);
        return probe.request(destination,60) && probe.plan()?probe.steps.size()-1:Integer.MAX_VALUE;
    }

    boolean request(BlockPos destination, int wait) {
        if (wait < 1 || wait > 600 || destination.getY() != book.getY()
                || !within(destination) || !within(mob.blockPosition())) return false;
        target = destination.immutable();
        steps.clear();
        dwell = wait;
        remaining = still = plans = 0;
        deadline = level.getGameTime() + 500 + wait;
        state = State.WALKING;
        return true;
    }

    private boolean within(BlockPos p) {
        return p.getY() == book.getY() && p.distManhattan(book) <= 48
                && level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p) && level.hasChunkAt(p);
    }

    @Override public boolean canUse() {
        return (state == State.WALKING || state == State.WAITING)
                && mob.isAlive() && level == mob.level() && level.getGameTime() <= deadline;
    }
    @Override public boolean requiresUpdateEveryTick() { return true; }
    @Override public void start() { mob.getNavigation().stop(); }
    @Override public void stop() {
        if (state == State.WALKING || state == State.WAITING) state = State.BLOCKED;
        steps.clear();
    }

    private AABB box(BlockPos feet) {
        return mob.getDimensions(mob.getPose()).makeBoundingBox(Vec3.atBottomCenterOf(feet));
    }

    private boolean clear(BlockPos feet) {
        if (!within(feet) || !level.getBlockState(feet.below()).isFaceSturdy(level, feet.below(), Direction.UP))
            return false;
        for (var p : List.of(feet, feet.above())) {
            var s = level.getBlockState(p);
            if (!s.getFluidState().isEmpty() || (s.getBlock() instanceof DoorBlock && !s.getValue(DoorBlock.OPEN)))
                return false;
        }
        return level.noCollision(mob, box(feet));
    }

    // Orthogonal edges. A centre can be clear even when the edge crosses a door leaf.
    private boolean plan() {
        steps.clear();
        still = 0;
        var from = mob.blockPosition();
        if (++plans > 4 || !clear(from) || !clear(target)) return false;
        var seen = new HashMap<BlockPos,BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        queue.add(from);
        seen.put(from,from);
        while (!queue.isEmpty() && seen.size() <= 1024) {
            var p = queue.removeFirst();
            if (p.equals(target)) {
                for (var q = p; !q.equals(from); q = seen.get(q)) steps.addFirst(q);
                steps.addFirst(from);
                return true;
            }
            for (var dir : Direction.Plane.HORIZONTAL) {
                var q = p.relative(dir);
                if (seen.containsKey(q) || !clear(q) || !level.noCollision(mob, box(p).minmax(box(q)))) continue;
                seen.put(q,p);
                queue.add(q);
            }
        }
        return false;
    }

    @Override public void tick() {
        if (!canUse()) return;
        if (guard!=null && !guard.test(mob.blockPosition())) { stop(); return; }
        if (!within(book) || !within(mob.blockPosition()) || mob.isPassenger()) { stop(); return; }
        if (!mob.onGround() || Math.abs(mob.getY()-target.getY()) > .01) {
            if (++still > 20) stop();
            else if (guard==null && courier != null && plans == 0 && state == State.WALKING && mob.onGround()) {
                var exit = CourierBedExit.step(level, mob, courier, this::clear);
                if (exit != null) {
                    mob.getNavigation().stop();
                    var point = Vec3.atBottomCenterOf(exit);
                    mob.getMoveControl().setWantedPosition(point.x, mob.getY(), point.z, .72);
                }
            }
            return;
        }
        if (!mob.getNavigation().isDone()) mob.getNavigation().stop();
        if (mob.distanceToSqr(Vec3.atBottomCenterOf(target)) < .04 && clear(target)) {
            if (state != State.WAITING) remaining = dwell;
            state = --remaining == 0 ? State.DONE : State.WAITING;
            steps.clear();
            return;
        }
        state = State.WALKING;
        if (steps.isEmpty() || ++still > 36 || !clear(steps.getFirst())
                || !level.noCollision(mob, mob.getBoundingBox().minmax(box(steps.getFirst())))) {
            if (!plan() || guard!=null && !MailRescue.clearPath(path(),guard)) { stop(); return; }
        }
        while (steps.size() > 1 && mob.distanceToSqr(Vec3.atBottomCenterOf(steps.getFirst())) < .025) {
            steps.removeFirst();
            still = 0;
        }
        if (guard!=null && !guard.test(steps.getFirst())) { stop(); return; }
        var point = Vec3.atBottomCenterOf(steps.getFirst());
        double distance = point.distanceTo(mob.position());
        // Slow for turns, especially the 13/16-wide door opening.
        mob.getMoveControl().setWantedPosition(point.x, point.y, point.z, Math.min(pace, distance * .87));
    }
}
