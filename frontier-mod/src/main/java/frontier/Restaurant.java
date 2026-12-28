package frontier;

import frontier.FarmStore.Port;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;

/** Owner offers a completed batch. Customers trade at its actual counter, never against a virtual balance. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class Restaurant {
    public record Menu(int available, int price, int sold, int returned) {}
    public record Returnable(UUID meal, UUID receipt, int portion) {}
    public record Needs(int carrots, int cabbage, int bowls, int logs) {}
    record Counter(KitchenAccess.Binding binding, ChestBlockEntity store, RestaurantCounter till) {}
    private Restaurant() {}

    private static int denomination(ItemStack stack) {
        int d=PayrollPlan.denomination(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        return d>=0 && !stack.getComponentsPatch().isEmpty() ? -2 : d;
    }

    private static boolean bowl(ItemStack stack) {
        return KitchenTfc.is(stack,KitchenTfc.BOWL) && stack.getComponentsPatch().isEmpty();
    }

    private static Port customer(ServerPlayer actor) {
        var tag=actor.getPersistentData();
        var key=Player.PERSISTED_NBT_TAG;
        if (tag.contains(key) && !tag.contains(key,Tag.TAG_COMPOUND))
            throw new IllegalStateException("Нет доступа к квитанциям покупателя");
        var data=tag.getCompound(key);
        return new Port(actor.getInventory(),data,()->{
            tag.put(key,data);
            actor.getInventory().setChanged();
            actor.containerMenu.broadcastChanges();
        });
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void consumed(LivingEntityUseItemEvent.Finish event) {
        if (event.getEntity() instanceof ServerPlayer player && !player.getAbilities().instabuild
                && KitchenTfc.is(event.getItem(),KitchenTfc.SOUP) && bowl(event.getResultStack()))
            RestaurantCounter.eaten(player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG),event.getItem());
    }

    static Counter counter(ServerPlayer actor, UUID meal, boolean ownerOnly, boolean nearby) {
        var level=actor.serverLevel();
        var b=KitchenJob.completed(level,meal);
        if (!actor.isAlive() || actor.isSpectator() || !actor.mayBuild()
                || ownerOnly && !actor.getUUID().equals(b.owner())
                || nearby && actor.distanceToSqr(Vec3.atCenterOf(b.store()))>36)
            throw new IllegalArgumentException("Проверьте права и расстояние до прилавка");
        var owner=actor.getUUID().equals(b.owner()) ? actor
                : level.players().stream().filter(p->p.getUUID().equals(b.owner())).findFirst().orElse(null);
        var a=KitchenAccess.check(level,b,owner);
        if (a==null || !KitchenJob.current(level,b,a)
                || !level.mayInteract(actor,b.store()) || !a.store().canOpen(actor)
                || !CourierAccess.permitted(level,actor,new BlockPos[]{b.store()}))
            throw new IllegalArgumentException("Нет доступа к этой партии, повару или складу");
        var till=till(level,b,a.store());
        if (b.reservation()!=null) {
            till.inspect(item->KitchenReadiness.detached(level,item));
            if (till.soldMask()!=KitchenJob.issued(level,meal) || till.discardedMask()!=KitchenJob.discarded(level,meal))
                throw new IllegalStateException("Сверьте заказ и кассу");
        }
        return new Counter(b,a.store(),till);
    }

    static java.nio.file.Path journal(net.minecraft.server.level.ServerLevel level) {
        return SettlementData.path(level,"frontier_kitchen").resolveSibling("frontier_restaurant");
    }

    static RestaurantCounter till(net.minecraft.server.level.ServerLevel level, KitchenAccess.Binding b, ChestBlockEntity store) {
        var pantry=new Port(store,store.getPersistentData(),store::setChanged);
        var folder=journal(level);
        return new RestaurantCounter(b.order(),pantry,level.registryAccess(),folder,Restaurant::denomination,
                stack->KitchenTfc.is(stack,KitchenTfc.SOUP) && KitchenTfc.fresh(stack),Restaurant::bowl,b.reservation());
    }

    public static Menu open(ServerPlayer owner, UUID meal) {
        return counter(owner,meal,true,true).till.open();
    }

    public static Menu menu(ServerPlayer actor, UUID meal) {
        return counter(actor,meal,false,true).till.menu();
    }

    public static String buy(ServerPlayer buyer, UUID meal, UUID receipt) {
        var counter=counter(buyer,meal,false,true);
        if (counter.binding().reservation()!=null)
            throw new IllegalArgumentException("Это адресный заказ. Заберите свою порцию через frontier-supper collect");
        return counter.till().transact(customer(buyer),buyer.getUUID(),receipt,false);
    }

    static String collect(ServerPlayer buyer,Counter counter,UUID receipt) {
        var till=counter.till();
        int before=till.soldMask();
        var result=till.transact(customer(buyer),buyer.getUUID(),receipt,false);
        if ("OK".equals(result))
            KitchenJob.recordSale(buyer.serverLevel(),counter.binding(),before,till.soldMask());
        return result;
    }

    static String payWorker(net.minecraft.server.level.ServerLevel level, RestaurantCounter till,Port customer,
                            UUID worker,UUID receipt,Runnable checkpoint) {
        var seats=till.reservation();
        if (seats==null) return till.transact(customer,worker,receipt,false,checkpoint);
        var b=KitchenJob.completed(level,till.meal());
        if (!seats.equals(b.reservation()) || !seats.worker() || seats.index(worker,receipt)!=0)
            throw new IllegalArgumentException("Чужая бронь обеда");
        int before=till.soldMask();
        var result=till.transact(customer,worker,receipt,false,checkpoint);
        if ("OK".equals(result)) KitchenJob.recordSale(level,b,before,till.soldMask());
        return result;
    }

    public static String returnBowl(ServerPlayer buyer, UUID meal, UUID receipt) {
        var level=buyer.serverLevel();
        var b=KitchenJob.completed(level,meal);
        if (b.reservation()!=null && KitchenJob.superseded(level,b))
            return previous(buyer,customer(buyer),b,receipt,true);
        return counter(buyer,meal,false,true).till.transact(customer(buyer),buyer.getUUID(),receipt,true);
    }

    /** Only earlier paid player orders, with a completed meal and room to return a real bowl now. */
    public static List<Returnable> previousBowls(ServerPlayer buyer,BlockPos store) {
        var level=buyer.serverLevel();
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Нужен серверный поток");
        var port=customer(buyer);
        var result=new ArrayList<Returnable>();
        String prefix=RestaurantCounter.BILL+"_";
        for (String key:port.data().getAllKeys()) {
            if (!key.startsWith(prefix)) continue;
            var bill=port.data().getCompound(key);
            if (!bill.hasUUID("Meal") || !bill.getBoolean("Eaten")) continue;
            try {
                var id=UUID.fromString(key.substring(prefix.length()));
                if (!RestaurantCounter.key(id).equals(key)) continue;
                var b=KitchenJob.completed(level,bill.getUUID("Meal"));
                if (b.reservation()==null || !b.store().equals(store) || !KitchenJob.superseded(level,b)) continue;
                int index=b.reservation().index(buyer.getUUID(),id);
                if ("AVAILABLE".equals(previous(buyer,port,b,id,false)))
                    result.add(new Returnable(b.order(),id,index+1));
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                // A stale receipt must not hide another valid bowl.
            }
        }
        result.sort(java.util.Comparator.comparing(Returnable::meal).thenComparingInt(Returnable::portion));
        return List.copyOf(result);
    }

    private static String previous(ServerPlayer buyer,Port customer,KitchenAccess.Binding b,UUID id,boolean commit) {
        var level=buyer.serverLevel();
        if (!b.owner().equals(buyer.getUUID()) || buyer.distanceToSqr(Vec3.atCenterOf(b.store()))>36)
            throw new IllegalArgumentException("Проверьте покупателя и расстояние до прилавка");
        var a=KitchenAccess.check(level,b,buyer,!commit);
        if (a==null || commit && !a.store().canOpen(buyer) || !KitchenJob.sameCounter(level,b,a))
            throw new IllegalArgumentException("Нужен прежний именной прилавок и действующая кухня");
        var store=a.store();
        var pantry=new Port(store,store.getPersistentData(),store::setChanged);
        return RestaurantCounter.previous(b,buyer.getUUID(),id,KitchenJob.issued(level,b.order()),
                KitchenJob.discarded(level,b.order()),pantry,customer,level.registryAccess(),journal(level),
                Restaurant::denomination,Restaurant::bowl,commit);
    }

    private static Needs need(ServerPlayer owner,Counter counter) {
        var store=counter.store();
        int carrots=2,cabbage=1,bowls=2,logs=1;
        for (int i=0;i<store.getContainerSize();i++) {
            var s=store.getItem(i);
            if (KitchenTfc.is(s,"tfc:food/carrot") && KitchenTfc.fresh(s)) carrots-=s.getCount();
            else if (KitchenTfc.is(s,"tfc:food/cabbage") && KitchenTfc.fresh(s)) cabbage-=s.getCount();
            else if (bowl(s)) bowls-=s.getCount();
            else if (KitchenTfc.is(s,"tfc:wood/log/oak")) logs-=s.getCount();
        }
        if (counter.binding().local() && (carrots>0 || cabbage>0)) {
            int size=store.getContainerSize();
            var copy=KitchenReadiness.pantryCopy(owner.serverLevel(),store);
            var stock=FarmInventory.copy(copy,size,ignored->-1);
            while (carrots>0 && !KitchenVessel.take(stock,size,"tfc:food/carrot",KitchenTfc::is).isEmpty()) carrots--;
            if (cabbage>0 && !KitchenVessel.take(stock,size,"tfc:food/cabbage",KitchenTfc::is).isEmpty()) cabbage--;
        }
        return new Needs(Math.max(0,carrots),Math.max(0,cabbage),Math.max(0,bowls),Math.max(0,logs));
    }

    public static Needs needs(ServerPlayer owner, UUID meal) {
        return need(owner,counter(owner,meal,true,true));
    }

    /** The owner must be physically present at the L2 purchase. The restaurant cannot debit the town. */
    public static CourierJob.View restock(ServerPlayer owner, UUID meal, UUID order, UUID keeper,
                                          String item, int ceiling) {
        var counter=counter(owner,meal,true,false);
        var needs=need(owner,counter);
        int requested=switch (item) {
            case "tfc:food/carrot" -> needs.carrots;
            case "tfc:food/cabbage" -> needs.cabbage;
            default -> throw new IllegalArgumentException("В этой партии нужны капуста и морковь");
        };
        if (requested<1) throw new IllegalArgumentException("Этого продукта достаточно");
        return SupplyOrder.request(owner,counter.binding.core(),order,keeper,counter.binding.store(),item,1,ceiling);
    }
}
