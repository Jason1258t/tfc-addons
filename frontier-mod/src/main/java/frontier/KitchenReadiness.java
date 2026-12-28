package frontier;

import io.netty.buffer.Unpooled;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.jetbrains.annotations.Nullable;

/** A read-only view of one current counter. Starting a new batch retires the previous tray. */
public final class KitchenReadiness {
    public record Report(boolean served, int fresh, boolean route, @Nullable UUID meal, @Nullable UUID cook,
                         @Nullable BlockPos store, String reason) {
        public boolean food() { return fresh>0; }
        public boolean ready() { return served && food() && route; }
    }

    private KitchenReadiness() {}

    private static Report missing(String reason) {
        return new Report(false,0,false,null,null,null,reason);
    }

    public static Report inspect(ServerPlayer owner,BlockPos core) {
        var level=owner.serverLevel();
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Нужен серверный поток");
        if (!loaded(level,core)) return missing("Дождитесь загрузки фактории");
        if (!owner.isAlive() || owner.isSpectator() || !owner.mayBuild()
                || owner.distanceToSqr(Vec3.atCenterOf(core))>4096
                || !(level.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be)
                || !owner.getUUID().equals(be.owner()) || !SettlementService.hiringOpen(be))
            return missing("Нужна действующая фактория и её владелец");
        try {
            var roster=SettlementRoster.get(level);
            var town=roster.town(core.asLong());
            if (town==null || roster.quarantined() || !owner.getUUID().equals(town.owner()))
                return missing("Проверьте поселение и договор повара");
            var best=missing("Поручите повару приготовить две порции и откройте прилавок");
            for (var b:KitchenJob.latest(level,owner.getUUID(),town.id(),core)) {
                if (!loaded(level,b.store()) || !loaded(level,b.pot())) {
                    if (best.meal()==null) best=missing("Дождитесь загрузки кухни");
                    continue;
                }
                var access=KitchenAccess.check(level,b,owner,true);
                if (access==null || !KitchenJob.witnessed(level,b,access)) {
                    if (best.meal()==null) best=missing("Проверьте повара, котелок, прилавок и права на склад");
                    continue;
                }
                Restaurant.Menu status;
                try {
                    status=Restaurant.till(level,b,access.store()).inspect(item->detached(level,item));
                } catch (IllegalArgumentException | IllegalStateException unavailable) {
                    if (best.meal()==null) best=missing(unavailable.getMessage());
                    continue;
                }
                boolean route=approach(level,be,b.store());
                String reason=status.sold()==0 ? "Продайте первую порцию у прилавка"
                        : status.available()==0 ? "На прилавке нет свежей порции"
                        : !route ? "Проверьте путь от поста к прилавку, двери и загрузку дороги" : "Порция выдана, еда и путь доступны";
                var report=new Report(status.sold()>0,status.available(),route,b.order(),b.cook(),b.store(),reason);
                if (report.ready()) return report;
                if (best.meal()==null || score(report)>score(best)) best=report;
            }
            return best;
        } catch (RuntimeException | LinkageError unavailable) {
            return missing("Требуется сверка кухни и квитанций");
        }
    }

    private static int score(Report r) {
        return (r.served()?4:0)+(r.food()?2:0)+(r.route()?1:0);
    }

    // Ordinary ItemStack.copy() can share a mutable TFC food component with the original.
    // Rebuild a detached view using the raw stream codec before evaluating freshness or saving.
    static ItemStack detached(ServerLevel level,ItemStack stack) {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),level.registryAccess(),ConnectionType.NEOFORGE);
        try {
            ItemStack.STREAM_CODEC.encode(buffer,stack);
            return ItemStack.STREAM_CODEC.decode(buffer);
        } finally { buffer.release(); }
    }

    private static boolean loaded(ServerLevel level,BlockPos p) {
        return level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p)
                && level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)!=null;
    }

    private static boolean clear(ServerLevel level,BlockPos p,AABB body) {
        if (!loaded(level,p)) return false;
        var state=level.getBlockState(p);
        if (!state.getFluidState().isEmpty() || state.getBlock() instanceof DoorBlock && !state.getValue(DoorBlock.OPEN))
            return false;
        return state.getCollisionShape(level,p).toAabbs().stream().noneMatch(body::intersects);
    }

    private static final AABB BODY=new AABB(.19,0,.19,.81,1,.81);

    private static boolean stand(ServerLevel level,BlockPos feet) {
        return loaded(level,feet.below()) && level.getBlockState(feet.below()).isFaceSturdy(level,feet.below(),Direction.UP)
                && clear(level,feet,BODY) && clear(level,feet.above(),BODY);
    }

    // Orthogonal steps, including a one-block change of elevation. Sweep both sides of the edge.
    private static boolean edge(ServerLevel level,BlockPos from,BlockPos to,Direction dir) {
        var a=from.atY(Math.max(from.getY(),to.getY()));
        var b=to.atY(a.getY());
        var out=BODY.expandTowards(dir.getStepX(),0,dir.getStepZ());
        var in=BODY.expandTowards(-dir.getStepX(),0,-dir.getStepZ());
        return clear(level,a,out) && clear(level,a.above(),out) && clear(level,b,in) && clear(level,b.above(),in);
    }

    private static boolean approach(ServerLevel level,FactoriaCoreBlockEntity core,BlockPos store) {
        var layout=core.postLayout();
        var open=new PriorityQueue<BlockPos>(Comparator.comparingInt(store::distManhattan));
        if (layout!=null) {
            var start=layout.customer();
            if (stand(level,start)) open.add(start);
        } else {
            for (var d:Direction.Plane.HORIZONTAL) {
                var p=core.getBlockPos().relative(d);
                if (stand(level,p)) open.add(p);
            }
        }
        var seen=new HashSet<>(open);
        while (!open.isEmpty() && seen.size()<4096) {
            var pos=open.remove();
            if (pos.getY()==store.getY() && pos.distManhattan(store)==1) return true;
            for (var d:Direction.Plane.HORIZONTAL) {
                var next=pos.relative(d);
                for (int dy:List.of(0,-1,1)) {
                    var p=next.above(dy);
                    if (seen.contains(p) || p.equals(store) || !p.closerThan(core.getBlockPos(),65)
                            || !stand(level,p) || !edge(level,pos,p,d)) continue;
                    seen.add(p);
                    open.add(p);
                }
            }
        }
        return false;
    }
}
