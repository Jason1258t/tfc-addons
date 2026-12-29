package frontier;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;

import static frontier.Territory.require;

/** The signed list names every authorized bin and stack. It never contains transferable cargo. */
record HomeSupply(List<Trip> trips) {
    private static final String INVALID="Проверьте ведомость доставки для дома";
    record Trip(UUID keeper,UUID job,BlockPos from,UUID seal,int slot,String item,int count,int stock) {
        Trip {
            from=from.immutable();
            require(!keeper.equals(LandBook.NONE) && !job.equals(LandBook.NONE) && !seal.equals(LandBook.NONE)
                    && slot>=0 && slot<18 && count>0 && count<=stock && stock<=64
                    && item.length()<=128 && ResourceLocation.parse(item).toString().equals(item),INVALID);
        }
        CompoundTag save() {
            var n=new CompoundTag();
            n.putUUID("Keeper",keeper);
            n.putUUID("Job",job);
            n.putUUID("Seal",seal);
            n.putLong("From",from.asLong());
            n.putInt("Slot",slot);
            n.putString("Item",item);
            n.putInt("Count",count);
            n.putInt("Stock",stock);
            return n;
        }
        static Trip read(CompoundTag t) {
            return new Trip(t.getUUID("Keeper"),t.getUUID("Job"),BlockPos.of(t.getLong("From")),t.getUUID("Seal"),
                    t.getInt("Slot"),t.getString("Item"),t.getInt("Count"),t.getInt("Stock"));
        }
    }

    HomeSupply {
        trips=List.copyOf(trips);
        var used=new HashSet<String>();
        require(trips.size()<=128 && trips.stream().allMatch(t->used.add(t.from.asLong()+"/"+t.slot)),INVALID);
    }
    UUID order(UUID build,int index) {
        require(index>=0 && index<trips.size() && !LandBook.NONE.equals(build),INVALID);
        return UUID.nameUUIDFromBytes(("frontier/home/"+build+"/"+index).getBytes(StandardCharsets.UTF_8));
    }
    CompoundTag save() {
        var list=new ListTag();
        for (var t:trips) list.add(t.save());
        var root=new CompoundTag();
        root.put("Trips",list);
        return root;
    }
    static HomeSupply read(CompoundTag tag) {
        var plan=new ArrayList<Trip>();
        for (var row:SettlementData.rows(tag,"Trips",128)) plan.add(Trip.read((CompoundTag)row));
        var s=new HomeSupply(plan);
        require(s.save().equals(tag),INVALID);
        return s;
    }
}
