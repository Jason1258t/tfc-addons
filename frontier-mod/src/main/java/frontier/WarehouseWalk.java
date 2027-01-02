package frontier;

import java.lang.ref.WeakReference;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/** Transient movement of one hired inspector. The visit, payment and acceptance live outside this object. */
public final class WarehouseWalk {
    private WeakReference<Mob> walker;
    private VisitorIdentity identity;
    private BlockPos door,destination,target;
    private PostRoute local;
    private Vec3 progress;
    private long started,moved;

    private static boolean clear(ServerLevel level,BlockPos feet) {
        return level.isInWorldBounds(feet.below()) && level.isInWorldBounds(feet.above())
                && level.getWorldBorder().isWithinBounds(feet) && level.hasChunkAt(feet)
                && level.isEmptyBlock(feet) && level.isEmptyBlock(feet.above())
                && level.getBlockState(feet.below()).getFluidState().isEmpty()
                && level.getBlockState(feet.below()).isFaceSturdy(level,feet.below(),Direction.UP);
    }

    private static boolean at(Mob mob,BlockPos feet) {
        return mob.onGround() && feet.equals(mob.blockPosition()) && Math.abs(mob.getY()-feet.getY())<.01
                && mob.distanceToSqr(Vec3.atBottomCenterOf(feet))<.16;
    }

    private void begin(ServerLevel level,Mob mob,BlockPos point) {
        target=point;
        started=moved=level.getGameTime();
        progress=mob.position();
    }

    /** Called every five ticks. An Easy NPC routine's 1.5-block tolerance is not an inspection. */
    public boolean approach(ServerLevel level,Mob mob,BlockPos entrance,BlockPos goal) {
        return approach(level,mob,entrance,goal,null);
    }

    // Between supply runs the entrance is the previous work position, not the chest.
    static String destination(BlockPos target,BlockPos goal,BlockPos stock) {
        if (stock==null) return "к навесу";
        return !target.equals(goal) && target.distManhattan(stock)==1?"к рабочему сундуку":"к месту установки";
    }

    boolean approach(ServerLevel level,Mob mob,BlockPos entrance,BlockPos goal,BlockPos stock) {
        try {
            if (mob==null || mob.level()!=level || level.getEntity(mob.getUUID())!=mob
                    || !mob.isAlive() || mob.isRemoved() || mob.isPassenger())
                throw new IllegalStateException("Строитель недоступен");
            var roster=SettlementRoster.get(level);
            var town=roster.townOf(mob.getUUID());
            if (roster.quarantined() || town==null) throw new IllegalStateException("Проверьте назначение строителя");
            var blocked=!clear(level,entrance)?entrance:!clear(level,goal)?goal:null;
            if (blocked!=null)
                throw new IllegalStateException(stock==null?"Нужны загруженный вход и сухое место перед сундуками":
                        "Проверьте проход и опору · "+blocked.toShortString());
            var id=SettlementService.identity(level,town,mob.getUUID());
            if (walker==null || walker.get()!=mob || !id.equals(identity) || !door.equals(entrance) || !destination.equals(goal)) {
                stop(mob);
                walker=new WeakReference<>(mob);
                identity=id;
                door=entrance.immutable();destination=goal.immutable();
                begin(level,mob,door);
            }
            if (at(mob,target) && target.equals(door)) {
                releaseRoute(mob);
                begin(level,mob,destination);
            }
            if (target.equals(destination) && at(mob,destination)) return true;

            long tick=level.getGameTime();
            if (mob.position().distanceToSqr(progress)>.0625) { moved=tick;progress=mob.position(); }
            if (tick-moved>120 || tick-started>900)
                throw new IllegalStateException("Строитель не может пройти к точке "+target.toShortString());
            if (local!=null) {
                if (local.canUse() && mob.goalSelector.getAvailableGoals().stream().anyMatch(g->g.getGoal()==local))
                    return false;
                throw new IllegalStateException("Проход "+destination(target,goal,stock)+" изменился · "+target.toShortString());
            }

            // Do not disable travel on a descending NPC just because the horizontal distance is short.
            boolean near=mob.distanceToSqr(Vec3.atBottomCenterOf(target))<=2.25;
            if (near && !mob.onGround()) {
                if (!EasyNpcBridge.enableSurveyTravel(id,level,mob))
                    throw new IllegalStateException("Строитель не может спуститься "+destination(target,goal,stock));
                return false;
            }
            if ((near || target.equals(destination)) && localRoute(level,mob)) return false;
            if (!near && EasyNpcBridge.observeRoutine(id,level,target)==EasyNpcBridge.RoutineMotion.MOVING)
                return false;
            // Home orders own the working shift before ResidentRoutines can take the builder out of bed.
            var employee=town.resident(mob.getUUID());
            var job=employee==null?null:town.vacancy(employee.vacancy());
            var bed=job!=null && "builder".equals(job.role()) && HomeBuild.pending(level,mob.getUUID())
                    ?BlockPos.of(job.bed()):null;
            if (EasyNpcBridge.requestRoutine(id,level,target,64,bed)==EasyNpcBridge.RoutineMotion.MOVING)
                return false;
            if (!near && !target.equals(destination) && localRoute(level,mob)) return false;
            throw new IllegalStateException("Нет пути "+destination(target,goal,stock)+" · "+target.toShortString());
        } catch (IllegalStateException unavailable) {
            stop(mob);
            throw unavailable;
        }
    }

    private boolean localRoute(ServerLevel level,Mob mob) {
        var from=mob.blockPosition();
        if (!mob.onGround() || !PostRoute.reaches(level,mob,from,target)) return false;
        var path=new PostRoute(level,mob,from);
        if (!path.request(target,60) || !EasyNpcBridge.enableSurveyTravel(identity,level,mob)) return false;
        local=path;
        mob.goalSelector.addGoal(0,path);
        return true;
    }

    private void releaseRoute(Mob mob) {
        if (local!=null) {
            local.stop();
            if (mob!=null) mob.goalSelector.removeGoal(local);
            local=null;
        }
        if (mob!=null && mob.level() instanceof ServerLevel level && target!=null && level.getEntity(mob.getUUID())==mob)
            EasyNpcBridge.stopRoutine(identity,level,target);
    }

    public void stop(Mob mob) {
        if (walker==null) return;
        // An entity may have reloaded with the same UUID. Remove the goal from its original instance.
        if (walker.get()!=mob) mob=walker.get();
        releaseRoute(mob);
        walker=null;identity=null;
        door=destination=target=null;
        progress=null;
    }
}
