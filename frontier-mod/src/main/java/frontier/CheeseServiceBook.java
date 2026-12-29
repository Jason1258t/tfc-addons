package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import static frontier.CheeseService.CHANGE;
import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** The owner signs one edit against a snapshot. Later dispatch uses current demand and the physical stock. */
final class CheeseServiceBook {
    record Offer(Request request,long nonce,long expires,long revision,UUID batch,int remaining,
                 int stock,DiningRoom.Counter point,WeakReference<ChestBlockEntity> chest) {}
    static boolean accepts(int choice) {return choice==3 || choice>=10 && choice<=34 && choice%10<=4;}
    private static String estimate(int choice,BlockPos dest) {
        if (choice<20) return "Поддерживать запас · "+(choice-10)+" порц. в ячейках 9–12. Сначала кухня и личные заказы. Излишки останутся в сундуке";
        if (choice==20) return "Отозвать невыполненный остаток личного заказа";
        if (choice==30) return "Отозвать остаток заказа кухни "+dest.toShortString()+". Порция в пути вернётся в запас";
        if (choice<30) return "Выдать владельцу "+(choice-20)+" порц. в ячейки 13–16. Сначала использовать готовый запас";
        return "Передать на прилавок "+dest.toShortString()+" · "+(choice-30)+" порц. без оплаты. Этот заказ идёт первым";
    }
    static void page(Context c,Request q,CompoundTag out,FactoriaCoreMenu menu,Offer offer,UUID worker) {
        var l=c.level();
        var book=CellarJob.get(l);
        require(!book.quarantined(),"Сверьте журнал погреба");
        var staff=MilkRoute.staff(c,worker);
        require(staff.work().equals(q.first()),CHANGE);
        book.checkStation(staff);
        var chest=DairyAccess.station(c,staff.work());
        var delivery=book.jobs.get(worker);
        if (delivery!=null && delivery.phase==CellarJob.Phase.RIPEN) CellarReview.observe(c,delivery);
        var service=book.services.get(worker);
        if (service==null) service=new CheeseService(book,staff);
        require(staff.equals(service.staff),CHANGE);
        var stock=CheeseService.stock(l,chest);
        var current=service.wheel();
        UUID batch=current==null?LandBook.NONE:current.id;
        int choice=q.choice();
        if (q.action()==CHEESE_LIST) {
            require(choice==3 && q.first().equals(q.last()) && q.id().equals(LandBook.NONE) && q.revision()==0,CHANGE);
        } else {
            require(choice!=3 && worker.equals(q.id()) && service.phase!=CheeseService.Phase.HELD,CHANGE);
            if (choice!=20 && choice!=30 && choice!=10) {
                var npc=CheeseJob.employee(c,staff);
                require(DairyAccess.permissions(l,c.actor(),npc,null,staff.work()),"Проверьте доступ к рабочему сундуку");
            }
            service.verify(chest);
            var after=service.demand.edit(choice);
            var point=service.counter;
            if (choice>30) {
                point=CheeseCounter.find(c,q.last());
                require(point!=null && !q.last().equals(staff.work()),"Укажите открытый прилавок своего поселения");
                require(staff.work().closerThan(q.last(),ResidentRoutinePolicy.get().maxRouteDistance),
                        "Прилавок слишком далеко от сыроварни");
            } else if (choice==30) require(point!=null && point.store().equals(q.last()),CHANGE);
            else require(staff.work().equals(q.last()),CHANGE);
            out.putInt("Choice",choice);
            out.putLong("Destination",q.last().asLong());
            if (q.action()==CHEESE_QUOTE) {
                require(q.revision()==0,CHANGE);
                long nonce;
                do nonce=UUID.randomUUID().getLeastSignificantBits(); while (nonce==0);
                var sign=new Request(q.menu(),CHEESE_ASSIGN,q.center(),q.first(),q.last(),worker,nonce,choice);
                menu.serviceOffer=new Offer(sign,nonce,l.getGameTime()+1200,service.revision,batch,service.remaining(),
                        stock.count(),point,new WeakReference<>(chest));
                out.putLong("Signature",nonce);
                out.putString("Estimate",estimate(choice,q.last()));
            } else {
                require(q.action()==CHEESE_ASSIGN && offer!=null && offer.request.equals(q)
                        && offer.expires>l.getGameTime() && offer.revision==service.revision
                        && offer.batch.equals(batch) && offer.remaining==service.remaining()
                        && offer.stock==stock.count() && java.util.Objects.equals(offer.point,point)
                        && offer.chest.get()==chest && (book.services.containsKey(worker) || book.services.size()<CellarJob.LIMIT),CHANGE);
                service.change(after,choice==30?null:point,chest);
                book.services.put(worker,service);
                out.putLong("Confirmed",offer.nonce);
            }
        }
        out.putBoolean("Service",true);
        out.putInt("Goal",service.demand.goal());
        out.putInt("Kitchen",service.demand.kitchen());
        out.putInt("Personal",service.demand.personal());
        out.putInt("Stock",stock.count());
        out.putInt("Remaining",service.remaining());
        out.putString("Status",service.status(l,stock));
        if (service.counter!=null) {
            out.putLong("Store",service.counter.store().asLong());
            out.putUUID("Seal",service.counter.seal());
        }
        var counters=new ListTag();
        for (var point:DiningRoom.list(l,c.town().id())) {
            if (!point.equals(CheeseCounter.find(c,point.store()))) continue;
            var row=new CompoundTag();
            row.putLong("Store",point.store().asLong());
            row.putUUID("Seal",point.seal());
            counters.add(row);
        }
        out.put("Counters",counters);
    }
}
