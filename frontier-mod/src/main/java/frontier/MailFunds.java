package frontier;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import static frontier.Territory.require;

/** The purse contains the actual coins. The till earns them only on successful delivery. */
final class MailFunds {
    static final int FEE=8;
    private MailFunds() {}

    record Change(Container container,FarmInventory plan,ListTag diff,HolderLookup.Provider lookup) {
        void apply() { plan.apply(container,diff,lookup); }
    }
    record Reservation(Change customer,Change till,List<ItemStack> coins) {
        void apply() { customer.apply(); till.apply(); }
    }

    static Reservation plan(Container buyer,Container till,int total,HolderLookup.Provider lookup,
                            ToIntFunction<ItemStack> denomination) {
        require(buyer!=till && buyer.getContainerSize()>=36 && total>0,"Проверьте кассу и инвентарь");
        var bag=FarmInventory.copy(buyer,36,denomination);
        var cash=FarmInventory.copy(till,till.getContainerSize(),denomination);
        var purse=new FarmInventory(9,denomination);
        try {
            // Give change from the register if possible, then isolate the exact physical amount.
            try { bag.pay(0,purse,0,total,false); }
            catch (FarmMarket.Refusal unavailable) {
                if (!"NO_CHANGE".equals(unavailable.getMessage())) throw unavailable;
                bag.pay(0,cash,0,total,true);
                cash.pay(0,purse,0,total,false);
            }
        } catch (FarmMarket.Refusal refused) {
            throw new IllegalArgumentException("Для доставки подготовьте "+total+" spur без сдачи и место для монет");
        }
        var result=new ArrayList<ItemStack>();
        for (int i=0;i<9;i++) if (!purse.get(i).isEmpty()) result.add(purse.get(i));
        require(purse.balance(0)==total,"Сверьте резерв");
        return new Reservation(new Change(buyer,bag,bag.changes(buyer,lookup),lookup),
                new Change(till,cash,cash.changes(till,lookup),lookup),List.copyOf(result));
    }

    record Proceeds(Change kitchen,Change transport) {
        void apply() {
            kitchen.apply();
            if (transport!=null) transport.apply();
        }
    }

    /** Plan both physical credits before claiming the one-use sale. Null treasury means restaurant crew. */
    static Proceeds proceeds(Container till,Container treasury,List<ItemStack> coins,int price,
                             HolderLookup.Provider lookup) {
        require(till!=treasury && price>0,"Нужны раздельные кассы");
        long value=0;
        for (var item:coins) {
            int d=Restaurant.denomination(item);
            require(d>=0 && !item.isEmpty() && item.getCount()<=item.getMaxStackSize(),"Проверьте монеты доставки");
            value+=PayrollPlan.VALUES[d]*item.getCount();
        }
        require(value==(long)price+FEE,"Сверьте сумму доставки");
        if (treasury==null) return new Proceeds(insert(till,till.getContainerSize(),coins,lookup),null);
        var kitchen=FarmInventory.copy(till,till.getContainerSize(),Restaurant::denomination);
        var transport=FarmInventory.copy(treasury,treasury.getContainerSize(),Restaurant::denomination);
        long before=kitchen.balance(0), town=transport.balance(0);
        try {
            var purse=new FarmInventory(9,Restaurant::denomination);
            for (var item:coins) purse.put(item.copy(),0,9);
            // Split the actual payment first. A nearly full till need only fit the meal price.
            try {
                purse.pay(0,transport,0,FEE,false);
                purse.pay(0,kitchen,0,price,false);
            } catch (FarmMarket.Refusal notExact) {
                kitchen=FarmInventory.copy(till,till.getContainerSize(),Restaurant::denomination);
                transport=FarmInventory.copy(treasury,treasury.getContainerSize(),Restaurant::denomination);
                for (var item:coins) kitchen.put(item.copy(),0,till.getContainerSize());
                kitchen.pay(0,transport,0,FEE,true);
            }
        } catch (FarmMarket.Refusal unavailable) {
            throw new IllegalArgumentException("Для оплаты рейса нужны место и размен в кассе кухни и казне");
        }
        require(kitchen.balance(0)==before+price && transport.balance(0)==town+FEE,"Сверьте выручку за рейс");
        return new Proceeds(new Change(till,kitchen,kitchen.changes(till,lookup),lookup),
                new Change(treasury,transport,transport.changes(treasury,lookup),lookup));
    }

    static Change insert(Container target,int size,List<ItemStack> stacks,HolderLookup.Provider lookup) {
        var image=FarmInventory.copy(target,size,Restaurant::denomination);
        try {
            for (var item:stacks) image.put(item.copy(),0,size);
        } catch (FarmMarket.Refusal full) {
            throw new IllegalArgumentException("Освободите место для получения");
        }
        return new Change(target,image,image.changes(target,lookup),lookup);
    }

    static ListTag save(List<ItemStack> items,HolderLookup.Provider lookup) {
        var list=new ListTag();
        for (var item:items) list.add(item.save(lookup));
        return list;
    }

    static List<ItemStack> read(CompoundTag n,String key,int total,HolderLookup.Provider lookup) {
        var list=new ArrayList<ItemStack>();
        long sum=0;
        for (var tag:SettlementData.rows(n,key,9)) {
            var stack=ItemStack.parse(lookup,tag).orElseThrow();
            int d=Restaurant.denomination(stack);
            require(d>=0 && stack.getCount()<=stack.getMaxStackSize(),"Сверьте монеты резерва");
            sum+=PayrollPlan.VALUES[d]*stack.getCount();
            list.add(stack);
        }
        require(sum==total,"Сумма резерва изменилась");
        return List.copyOf(list);
    }
}
