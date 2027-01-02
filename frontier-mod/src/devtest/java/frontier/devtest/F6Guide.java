package frontier.devtest;

import frontier.PostRoute;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/** Drive an isolated equipment probe from the D1 path actually reached by an Easy NPC. */
final class F6Guide {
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

    boolean at(BlockPos next) throws ReflectiveOperationException {
        return at(next,80);
    }

    boolean at(BlockPos next,int dwell) throws ReflectiveOperationException {
        if (!next.equals(target) || !route.canUse()) {
            close();
            target=next;
            // walkPost anchors visitors at the core (Y=201). The farmer's lane is at chest height (Y=200).
            var constructor=PostRoute.class.getDeclaredConstructor(ServerLevel.class,Mob.class,BlockPos.class);
            constructor.setAccessible(true);
            route=constructor.newInstance(level,mob,home);
            var request=PostRoute.class.getDeclaredMethod("request",BlockPos.class,int.class);
            request.setAccessible(true);
            if (!(boolean)request.invoke(route,next,dwell)) throw new IllegalStateException("guide target "+next);
            mob.goalSelector.addGoal(0,route);
        }
        return mob.onGround() && mob.distanceToSqr(Vec3.atBottomCenterOf(next))<.25;
    }

    public void close() {
        if (route!=null) mob.goalSelector.removeGoal(route);
    }
}
