package frontier;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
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

    private record Choice(int chestSlot,int innerSlot,long expires) {
        boolean packed() { return innerSlot>=0; }
    }

    /** A local basket compares current storage deadlines, before extraction changes the age of a portion. */
    static ItemStack ingredient(FarmInventory image,int size,String id,BiPredicate<ItemStack,String> valid) {
        return choose(image,size,id,valid,true);
    }

    /** Vessel-only callers such as Restaurant.needs have already accounted for loose food. */
    static ItemStack take(FarmInventory image,int size,String id,BiPredicate<ItemStack,String> valid) {
        return choose(image,size,id,valid,false);
    }

    /** Only for a detached image of an authorized local kitchen. A preview must discard this image. */
    private static ItemStack choose(FarmInventory image,int size,String id,BiPredicate<ItemStack,String> valid,
                                    boolean includeLoose) {
        if (!"tfc:food/carrot".equals(id) && !"tfc:food/cabbage".equals(id)) return ItemStack.EMPTY;
        try {
            var choices=new ArrayList<Choice>();
            for (int i=0;i<size;i++) {
                var stack=image.get(i);
                if (includeLoose && KitchenTfc.is(stack,id)) {
                    long expires=Access.INSTANCE.expiry(stack);
                    if (expires>=0) choices.add(new Choice(i,-1,expires));
                    continue;
                }
                if (stack.getCount()!=1 || !stack.is(FIRED)
                        || !stack.getItem().getClass().getName().equals(TFC+"items.VesselItem")) continue;
                scan(i,stack,id,choices);
            }
            // Loose food wins a tie. Within each storage type the sort retains chest and inner slot order.
            choices.sort(Comparator.comparingLong(Choice::expires).thenComparing(Choice::packed));
            for (var choice:choices) {
                var source=image.get(choice.chestSlot);
                if (!choice.packed()) {
                    if (valid.test(source,id)) return image.takeGoods(choice.chestSlot,1);
                    continue;
                }
                var result=extract(source,choice.innerSlot,id,valid);
                if (!result.isEmpty()) return result;
            }
            return ItemStack.EMPTY;
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            throw new IllegalStateException("Не удалось проверить малый сосуд TFC",unavailable);
        }
    }

    private static void scan(int index,ItemStack source,String id,List<Choice> choices) throws ReflectiveOperationException {
        var api=Access.INSTANCE;
        if (!api.plain(source,api.vessel) || !(api.get.invoke(null,source.copy()) instanceof IItemHandler inv)
                || inv.getSlots()!=4 || !(boolean)api.inventory.invoke(inv)) return;
        var candidates=new ArrayList<Choice>(4);
        for (int slot=0;slot<4;slot++) {
            var food=inv.getStackInSlot(slot);
            if (food.isEmpty()) continue;
            // A changed vessel will be encoded in full. Do not normalize other stale or marked contents.
            if (!api.plain(food,api.food) || !api.preserved(food)) return;
            long expires=api.expiry(food);
            if (expires<0 || !inv.isItemValid(slot,food)
                    || food.getCount()>Math.min(food.getMaxStackSize(),inv.getSlotLimit(slot))) return;
            if (KitchenTfc.is(food,id)) candidates.add(new Choice(index,slot,expires));
        }
        choices.addAll(candidates);
    }

    private static ItemStack extract(ItemStack source,int selected,String id,BiPredicate<ItemStack,String> valid)
            throws ReflectiveOperationException {
        var api=Access.INSTANCE;
        var trial=source.copy();
        var inv=(IItemHandler)api.get.invoke(null,trial);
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

    /** Only an empty, unmarked kitchen vessel can become a dedicated ready-meal slot.
     * The caller works on a deep copy: even simulated food transfers can update TFC components. */
    static boolean small(ItemStack vessel) {
        return vessel.getCount()==1 && vessel.getItem().getClass().getName().equals(TFC+"items.VesselItem")
                && vessel.is(FIRED);
    }

    static IItemHandler mealSlots(ItemStack vessel) {
        if (!small(vessel)) return null;
        try {
            var api=Access.INSTANCE;
            if (!api.plain(vessel,api.vessel) || !(api.get.invoke(null,vessel) instanceof IItemHandler inv)
                    || inv.getSlots()!=4 || !(boolean)api.inventory.invoke(inv)) return null;
            for (int i=1;i<4;i++) if (!inv.getStackInSlot(i).isEmpty()) return null;
            return inv;
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            throw new IllegalStateException("Сверьте сосуд с готовым блюдом",unavailable);
        }
    }

    static boolean preservedMeal(ItemStack item) {
        try { return Access.INSTANCE.preserved(item); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException("Проверьте сохранность блюда",e); }
    }

    /** Read raw values only to avoid TFC's in-place sanitize() on shared nested components, even on refusal. */
    private static final class Access {
        static final Access INSTANCE=load();
        final DataComponentType<?> vessel=component("vessel"),food=component("food"),heat=component("heat");
        final Method get,inventory,hasTrait,modifier,rotten,lifetime;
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
            lifetime=foods.getMethod("getLifeTime",float.class);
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

        long expiry(ItemStack stack) throws ReflectiveOperationException {
            Object value=stack.get(food);
            if (value==null) return -1;
            long date=created.getLong(value);
            if (date<0) return -1;
            float scale=(float)modifier.invoke(value);
            if (!(scale>0) || (boolean)rotten.invoke(null,date,scale)) return -1;
            // IFood.getRottenDate uses this lifetime, but its creation-date getter sanitizes the shared stack.
            return Float.isInfinite(scale)?Long.MAX_VALUE:date+(long)lifetime.invoke(null,scale);
        }
    }
}
