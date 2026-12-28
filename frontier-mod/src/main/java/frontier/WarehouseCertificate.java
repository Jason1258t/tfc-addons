package frontier;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import static frontier.Territory.require;

/** The signed drawing identifies two addresses. The owner opts in separately for each. */
record WarehouseCertificate(BlockPos corner,Direction front,String wood,UUID inspector,UUID vacancy,
                            Bin first,Bin second) {
    record Bin(UUID seal,boolean enabled) {
        Bin { require(seal!=null,"Нет номера сундука склада"); }
        CompoundTag save() {
            var t=new CompoundTag();
            t.putUUID("Seal",seal);
            t.putBoolean("Enabled",enabled);
            return t;
        }
        static Bin read(CompoundTag t,String key) {
            if (!t.contains(key)) return null;
            var data=t.getCompound(key);
            var b=new Bin(data.getUUID("Seal"),data.getBoolean("Enabled"));
            require(data.equals(b.save()),"Повреждена запись подключения сундука");
            return b;
        }
    }
    WarehouseCertificate(BlockPos corner,Direction front,String wood,UUID inspector,UUID vacancy) {
        this(corner,front,wood,inspector,vacancy,null,null);
    }
    WarehouseCertificate {
        corner=corner.immutable();
        require(first==null || second==null || !first.seal().equals(second.seal()),"Два сундука с одной меткой");
        require(wood.matches("[a-z][a-z0-9_]{0,47}") && front.getAxis()!=Direction.Axis.Y,
                "Повреждён акт приёмки склада");
    }
    List<BlockPos> bins() {
        return List.of(WarehousePlan.at(corner,front,1,0,3),WarehousePlan.at(corner,front,3,0,3));
    }
    Bin bin(int index) {
        require(index==0 || index==1,"Нужен один из двух сундуков навеса");
        return index==0 ? first : second;
    }
    WarehouseCertificate update(int index,UUID seal,boolean enable) {
        var old=bin(index);
        require(enable!=(old!=null && old.enabled()) && (enable || old.seal().equals(seal)),
                "Подключение уже изменилось");
        var next=new Bin(seal,enable);
        return new WarehouseCertificate(corner,front,wood,inspector,vacancy,
                index==0?next:first,index==1?next:second);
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
        if (first!=null) t.put("First",first.save());
        if (second!=null) t.put("Second",second.save());
        return t;
    }
    static WarehouseCertificate load(CompoundTag t,Territory.Parcel p) {
        require(WarehouseCanopy.VERSION.equals(t.getString("Drawing")),"Неизвестный акт приёмки");
        var result=new WarehouseCertificate(BlockPos.of(SettlementData.number(t,"Corner")),
                Direction.valueOf(t.getString("Front")),t.getString("Wood"),t.getUUID("Inspector"),t.getUUID("Vacancy"),
                Bin.read(t,"First"),Bin.read(t,"Second"));
        result.validate(p);
        return result;
    }
}
