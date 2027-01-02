package frontier;

import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/** TFC 4.2.9 sanitizes a perishable food's creation_date in place, even during encoding.
 * Never set a date on an ItemStack. The original date belongs to the receipt. */
final class CourierFood {
    static final String SEAL = "FrontierFreightSeal";
    static final long NONE = -1, ROTTEN = -4;
    private static final String FOOD = "tfc:food", DATE = "creation_date";
    enum State { OTHER, FRESH, SPOILED, UNKNOWN }
    private CourierFood() {}

    static long date(Tag image) {
        if (!(image instanceof CompoundTag n)) return NONE;
        var food = n.getCompound("components").getCompound(FOOD);
        return food.contains(DATE, Tag.TAG_LONG) ? food.getLong(DATE) : NONE;
    }

    /** A rotten sentinel alone cannot establish that this particular shipment has expired. */
    static State inspect(ItemStack stack, long original) {
        var key = BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(ResourceLocation.parse(FOOD)).orElse(null);
        if (key == null || !stack.has(key)) {
            if (original >= 0 || key != null && stack.getComponentsPatch().get(key) != null
                    || BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().startsWith("tfc:food/"))
                return State.UNKNOWN;
            return State.OTHER;
        }
        try {
            var api = Class.forName("net.dries007.tfc.common.component.food.FoodCapability");
            var type = Class.forName("net.dries007.tfc.common.component.food.IFood");
            var food = api.getMethod("get", ItemStack.class).invoke(null, stack);
            if (food == null) return State.UNKNOWN;
            long actual = (long)type.getMethod("getCreationDate").invoke(food);
            if (!(boolean)type.getMethod("isRotten").invoke(food))
                return actual >= 0 && (original < 0 || actual == original) ? State.FRESH : State.UNKNOWN;
            if (actual != ROTTEN) return State.UNKNOWN;
            if (original >= 0) {
                var modifier = type.getMethod("getDecayDateModifier").invoke(food);
                if (!(boolean)api.getMethod("isRotten", long.class, float.class).invoke(null, original, modifier))
                    return State.UNKNOWN;
            }
            return State.SPOILED;
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return State.UNKNOWN;
        }
    }

    // Only the detached comparison key is normalized. Every other component must still match exactly.
    static boolean sameAfterDecay(Tag before, Tag after) {
        if (date(before) < 0 || date(after) != ROTTEN) return false;
        var expected = ((CompoundTag)before).copy();
        expected.getCompound("components").getCompound(FOOD).putLong(DATE, ROTTEN);
        return expected.equals(after);
    }

    static boolean validImage(Tag saved, ItemStack parsed, HolderLookup.Provider lookup) {
        var current = parsed.save(lookup);
        return saved.equals(current) || sameAfterDecay(saved, current) && inspect(parsed, date(saved)) == State.SPOILED;
    }

    static boolean sealed(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(SEAL);
    }

    private static CompoundTag marker(UUID order, long date) {
        var m = new CompoundTag();
        m.putUUID("Order", order);
        m.putLong("Created", date);
        return m;
    }

    static void seal(ItemStack stack, UUID order, long date) {
        if (date < 0 || sealed(stack)) throw new IllegalStateException("Неверная пломба партии");
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        data.put(SEAL, marker(order, date));
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
    }

    /** Remove our key only. Keep other tags, including an originally present empty component. */
    static boolean unseal(ItemStack stack, UUID order, long date, Tag manifest) {
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (!marker(order, date).equals(data.get(SEAL))) return false;
        data.remove(SEAL);
        boolean existed = ((CompoundTag)manifest).getCompound("components").contains("minecraft:custom_data");
        if (data.isEmpty() && !existed) stack.remove(DataComponents.CUSTOM_DATA);
        else stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        return true;
    }
}
