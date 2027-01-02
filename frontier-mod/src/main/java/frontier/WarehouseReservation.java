package frontier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import static frontier.Territory.require;

/** The layout version fixes the order of samples. Keep one block-state palette per reservation. */
final class WarehouseReservation {
    private static final int FORMAT=1;
    final BlockPos corner;
    final Direction front;
    private final List<CompoundTag> palette;
    private final byte[] indices;
    private boolean touched;
    private String wood;

    String wood() { return wood; }
    void sign(String species) {
        require(wood==null && !touched && species!=null && species.matches("[a-z][a-z0-9_]{0,47}"),
                "Смета навеса недоступна");
        wood=species;
    }

    WarehouseReservation(BlockPos corner,Direction front,List<CompoundTag> before) {
        this.corner=corner.immutable();
        this.front=front;
        require(before.size()==WarehousePlan.SIZE,"Нет снимка всей площадки");
        palette=new ArrayList<>();
        indices=new byte[before.size()];
        for (int i=0;i<before.size();i++) {
            var state=before.get(i);
            require(!state.getString("Name").isBlank(),"Неизвестный блок основания");
            int slot=palette.indexOf(state);
            if (slot<0) {
                slot=palette.size();
                palette.add(state.copy());
            }
            indices[i]=(byte)slot;
        }
    }

    WarehousePlan.Booking view(UUID id) { return new WarehousePlan.Booking(id,corner,front,touched); }

    void validate(Territory.Parcel p) {
        var layout=WarehousePlan.layout(corner,front);
        require(p.state()==Territory.State.RESERVED && p.kind()==Territory.Kind.STORAGE
                && p.owner().equals(p.operator()) && p.version()==1 && p.delegate()==null
                && p.cells().size()==layout.size() && layout.stream().allMatch(c->p.cells().contains(c.pos())),
                "Бронь склада расходится с чертежом");
    }

    boolean started() { return touched; }
    void touch() { touched=true; }

    boolean matches(int index,CompoundTag state) {
        return palette.get(Byte.toUnsignedInt(indices[index])).equals(state);
    }

    boolean same(List<CompoundTag> now) {
        if (now.size()!=indices.length) return false;
        for (int i=0;i<indices.length;i++) if (!matches(i,now.get(i))) return false;
        return true;
    }

    CompoundTag save() {
        var tag=new CompoundTag();
        tag.putInt("Format",FORMAT);
        tag.putLong("Corner",corner.asLong());
        tag.putString("Front",front.name());
        tag.putBoolean("Touched",touched);
        if (wood!=null) {
            var agreement=new CompoundTag();
            agreement.putString("Drawing",WarehouseCanopy.VERSION);
            agreement.putString("Wood",wood);
            tag.put("Agreement",agreement);
        }
        var list=new ListTag();
        for (var entry:palette) list.add(entry.copy());
        tag.put("Palette",list);
        tag.putByteArray("States",indices.clone());
        return tag;
    }

    static WarehouseReservation load(CompoundTag tag,Territory.Parcel p) {
        require(tag.contains("Format",Tag.TAG_INT) && tag.getInt("Format")==FORMAT
                && tag.contains("Touched",Tag.TAG_BYTE),"Повреждён проект склада");
        var palette=SettlementData.rows(tag,"Palette",WarehousePlan.SIZE);
        var indices=tag.getByteArray("States");
        require(indices.length==WarehousePlan.SIZE,"Неполная площадка склада");
        var states=new ArrayList<CompoundTag>();
        for (byte index:indices) {
            int slot=Byte.toUnsignedInt(index);
            require(slot<palette.size(),"Неизвестное состояние основания");
            states.add(palette.getCompound(slot));
        }
        var result=new WarehouseReservation(BlockPos.of(SettlementData.number(tag,"Corner")),
                Direction.valueOf(tag.getString("Front")),states);
        result.validate(p);
        if (tag.contains("Agreement")) {
            var agreement=tag.getCompound("Agreement");
            require(agreement.size()==2 && WarehouseCanopy.VERSION.equals(agreement.getString("Drawing")),
                    "Неизвестный чертёж склада");
            result.sign(agreement.getString("Wood"));
        }
        if (tag.getBoolean("Touched")) result.touch();
        return result;
    }
}
