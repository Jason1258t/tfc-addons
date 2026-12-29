package frontier;

import frontier.SettlementService.Context;
import frontier.WarehousePlan.Preview;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BedBlock;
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
        var expected=prefix(plan.steps(),done);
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
