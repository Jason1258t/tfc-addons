package frontier;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.jetbrains.annotations.Nullable;

/** A room is part of the building. A tenancy is the existing reservation on a vacancy. */
public final class HomeResidence {
    private HomeResidence() {}

    public static List<SettlementRoster.Resident> candidates(SettlementRoster.Town town) {
        return town.residents().stream().filter(r->r.phase()==SettlementRoster.Phase.HIRED).toList();
    }

    /** A vacancy can hold a bed without having an occupant. Consult freeHome before allocating it. */
    public static @Nullable UUID occupant(SettlementRoster.Town town,BlockPos head) {
        for (var person:town.residences()) if (person.bed()==head.asLong()) return person.npc();
        return null;
    }

    /** Probe both directions with the real mob's abilities, without taking over its active navigation. */
    static boolean commute(ServerLevel level,Mob mob,BlockPos room,BlockPos work) {
        int distance=ResidentRoutinePolicy.get().maxRouteDistance;
        if (!(mob.getNavigation() instanceof GroundPathNavigation ground) || !ground.canPassDoors()
                || room.distSqr(work)>distance*distance) return false;
        // The region takes loaded chunks only. Its margin lets the route detour around local obstacles.
        var region=new PathNavigationRegion(level,BlockPos.min(room,work).offset(-12,-12,-12),
                BlockPos.max(room,work).offset(12,12,12));
        return path(region,mob,room,work,distance) && path(region,mob,work,room,distance);
    }

    private static boolean path(PathNavigationRegion region,Mob mob,BlockPos start,BlockPos end,int distance) {
        var evaluator=new WalkNodeEvaluator() {
            @Override public Node getStart() { return getStartNode(start); }
        };
        evaluator.setCanPassDoors(true);
        var path=new PathFinder(evaluator,2048).findPath(region,mob,Set.of(end),distance,0,1.0f);
        return path!=null && path.canReach() && end.equals(path.getTarget());
    }
}
