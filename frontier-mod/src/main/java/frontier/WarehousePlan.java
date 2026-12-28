package frontier;

import frontier.SettlementService.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import static frontier.Territory.require;

/** Small warehouse v1. The corner is at foot level on the left when looking out of the doorway. */
public final class WarehousePlan {
    static final int SIZE=5*5*6+3*2*4;
    private WarehousePlan() {}

    public record Cell(BlockPos pos,String part) {}
    public record Conflict(BlockPos pos,String part,String use,UUID owner) {
        public String describe() {
            return pos.toShortString()+" · "+part+" · "+use+" · "
                    +(owner==null?"владелец не установлен":"владелец "+owner);
        }
    }
    public record Booking(UUID id,BlockPos corner,Direction front,boolean touched) {}
    public record Preview(List<Cell> cells,List<Conflict> conflicts) {
        public Preview { cells=List.copyOf(cells); conflicts=List.copyOf(conflicts); }
        public boolean clear() { return conflicts.isEmpty(); }
        public String summary() {
            return clear()?"Склад 5×5 и въезд 3×2 · свободно "+cells.size()+" клеток"
                    :"Конфликтов "+conflicts.size()+" · "+conflicts.getFirst().describe();
        }
    }

    private static String part(int x,int y,int depth) {
        if (depth<0) return y<0?"опора въезда":"въезд";
        if (y==-2) return "подслой";
        if (y==-1) return (x==0 || x==4) && (depth==0 || depth==4)?"угол фундамента":"фундамент";
        if (y==3) return "крыша";
        if (x==2 && depth==0 && y<2) return "вход";
        if (x==0 || x==4 || depth==0 || depth==4) return "стена";
        return "помещение";
    }

    /** v1 local axes. Width increases to the right looking out, depth increases into the warehouse. */
    public static BlockPos at(BlockPos corner,Direction front,int x,int y,int depth) {
        require(corner!=null && front!=null && front.getAxis()!=Direction.Axis.Y,"Нужен горизонтальный фасад");
        var p=corner.relative(front.getClockWise(),x).relative(front,-depth).above(y).immutable();
        require(BlockPos.of(p.asLong()).equals(p),"Проект за пределами координат мира");
        return p;
    }

    /** Do not reorder v1 samples. Saved reservations compare these cells one for one. */
    public static List<Cell> layout(BlockPos corner,Direction front) {
        require(corner!=null && front!=null && front.getAxis()!=Direction.Axis.Y,"Нужен горизонтальный фасад");
        var cells=new ArrayList<Cell>(SIZE);
        for (int d=-2;d<=4;d++) for (int x=0;x<=4;x++) {
            if (d<0 && (x==0 || x==4)) continue;
            for (int y=d<0?-1:-2;y<=(d<0?2:3);y++)
                cells.add(new Cell(at(corner,front,x,y,d),part(x,y,d)));
        }
        return List.copyOf(cells);
    }

    private static Context access(ServerPlayer actor,BlockPos core) {
        var l=actor.serverLevel();
        var roster=SettlementRoster.get(l);
        roster.mutable();
        // SettlementService.context can create a town. A preview must never do so.
        var town=roster.town(core.asLong());
        require(town!=null && town.owner().equals(actor.getUUID()) && actor.isAlive() && actor.mayBuild()
                && !actor.isSpectator() && l.hasChunkAt(core) && l.mayInteract(actor,core)
                && CourierAccess.permitted(l,actor,new BlockPos[]{core}),"Нужен собственник у книги поселения");
        return SettlementService.context(actor,core,true);
    }

    public static Preview preview(ServerPlayer actor,BlockPos core,BlockPos corner,Direction front) {
        return WarehouseSite.inspect(access(actor,core),corner,front,null,null);
    }

    /** Always re-read the complete site, including after a successful client preview. */
    public static UUID reserve(ServerPlayer actor,BlockPos core,BlockPos corner,Direction front) {
        var c=access(actor,core);
        var before=new ArrayList<CompoundTag>(SIZE);
        var result=WarehouseSite.inspect(c,corner,front,null,before);
        require(result.clear(),result.summary());
        var plan=new WarehouseReservation(corner,front,before);
        return Territory.get(c.level()).reserveWarehouse(c.town().id(),actor.getUUID(),plan);
    }

    public static List<Booking> bookings(ServerPlayer actor,BlockPos core) {
        var c=access(actor,core);
        return Territory.get(c.level()).warehouses(c.town().id(),actor.getUUID());
    }

    public static void cancel(ServerPlayer actor,BlockPos core,UUID id) {
        var c=access(actor,core);
        var land=Territory.get(c.level());
        var town=c.town().id();
        var plan=land.warehouse(town,actor.getUUID(),id);
        require(!plan.started(),"Работы уже начаты. Сохранена бронь всей площадки");
        var now=new ArrayList<CompoundTag>(SIZE);
        var result=WarehouseSite.inspect(c,plan.corner,plan.front,id,now);
        if (now.size()==SIZE && !plan.same(now)) land.touched(plan.corner);
        require(result.clear(),result.summary());
        land.cancelWarehouse(town,actor.getUUID(),id,now);
    }
}
