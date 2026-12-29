package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** The list is informational. A signature binds one offer to one counter, physical lot and keeper. */
final class KitchenOrderBook {
    private static final String CHANGED="Условия закупки изменились. Обновите предложения";
    private KitchenOrderBook() {}

    record Offer(long signature,long expires,DiningRoom.Counter point,KitchenTrade.Quote quote,
                 UUID keeper,WeakReference<ChestBlockEntity> till,WeakReference<ChestBlockEntity> farm) {
        boolean matches(Request q,long now,DiningRoom.Counter current,KitchenTrade.Quote price,UUID worker,
                        ChestBlockEntity counter,ChestBlockEntity source) {
            return q.action()==FARM_BUY && signature!=0 && q.revision()==signature && now<expires
                    && point.store().equals(q.first()) && point.store().equals(q.center()) && point.pot().equals(q.last())
                    && quote.farmer().equals(q.id()) && quote.count()==q.choice()
                    && point.equals(current) && quote.equals(price) && keeper.equals(worker)
                    && till.get()==counter && farm.get()==source && counter!=null && source!=null;
        }
    }

    private static void offers(Context c,DiningRoom.Counter point,CompoundTag out) {
        var list=new ListTag();
        for (var person:c.town().settlers()) {
            if (c.town().independent(person.npc())==null) continue;
            try {
                var quote=KitchenTrade.quote(c.level(),point,person.npc(),1);
                var view=FarmMarket.view(c.level(),person.npc());
                var row=quote.save();
                row.putInt("Available",view.available(FreeFarmCounter.TERMS));
                list.add(row);
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                // A missing trader, an unsupported item or a held lot is not a public offer.
            }
        }
        out.put("Offers",list);
    }

    static void page(Context c,Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу поселения");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.purchaseOffer;
        menu.purchaseOffer=null;
        require(menu.containerId==q.menu() && menu.corePos().equals(c.core().getBlockPos())
                && menu.stillValid(c.actor()) && c.town().owner().equals(c.actor().getUUID())
                && SettlementService.hiringOpen(c.core()),"Откройте книгу действующего поселения");
        var l=c.level();
        var point=DiningRoom.registered(l,q.first());
        require(point!=null && point.town().equals(c.town().id()) && point.owner().equals(c.actor().getUUID())
                && point.pot().equals(q.last()) && point.store().equals(q.center()),CHANGED);
        out.putLong("Store",point.store().asLong());
        out.putLong("Pot",point.pot().asLong());
        if (q.action()==FARM_TARGET_VIEW || q.action()==FARM_TARGET_SET) {
            KitchenPurchase.target(c,point,menu,q,out);
            return;
        }
        var active=KitchenPurchase.active(c,point);
        if (q.action()==FARM_CANCEL) {
            require(q.choice()==0 && q.revision()==0 && q.id().equals(active) && KitchenPurchase.cancellable(c,point),CHANGED);
            KitchenPurchase.cancel(c,point,active);
            out.putUUID("Order",active);
            return;
        }
        if (q.action()==FARM_LIST) {
            require(q.choice()==0 && q.revision()==0 && q.id().equals(LandBook.NONE),CHANGED);
            out.putString("Status",KitchenPurchase.status(c,point));
            if (active!=null) {
                out.putUUID("Order",active);
                out.putBoolean("Cancellable",KitchenPurchase.cancellable(c,point));
                return;
            }
        }
        require(active==null,"Сначала дождитесь текущей закупки");
        require(DiningRoom.open(l,point.town(),point.cook(),point.store()),"Проверьте прилавок кухни");
        var b=new KitchenAccess.Binding(point.seal(),point.town(),point.owner(),point.cook(),point.vacancy(),
                menu.corePos(),point.pot(),point.store(),true);
        var access=KitchenAccess.check(l,b,c.actor(),true);
        require(access!=null,"Проверьте наём повара, котелок и доступ к прилавку");
        if (q.action()==FARM_LIST) {
            offers(c,point,out);
            return;
        }
        require(q.action()==FARM_BUY ? offer!=null : q.action()==FARM_QUOTE && q.revision()==0,CHANGED);
        require(c.town().independent(q.id())!=null && q.choice()>0 && q.choice()<=FreeFarmCounter.TERMS.limit(),CHANGED);
        var quote=KitchenTrade.quote(l,point,q.id(),q.choice());
        KitchenTrade.funds(access.store(),quote);
        var worker=KitchenPurchase.select(c,point,quote);
        require(worker!=null,"Для закупки нужен свободный оплаченный городской кладовщик");
        require(l.getBlockEntity(quote.work()) instanceof ChestBlockEntity,CHANGED);
        var source=(ChestBlockEntity)l.getBlockEntity(quote.work());
        var now=l.getGameTime();
        if (q.action()==FARM_BUY) {
            require(offer.matches(q,now,point,quote,worker,access.store(),source),CHANGED);
            var order=UUID.randomUUID();
            KitchenPurchase.send(c,order,point,quote,worker);
            out.putUUID("Order",order);
        } else {
            long signature=UUID.randomUUID().getLeastSignificantBits();
            menu.purchaseOffer=new Offer(signature,now+1200,point,quote,worker,
                    new WeakReference<>(access.store()),new WeakReference<>(source));
            out.putLong("Signature",signature);
            out.put("Quote",quote.save());
        }
    }
}
