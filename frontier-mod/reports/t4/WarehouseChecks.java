package frontier;

import frontier.Territory.Kind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;

/** Detached map and synthetic state samples. The second JVM uses only the first JVM's saved map. */
public final class WarehouseChecks {
    private static final UUID OWNER=new UUID(10,1),TOWN=new UUID(10,2),GUEST=new UUID(10,3);
    private static final BlockPos AT=new BlockPos(10,65,10);
    private static final Direction N=Direction.NORTH;
    private static int checks;
    private static void check(boolean yes) {
        checks++;
        if (!yes) throw new AssertionError("T4 assertion "+checks);
    }
    private static void deny(Runnable action) {
        try { action.run(); }
        catch (IllegalArgumentException | IllegalStateException expected) { checks++; return; }
        throw new AssertionError("unexpected approval");
    }
    private static Territory empty() {
        var t=new Territory(null);
        t.found(TOWN,BlockPos.ZERO,new BlockPos(30,0,30));
        return t;
    }
    private static List<CompoundTag> samples() {
        var states=new ArrayList<CompoundTag>();
        for (var c:WarehousePlan.layout(AT,N)) {
            var tag=new CompoundTag();
            tag.putString("Name",c.pos().getY()<AT.getY()?"minecraft:stone":"minecraft:air");
            states.add(tag);
        }
        return states;
    }
    private static void geometry() {
        for (var front:Direction.Plane.HORIZONTAL) {
            var cells=WarehousePlan.layout(AT,front);
            check(cells.size()==174 && cells.stream().map(WarehousePlan.Cell::pos).distinct().count()==174);
            check(cells.stream().filter(c->c.part().equals("угол фундамента")).count()==4);
            check(cells.stream().filter(c->c.part().equals("подслой")).count()==25);
            check(cells.stream().filter(c->c.part().equals("крыша")).count()==25);
            check(cells.stream().filter(c->c.part().contains("въезд")).count()==24);
            var entry=AT.relative(front.getClockWise(),2);
            check(cells.contains(new WarehousePlan.Cell(entry,"вход")));
            check(cells.contains(new WarehousePlan.Cell(entry.relative(front,2).above(2),"въезд")));
            check(cells.stream().noneMatch(c->c.pos().equals(AT.relative(front))));
        }
        deny(()->WarehousePlan.layout(AT,Direction.DOWN));
        deny(()->WarehousePlan.layout(AT,Direction.UP));
    }

    private static void conflicts() {
        var t=empty();
        var cells=WarehousePlan.layout(AT,N);
        var soil=AT.below();
        var water=AT.east(2).north(2).below();
        var road=AT.east(1).south(3);
        var roof=AT.east(4).south(4).above(3);
        t.field(TOWN,OWNER,OWNER,List.of(soil),water,true);
        t.register(TOWN,OWNER,Kind.ROAD,Territory.columns(List.of(road)),true);
        t.register(TOWN,GUEST,Kind.PRIVATE,List.of(roof),true);
        var before=t.save(new CompoundTag(),null);
        var site=new WarehouseSite(cells);
        site.map(t,new LandSurvey(),new SettlementRoster(),TOWN,cells,null);
        var rows=site.report(cells).conflicts();
        check(rows.size()==9);
        check(rows.stream().anyMatch(r->r.pos().equals(soil) && r.part().equals("угол фундамента") && OWNER.equals(r.owner())));
        check(rows.stream().anyMatch(r->r.pos().equals(soil.below()) && r.part().equals("подслой") && r.use().contains("поле")));
        check(rows.stream().anyMatch(r->r.pos().equals(water) && r.use().contains("водозабор")));
        check(rows.stream().anyMatch(r->r.pos().equals(road) && r.use().contains("дорога")));
        check(rows.stream().anyMatch(r->r.pos().equals(roof) && r.part().equals("крыша") && GUEST.equals(r.owner())));
        deny(()->t.reserveWarehouse(TOWN,OWNER,new WarehouseReservation(AT,N,samples())));
        check(t.save(new CompoundTag(),null).equals(before));

        var roster=new SettlementRoster();
        var other=roster.ensure(AT.east(4).asLong(),GUEST);
        var divided=new Territory(null);
        divided.found(TOWN,BlockPos.ZERO,AT.east(3).south(4));
        divided.found(other.id(),AT.east(4),AT.east(4).south(4));
        var border=new WarehouseSite(cells);
        border.map(divided,new LandSurvey(),roster,TOWN,cells,null);
        check(border.report(cells).conflicts().stream().filter(r->GUEST.equals(r.owner())).count()==30);
        deny(()->divided.reserveWarehouse(TOWN,OWNER,new WarehouseReservation(AT,N,samples())));
    }

    private static void save(Path file) throws Exception {
        geometry();
        conflicts();
        var t=empty();
        var id=t.reserveWarehouse(TOWN,OWNER,new WarehouseReservation(AT,N,samples()));
        var snapshot=t.save(new CompoundTag(),null);
        deny(()->t.reserveWarehouse(TOWN,OWNER,new WarehouseReservation(AT.east(),N,samples())));
        deny(()->t.reserve(TOWN,GUEST,Kind.BUILDING,List.of(AT.above(3))));
        deny(()->t.activate(id,OWNER));
        deny(()->t.cancelUnstarted(id,OWNER));
        deny(()->t.cancelWarehouse(TOWN,GUEST,id,samples()));
        check(t.at(AT.east(5))==null && snapshot.equals(t.save(new CompoundTag(),null)));
        var second=t.reserveWarehouse(TOWN,OWNER,new WarehouseReservation(AT.east(8),N,samples()));
        t.touched(AT.east(8).above(3));
        check(t.warehouse(TOWN,OWNER,second).started());
        NbtIo.writeCompressed(t.save(new CompoundTag(),null),file);
        System.out.println("FRONTIER T4 OFFLINE SAVE PASS assertions="+checks);
    }
    private static void load(Path file) throws Exception {
        var image=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
        var t=Territory.load(null,image.copy());
        check(!t.quarantined() && t.warehouses(TOWN,OWNER).size()==2);
        var id=t.at(AT).id();
        var started=t.at(AT.east(8)).id();
        check(t.parcel(id).cells().size()==174 && t.parcel(id).state()==Territory.State.RESERVED);
        deny(()->t.cancelWarehouse(TOWN,OWNER,started,samples()));
        t.cancelWarehouse(TOWN,OWNER,id,samples());
        check(t.at(AT)==null && t.at(AT.east(8)).id().equals(started));
        var replacement=t.reserveWarehouse(TOWN,OWNER,new WarehouseReservation(AT,N,samples()));
        deny(()->t.cancelWarehouse(TOWN,OWNER,id,samples()));
        check(t.at(AT).id().equals(replacement));
        var altered=samples();
        altered.getLast().putString("Name","minecraft:stone");
        deny(()->t.cancelWarehouse(TOWN,OWNER,replacement,altered));
        deny(()->t.cancelWarehouse(TOWN,OWNER,replacement,samples()));
        check(t.warehouse(TOWN,OWNER,replacement).started());

        for (String field:List.of("Front","Touched","States","Palette","Corner","Format")) {
            var bad=image.copy();
            bad.getList("Parcels",Tag.TAG_COMPOUND).getCompound(0).getCompound("Warehouse").remove(field);
            var loaded=Territory.load(null,bad.copy());
            check(loaded.quarantined() && loaded.save(new CompoundTag(),null).equals(bad));
        }
        Files.delete(file);
        System.out.println("FRONTIER T4 OFFLINE PASS assertions="+checks);
    }
    public static void main(String[] args) throws Exception {
        if (args[0].equals("warehouseSave")) save(Path.of(args[1]));
        else load(Path.of(args[1]));
    }
}
