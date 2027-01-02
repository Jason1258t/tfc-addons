package net.dries007.tfc.common.component.food;

import net.minecraft.core.component.DataComponentType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

/** Standalone model, no real TFC clock. Never packaged in the mod or included in devtest. */
public final class FoodCapability {
    public static DataComponentType<CompoundTag> type;
    public static long expiredBefore;
    public static boolean disagree;
    public static CompoundTag sanitize(CompoundTag food) {
        long date=food.getLong("creation_date");
        if (date>=0 && date<expiredBefore) food.putLong("creation_date",-4L);
        return food;
    }
    public static IFood get(ItemStack item) {
        var food=item.get(type);
        return food==null?null:new IFood() {
            public long getCreationDate() {return sanitize(food).getLong("creation_date");}
            public float getDecayDateModifier() {return 1f;}
            public boolean isRotten() {return getCreationDate()==-4L;}
        };
    }
    public static boolean isRotten(long date,float modifier) {
        return !disagree && modifier==1f && date>=0 && date<expiredBefore;
    }
}
