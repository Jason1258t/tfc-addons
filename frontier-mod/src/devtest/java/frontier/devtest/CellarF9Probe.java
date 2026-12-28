package frontier.devtest;

import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.IItemHandler;

/** Snapshot APIs only. No injected climate, setValid call, trait application or food date setter. */
final class CellarF9Probe {
    private static final String HARD="com.yukimods.firmalifehardcore.";
    private static final String TFC="net.dries007.tfc.";
    private static final String COMPONENT=TFC+"common.component.";
    private final ServerLevel level;
    private final Object tracker,calendar;
    private final Class<?> capability,food;

    record Sample(long created,long expires,float modifier,String trait) {}
    record Room(float temperature,float resistance,int tier,String trait,int interior,int walls) {}

    CellarF9Probe(ServerLevel level) throws ReflectiveOperationException {
        this.level=level;
        tracker=Class.forName(HARD+"attachment.CellarAttachment").getMethod("get",ServerLevel.class).invoke(null,level);
        calendar=Class.forName(TFC+"util.calendar.Calendars").getField("SERVER").get(null);
        capability=Class.forName(COMPONENT+"food.FoodCapability");
        food=Class.forName(COMPONENT+"food.IFood");
        require(tracker!=null,"missing CellarTracker");
    }

    static void require(boolean valid,String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    private static Object read(Object object,String name) throws ReflectiveOperationException {
        return object.getClass().getMethod(name).invoke(object);
    }

    private static Set<?> positions(Object room,String field) throws ReflectiveOperationException {
        return (Set<?>)room.getClass().getField(field).get(room);
    }

    private Object query(BlockPos pos) throws ReflectiveOperationException {
        return tracker.getClass().getMethod("query",BlockPos.class).invoke(tracker,pos);
    }

    boolean tracked(BlockPos pos) throws ReflectiveOperationException { return query(pos)!=null; }

    void dirty(BlockPos pos) throws ReflectiveOperationException {
        tracker.getClass().getMethod("markDirty",BlockPos.class).invoke(tracker,pos);
    }

    boolean detected(BlockPos center) throws ReflectiveOperationException {
        var result=Class.forName(HARD+"util.CellarDetector").getMethod("detectFromSeed",Level.class,BlockPos.class)
                .invoke(null,level,center);
        require(!result.getClass().getField("interrupted").getBoolean(result),"detector reached an unloaded chunk");
        return result.getClass().getField("space").get(result)!=null;
    }

    boolean climate(BlockEntity shelf) throws ReflectiveOperationException {
        return (boolean)read(shelf,"isClimateValid");
    }

    int tier(BlockEntity shelf) throws ReflectiveOperationException {
        return (int)Class.forName(HARD+"util.CellarTierAccessor")
                .getMethod("firmalifehardcore$getCellarTier").invoke(shelf);
    }

    Room room(BlockPos center,BlockEntity shelf) throws ReflectiveOperationException {
        var pos=shelf.getBlockPos();
        var room=query(pos);
        require(room!=null && room==query(center) && positions(room,"cellarReceiverPositions").contains(pos)
                && !(boolean)read(room,"isGreenhouse"),"shelf not part of tracked cellar");
        float temp=(float)room.getClass().getMethod("getEffectiveTemperature",Level.class).invoke(room,level);
        float resistance=room.getClass().getField("avgResistance").getFloat(room);
        int tier=tier(shelf);
        require(climate(shelf) && tier>0 && Float.isFinite(temp),"inactive shelf temp="+temp+" tier="+tier);
        var trait=(Holder<?>)read(shelf,"getFoodTrait");
        return new Room(temp,resistance,tier,trait.getRegisteredName(),
                positions(room,"interiorPositions").size(),positions(room,"wallPositions").size());
    }

    ItemStack shelfItem(BlockEntity shelf) throws ReflectiveOperationException {
        return ((IItemHandler)read(shelf,"getInventory")).getStackInSlot(0);
    }

    ItemStack smallVesselItem(ItemStack vessel) throws ReflectiveOperationException {
        var inv=(IItemHandler)Class.forName(COMPONENT+"mold.Vessel").getMethod("get",ItemStack.class).invoke(null,vessel);
        require(vessel.getCount()==1 && inv!=null && inv.getSlots()==4,"small vessel missing");
        for (int i=1;i<4;i++) require(inv.getStackInSlot(i).isEmpty(),"unexpected food in vessel");
        return inv.getStackInSlot(0);
    }

    private Object food(ItemStack stack) throws ReflectiveOperationException {
        require(stack.getCount()==1 && stack.is(SupplyTest.item("tfc:food/carrot").getItem()),"sample replaced or wrong count");
        var component=capability.getMethod("get",ItemStack.class).invoke(null,stack);
        require(component!=null,"no TFC food component");
        return component;
    }

    Sample sample(ItemStack stack,Holder<?> trait) throws ReflectiveOperationException {
        var component=food(stack);
        require(!(boolean)food.getMethod("isRotten").invoke(component),"sample already rotten");
        var traits=(List<?>)food.getMethod("getTraits").invoke(component);
        if (trait==null) require(traits.isEmpty(),"unexpected trait on ordinary sample");
        else require(traits.size()==1 && (boolean)capability.getMethod("hasTrait",ItemStack.class,Holder.class)
                .invoke(null,stack,trait),"wrong trait, expected "+trait.getRegisteredName());
        long date=(long)food.getMethod("getCreationDate").invoke(component);
        long expires=(long)food.getMethod("getRottenDate").invoke(component);
        float modifier=(float)food.getMethod("getDecayDateModifier").invoke(component);
        require(date>=0 && expires>now() && Float.isFinite(modifier) && modifier>0,"invalid TFC food dates");
        return new Sample(date,expires,modifier,trait==null?"ordinary":trait.getRegisteredName());
    }

    Sample vessel(ItemStack stack) throws ReflectiveOperationException {
        var trait=(Holder<?>)Class.forName(COMPONENT+"food.FoodTraits").getField("PRESERVED").get(null);
        return sample(stack,trait);
    }

    Sample shelf(BlockEntity shelf) throws ReflectiveOperationException {
        return sample(shelfItem(shelf),(Holder<?>)read(shelf,"getFoodTrait"));
    }

    boolean rotten(ItemStack stack) throws ReflectiveOperationException {
        return (boolean)food.getMethod("isRotten").invoke(food(stack));
    }

    long now() throws ReflectiveOperationException { return (long)read(calendar,"getTicks"); }

    /** Disposable restart scene only. Food uses player ticks, skipForwardBy takes calendar ticks. */
    long skipPast(long target) throws ReflectiveOperationException {
        long current=now();
        if (target<=current) return current;
        require(target-current<100_000_000L,"bad expiry horizon");
        long delta=(long)calendar.getClass().getMethod("getFixedCalendarTicksFromTick",long.class)
                .invoke(calendar,target-current+64L);
        require(delta>0,"disabled TFC calendar");
        calendar.getClass().getMethod("skipForwardBy",long.class).invoke(calendar,delta);
        long after=now();
        require(after>=target,"clock did not reach TFC expiry");
        return after;
    }
}
