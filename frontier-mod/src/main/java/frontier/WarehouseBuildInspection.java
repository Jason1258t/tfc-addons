package frontier;

import frontier.SettlementService.Context;
import frontier.materials.BlockPalette;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

import static frontier.Territory.require;

/** Signed canopy only. The original 174 positions stay in snapshot order even when access is partial. */
public final class WarehouseBuildInspection {
    private WarehouseBuildInspection() {}

    public record Report(int installed,int logs,int planks,int chests,int samples,List<WarehousePlan.Conflict> conflicts) {
        public Report { conflicts=List.copyOf(conflicts); }
        public int missing() { return logs+planks+chests; }
        public boolean clear() { return conflicts.isEmpty() && samples==WarehousePlan.SIZE; }
        public boolean ready() { return clear() && installed==39 && missing()==0; }
    }

    private record Target(BlockState state,String slot) {}

    public static Report inspect(ServerPlayer actor,BlockPos core,UUID booking,String wood) {
        var c=WarehousePlan.access(actor,core);
        var plan=Territory.get(c.level()).warehouse(c.town().id(),actor.getUUID(),booking);
        return inspect(c,booking,plan,wood);
    }

    private static Map<BlockPos,Target> targets(ServerPlayer actor,WarehouseReservation plan,String wood) {
        require(wood!=null && wood.equals(plan.wood()),"Нужна подписанная смета на эту породу");
        var matrix=BlockPalette.load(actor.serverLevel());
        var result=new HashMap<BlockPos,Target>();
        var draft=WarehouseCanopy.plan(matrix,plan.corner,plan.front,wood,Map.of(),Map.of());
        for (var step:draft.layout()) {
            var p=BlockPalette.at(plan.corner,step.cell().pos());
            var target=BlockPalette.state(step.state());
            require(BlockPalette.compatible(BlockPalette.state(step.cell().source()),target)
                    && result.put(p,new Target(target,step.cell().slot()))==null,"Проверьте палитру и чертёж навеса");
        }
        require(result.size()==39,"Неполный чертёж навеса");
        return result;
    }

    private static boolean unassigned(ServerPlayer actor,BlockPos p,BlockState state) {
        var l=actor.serverLevel();
        // Never open a loot table or serialize a player's goods to test for a lock.
        return state.getBlock() instanceof ChestBlock block && state.getValue(ChestBlock.TYPE)==ChestType.SINGLE
                && l.getBlockEntity(p) instanceof ChestBlockEntity chest && !chest.isRemoved()
                && chest.getLootTable()==null && chest.getPersistentData().isEmpty() && chest.isEmpty()
                && YardLand.unassigned(l,chest,false) && chest.canOpen(actor)
                && ChestBlock.getContainer(block,state,l,p,false)==chest;
    }

    static void placement(ServerPlayer actor,Territory.Parcel parcel,WarehouseReservation plan,BlockPos p) {
        var level=actor.serverLevel();
        require(parcel.owner().equals(actor.getUUID()) && actor.isAlive() && !actor.isSpectator() && actor.mayBuild()
                && !(actor instanceof net.neoforged.neoforge.common.util.FakePlayer)
                && level.mayInteract(actor,p) && CourierAccess.permitted(level,actor,new BlockPos[]{p}),
                "Строить по смете может собственник");
        TerritoryGuard.check(level,List.of(p),parcel,null);
        var target=targets(actor,plan,plan.wood()).get(p);
        require(target!=null && target.state()==level.getBlockState(p),"Сверьте место, направление и материал с чертежом");
        if ("bins".equals(target.slot()))
            require(unassigned(actor,p,target.state()),"Нужен пустой одиночный сундук без меток и замка");
    }

    private static void route(WarehouseSite site,WarehouseReservation plan,Set<BlockPos> clear) {
        // The two chests face the entrance. Leave a two-high, dry aisle from the outer lane
        // through the opening, ending directly in front of each chest, even in a partial build.
        for (int d=-2;d<=2;d++) for (int x=d==2?1:2;x<=(d==2?3:2);x++) {
            var p=WarehousePlan.at(plan.corner,plan.front,x,0,d);
            if (!clear.contains(p.below()) || !clear.contains(p) || !clear.contains(p.above()))
                site.add(p,"Нужен сухой проход от въезда к обоим сундукам",null);
        }
    }

    static Report inspect(Context c,UUID id,WarehouseReservation plan,String wood) {
        var land=Territory.get(c.level());
        var cells=WarehousePlan.layout(plan.corner,plan.front);
        var targets=targets(c.actor(),plan,wood);
        var site=WarehouseSite.claims(c,cells,id);
        var accessible=Set.copyOf(site.accessible(c,cells));
        var clear=new HashSet<BlockPos>();
        int logs=12,planks=25,chests=2;
        for (int i=0;i<cells.size();i++) {
            var p=cells.get(i).pos();
            var title=land.at(p);
            if (title==null || !id.equals(title.id())) {
                site.add(p,"Изменились границы брони",null);
                continue;
            }
            if (!accessible.contains(p)) continue;
            var state=c.level().getBlockState(p);
            var target=targets.get(p);
            if (target!=null && target.state()==state) {
                switch (target.slot()) {
                    case "posts" -> logs--;
                    case "cover" -> planks--;
                    case "bins" -> {
                        if (accessible.contains(p.above()) && unassigned(c.actor(),p,state)) chests--;
                        else site.add(p,"Нужен пустой доступный одиночный сундук без меток и замка",null);
                    }
                    default -> throw new IllegalStateException("Неизвестный узел навеса");
                }
            } else if (!plan.matches(i,NbtUtils.writeBlockState(state))) {
                site.add(p,target==null?"Нужно исходное состояние площадки":"Блок или его направление не совпадают с чертежом",null);
            } else if (p.getY()<plan.corner.getY()?FieldGround.solid(c.level(),p):state.isAir() && state.getFluidState().isEmpty()) {
                clear.add(p);
            } else site.add(p,"Нужна сухая сплошная опора или свободное место",null);
        }
        route(site,plan,clear);
        return new Report(39-logs-planks-chests,logs,planks,chests,accessible.size(),site.report(cells).conflicts());
    }
}
