package frontier;

import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.Territory.require;

/** One menu view per customer. Clicks carry no mutable coordinates, price or buyer supplied by the client. */
final class PizzaMenu {
    private static final WeakHashMap<ServerPlayer,List<Offer>> OFFERS=new WeakHashMap<>();
    private record Offer(UUID nonce,String world,long until,PizzaTicket.Menu menu,PizzaTicket ticket,int shelf,int fridge,UUID address) {
        boolean valid(UUID id,String dimension,long now) {
            return nonce.equals(id) && world.equals(dimension) && now<until;
        }
    }

    private PizzaMenu() {}

    private static Component button(Offer offer,String label,String action) {
        return SupperMenu.click(label,"/frontier-supper pizza "+action+" "+offer.nonce());
    }

    static boolean visible(ServerPlayer actor,BlockPos store) {
        var l=actor.serverLevel();
        var point=DiningRoom.registered(l,store);
        return point!=null && l.getBlockEntity(store) instanceof ChestBlockEntity box
                && (box.getPersistentData().contains(PizzaTicket.SIGN) || box.getPersistentData().contains(PizzaTicket.ACTIVE)
                    || box.getPersistentData().contains(PizzaOrders.STORED));
    }

    static Component page(ServerPlayer actor,BlockPos store) {
        var l=actor.serverLevel();
        OFFERS.remove(actor);
        var point=DiningRoom.registered(l,store);
        if (point==null) return Component.empty();
        boolean owner=point.owner().equals(actor.getUUID());
        MutableComponent out=Component.literal("Пицца с гаудой");
        try {
            var box=PizzaTicket.nearby(actor,point);
            var data=box.getPersistentData();
            var book=PizzaOrders.get(l);
            var run=book.at(store);
            var stored=book.waiting(store);
            boolean posted=data.contains(PizzaTicket.SIGN);
            if (!posted && run==null && stored.isEmpty() && !owner) return Component.empty();
            var menu=run!=null?run.menu:posted?PizzaTicket.Menu.read(data.getCompound(PizzaTicket.SIGN))
                    :!stored.isEmpty()?stored.getFirst().menu:PizzaTicket.discover(actor,point);
            require(point.equals(menu.point()) && book.consistent(box),"Сверьте именной прилавок и журнал заказов");
            var offers=new ArrayList<Offer>();
            String world=l.dimension().location().toString();
            long until=l.getGameTime()+1200;
            var mail=MailRoutes.get(l);
            var address=mail.quarantined()?null:mail.address(actor.getUUID(),point.town());
            UUID destination=address!=null && address.free() && mail.incoming(address.seal)==null
                    && address.pos.getY()==store.getY()?address.seal:null;
            var offer=new Offer(UUID.randomUUID(),world,until,menu,run==null?null:run.ticket,-1,-1,destination);
            offers.add(offer);
            out.append(" · "+menu.price()+" spur за целую при получении");
            boolean waiting=false;
            int shelf=owner && !stored.isEmpty()?PizzaKeeping.available(actor,point,false):-1;
            int fridge=owner && !stored.isEmpty()?PizzaKeeping.available(actor,point,true):-1;
            for (var ready:stored) {
                boolean buyer=ready.ticket.buyer().equals(actor.getUUID());
                if (!owner && !buyer) continue;
                waiting|=buyer;
                var claim=new Offer(UUID.randomUUID(),world,until,ready.menu,ready.ticket,shelf,fridge,destination);
                offers.add(claim);
                out.append("\nЧек …"+ready.ticket.receipt().toString().substring(28)+" · "+ready.location());
                if (mail.assigned(ready.ticket.receipt())) {
                    out.append(" · доставка · "+(mail.quarantined()?"сверьте почту":mail.trips.get(ready.ticket.receipt()).label()));
                    continue;
                }
                if (!ready.onTray(box)) out.append(" · сверьте блюдо и чек");
                else if (ready.expired(l,box)) {
                    out.append(" · испортилась, оплаты нет");
                    if (owner) out.append(button(claim,"Списать без оплаты","discard"));
                } else {
                    if (buyer) out.append(button(claim,"Забрать за "+ready.menu.price()+" spur","collect"));
                    else out.append(" · ждёт покупателя");
                    if (buyer && destination!=null) out.append(button(claim,"Доставить · +"+MailFunds.FEE+" spur","ship"));
                    if (shelf>=0 && ready.slot<PizzaKeeping.CHEST)
                        out.append(button(claim,"На полку "+PizzaKeeping.shelf(store,shelf).toShortString(),"shelve"));
                    if (fridge>=0 && ready.slot<PizzaKeeping.CHEST)
                        out.append(button(claim,"В "+PizzaKeeping.label(store,fridge),"chill"));
                }
            }
            if (run!=null) {
                boolean buyer=run.ticket.buyer().equals(actor.getUUID());
                if (owner || buyer) {
                    out.append("\n"+run.status());
                    if (buyer) out.append(" · чек …"+run.ticket.receipt().toString().substring(28));
                    if (run.phase==PizzaOrders.Phase.PICKUP) out.append(button(offer,"Отменить заказ","cancel"));
                } else if (!waiting) out.append(" · кухня занята");
            } else if (posted) {
                if (owner && stored.isEmpty()) out.append(button(offer,"Снять с меню","hide"));
                if (mail.ordered(actor.getUUID())) out.append(" · проверьте доставку в почтовом ящике");
                else if (!waiting) {
                    if (KitchenJob.cooking(l,point.cook(),store)) out.append(" · повар занят");
                    else {
                        out.append(button(offer,"Заказать пиццу","order"));
                        if (destination!=null) out.append(button(offer,"С доставкой · резерв "+menu.price()+" + "+MailFunds.FEE+" spur","order_ship"));
                        else if (address==null) out.append(" · для доставки подключите личный почтовый ящик");
                    }
                }
            } else if (stored.isEmpty()) {
                out.append("\nЧаша "+menu.bowl().toShortString()+" · печь "+menu.top().below().toShortString());
                out.append(button(offer,"Включить в меню для посетителей","post"));
            }
            if (run!=null || !stored.isEmpty()) out.append(button(offer,"Обновить","view"));
            OFFERS.put(actor,List.copyOf(offers));
            return out;
        } catch (IllegalStateException | IllegalArgumentException unavailable) {
            return out.append(" · "+(owner?unavailable.getMessage():"заказ временно недоступен"));
        }
    }

    static Component act(ServerPlayer actor,UUID nonce,String action) {
        var l=actor.serverLevel();
        var offer=OFFERS.getOrDefault(actor,List.of()).stream()
                .filter(o->o.nonce().equals(nonce)).findFirst().orElse(null);
        require(offer!=null && offer.valid(nonce,l.dimension().location().toString(),l.getGameTime()),
                "Обновите меню у прилавка");
        OFFERS.remove(actor);
        var menu=offer.menu();
        var point=menu.point();
        var box=PizzaTicket.nearby(actor,point);
        var data=box.getPersistentData();
        var book=PizzaOrders.get(l);
        var run=offer.ticket()==null?book.at(point.store()):book.find(offer.ticket());
        if (action.equals("view")) return page(actor,point.store());
        require(run==null?offer.ticket()==null:run.ticket.equals(offer.ticket()),"Заказ изменился. Обновите меню");
        if (action.equals("post") || action.equals("hide")) {
            require(point.owner().equals(actor.getUUID()) && run==null && !PizzaOrders.reserved(l,point.cook(),point.store()),
                    "Изменить свободное меню может только владелец");
            if (action.equals("post")) {
                require(!data.contains(PizzaTicket.SIGN) && menu.equals(PizzaTicket.discover(actor,point))
                        && menu.check(l,point.seal(),true).store()==box && menu.route(l),"Проверьте подход к чаше и печи");
                data.put(PizzaTicket.SIGN,menu.write());
            } else {
                require(menu.write().equals(data.get(PizzaTicket.SIGN)),"Меню изменилось");
                data.remove(PizzaTicket.SIGN);
            }
            box.setChanged();
        } else if (action.equals("order_ship") || action.equals("ship")) {
            require(offer.address()!=null,"Обновите почтовый адрес");
            boolean create=action.equals("order_ship");
            if (create) {
                require(run==null && menu.price()==PizzaTicket.PRICE,"Обновите меню кухни");
                run=book.order(actor,menu);
            }
            require(run!=null && (create || run.onTray(box)),"Проверьте готовность заказа");
            var mail=MailRoutes.get(l);
            try { mail.dispatch(actor,run,box,offer.address()); }
            catch (RuntimeException failed) {
                if (create && !mail.assigned(run.ticket.receipt())) run.cancel(actor);
                throw failed;
            }
            return Component.literal("Доставка оформлена · резерв "+menu.price()+" + "+MailFunds.FEE
                    +" spur. Курьер вручит по пути или оставит в вашем ящике. Чек "+run.ticket.receipt());
        } else if (action.equals("order")) {
            require(run==null && menu.price()==PizzaTicket.PRICE,"Обновите меню кухни");
            book.order(actor,menu);
        } else {
            require(run!=null,"Проверьте номер заказа");
            if (action.equals("shelve") || action.equals("chill")) {
                run.shelve(actor,action.equals("chill")?offer.fridge():offer.shelf());
                return page(actor,point.store());
            }
            if (action.equals("discard")) {
                run.discard(actor);
                return Component.literal("Пицца списана без оплаты. Испорченное блюдо осталось в ячейке хранения.");
            }
            if (action.equals("collect")) {
                run.collect(actor,offer.ticket().receipt(),menu.price());
                return Component.literal("Пицца с гаудой получена · "+menu.price()+" spur · чек "+run.ticket.receipt());
            }
            require(action.equals("cancel"),"Выберите действие в меню");
            run.cancel(actor);
            return Component.literal("Заказ пиццы отменён до получения продуктов. Оплаты не было.");
        }
        return page(actor,point.store());
    }
}
