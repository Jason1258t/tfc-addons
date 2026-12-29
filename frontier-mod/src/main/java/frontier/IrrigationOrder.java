package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;

/** One standing instruction. A new care plan, port or dedication needs new consent. */
record IrrigationOrder(UUID owner, UUID care, UUID field, UUID inlet, FieldCrop crop, Direction side,
                       UUID dedication, UUID port, BlockPos valve) {
    static final String PORT_KEY="FrontierIrrigationPort";

    CompoundTag save() {
        var n=new CompoundTag();
        n.putUUID("Owner",owner);
        n.putUUID("Care",care);
        n.putUUID("Field",field);
        n.putUUID("Inlet",inlet);
        n.putString("Crop",crop.id);
        n.putString("Side",side.getName());
        n.putUUID("Dedication",dedication);
        n.putUUID("Port",port);
        n.putLong("Valve",valve.asLong());
        return n;
    }

    static IrrigationOrder read(CompoundTag n,BlockPos pos) {
        for (String key:new String[]{"Owner","Care","Field","Inlet","Dedication","Port"})
            if (!n.hasUUID(key) || n.getUUID(key).equals(LandBook.NONE)) return null;
        var side=Direction.byName(n.getString("Side"));
        if (side==null || !side.getAxis().isHorizontal()) return null;
        for (var crop:FieldCrop.values()) if (crop.id.equals(n.getString("Crop"))) {
            var order=new IrrigationOrder(n.getUUID("Owner"),n.getUUID("Care"),n.getUUID("Field"),
                    n.getUUID("Inlet"),crop,side,n.getUUID("Dedication"),n.getUUID("Port"),pos.immutable());
            return n.equals(order.save())?order:null;
        }
        return null;
    }

    boolean matches(UUID actor,UUID currentCare,UUID parcel,UUID water,Direction facing,UUID id,CompoundTag source) {
        return owner.equals(actor) && care.equals(currentCare) && field.equals(parcel) && inlet.equals(water)
                && side==facing && dedication.equals(id) && source.hasUUID(PORT_KEY) && port.equals(source.getUUID(PORT_KEY));
    }
}
