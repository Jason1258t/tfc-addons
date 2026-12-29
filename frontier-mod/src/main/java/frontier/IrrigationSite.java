package frontier;

import frontier.SettlementService.Context;
import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static frontier.Territory.require;

/** One authorized run, indexed from the valve (bit zero) back towards the tank.
 * The builder only fills prepared, empty sockets. He never excavates or replaces a block. */
record IrrigationSite(int code,BlockPos anchor,BlockPos tank,UUID grant,int missing) {
    IrrigationSite {
        anchor=anchor.immutable();
        tank=tank.immutable();
        var plan=FieldLayout.place(code,anchor);
        int distance=tank.distManhattan(anchor);
        require(!plan.dry() && distance>plan.pipes().size() && distance<=IrrigationOrder.MAX_PIPES+1
                && tank.equals(anchor.relative(plan.facing().getOpposite(),distance))
                && missing>=0 && (missing>>>distance)==0 && grant!=null && !LandBook.NONE.equals(grant),
                "Проверьте схему и направление трубы");
    }
    private Direction facing() {return FieldLayout.place(code,anchor).facing();}
    BlockPos pos(int i) {
        require(i>=0 && i<anchor.distManhattan(tank),"За пределами линии полива");
        return anchor.relative(facing().getOpposite(),i);
    }
    BlockState state(int i) {
        return i==0?Frontier.IRRIGATION_VALVE.get().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,facing())
                :Frontier.IRRIGATION_PIPE.get().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_AXIS,facing().getAxis());
    }
    int next() {return 31-Integer.numberOfLeadingZeros(missing);}
    int pipes() {return Integer.bitCount(missing>>>1);}
    int valves() {return missing&1;}

    private static void access(Context c,BlockPos p) {
        var l=c.level();
        require(p.closerThan(c.core().getBlockPos(),64) && l.isInWorldBounds(p.below()) && l.isInWorldBounds(p.above(3))
                && l.getWorldBorder().isWithinBounds(p) && l.hasChunkAt(p) && Territory.get(l).inside(c.town().id(),p)
                && l.mayInteract(c.actor(),p),"Проверьте границы и загрузку у "+p.toShortString());
    }

    static IrrigationSite inspect(Context c,int code,BlockPos anchor) {
        var l=c.level();
        var plan=FieldLayout.place(code,anchor);
        require(!plan.dry() && c.town().owner().equals(c.actor().getUUID()) && c.actor().mayBuild()
                && !c.actor().isSpectator() && c.actor().isAlive(),"Монтаж заказывает владелец поселения");
        var line=new ArrayList<BlockPos>();
        var footprint=new ArrayList<BlockPos>();
        for (var p:BlockPos.betweenClosedStream(plan.first(),plan.last()).map(BlockPos::immutable).toList()) {
            access(c,p);
            footprint.add(p);
        }
        var side=plan.facing().getOpposite();
        int mask=0;
        BlockPos tank=null;
        UUID grant=null;
        for (int i=0;i<=IrrigationOrder.MAX_PIPES+1;i++) {
            var p=anchor.relative(side,i);
            access(c,p);
            var part=i==0?FieldLayout.Part.VALVE:FieldLayout.Part.PIPE;
            if (plan.ready(l,part,p)) {
                if (i==0) require(l.getBlockEntity(p) instanceof IrrigationValve valve && !valve.isRemoved(),
                        "Проверьте вентиль");
            } else if (l.isEmptyBlock(p)) {
                require(i<=IrrigationOrder.MAX_PIPES && FieldGround.solid(l,p.below())
                        && l.isEmptyBlock(p.above()) && l.isEmptyBlock(p.above(2)),
                        "Нужны опора под трубой и свободный доступ у "+p.toShortString());
                mask|=1<<i;
            } else {
                require(i>plan.pipes().size(),"Освободите место под линию или разверните деталь у "+p.toShortString());
                var water=StorageNetworks.irrigation(c,p);
                require(water.id()!=null,water.reason()+" · "+p.toShortString());
                tank=p;
                grant=water.id();
                break;
            }
            line.add(p);
        }
        require(tank!=null,"Поставьте выделенный бак за линией до 16 труб");
        footprint.addAll(line);
        var land=Territory.get(l);
        var survey=LandSurvey.get(l);
        var protectedArea=Territory.columns(footprint);
        require(CourierAccess.permitted(l,c.actor(),protectedArea.toArray(BlockPos[]::new)),"Нет доступа к площадке");
        for (var p:protectedArea) require(land.at(p)==null && survey.at(p)==null && l.mayInteract(c.actor(),p),
                "Участок занят или защищён · "+p.toShortString());
        for (var p:footprint) require(!SowingJob.reserved(l,p),"Здесь работает сеялка");
        for (var old:LandReview.pending(c.actor(),c.core().getBlockPos()))
            require(java.util.Collections.disjoint(old.beds(),footprint) && !footprint.contains(old.outlet()),
                    "Сначала сверьте старое поручение фермера");
        for (var p:plan.beds()) {
            var soil=l.getBlockState(p);
            require((FieldGround.dirt(soil) || FieldGround.kind(soil,"grass") || FieldGround.kind(soil,"farmland"))
                    && l.isEmptyBlock(p.above()) && l.isEmptyBlock(p.above(2)) && FieldGround.solid(l,p.below()),
                    "Нужна свободная земля TFC · "+p.toShortString());
        }
        for (var p:plan.paths()) require(plan.ready(l,FieldLayout.Part.PATH,p),"Проверьте проход · "+p.toShortString());
        return new IrrigationSite(code,anchor,tank,grant,mask);
    }
}
