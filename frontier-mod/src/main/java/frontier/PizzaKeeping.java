package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.items.IItemHandler;

import static frontier.Territory.require;

/** One signed serving in the counter, in a small vessel, or in an adjacent food shelf or refrigerator. */
final class PizzaKeeping {
    private static final Direction[] SIDES={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    static final int CHEST=27, FRIDGE=CHEST+SIDES.length, SLOTS=9, LIMIT=FRIDGE+SIDES.length*SLOTS;
    static final String FRIDGE_ID="destroy_extras:refrigerator";
    private static final String CHECK="Сверьте ячейку с чеком и верните прежнее блюдо";
    private PizzaKeeping() {}

    static BlockPos shelf(BlockPos store,int slot) {
        require(slot>=CHEST && slot<LIMIT,CHECK);
        return store.relative(SIDES[slot<FRIDGE?slot-CHEST:(slot-FRIDGE)/SLOTS]);
    }

    static boolean pack(IItemHandler inv,ItemStack dish) {
        if (inv==null || !inv.getStackInSlot(0).isEmpty() || !inv.isItemValid(0,dish)) return false;
        return inv.insertItem(0,dish,false).isEmpty() && inv.getStackInSlot(0).getCount()==1;
    }

    // Work on a deep trial. A failed trial must not apply PRESERVED to the original food.
    static int vessel(FarmInventory image,int size,ItemStack dish,ServerLevel level) {
        for (int i=0;i<size;i++) {
            var original=image.get(i);
            if (original.isEmpty() || !KitchenVessel.small(original)) continue;
            var trial=KitchenReadiness.detached(level,original);
            var inv=KitchenVessel.mealSlots(trial);
            if (!pack(inv,KitchenReadiness.detached(level,dish))) continue;
            var result=KitchenVessel.mealSlots(KitchenReadiness.detached(level,trial));
            if (result==null || !KitchenVessel.preservedMeal(result.getStackInSlot(0))) continue;
            image.takeGoods(i,1);
            image.put(trial,i,i+1);
            return i;
        }
        return -1;
    }

    static ItemStack packed(ItemStack vessel,ServerLevel level) {
        if (!KitchenVessel.small(vessel)) return ItemStack.EMPTY;
        var inv=KitchenVessel.mealSlots(KitchenReadiness.detached(level,vessel));
        return inv==null?ItemStack.EMPTY:inv.getStackInSlot(0);
    }

    static ItemStack unpack(FarmInventory image,int slot,ServerLevel level) {
        var trial=KitchenReadiness.detached(level,image.takeGoods(slot,1));
        var inv=KitchenVessel.mealSlots(trial);
        require(inv!=null && KitchenVessel.preservedMeal(inv.getStackInSlot(0)),CHECK);
        var dish=inv.extractItem(0,1,false);
        require(dish.getCount()==1 && !KitchenVessel.preservedMeal(dish) && inv.getStackInSlot(0).isEmpty(),CHECK);
        image.put(trial,slot,slot+1);
        return dish;
    }

    static int inner(int slot) {
        require(slot>=CHEST && slot<LIMIT,CHECK);
        return slot<FRIDGE?0:(slot-FRIDGE)%SLOTS;
    }

    static String label(BlockPos store,int slot) {
        return (slot>=FRIDGE?"холодильник, ячейка "+(inner(slot)+1):"полка")+" · "+shelf(store,slot).toShortString();
    }

    static boolean refrigerator(ServerLevel l,BlockPos pos) {
        return l.hasChunkAt(pos) && BuiltInRegistries.BLOCK.getKey(l.getBlockState(pos).getBlock()).toString().equals(FRIDGE_ID);
    }

    // One unsided NeoForge port for all nine slots. Never cache a capability across ticks or loads.
    private record Device(BlockEntity block,IItemHandler inv,boolean cold) {
        void sync() {
            block.setChanged();
            if (!cold) DairyTfc.read(block,"markForSync");
        }
    }

    private static Device device(ServerLevel l,BlockPos pos,boolean cold) {
        if (cold) {
            if (!refrigerator(l,pos)) return null;
            var be=l.getBlockEntity(pos);
            var inv=l.getCapability(Capabilities.ItemHandler.BLOCK,pos,null);
            return be!=null && !be.isRemoved() && inv!=null && inv.getSlots()==SLOTS?new Device(be,inv,true):null;
        }
        var be=CellarShelf.at(l,pos);
        if (be==null) return null;
        var inv=(IItemHandler)DairyTfc.read(be,"getInventory");
        return inv.getSlots()==1?new Device(be,inv,false):null;
    }

    static boolean marked(ServerLevel level,BlockPos pos) {
        var device=device(level,pos,refrigerator(level,pos));
        if (device!=null) for (int i=0;i<device.inv.getSlots();i++) {
            if (device.inv.getStackInSlot(i).getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.EMPTY).copyTag().hasUUID(PizzaSale.ID)) return true;
        }
        return false;
    }

    static ItemStack onShelf(ChestBlockEntity box,int slot) {
        if (!(box.getLevel() instanceof ServerLevel level)) return ItemStack.EMPTY;
        var d=device(level,shelf(box.getBlockPos(),slot),slot>=FRIDGE);
        return d==null?ItemStack.EMPTY:d.inv.getStackInSlot(inner(slot));
    }

    // Reserve only empty devices or a refrigerator already dedicated to this particular counter.
    static int vacant(IItemHandler inv,int base,java.util.Map<Integer,UUID> expected) {
        int free=-1;
        for (int i=0;i<inv.getSlots();i++) {
            var stack=inv.getStackInSlot(i);
            var receipt=expected.get(base+i);
            if (receipt!=null) {
                if (!PizzaSale.labelled(stack,receipt)) return -1;
            } else if (!stack.isEmpty()) return -1;
            else if (free<0) free=base+i;
        }
        return free;
    }

    static int available(ServerPlayer actor,DiningRoom.Counter point,boolean cold) {
        if (!point.owner().equals(actor.getUUID())) return -1;
        var level=actor.serverLevel();
        var book=PizzaOrders.get(level);
        var expected=new java.util.HashMap<Integer,UUID>();
        for (var r:book.waiting(point.store())) expected.put(r.slot,r.ticket.receipt());
        for (int base=cold?FRIDGE:CHEST;base<(cold?LIMIT:FRIDGE);base+=cold?SLOTS:1) {
            var pos=shelf(point.store(),base);
            if (pos.getX()>>4!=point.store().getX()>>4 || pos.getZ()>>4!=point.store().getZ()>>4) continue;
            try {
                var d=device(level,pos,cold);
                if (d==null || book.otherCounter(pos,point.store())) continue;
                CellarCommand.servingShelf(actor,point.town(),pos);
                int free=vacant(d.inv,base,expected);
                if (free>=0) return free;
            } catch (IllegalArgumentException | IllegalStateException ignored) { }
        }
        return -1;
    }

    record Deposit(ServerLevel level,BlockPos pos,int slot,BlockEntity block) {
        ItemStack place(ItemStack dish) {
            var d=device(level,pos,slot>=FRIDGE);
            int i=inner(slot);
            require(d!=null && d.block==block && d.inv.getStackInSlot(i).isEmpty()
                    && d.inv.insertItem(i,dish,false).isEmpty(),CHECK);
            d.sync();
            if (!d.cold) {
                try {
                    block.getClass().getMethod("updatePreservation",boolean.class)
                            .invoke(block,DairyTfc.read(block,"isClimateValid"));
                    d.sync();
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(CHECK,e);
                }
            }
            return d.inv.getStackInSlot(i);
        }
    }

    static Deposit plan(ServerPlayer actor,DiningRoom.Counter point,int slot,ItemStack dish) {
        var level=actor.serverLevel();
        var pos=shelf(point.store(),slot);
        var d=device(level,pos,slot>=FRIDGE);
        int i=inner(slot);
        var probe=KitchenReadiness.detached(level,dish);
        require(d!=null && available(actor,point,slot>=FRIDGE)==slot && d.inv.getStackInSlot(i).isEmpty()
                && d.inv.isItemValid(i,probe) && d.inv.insertItem(i,probe,true).isEmpty(),CHECK);
        return new Deposit(level,pos,slot,d.block);
    }

    // A real shelf can change tier on load. Remove only its native traits, using TFC's age conversion.
    private static ItemStack release(ServerLevel level,BlockEntity be,ItemStack dish) {
        var result=KitchenReadiness.detached(level,dish);
        try {
            var method=Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                    .getMethod("removeTrait",ItemStack.class,Holder.class);
            for (var trait:(java.util.Set<?>)DairyTfc.read(be,"getPossibleTraits"))
                result=(ItemStack)method.invoke(null,result,trait);
            return result;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(CHECK,e);
        }
    }

    static boolean sameFood(CompoundTag expected,CompoundTag actual,java.util.Set<String> allowed) {
        return normalized(expected,allowed).equals(normalized(actual,allowed));
    }

    private static CompoundTag normalized(CompoundTag image,java.util.Set<String> allowed) {
        var tag=image.copy();
        var food=tag.getCompound("components").getCompound("tfc:food");
        food.remove("creation_date");
        var traits=food.getList("traits",Tag.TAG_STRING);
        traits.removeIf(key->allowed.contains(key.getAsString()));
        if (traits.isEmpty()) food.remove("traits");
        return tag;
    }

    static boolean matches(ServerLevel level,BlockPos store,int slot,CompoundTag image,ItemStack actual) {
        var d=device(level,shelf(store,slot),slot>=FRIDGE);
        if (d==null) return false;
        var allowed=new java.util.HashSet<String>();
        if (!d.cold) for (var trait:(java.util.Set<?>)DairyTfc.read(d.block,"getPossibleTraits"))
            allowed.add(((Holder<?>)trait).getRegisteredName());
        return sameFood(image,KitchenOven.image(level,actual),allowed);
    }

    record Withdrawal(ServerLevel level,BlockEntity block,int slot,ItemStack serving,CompoundTag original) {
        void commit() {
            var d=device(level,block.getBlockPos(),slot>=FRIDGE);
            int i=inner(slot);
            require(d!=null && d.block==block && !d.inv.getStackInSlot(i).isEmpty()
                    && original.equals(KitchenReadiness.detached(level,d.inv.getStackInSlot(i)).save(level.registryAccess())),CHECK);
            var item=d.inv.extractItem(i,1,false);
            require(original.equals(item.saveOptional(level.registryAccess())) && d.inv.getStackInSlot(i).isEmpty(),CHECK);
            d.sync();
        }
    }

    static Withdrawal prepare(ServerPlayer actor,DiningRoom.Counter point,int slot,UUID receipt) {
        var l=actor.serverLevel();
        var pos=shelf(point.store(),slot);
        require(actor.distanceToSqr(pos.getCenter())<=36 && l.mayInteract(actor,pos)
                && CourierAccess.permitted(l,actor,new BlockPos[]{pos}),CHECK);
        return checkedWithdrawal(l,point,slot,receipt);
    }

    static Withdrawal forCourier(ServerLevel l,DiningRoom.Counter point,int slot,UUID receipt) {
        require(FreeFarmCounter.unclaimed(l,shelf(point.store(),slot)),CHECK);
        return checkedWithdrawal(l,point,slot,receipt);
    }

    private static Withdrawal checkedWithdrawal(ServerLevel l,DiningRoom.Counter point,int slot,UUID receipt) {
        var pos=shelf(point.store(),slot);
        var d=device(l,pos,slot>=FRIDGE);
        int i=inner(slot);
        require(d!=null && point.town().equals(Territory.get(l).townAt(pos)),CHECK);
        var dish=d.inv.getStackInSlot(i);
        require(PizzaSale.labelled(dish,receipt) && KitchenTfc.is(dish,KitchenPizza.COOKED),CHECK);
        var actual=KitchenReadiness.detached(l,dish);
        var original=(CompoundTag)actual.save(l.registryAccess());
        var trial=d.inv.extractItem(i,1,true);
        require(!trial.isEmpty() && original.equals(KitchenReadiness.detached(l,trial).save(l.registryAccess())),CHECK);
        return new Withdrawal(l,d.block,slot,d.cold?actual:release(l,d.block,actual),original);
    }
}
