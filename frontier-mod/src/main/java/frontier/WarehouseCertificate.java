package frontier;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import static frontier.Territory.require;

/** The signed drawing survives acceptance. The certificate identifies two addresses, never inventory rights. */
record WarehouseCertificate(BlockPos corner,Direction front,String wood,UUID inspector,UUID vacancy) {
    WarehouseCertificate {
        corner=corner.immutable();
        require(wood.matches("[a-z][a-z0-9_]{0,47}") && front.getAxis()!=Direction.Axis.Y,
                "Повреждён акт приёмки склада");
    }
    List<BlockPos> bins() {
        return List.of(WarehousePlan.at(corner,front,1,0,3),WarehousePlan.at(corner,front,3,0,3));
    }
    void validate(Territory.Parcel p) {
        var cells=WarehousePlan.layout(corner,front);
        require(p.kind()==Territory.Kind.STORAGE && p.state()==Territory.State.ACTIVE && p.version()>=2
                && p.owner().equals(p.operator()) && p.cells().size()==cells.size()
                && cells.stream().allMatch(c->p.cells().contains(c.pos())),"Навес не совпадает с актом приёмки");
    }
    CompoundTag save() {
        var t=new CompoundTag();
        t.putString("Drawing",WarehouseCanopy.VERSION);
        t.putLong("Corner",corner.asLong());
        t.putString("Front",front.name());
        t.putString("Wood",wood);
        t.putUUID("Inspector",inspector);
        t.putUUID("Vacancy",vacancy);
        return t;
    }
    static WarehouseCertificate load(CompoundTag t,Territory.Parcel p) {
        require(WarehouseCanopy.VERSION.equals(t.getString("Drawing")),"Неизвестный акт приёмки");
        var result=new WarehouseCertificate(BlockPos.of(SettlementData.number(t,"Corner")),
                Direction.valueOf(t.getString("Front")),t.getString("Wood"),t.getUUID("Inspector"),t.getUUID("Vacancy"));
        result.validate(p);
        return result;
    }
}
