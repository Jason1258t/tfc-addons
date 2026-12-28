package frontier;

import frontier.FarmStore.Port;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/** A batch contains exactly its ordered output slots. Stamps are comparison keys, never item sources. */
final class RestaurantCounter {
    static final String KEY="FrontierKitchenTray";
    static final String BILL="FrontierMeal";
    static final int PRICE=6;
    private static final String PORTION="FrontierKitchenPortion";
    private final UUID meal;
    private final Port pantry;
    private final CompoundTag tray;
    private final ListTag plates;
    private final HolderLookup.Provider lookup;
    private final ToIntFunction<ItemStack> denomination;
    private final Predicate<ItemStack> fresh, bowl;
    private final Path journal;
    private final Supper.Reservation reservation;

    static void identify(ItemStack serving,Supper.Ticket ticket) {
        CustomData.update(DataComponents.CUSTOM_DATA,serving,n->{
            if (n.contains(PORTION) || n.contains(BILL)) throw new IllegalStateException("У блюда уже есть квитанция");
            n.putUUID(PORTION,ticket.receipt());
        });
    }

    static void prepare(CompoundTag data, UUID meal, ListTag changes) {
        prepare(data,meal,changes,null);
    }

    static void prepare(CompoundTag data, UUID meal, ListTag changes,Supper.Reservation reservation) {
        if (changes.size()!=(reservation==null ? 2 : reservation.count()))
            throw new IllegalStateException("Не совпадает количество порций");
        var tray=new CompoundTag();
        var entries=new ListTag();
        for (var entry:changes) {
            var change=(CompoundTag)entry;
            var plate=new CompoundTag();
            plate.putInt("Slot",change.getInt("Slot"));
            plate.put("Expected",change.getCompound("After").copy());
            entries.add(plate);
        }
        tray.putUUID("Meal",meal);
        if (reservation!=null) {
            tray.put("Reservation",reservation.write());
            tray.putBoolean("Open",true);
        }
        tray.put("Plates",entries);
        data.put(KEY,tray);
    }

    RestaurantCounter(UUID meal, Port pantry, HolderLookup.Provider lookup, Path journal,
                      ToIntFunction<ItemStack> denomination, Predicate<ItemStack> fresh, Predicate<ItemStack> bowl) {
        this(meal,pantry,lookup,journal,denomination,fresh,bowl,null);
    }

    RestaurantCounter(UUID meal, Port pantry, HolderLookup.Provider lookup, Path journal,
                      ToIntFunction<ItemStack> denomination, Predicate<ItemStack> fresh, Predicate<ItemStack> bowl,
                      Supper.Reservation reservation) {
        this.reservation=reservation;
        this.meal=meal;
        this.pantry=pantry;
        this.lookup=lookup;
        this.denomination=denomination;
        this.fresh=fresh;
        this.bowl=bowl;
        this.journal=journal;
        tray=pantry.data().getCompound(KEY);
        if (!tray.hasUUID("Meal") || !meal.equals(tray.getUUID("Meal")) || tray.contains("Pending"))
            throw new IllegalStateException("Нет квитанции этой партии или требуется сверка");
        if (reservation==null ? tray.contains("Reservation") : !reservation.write().equals(tray.get("Reservation")))
            throw new IllegalStateException("Не совпадают заказ и бронь прилавка");
        plates=SettlementData.rows(tray,"Plates",2);
        if (plates.size()!=(reservation==null ? 2 : reservation.count())
                || plates.size()==2 && slot(0)==slot(1)) throw new IllegalStateException("Неверная партия");
        for (int i=0;i<plates.size();i++) {
            slot(i);
            var row=plates.getCompound(i);
            if (!row.contains("Expected",Tag.TAG_COMPOUND)
                    || row.contains("Receipt")!=row.hasUUID("Receipt") || row.hasUUID("Receipt")!=row.hasUUID("Buyer")
                    || row.contains("Returned") && !row.hasUUID("Buyer"))
                throw new IllegalStateException("Неверная квитанция прилавка");
            if (row.contains("Discarded") && (reservation==null || row.hasUUID("Receipt") || !row.hasUUID("Discarded")
                    || !reservation.at(i).receipt().equals(row.getUUID("Discarded"))))
                throw new IllegalStateException("Проверьте списание порции");
            if (reservation!=null && row.hasUUID("Receipt")
                    && reservation.index(row.getUUID("Buyer"),row.getUUID("Receipt"))!=i)
                throw new IllegalStateException("Перепутаны квитанции порций");
        }
    }

    UUID meal() { return meal; }
    Supper.Reservation reservation() { return reservation; }

    int soldMask() {
        return (plates.getCompound(0).hasUUID("Receipt") ? 1 : 0) | (plates.size()==2 && plates.getCompound(1).hasUUID("Receipt") ? 2 : 0);
    }

    int discardedMask() {
        return (plates.getCompound(0).hasUUID("Discarded") ? 1 : 0) | (plates.size()==2 && plates.getCompound(1).hasUUID("Discarded") ? 2 : 0);
    }

    private int slot(int i) {
        var row=plates.getCompound(i);
        int n=row.getInt("Slot");
        if (!row.contains("Slot",Tag.TAG_INT) || n<0 || n>=pantry.container().getContainerSize())
            throw new IllegalStateException("Неверная ячейка");
        return n;
    }

    private boolean available(int i) {
        var plate=plates.getCompound(i);
        if (plate.hasUUID("Receipt") || plate.hasUUID("Discarded")) return false;
        var item=pantry.container().getItem(slot(i));
        return item.getCount()==1 && plate.get("Expected").equals(item.save(lookup)) && fresh.test(item);
    }

    Restaurant.Menu open() {
        if (!tray.getBoolean("Open")) {
            if (!available(0) || plates.size()==2 && !available(1)) throw new IllegalArgumentException("Нужны обе свежие порции этой партии");
            tray.putBoolean("Open",true);
            pantry.dirty().run();
        }
        return menu();
    }

    Restaurant.Menu menu() {
        if (!tray.getBoolean("Open")) throw new IllegalStateException("Прилавок закрыт");
        int stock=0,sold=0,returned=0;
        for (int i=0;i<plates.size();i++) {
            if (available(i)) stock++;
            var plate=plates.getCompound(i);
            if (plate.hasUUID("Receipt")) sold++;
            if (plate.getBoolean("Returned")) returned++;
        }
        return new Restaurant.Menu(stock,PRICE,sold,returned);
    }

    /** The .sale fence precedes transfer. Only the matching completed plate is a sale. */
    Restaurant.Menu inspect(Function<ItemStack,ItemStack> detach) {
        if (!tray.getBoolean("Open") || tray.contains("Pending")) throw new IllegalStateException("Прилавок закрыт");
        int stock=0,sold=0,returned=0;
        UUID previous=null;
        for (int i=0;i<plates.size();i++) {
            var plate=plates.getCompound(i);
            boolean paid=plate.hasUUID("Receipt");
            boolean back=plate.getBoolean("Returned");
            var expected=plate.getCompound("Expected");
            if (expected.getString("id").isEmpty() || plate.contains("Buyer")!=paid
                    || plate.contains("Returned") && (!back || !plate.contains("Returned",Tag.TAG_BYTE)))
                throw new IllegalStateException("Повреждена запись о выдаче");
            String signature=null;
            if (paid) {
                var id=plate.getUUID("Receipt");
                if (id.equals(previous)) throw new IllegalStateException("Квитанция продублирована");
                previous=id;
                signature=plate.getUUID("Buyer")+" "+id;
                sold++;
                if (back) returned++;
            }
            verify(journal.resolve(meal+"-"+i+".sale"),signature);
            verify(journal.resolve(meal+"-"+i+".return"),back ? signature : null);
            boolean discarded=plate.hasUUID("Discarded");
            if (reservation!=null) {
                var ticket=reservation.at(i);
                verify(journal.resolve(meal+"-"+i+".discard"),discarded ? ticket.buyer()+" "+ticket.receipt() : null);
            }
            if (!paid && !discarded) {
                var item=pantry.container().getItem(slot(i));
                if (item.getCount()!=1) continue;
                var copy=detach.apply(item);
                if (expected.equals(copy.save(lookup)) && fresh.test(copy)) stock++;
            }
        }
        return new Restaurant.Menu(stock,PRICE,sold,returned);
    }

    static void confirmed(Path folder,UUID order,Supper.Reservation seats,int sales,int waste) {
        if ((sales|waste)!=seats.mask() || (sales&waste)!=0) throw new IllegalStateException("Проверьте прежнюю выдачу");
        for (int i=0;i<seats.count();i++) {
            var ticket=seats.at(i);
            String signature=ticket.buyer()+" "+ticket.receipt();
            boolean paid=(sales&(1<<i))!=0;
            verify(folder.resolve(order+"-"+i+".sale"),paid ? signature : null);
            verify(folder.resolve(order+"-"+i+".discard"),paid ? null : signature);
        }
    }

    boolean discardable(int index,Function<ItemStack,ItemStack> detach,Predicate<ItemStack> rotten) {
        if (reservation==null || index<0 || index>=plates.size()) return false;
        var plate=plates.getCompound(index);
        if (plate.hasUUID("Receipt") || plate.hasUUID("Discarded")) return false;
        var stack=pantry.container().getItem(slot(index));
        if (stack.getCount()!=1) return false;
        var actual=detach.apply(stack);
        var tag=actual.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        if (!tag.hasUUID(PORTION) || !reservation.at(index).receipt().equals(tag.getUUID(PORTION)) || tag.contains(BILL))
            return false;
        var expected=ItemStack.parse(lookup,plate.getCompound("Expected").copy()).orElse(ItemStack.EMPTY);
        // TFC can canonicalize naturally expired dates to -4. Apply the same API to both detached
        // images and compare all components, including the ticket. A premature forced rot is not proof.
        return expected.getCount()==1 && rotten.test(expected) && rotten.test(actual)
                && ItemStack.matches(expected,actual) && expected.save(lookup).equals(actual.save(lookup));
    }

    String discard(int index,Function<ItemStack,ItemStack> detach,Predicate<ItemStack> rotten) {
        if (reservation==null) throw new IllegalArgumentException("Это не заказ на двоих");
        var ticket=reservation.at(index);
        inspect(detach);
        var plate=plates.getCompound(index);
        if (plate.hasUUID("Discarded")) return "REPLAY";
        if (!discardable(index,detach,rotten)) throw new IllegalArgumentException("Не подтверждена порча заказанной порции");
        claim(journal,meal,index,ticket.buyer(),ticket.receipt(),".discard");
        plate.putUUID("Discarded",ticket.receipt());
        pantry.dirty().run();
        return "OK";
    }

    private static void verify(Path file,String signature) {
        try {
            if (signature==null && Files.notExists(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
            if (signature!=null && Files.isRegularFile(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    && Files.size(file)==signature.length() && Files.readString(file).equals(signature)) return;
        } catch (IOException | SecurityException inaccessible) {
            throw new IllegalStateException("Квитанция выдачи недоступна",inaccessible);
        }
        throw new IllegalStateException("Сверьте журнал и квитанцию прилавка");
    }

    static String key(UUID id) { return BILL+"_"+id; }

    /** NeoForge's Finish event observes the original food. Only TFC supplies the actual bowl. */
    static void eaten(CompoundTag persisted, ItemStack original) {
        var tag=original.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        if (!tag.hasUUID(BILL)) return;
        var receipt=persisted.getCompound(key(tag.getUUID(BILL)));
        if (receipt.hasUUID("Meal")) receipt.putBoolean("Eaten",true);
    }

    private int prior(UUID receipt, UUID buyer) {
        for (int i=0;i<plates.size();i++) {
            var row=plates.getCompound(i);
            if (row.hasUUID("Receipt") && receipt.equals(row.getUUID("Receipt"))) {
                if (!buyer.equals(row.getUUID("Buyer"))) throw new IllegalArgumentException("Чужая квитанция");
                return i;
            }
        }
        return -1;
    }

    private static int first(FarmInventory inventory, Predicate<ItemStack> accept) {
        for (int i=0;i<36;i++) if (accept.test(inventory.get(i))) return i;
        throw new IllegalArgumentException("Нет пустой керамической миски");
    }

    /** A retired order can receive its bowl exactly once. It can never enter the sale path again. */
    static String previous(KitchenAccess.Binding old,UUID buyer,UUID id,int sales,int waste,Port pantry,Port customer,
                           HolderLookup.Provider lookup,Path journal,ToIntFunction<ItemStack> denomination,
                           Predicate<ItemStack> bowl,boolean commit) {
        var seats=old.reservation();
        if (seats==null || seats.worker() || !old.owner().equals(buyer) || !KitchenAccess.titled(old,pantry.data())
                || customer.container()==pantry.container() || customer.data()==pantry.data()
                || customer.container().getContainerSize()<36)
            throw new IllegalArgumentException("Проверьте покупателя и прежний прилавок");
        int index=seats.index(buyer,id);
        if ((sales&(1<<index))==0) throw new IllegalArgumentException("Нет оплаченной порции");
        var meal=old.order();
        var current=pantry.data().getCompound(KEY);
        if (pantry.data().contains(KEY) && (current.contains("Pending") || !current.hasUUID("Meal")
                || meal.equals(current.getUUID("Meal"))))
            throw new IllegalStateException("Сверьте смену подноса");
        confirmed(journal,meal,seats,sales,waste);
        var file=journal.resolve(meal+"-"+index+".return");
        if (!customer.data().contains(key(id))) {
            verify(file,buyer+" "+id);
            return "REPLAY";
        }
        verify(file,null);
        var expected=new CompoundTag();
        expected.putUUID("Meal",meal);
        expected.putBoolean("Eaten",true);
        if (!expected.equals(customer.data().get(key(id))))
            throw new IllegalArgumentException("Сначала съешьте заказанный суп");
        int n=pantry.container().getContainerSize();
        var till=FarmInventory.copy(pantry.container(),n,denomination);
        var bag=FarmInventory.copy(customer.container(),36,denomination);
        try {
            till.put(bag.takeGoods(first(bag,bowl),1),0,n);
        } catch (FarmMarket.Refusal refused) {
            throw new IllegalArgumentException("Проверьте миску и место на прилавке");
        }
        if (!commit) return "AVAILABLE";
        var toStore=till.changes(pantry.container(),lookup);
        var fromBag=bag.changes(customer.container(),lookup);
        claim(journal,meal,index,buyer,id,".return");
        bag.apply(customer.container(),fromBag,lookup);
        till.apply(pantry.container(),toStore,lookup);
        customer.data().remove(key(id));
        customer.dirty().run();
        pantry.dirty().run();
        return "OK";
    }

    String transact(Port customer, UUID buyer, UUID id, boolean returning) {
        return transact(customer,buyer,id,returning,()->{});
    }

    boolean outstanding(UUID id,UUID buyer) {
        int i=prior(id,buyer);
        return i>=0 && !plates.getCompound(i).getBoolean("Returned");
    }

    /** The paid plate and its entire original TFC payload must agree, not just BILL. */
    int verifyServing(UUID buyer,UUID id,ItemStack dish,Function<ItemStack,ItemStack> detach,
                      Predicate<ItemStack> rotten,boolean expired) {
        int i=prior(id,buyer);
        if (i<0 || !outstanding(id,buyer) || dish.getCount()!=1)
            throw new IllegalStateException("Нет выданной порции");
        var expected=ItemStack.parse(lookup,plates.getCompound(i).getCompound("Expected").copy()).orElseThrow(
                ()->new IllegalStateException("Нет эталона порции"));
        var actual=detach.apply(dish);
        label(expected,id);
        if (expected.getCount()!=1 || rotten.test(expected)!=expired || rotten.test(actual)!=expired
                || !ItemStack.matches(expected,actual) || !expected.save(lookup).equals(actual.save(lookup)))
            throw new IllegalStateException("Сверьте состав, свежесть и чек выданной порции");
        return i;
    }

    private void label(ItemStack dish,UUID id) {
        CustomData.update(DataComponents.CUSTOM_DATA,dish,tag->{
            if (reservation!=null) tag.remove(PORTION);
            tag.putUUID(BILL,id);
        });
    }

    /** The actual spoiled meal, including the TFC bowl, goes back as one item. */
    void returnSpoiled(UUID buyer,UUID id,int i,UUID till,ItemStack dish,Function<ItemStack,ItemStack> detach,
                       Predicate<ItemStack> rotten,Runnable release) {
        if (verifyServing(buyer,id,dish,detach,rotten,true)!=i || tray!=pantry.data().get(KEY) || !tray.getBoolean("Open") || tray.contains("Pending")
                || pantry.data().contains(MealClaims.TILL) && (!pantry.data().hasUUID(MealClaims.TILL)
                    || !till.equals(pantry.data().getUUID(MealClaims.TILL)))
                || pantry.data().contains(MealClaims.proof(id)))
            throw new IllegalStateException("Нет подлежащей возврату порции");
        int slot=0;
        var store=pantry.container();
        while (slot<store.getContainerSize() && (!store.getItem(slot).isEmpty() || !store.canPlaceItem(slot,dish))) slot++;
        if (slot>=store.getContainerSize()) throw new IllegalArgumentException("Освободите место для испорченной порции");
        verify(journal.resolve(meal+"-"+i+".sale"),buyer+" "+id);
        verify(journal.resolve(meal+"-"+i+".return"),null);
        claim(journal,meal,i,buyer,id,".spoiled-"+till);
        claim(journal,meal,i,buyer,id,".return");
        tray.putUUID("Pending",id);
        pantry.dirty().run();
        release.run();
        store.setItem(slot,dish);
        pantry.data().putUUID(MealClaims.TILL,till);
        pantry.data().putUUID(MealClaims.proof(id),meal);
        plates.getCompound(i).putBoolean("Returned",true);
        tray.remove("Pending");
        pantry.dirty().run();
    }

    static void verifiedReturn(Path journal,UUID meal,int i,UUID buyer,UUID id,UUID till) {
        String signature=buyer+" "+id;
        verify(journal.resolve(meal+"-"+i+".sale"),signature);
        verify(journal.resolve(meal+"-"+i+".return"),signature);
        verify(journal.resolve(meal+"-"+i+".spoiled-"+till),signature);
    }

    String transact(Port customer, UUID buyer, UUID id, boolean returning, Runnable checkpoint) {
        if (tray!=pantry.data().get(KEY) || !tray.getBoolean("Open") || tray.contains("Pending")
                || customer.container()==pantry.container()
                || customer.container().getContainerSize()<36 || customer.data()==pantry.data())
            throw new IllegalStateException("Проверьте прилавок и инвентарь");
        int reserved=reservation==null ? -1 : reservation.index(buyer,id);
        int i=prior(id,buyer);
        if (i>=0 && (!returning || plates.getCompound(i).getBoolean("Returned"))) return "REPLAY";
        if (returning && i<0) throw new IllegalArgumentException("Не найдена покупка");
        var bill=customer.data().getCompound(key(id));
        if (returning) {
            if (!bill.hasUUID("Meal") || !meal.equals(bill.getUUID("Meal")) || !bill.getBoolean("Eaten"))
                throw new IllegalArgumentException("Сначала съешьте заказанный суп");
        } else {
            if (customer.data().contains(key(id))) throw new IllegalArgumentException("Номер покупки занят");
            i=reserved>=0 ? reserved : available(0) ? 0 : available(1) ? 1 : -1;
            if (i<0 || reserved>=0 && !available(i)) throw new IllegalArgumentException("Свежих порций нет");
        }
        int n=pantry.container().getContainerSize();
        var till=FarmInventory.copy(pantry.container(),n,denomination);
        var bag=FarmInventory.copy(customer.container(),36,denomination);
        try {
            if (returning) {
                till.put(bag.takeGoods(first(bag,bowl),1),0,n);
            } else {
                var dish=till.takeGoods(slot(i),1);
                label(dish,id);
                if (reservation==null || reservation.replacementFor()==null) bag.pay(0,till,0,PRICE,true);
                bag.put(dish,0,36);
            }
        } catch (FarmMarket.Refusal refused) {
            throw new IllegalArgumentException("NO_CHANGE".equals(refused.getMessage())
                    ? "Не хватает монет или сдачи" : "Нет места для еды, монет или миски");
        }
        var a=till.changes(pantry.container(),lookup);
        var b=bag.changes(customer.container(),lookup);
        var plate=plates.getCompound(i);
        // Durable fence per physical serving and operation. Never retry a split player/chunk save.
        claim(journal,meal,i,buyer,id,returning ? ".return" : ".sale");
        checkpoint.run();
        tray.putUUID("Pending",id);
        pantry.dirty().run();
        if (returning) {
            bag.apply(customer.container(),b,lookup);
            till.apply(pantry.container(),a,lookup);
            customer.data().remove(key(id));
            plate.putBoolean("Returned",true);
        } else {
            till.apply(pantry.container(),a,lookup);
            bag.apply(customer.container(),b,lookup);
            plate.putUUID("Receipt",id);
            plate.putUUID("Buyer",buyer);
            bill.putUUID("Meal",meal);
            customer.data().put(key(id),bill);
        }
        customer.dirty().run();
        tray.remove("Pending");
        pantry.dirty().run();
        return "OK";
    }

    private static void claim(Path folder, UUID meal, int index, UUID buyer, UUID id, String action) {
        try {
            Files.createDirectories(folder);
            String filename=meal+"-"+index+action;
            Files.writeString(folder.resolve(filename),buyer+" "+id,StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE,StandardOpenOption.SYNC);
        } catch (IOException failure) {
            throw new IllegalStateException("Проверьте прежнюю квитанцию прилавка и сохранение",failure);
        }
    }
}
