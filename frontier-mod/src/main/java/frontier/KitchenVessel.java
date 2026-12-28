package frontier;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.BiPredicate;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/** TFC 4.2.9 small food vessels. The kitchen owns access checks and commits the complete basket. */
final class KitchenVessel {
    private static final TagKey<Item> FIRED=TagKey.create(Registries.ITEM,ResourceLocation.parse("tfc:fired_vessels"));
    private static final String TFC="net.dries007.tfc.common.";
    private KitchenVessel() {}

    /** Only for a detached image of an authorized local kitchen. A preview must discard this image. */
    static ItemStack take(FarmInventory image,int size,String id,BiPredicate<ItemStack,String> valid) {
        if (!"tfc:food/carrot".equals(id) && !"tfc:food/cabbage".equals(id)) return ItemStack.EMPTY;
        for (int i=0;i<size;i++) {
            var stack=image.get(i);
            if (stack.getCount()!=1 || !stack.is(FIRED)
                    || !stack.getItem().getClass().getName().equals(TFC+"items.VesselItem")) continue;
            try {
                var result=extract(stack,id,valid);
                if (!result.isEmpty()) return result;
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                throw new IllegalStateException("Не удалось проверить малый сосуд TFC",unavailable);
            }
        }
        return ItemStack.EMPTY;
    }

    private static ItemStack extract(ItemStack source,String id,BiPredicate<ItemStack,String> valid)
            throws ReflectiveOperationException {
        var api=Access.INSTANCE;
        if (!api.plain(source,api.vessel)) return ItemStack.EMPTY;
        var trial=source.copy();
        if (!(api.get.invoke(null,trial) instanceof IItemHandler inv) || inv.getSlots()!=4
                || !(boolean)api.inventory.invoke(inv)) return ItemStack.EMPTY;
        int selected=-1;
        for (int slot=0;slot<4;slot++) {
            var food=inv.getStackInSlot(slot);
            if (food.isEmpty()) continue;
            // A changed vessel will be encoded in full. Do not normalize other stale or marked contents.
            if (!api.plain(food,api.food) || !api.freshPreserved(food) || !inv.isItemValid(slot,food)
                    || food.getCount()>Math.min(food.getMaxStackSize(),inv.getSlotLimit(slot))) return ItemStack.EMPTY;
            if (selected<0 && KitchenTfc.is(food,id)) selected=slot;
        }
        if (selected<0) return ItemStack.EMPTY;
        var before=inv.getStackInSlot(selected);
        int count=before.getCount();
        // TFC copies the requested portion, removes PRESERVED and converts age at the actual extraction tick.
        var one=inv.extractItem(selected,1,false);
        var left=inv.getStackInSlot(selected);
        // ItemStack.isSameItemSameComponents tolerates different dates inside TFC's stacking window.
        if (one.getCount()!=1 || !KitchenTfc.is(one,id) || api.preserved(one)
                || left.getCount()!=count-1 || (!left.isEmpty() && (!left.is(before.getItem())
                || !before.getComponents().equals(left.getComponents()))))
            throw new IllegalStateException("Состав сосуда TFC изменился при выдаче");
        if (!KitchenTfc.fresh(one) || !valid.test(one,id)) return ItemStack.EMPTY;
        // Include prototype defaults: taking the last item can drop the entire vessel patch.
        source.applyComponents(trial.getComponents());
        return one;
    }

    /** Read raw values only to avoid TFC's in-place sanitize() on shared nested components, even on refusal. */
    private static final class Access {
        static final Access INSTANCE=load();
        final DataComponentType<?> vessel=component("vessel"),food=component("food"),heat=component("heat");
        final Method get,inventory,hasTrait,modifier,rotten;
        final Field created,temperature,heatTick;
        final Object trait;

        private Access() throws ReflectiveOperationException {
            var type=Class.forName(TFC+"component.mold.Vessel");
            var foods=Class.forName(TFC+"component.food.FoodCapability");
            var heats=Class.forName(TFC+"component.heat.HeatComponent");
            get=type.getMethod("get",ItemStack.class);
            inventory=type.getMethod("isInventory");
            trait=Class.forName(TFC+"component.food.FoodTraits").getField("PRESERVED").get(null);
            hasTrait=foods.getMethod("hasTrait",ItemStack.class,Holder.class);
            modifier=Class.forName(TFC+"component.food.IFood").getMethod("getDecayDateModifier");
            rotten=foods.getMethod("isRotten",long.class,float.class);
            created=readable(Class.forName(TFC+"component.food.FoodComponent"),"creationDate");
            temperature=readable(heats,"lastTemperature");
            heatTick=readable(heats,"lastTick");
        }

        static Access load() {
            try { return new Access(); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException("Недоступен сосуд TFC",e); }
        }

        static Field readable(Class<?> type,String name) throws ReflectiveOperationException {
            var field=type.getDeclaredField(name);
            if (!field.trySetAccessible()) throw new IllegalAccessException(name);
            return field;
        }

        static DataComponentType<?> component(String name) {
            return BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(ResourceLocation.parse("tfc:"+name)).orElseThrow();
        }

        boolean plain(ItemStack stack,DataComponentType<?> type) throws IllegalAccessException {
            if (!stack.has(type)) return false;
            for (var entry:stack.getComponentsPatch().entrySet()) {
                if (entry.getValue().isEmpty() || entry.getKey()!=type && entry.getKey()!=heat) return false;
            }
            var h=stack.get(heat);
            return h==null ? type==food : temperature.getFloat(h)==0 && heatTick.getLong(h)==0;
        }

        boolean preserved(ItemStack stack) throws ReflectiveOperationException {
            return (boolean)hasTrait.invoke(null,stack,trait);
        }

        boolean freshPreserved(ItemStack stack) throws ReflectiveOperationException {
            Object value=stack.get(food);
            long date=created.getLong(value);
            return date>=0 && preserved(stack) && !(boolean)rotten.invoke(null,date,modifier.invoke(value));
        }
    }
}
