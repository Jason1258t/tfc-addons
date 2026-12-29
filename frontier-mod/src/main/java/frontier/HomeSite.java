package frontier;

import frontier.SettlementService.Context;
import frontier.WarehousePlan.Preview;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import static frontier.Territory.require;

/** Reuse the warehouse claims and access checks. Only the exact installed prefix may occupy this plot. */
final class HomeSite {
    private HomeSite() {}

    private static Map<BlockPos,BlockState> prefix(List<HomePlan.Step> steps,int done) {
        require(done>=0 && done<=steps.size(),"Неверный этап стройки");
        var expected=new HashMap<BlockPos,BlockState>();
        for (var step:steps.subList(0,done)) for (var part:step.parts())
            require(expected.put(part.pos(),part.state())==null,"Пересечение в чертеже");
        return expected;
    }

    private static boolean matches(ServerLevel l,HomePlan plan,BlockPos p,BlockState expected,boolean accepted) {
        if (p.getY()<plan.corner().getY()) return FieldGround.solid(l,p);
        var state=l.getBlockState(p);
        if (expected==null) return state.isAir() && state.getFluidState().isEmpty();
        if (accepted && state.getBlock() instanceof BedBlock) state=state.setValue(BedBlock.OCCUPIED,false);
        return state==expected;
    }

    static Preview inspect(Context c,HomePlan plan,UUID id,int done) {
        var cells=plan.layout();
        var site=WarehouseSite.claims(c,cells,id);
        var l=c.level();
        var land=Territory.get(l);
        var head=plan.head();
        var core=BlockPos.of(c.town().core());
        if (Math.abs(head.getX()-core.getX())>64 || Math.abs(head.getZ()-core.getZ())>64
                || Math.abs(head.getY()-core.getY())>32) site.add(head,"Слишком далеко от книги поселения",null);
        var steps=plan.steps();
        var expected=prefix(steps,done);
        for (var p:site.accessible(c,cells)) {
            if (id!=null && (land.at(p)==null || !id.equals(land.at(p).id())))
                site.add(p,"Бронь участка изменилась",null);
            var target=expected.get(p);
            if (!matches(l,plan,p,target,false)) {
                var reason=p.getY()<plan.corner().getY()?"Нужна сухая сплошная опора":
                        target==null?"Освободите место":p.equals(plan.door()) || p.equals(plan.door().above())
                        ?"Откройте и проверьте дверь":"Проверьте установленный блок и его направление";
                site.add(p,reason+" · "+BuiltInRegistries.BLOCK.getKey(l.getBlockState(p).getBlock()),null);
            }
        }
        // The back of an eave or stair may touch a different building outside our title.
        // Query the actual dry stair shape before taking the item. Never ticket an adjacent chunk.
        if (done<steps.size() && site.report(cells).clear()) {
            var next=steps.get(done).parts().getFirst();
            if (next.state().getBlock() instanceof StairBlock) {
                for (var side:Direction.Plane.HORIZONTAL) {
                    var q=next.pos().relative(side);
                    if (l.getChunkSource().getChunkNow(q.getX()>>4,q.getZ()>>4)==null) {
                        site.add(next.pos(),"Не загружена соседняя клетка · "+q.toShortString(),null);
                        return site.report(cells);
                    }
                }
                var facing=next.state().getValue(StairBlock.FACING);
                var q=next.pos().relative(facing.getOpposite());
                if (next.state().updateShape(facing.getOpposite(),l.getBlockState(q),l,next.pos(),q)!=next.state())
                    site.add(next.pos(),"Поворот из-за соседних ступеней · "+q.toShortString(),null);
            } else if (next.pos().equals(plan.door()) && (l.hasNeighborSignal(plan.door())
                    || l.hasNeighborSignal(plan.door().above()))) {
                site.add(plan.door(),"Отключите сигнал у двери",null);
            }
        }
        return site.report(cells);
    }

    static boolean complete(ServerLevel l,HomePlan plan) {
        var steps=plan.steps();
        var expected=prefix(steps,steps.size());
        for (var cell:plan.layout()) {
            var p=cell.pos();
            if (l.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)==null
                    || !matches(l,plan,p,expected.get(p),true)) return false;
        }
        return true;
    }
}
