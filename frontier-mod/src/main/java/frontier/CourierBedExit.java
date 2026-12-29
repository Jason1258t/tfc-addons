package frontier;

import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** A municipal keeper may be handed a route mid-commute, standing on the assigned bed.
 * Authorize one horizontal step onto clear floor. Gravity and normal navigation handle the rest. */
final class CourierBedExit {
    private CourierBedExit() {}

    static @Nullable BlockPos head(SettlementRoster roster,CourierAccess.Binding b) {
        if (b.form()!=SettlementResidency.Form.MUNICIPAL || roster.quarantined()) return null;
        var town=roster.town(b.town());
        if (town==null || town.core()!=b.core().asLong() || !town.owner().equals(b.founder())
                || !town.municipal(b.worker(),b.job()) || town.resident(b.worker()).missingSince()!=-1) return null;
        var job=town.vacancy(b.job());
        if (job==null || !"warehouse_keeper".equals(job.role())) return null;
        var head=BlockPos.of(job.bed());
        return b.worker().equals(HomeResidence.occupant(town,head))?head:null;
    }

    static @Nullable BlockPos step(ServerLevel level,Mob mob,CourierAccess.Binding b,Predicate<BlockPos> clear) {
        if (!mob.getUUID().equals(b.worker()) || mob.isSleeping()) return null;
        var head=head(SettlementRoster.get(level),b);
        if (head==null || head.getY()!=mob.blockPosition().getY()) return null;
        try {
            if (!SettlementService.bedHead(level,head).equals(head)) return null;
        } catch (IllegalArgumentException incomplete) {return null;}
        var bed=level.getBlockState(head);
        if (bed.getValue(BedBlock.OCCUPIED)) return null;
        var foot=head.relative(bed.getValue(BedBlock.FACING).getOpposite());
        return landing(head,foot,mob.getBoundingBox(),
                p->clear.test(p) && HomeResidence.accessible(level,head,p),box->level.noCollision(mob,box));
    }

    static @Nullable BlockPos landing(BlockPos head,BlockPos foot,AABB body,
                                      Predicate<BlockPos> clear,Predicate<AABB> free) {
        // Vanilla BedBlock.BASE is 9/16 high. A slab or a full block is not a departure point.
        double height=body.minY-head.getY();
        if (Math.abs(height-9.0/16)>1e-6) return null;
        var center=body.getCenter();
        var from=BlockPos.containing(center.x,body.minY,center.z);
        BlockPos best=null;
        double distance=Double.MAX_VALUE;
        for (var part:new BlockPos[]{head,foot}) {
            if (!body.intersects(new AABB(part))) continue;
            for (var d:Direction.Plane.HORIZONTAL) {
                var p=part.relative(d);
                // The centre may cross the edge before the trailing side of the body leaves the bed.
                if ((!from.equals(part) && !from.equals(p)) || p.equals(head) || p.equals(foot) || !clear.test(p)) continue;
                var point=Vec3.atBottomCenterOf(p);
                double dx=point.x-center.x,dz=point.z-center.z;
                double length=dx*dx+dz*dz;
                if (length>=distance) continue;
                var above=body.move(dx,0,dz);
                if (!free.test(body.minmax(above)) || !free.test(above.expandTowards(0,-height,0))) continue;
                best=p;
                distance=length;
            }
        }
        return best;
    }
}
