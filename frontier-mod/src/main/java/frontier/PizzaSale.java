package frontier;

import frontier.FarmStore.Port;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.ToIntFunction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import static frontier.Territory.require;

/** No bowl or worker wage account. One physical whole pizza, one buyer and one durable sale fence. */
final class PizzaSale {
    static final String ID="FrontierPizzaReceipt", LAST="FrontierLastPizza";
    private PizzaSale() {}

    static void stamp(ItemStack dish,PizzaTicket ticket) {
        CustomData.update(DataComponents.CUSTOM_DATA,dish,n->{
            require(!n.contains(ID),"Блюдо уже выдано");
            n.putUUID(ID,ticket.receipt());
        });
    }

    static boolean labelled(ItemStack stack,UUID receipt) {
        if (stack.getCount()!=1) return false;
        var label=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        return label.hasUUID(ID) && receipt.equals(label.getUUID(ID));
    }

    static void pay(PizzaTicket ticket,UUID buyer,UUID receipt,int price,Port store,int slot,Port customer,
                    HolderLookup.Provider lookup,ToIntFunction<ItemStack> denomination,Path folder,
                    java.util.function.Predicate<ItemStack> matches,Runnable begin) {
        require(slot>=0 && slot<store.container().getContainerSize(),"Сверьте ячейку");
        pay(ticket,buyer,receipt,price,store,customer,lookup,denomination,folder,matches,begin,
                till->till.takeGoods(slot,1));
    }

    // Prepare the actual serving on a detached inventory. No live storage mutation before the sale fence.
    static void pay(PizzaTicket ticket,UUID buyer,UUID receipt,int price,Port store,Port customer,
                    HolderLookup.Provider lookup,ToIntFunction<ItemStack> denomination,Path folder,
                    java.util.function.Predicate<ItemStack> matches,Runnable begin,
                    java.util.function.Function<FarmInventory,ItemStack> take) {
        var box=store.container();
        var inventory=customer.container();
        require(ticket.buyer().equals(buyer) && ticket.receipt().equals(receipt) && ticket.menu().price()==price
                && inventory.getContainerSize()>=36 && inventory!=box
                && customer.data()!=store.data(),"Чек выдан другому покупателю или цена изменилась");
        var till=FarmInventory.copy(box,box.getContainerSize(),denomination);
        var bag=FarmInventory.copy(inventory,36,denomination);
        try {
            var actual=take.apply(till);
            require(labelled(actual,receipt) && matches.test(actual),"Сверьте свежесть, состав и номер блюда");
            bag.pay(0,till,0,price,true);
            bag.put(actual,0,36);
        } catch (FarmMarket.Refusal unavailable) {
            throw new IllegalArgumentException("NO_CHANGE".equals(unavailable.getMessage())
                    ?"Не хватает монет или сдачи":"Освободите место для пиццы и монет");
        }
        var a=till.changes(box,lookup);
        var b=bag.changes(inventory,lookup);
        var bill=ticket.write();
        bill.putInt("Paid",price);
        RestaurantCounter.verify(folder.resolve(ticket.order()+"-0.dispatch"),null);
        RestaurantCounter.verify(folder.resolve(ticket.order()+"-0.discard"),null);
        RestaurantCounter.claim(folder,ticket.order(),0,buyer,receipt,".sale");
        begin.run();
        till.apply(box,a,lookup);
        bag.apply(inventory,b,lookup);
        store.data().put(LAST,bill.copy());
        customer.data().put(LAST,bill);
        store.dirty().run();
        customer.dirty().run();
    }
}
