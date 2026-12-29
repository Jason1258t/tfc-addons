package frontier;

import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.Territory.require;

/** One menu view per customer. Clicks carry no mutable coordinates, price or buyer supplied by the client. */
final class PizzaMenu {
    private static final WeakHashMap<ServerPlayer,Offer> OFFERS=new WeakHashMap<>();
    private record Offer(UUID nonce,String world,long until,PizzaTicket.Menu menu,PizzaTicket ticket) {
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
                && (box.getPersistentData().contains(PizzaTicket.SIGN) || box.getPersistentData().contains(PizzaTicket.ACTIVE));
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
            var run=PizzaOrders.get(l).at(store);
            boolean posted=data.contains(PizzaTicket.SIGN);
            if (!posted && run==null && !owner) return Component.empty();
            var menu=run!=null?run.menu:posted?PizzaTicket.Menu.read(data.getCompound(PizzaTicket.SIGN))
                    :PizzaTicket.discover(actor,point);
            require(point.equals(menu.point()),"Сверьте именной прилавок");
            var offer=new Offer(UUID.randomUUID(),l.dimension().location().toString(),l.getGameTime()+1200,
                    menu,run==null?null:run.ticket);
            OFFERS.put(actor,offer);
            out.append(" · "+menu.price()+" spur за целую при получении");
            if (run!=null) {
                if (!owner && !run.ticket.buyer().equals(actor.getUUID())) return out.append(" · кухня занята");
                require(run.matches(box),"Сверьте заказ на прилавке");
                out.append("\n"+run.status());
                boolean buyer=run.ticket.buyer().equals(actor.getUUID());
                if (buyer) out.append(" · чек …"+run.ticket.receipt().toString().substring(28));
                if (run.phase==PizzaOrders.Phase.READY && !run.onTray(box)) {
                    out.append(" · проверьте блюдо и номер чека на прилавке");
                } else if (run.expired(l,box)) {
                    out.append(" · испортилась, оплаты нет");
                    if (owner) out.append(button(offer,"Списать без оплаты","discard"));
                } else if (buyer && run.phase==PizzaOrders.Phase.READY)
                    out.append(button(offer,"Забрать за "+menu.price()+" spur","collect"));
                if (run.phase==PizzaOrders.Phase.PICKUP) out.append(button(offer,"Отменить заказ","cancel"));
                out.append(button(offer,"Обновить","view"));
            } else if (posted) {
                if (owner) out.append(button(offer,"Снять с меню","hide"));
                if (KitchenJob.cooking(l,point.cook(),store)) return out.append(" · повар занят");
                out.append(button(offer,"Заказать пиццу","order"));
            } else {
                out.append("\nЧаша "+menu.bowl().toShortString()+" · печь "+menu.top().below().toShortString());
                out.append(button(offer,"Включить в меню для посетителей","post"));
            }
            return out;
        } catch (IllegalStateException | IllegalArgumentException unavailable) {
            return out.append(" · "+(owner?unavailable.getMessage():"заказ временно недоступен"));
        }
    }

    static Component act(ServerPlayer actor,UUID nonce,String action) {
        var l=actor.serverLevel();
        var offer=OFFERS.get(actor);
        require(offer!=null && offer.valid(nonce,l.dimension().location().toString(),l.getGameTime()),
                "Обновите меню у прилавка");
        OFFERS.remove(actor);
        var menu=offer.menu();
        var point=menu.point();
        var box=PizzaTicket.nearby(actor,point);
        var data=box.getPersistentData();
        var book=PizzaOrders.get(l);
        var run=book.at(point.store());
        if (action.equals("view")) return page(actor,point.store());
        require(run==null?offer.ticket()==null:run.ticket.equals(offer.ticket()),"Заказ изменился. Обновите меню");
        if (action.equals("post") || action.equals("hide")) {
            require(point.owner().equals(actor.getUUID()) && run==null && !data.contains(PizzaTicket.ACTIVE),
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
        } else if (action.equals("order")) {
            require(run==null && menu.price()==PizzaTicket.PRICE,"Обновите меню кухни");
            book.order(actor,menu);
        } else {
            require(run!=null,"Проверьте номер заказа");
            if (action.equals("discard")) {
                run.discard(actor);
                return Component.literal("Пицца списана без оплаты. Испорченное блюдо осталось в сундуке.");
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
