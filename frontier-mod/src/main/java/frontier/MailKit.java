package frontier;

import java.util.UUID;
import java.util.Optional;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import static frontier.Territory.require;

/** The real equipment limits admission. There is still just one copy of each sealed load, in the ledger. */
final class MailKit {
    private MailKit() {}
    static final String SENT="FrontierMailDelivered";
    private static final String ISSUED="FrontierMailIssuedBy";
    private static final String INVENTORY="de.markusbordihn.easynpc.entity.easynpc.data.InventoryDataCapable";
    enum Kind { HANDS, BAG, BACKPACK, HAND_CART, SUPPLY_CART }
    record Capacity(Kind kind,int units) {}
    static final Capacity HANDS=new Capacity(Kind.HANDS,0);

    // Per person, independent of employment, transfers, breaks, retries and bag promotion.
    static int skill(CompoundTag data) { return Math.clamp(data.getInt(SENT),0,20); }
    static void delivered(CompoundTag data) { data.putInt(SENT,Math.min(20,skill(data)+1)); }
    static double pace(int skill) { return (64+Math.clamp(skill,0,20)*.4)/100; }
    static long margin(int steps,int skill) {
        return 1200L+20L*steps+Math.ceilDiv((long)steps*(20-Math.clamp(skill,0,20)),5);
    }

    static Container inventory(Mob mob) {
        try {
            var type=Class.forName(INVENTORY);
            if (type.isInstance(mob) && type.getMethod("getEasyNPCInventory").invoke(mob) instanceof Container inv
                    && inv.getContainerSize()==27) return inv;
        } catch (ReflectiveOperationException | LinkageError unavailable) { /* optional NPC inventory */ }
        return null;
    }

    static Kind wearable(ItemStack item) {
        if (item.getCount()!=1) return Kind.HANDS;
        if (item.is(Items.BUNDLE)) return item.getOrDefault(DataComponents.BUNDLE_CONTENTS,BundleContents.EMPTY)
                .isEmpty()?Kind.BAG:Kind.HANDS;
        var id=BuiltInRegistries.ITEM.getKey(item.getItem());
        return StorageCatalog.find(id.toString())==StorageCatalog.BAG?Kind.BACKPACK:Kind.HANDS;
    }

    // Only the last NPC slot is used. Never take equipment from an unrelated inventory slot.
    static ItemStack exchange(Container inv,CompoundTag data,UUID owner,ItemStack held,boolean give) {
        require(inv!=null && inv.getContainerSize()==27,"Нет личного инвентаря курьера");
        var item=inv.getItem(26);
        if (give) {
            require(item.isEmpty() && wearable(held)!=Kind.HANDS && inv.canPlaceItem(26,held),
                    "Нужны свободное место у курьера и один рюкзак или пустой мешок");
            inv.setItem(26,held);
            data.putUUID(ISSUED,owner);
            return ItemStack.EMPTY;
        }
        require(held.isEmpty() && data.hasUUID(ISSUED) && owner.equals(data.getUUID(ISSUED))
                && wearable(item)!=Kind.HANDS,"Освободите руку и проверьте выданное снаряжение");
        var taken=inv.removeItemNoUpdate(26);
        inv.setChanged();
        data.remove(ISSUED);
        return taken;
    }

    static boolean issued(CompoundTag data,UUID owner) {
        return data.hasUUID(ISSUED) && owner.equals(data.getUUID(ISSUED));
    }

    // Two distinct empty slots must admit the actual stacks in either order. Do not insert or reserve copies.
    interface Slots { boolean accepts(int index,ItemStack stack); }
    static Capacity capacity(Kind kind,int slots,Slots test,ItemStack first,ItemStack second) {
        if (slots<2 || slots>4096) return HANDS;
        int left=-1,right=-1,usable=0;
        boolean pair=false;
        for (int i=0;i<slots;i++) {
            boolean a=test.accepts(i,first),b=test.accepts(i,second);
            if (a || b) usable++;
            if (a && right>=0 || b && left>=0) pair=true;
            if (a) left=i;
            if (b) right=i;
        }
        return pair?new Capacity(kind,64*usable):HANDS;
    }

    // A backpack can have external automation disabled. Only inspect an already initialized store.
    private static IItemHandler backpack(ItemStack gear) throws ReflectiveOperationException {
        var wrapper=Class.forName("net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.BackpackWrapper");
        var data=wrapper.getMethod("fromStack",ItemStack.class).invoke(null,gear);
        if (!wrapper.isInstance(data) || !(wrapper.getMethod("getContentsUuid").invoke(data) instanceof Optional<?> id)
                || id.isEmpty()) return null;
        var cap=gear.getCapability(Capabilities.ItemHandler.ITEM);
        if (cap!=null) return cap;
        return wrapper.getMethod("getInventoryHandler").invoke(data) instanceof IItemHandler h?h:null;
    }

    static Capacity pack(IItemHandler inv,ItemStack first,ItemStack second) {
        if (inv==null) return HANDS;
        return capacity(Kind.BACKPACK,inv.getSlots(),(i,s)->inv.getStackInSlot(i).isEmpty()
                && inv.isItemValid(i,s) && inv.getSlotLimit(i)>=s.getCount()
                && inv.insertItem(i,s.copy(),true).isEmpty(),first,second);
    }

    static Capacity cart(Kind kind,Container inv,ItemStack first,ItemStack second) {
        if (kind!=Kind.HAND_CART && kind!=Kind.SUPPLY_CART) return HANDS;
        return capacity(kind,inv.getContainerSize(),(i,s)->inv.getItem(i).isEmpty() && inv.canPlaceItem(i,s)
                && inv.getMaxStackSize(s)>=s.getCount(),first,second);
    }

    static Capacity inspect(Mob mob,ItemStack first,ItemStack second) throws ReflectiveOperationException {
        try {
            Entity vehicle=HorseTeam.drawn(mob);
            if (vehicle instanceof Container c && vehicle.isAlive() && !vehicle.isRemoved() && !vehicle.isPassenger()
                    && !vehicle.isVehicle() && vehicle.distanceToSqr(mob)<=16 && HorseTeam.pulling(vehicle)==mob) {
                var id=BuiltInRegistries.ENTITY_TYPE.getKey(vehicle.getType());
                if (id.getNamespace().equals("tfcastikorcarts")) {
                    if (id.getPath().startsWith("hand_cart/")) return cart(Kind.HAND_CART,c,first,second);
                    if (id.getPath().startsWith("supply_cart/")) return cart(Kind.SUPPLY_CART,c,first,second);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { /* no verified team */ }
        var inv=inventory(mob);
        if (inv==null) return HANDS;
        var gear=inv.getItem(26);
        return switch (wearable(gear)) {
            case BAG -> new Capacity(Kind.BAG,64);
            case BACKPACK -> pack(backpack(gear),first,second);
            default -> HANDS;
        };
    }
}
