package frontier;

import frontier.SettlementService.Context;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import static frontier.Territory.require;

/** The tap ID, minimum corner and volume pin every section of these solid cuboids. */
record DairyDestination(UUID tap,BlockPos low,int capacity) {
    static final DairyDestination BARREL=new DairyDestination(LandBook.NONE,BlockPos.ZERO,DairyPens.BATCH);
    DairyDestination {
        if (LandBook.NONE.equals(tap)) require(low.equals(BlockPos.ZERO) && capacity==DairyPens.BATCH,"Неверная бочка");
        else require(vatCapacity(capacity),"Неверный размер накопителя");
    }
    static boolean vatCapacity(int n) {return n==10000 || n==60000 || n==180000 || n==225000;}
    void verify(BlockPos receiver) {
        if (LandBook.NONE.equals(tap)) return;
        int edge=capacity==10000?0:capacity==60000?1:2;
        long x=(long)receiver.getX()-low.getX(),z=(long)receiver.getZ()-low.getZ();
        require(receiver.getY()==low.getY() && (x==0 || x==edge) && (z==0 || z==edge),"Кран нужен в нижнем углу накопителя");
    }
    static DairyDestination at(Context c,BlockPos pos) {
        if (!c.level().hasChunkAt(pos)) return null;
        if (!(c.level().getBlockEntity(pos) instanceof MilkVat vat)) return DairyAccess.receiver(c,pos)?BARREL:null;
        if (!vat.owner().equals(c.actor().getUUID()) || LandBook.NONE.equals(vat.identity())) return null;
        var sections=vat.sections();
        if (!sections.contains(pos)) return null;
        var low=pos;
        for (var section:sections) {
            if (!DairyAccess.site(c,section) || c.roster().claimed(section.asLong()) || !DairyAccess.dedicated(c,section)) return null;
            low=BlockPos.min(low,section);
        }
        if (!DairyAccess.permissions(c.level(),c.actor(),null,null,sections.toArray(BlockPos[]::new))) return null;
        return new DairyDestination(vat.identity(),low,sections.size()*MilkVatLayout.UNIT);
    }
    static int limit(BlockEntity be) {return be instanceof MilkVat vat?vat.capacity():DairyPens.BATCH;}
    void write(CompoundTag t) {
        t.putInt("Capacity",capacity);
        if (!LandBook.NONE.equals(tap)) {
            t.putUUID("Tap",tap);
            t.putLong("Low",low.asLong());
        }
    }
    static DairyDestination load(CompoundTag t) {
        if (!t.contains("Tap") && !t.contains("Low") && !t.contains("Capacity")) return BARREL;
        require(t.contains("Capacity",CompoundTag.TAG_INT),"Пропущена вместимость");
        if (!t.contains("Tap") && !t.contains("Low") && t.getInt("Capacity")==DairyPens.BATCH) return BARREL;
        var id=t.getUUID("Tap");
        require(!LandBook.NONE.equals(id),"Нужен номер крана");
        return new DairyDestination(id,BlockPos.of(SettlementData.number(t,"Low")),t.getInt("Capacity"));
    }
}
