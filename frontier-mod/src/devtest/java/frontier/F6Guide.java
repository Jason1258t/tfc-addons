package frontier;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/** Drive an isolated equipment probe from the D1 path actually reached by an Easy NPC. */
public final class F6Guide {
    private final ServerLevel level;
    private final Mob mob;
    private final BlockPos home;
    private PostRoute route;
    private BlockPos target;

    public F6Guide(ServerLevel level, Mob mob, BlockPos home) {
        this.level=level;
        this.mob=mob;
        this.home=home;
    }

    public boolean at(BlockPos next) {
        if (!next.equals(target) || !route.canUse()) {
            close();
            target=next;
            route=new PostRoute(level,mob,home);
            if (!route.request(next,80)) throw new IllegalStateException("guide target "+next);
            mob.goalSelector.addGoal(0,route);
        }
        return mob.onGround() && mob.distanceToSqr(Vec3.atBottomCenterOf(next))<.25;
    }

    public void close() {
        if (route!=null) mob.goalSelector.removeGoal(route);
    }
}
