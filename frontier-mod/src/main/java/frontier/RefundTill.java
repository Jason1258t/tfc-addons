package frontier;

import java.util.function.ToIntFunction;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;

/** Uses the same exact exchange as the market. No minting, automatic change or treasury fallback. */
final class RefundTill {
    static final String STAMP="FrontierLastMealRefund";
    private RefundTill() {}

    static boolean settle(RefundJournal journal,String signature,FarmStore.Port seller,
                          HolderLookup.Provider lookup,ToIntFunction<ItemStack> denomination,Runnable credit) {
        journal.due(signature);
        var cash=seller.container();
        if (seller.data().contains(STAMP) && (!seller.data().hasUUID(STAMP)
                || journal.receipt().equals(seller.data().getUUID(STAMP))))
            throw new IllegalStateException("Сверьте последнюю выплату из кассы");
        var from=FarmInventory.copy(cash,cash.getContainerSize(),denomination);
        var money=new FarmInventory(cash.getContainerSize(),denomination);
        try {
            from.pay(0,money,0,RestaurantCounter.PRICE,false);
        } catch (FarmMarket.Refusal unavailable) {
            if ("NO_CHANGE".equals(unavailable.getMessage())) return false;
            throw new IllegalStateException("Проверьте монеты кассы",unavailable);
        }
        var changes=from.changes(cash,lookup);
        if (changes.isEmpty() || money.balance(0)!=RestaurantCounter.PRICE)
            throw new IllegalStateException("Проверьте сумму возмещения");
        journal.debit(signature);
        from.apply(cash,changes,lookup);
        seller.stamp(STAMP,journal.receipt());
        credit.run();
        return true;
    }
}
