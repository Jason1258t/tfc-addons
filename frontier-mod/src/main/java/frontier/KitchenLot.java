package frontier;

import frontier.CourierOrder.Port;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.Territory.require;

/** The image includes any equal goods already in the slot. It can only be used for comparison. */
record KitchenLot(int slot,int count,long date,CompoundTag image) {
    static final String KEY="PantryLot";
    static CompoundTag proof(Port receiver,int slot,int count,long date,CompoundTag image) {
        var proof=new CompoundTag();
        proof.putInt("Slot",slot);
        proof.put("After",image.copy());
        if (receiver.data().hasUUID(WarehouseSupply.KEY))
            proof.putUUID("Bin",receiver.data().getUUID(WarehouseSupply.KEY));
        return valid(proof,count,date)?proof:null;
    }

    static boolean valid(CompoundTag proof,int count,long date) {
        var after=proof.getCompound("After");
        var id=after.getString("id");
        int total=after.contains("count")?after.getInt("count"):1;
        return date>=0 && proof.contains("Slot",Tag.TAG_INT) && proof.getInt("Slot")>=0
                && proof.getInt("Slot")<27 && count>0 && total>=count && total<=99
                && (id.equals("tfc:food/carrot") || id.equals("tfc:food/cabbage"))
                && CourierFood.date(after)==date && after.sizeInBytes()<=4096
                && (!proof.contains("Bin") || proof.hasUUID("Bin"))
                && proof.size()==(proof.hasUUID("Bin")?3:2);
    }

    static KitchenLot check(Port receiver,CompoundTag proof,int count,long date) {
        var data=receiver.data();
        require(valid(proof,count,date) && proof.equals(data.getCompound(CourierOrder.KEY).get(KEY))
                && proof.hasUUID("Bin")==data.hasUUID(WarehouseSupply.KEY)
                && (!proof.hasUUID("Bin") || proof.getUUID("Bin").equals(data.getUUID(WarehouseSupply.KEY))),
                "Сверьте накладную и сундук кладовой");
        return new KitchenLot(proof.getInt("Slot"),count,date,proof.getCompound("After").copy());
    }

    // Only whole receipts into an empty slot. Never merge with a second harvest or use the till as change.
    int destination(ChestBlockEntity source,ChestBlockEntity store,HolderLookup.Provider lookup) {
        require(source!=store && slot<source.getContainerSize(),"Сверьте адреса и ячейку");
        var actual=source.getItem(slot);
        require(!actual.isEmpty() && actual.getCount()>=count && actual.getCount()<=actual.getMaxStackSize(),
                "В кладовой не хватает поставленного товара");
        var sample=KitchenReadiness.detached((net.minecraft.server.level.ServerLevel)source.getLevel(),actual);
        require(!CourierFood.sealed(sample) && CourierFood.inspect(sample,date)==CourierFood.State.FRESH
                && image.equals(sample.save(lookup)),"Проверьте свежесть, количество и состав поставки");
        var portion=sample.copyWithCount(count);
        for (int i=0;i<store.getContainerSize();i++)
            if (store.getItem(i).isEmpty() && store.canPlaceItem(i,portion) && store.getMaxStackSize(portion)>=count) return i;
        throw new IllegalArgumentException("Освободите отдельную ячейку в кухонном сундуке");
    }

    void transfer(ChestBlockEntity source,ChestBlockEntity store,int dest,HolderLookup.Provider lookup) {
        require(source!=store && slot>=0 && slot<source.getContainerSize() && dest>=0 && dest<store.getContainerSize(),
                "Сверьте адреса и ячейки");
        var before=source.getItem(slot);
        require(!before.isEmpty() && count>0 && before.getCount()>=count && image.equals(before.save(lookup))
                && store.getItem(dest).isEmpty() && store.canPlaceItem(dest,before.copyWithCount(count))
                && store.getMaxStackSize(before)>=count,
                "Содержимое изменилось при приёмке");
        int left=before.getCount()-count;
        var portion=before.copyWithCount(count).save(lookup);
        var remainder=before.copyWithCount(left).saveOptional(lookup);
        var moved=source.removeItem(slot,count);
        source.setChanged();
        require(portion.equals(moved.saveOptional(lookup)) && remainder.equals(source.getItem(slot).saveOptional(lookup))
                && store.getItem(dest).isEmpty(),"Сверьте выдачу кладовой");
        store.setItem(dest,moved);
        store.setChanged();
        require(portion.equals(store.getItem(dest).saveOptional(lookup)),"Сверьте поступление на кухню");
    }
}
