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
