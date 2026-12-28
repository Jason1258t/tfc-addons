package frontier.devtest;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.BiPredicate;
import java.util.function.ToIntFunction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.items.IItemHandler;
import static frontier.devtest.SupplyTest.item;

/** Called from K6. Uses the loaded TFC handlers in a temporary container without editing world time. */
final class KitchenVesselF7 {
    private static final String VESSEL="tfc:ceramic/vessel",CARROT="tfc:food/carrot",CABBAGE="tfc:food/cabbage";
    private static final String TFC="net.dries007.tfc.common.component.";
    private KitchenVesselF7() {}

    private static void require(boolean good,String message) {
        if (!good) throw new AssertionError("F7 "+message);
    }

    private static IItemHandler vessel(ItemStack stack) {
        try {
            var handler=(IItemHandler)Class.forName(TFC+"mold.Vessel").getMethod("get",ItemStack.class).invoke(null,stack);
            require(handler!=null && handler.getSlots()==4,"small vessel handler");
            return handler;
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    static ItemStack pack(ItemStack... items) {
        var stack=item(VESSEL);
        var inv=vessel(stack);
        require(items.length<=4,"too many stacks");
        for (int i=0;i<items.length;i++) {
            var input=items[i];
            require(!input.isEmpty() && inv.isItemValid(i,input) && inv.insertItem(i,input.copy(),false).isEmpty()
                    && inv.getStackInSlot(i).getCount()==input.getCount(),"TFC refused input "+i);
        }
        return stack;
    }

    private static Method method(String type,String name,Class<?>... args) throws ReflectiveOperationException {
        var method=Class.forName("frontier."+type).getDeclaredMethod(name,args);
        method.setAccessible(true);
        return method;
    }

    private static Object copy(Container store) throws ReflectiveOperationException {
        return method("FarmInventory","copy",Container.class,int.class,ToIntFunction.class)
                .invoke(null,store,1,(ToIntFunction<ItemStack>)s->-1);
    }

    private static ItemStack take(Object image,String id,boolean allow) throws ReflectiveOperationException {
        return (ItemStack)method("KitchenVessel","take",image.getClass(),int.class,String.class,BiPredicate.class)
                .invoke(null,image,1,id,(BiPredicate<ItemStack,String>)(s,key)->allow);
    }

    private static void refused(ServerLevel level,ItemStack candidate,String reason) throws ReflectiveOperationException {
        var lookup=level.registryAccess();
        var store=new SimpleContainer(candidate);
        var before=candidate.save(lookup);
        var image=copy(store);
        var planned=(ItemStack)method("FarmInventory","get",int.class).invoke(image,0);
        require(take(image,CARROT,true).isEmpty() && before.equals(candidate.save(lookup))
                && before.equals(planned.save(lookup)),reason);
    }

    static void check(ServerLevel level) {
        try { verify(level); }
        catch (ReflectiveOperationException e) { throw new AssertionError("F7 incompatible adapter",e); }
    }

    private static void verify(ServerLevel level) throws ReflectiveOperationException {
        var lookup=level.registryAccess();
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        long now=(long)calendar.getClass().getMethod("getTicks").invoke(calendar);
        var foods=Class.forName(TFC+"food.FoodCapability");
        var carrots=item(CARROT).copyWithCount(3);
        // Aged input is a devtest fixture only. Expected output comes from an independent TFC extraction.
        foods.getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,carrots,now-Math.min(60L,now/4));
        var input=pack(carrots,item(CABBAGE));
        var before=input.save(lookup);
        var original=ItemStack.parse(lookup,before).orElseThrow();
        var control=vessel(original);
        var expected=control.extractItem(0,1,false);
        var store=new SimpleContainer(input);
        var image=copy(store);
        require(take(image,CARROT,false).isEmpty() && take(image,VESSEL,true).isEmpty(),"denied or unrelated");
        var one=take(image,CARROT,true);
        require(!one.isEmpty() && one.save(lookup).equals(expected.save(lookup))
                && before.equals(store.getItem(0).save(lookup)),"TFC age, count or detached preview");
        var changes=method("FarmInventory","changes",Container.class,HolderLookup.Provider.class).invoke(image,store,lookup);
        var apply=method("FarmInventory","apply",Container.class,ListTag.class,HolderLookup.Provider.class);
        require(((ListTag)changes).size()==1,"unexpected changed slots");
        store.setItem(0,item(VESSEL));
        try {
            apply.invoke(image,store,changes,lookup);
            throw new AssertionError("F7 replaced vessel accepted");
        } catch (InvocationTargetException ex) {
            require(ex.getCause() instanceof IllegalStateException && vessel(store.getItem(0)).getStackInSlot(0).isEmpty(),
                    "changed source");
        }
        store.setItem(0,input);
        apply.invoke(image,store,changes,lookup);
        require(store.getItem(0).save(lookup).equals(original.save(lookup)),"remainder differs from TFC");
        var rest=copy(store);
        require(take(rest,CARROT,true).getCount()==1 && take(rest,CARROT,true).getCount()==1
                && take(rest,CARROT,true).isEmpty() && take(rest,CABBAGE,true).getCount()==1
                && take(rest,CABBAGE,true).isEmpty(),"extra or missing item");
        var empty=(ItemStack)method("FarmInventory","get",int.class).invoke(rest,0);
        require(empty.getCount()==1 && empty.is(input.getItem()) && vessel(empty).getStackInSlot(0).isEmpty()
                && vessel(empty).getStackInSlot(1).isEmpty(),"lost vessel or phantom food");

        var owned=pack(item(CARROT));
        var marker=new CompoundTag();
        marker.putString("Owner","other");
        owned.set(DataComponents.CUSTOM_DATA,CustomData.of(marker));
        refused(level,owned,"marked vessel");
        var named=pack(item(CARROT));
        named.set(DataComponents.CUSTOM_NAME,Component.literal("Личное"));
        refused(level,named,"named vessel");
        var personal=item(CARROT);
        personal.set(DataComponents.CUSTOM_DATA,CustomData.of(marker));
        refused(level,pack(personal),"marked contents");
        var rotten=item(CARROT);
        foods.getMethod("setRotten",ItemStack.class).invoke(null,rotten);
        refused(level,pack(rotten),"rotten food");
        refused(level,item(VESSEL),"empty vessel");
        System.out.println("FRONTIER F7 PASS nativeAge=true detached=true partial=1 leftover=2 staleSource=blocked marked=blocked empty=retained");
    }
}
