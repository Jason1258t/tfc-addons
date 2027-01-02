package frontier;

import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** One signed choice for a named physical batch. The menu never exposes an inventory or accepts a worker ID. */
final class DeliveryBook {
    private DeliveryBook() {}

    record Dispatch(CourierAccess.Binding binding, WeakReference<ChestBlockEntity> from,
                    WeakReference<ChestBlockEntity> to,Tag stock,int max,UUID order,CourierJob.Phase phase) {
        boolean matches(LandBook.Request q) {
            if (!binding.receiver().equals(q.first()) || !q.first().equals(q.last())) return false;
            if (order==null) return q.action()==DELIVERY_SEND && q.choice()>0 && q.choice()<=max;
            return q.action()==DELIVERY_CANCEL && q.choice()==0
                    && (phase==CourierJob.Phase.RESERVED || phase==CourierJob.Phase.CARRYING);
        }
    }

    record Offer(UUID parcel,WarehouseCertificate seen,long until,Map<Long,Dispatch> options) {
        Dispatch choose(LandBook.Request q,WarehouseCertificate cert,long now) {
            var d=options.get(q.revision());
            require(now<until && cert==seen && parcel.equals(q.id()) && q.revision()!=0 && d!=null && d.matches(q),
                    "Заявка изменилась. Обновите список рейсов");
            return d;
        }
    }

    private static String label(String s) {
        return s.substring(0,Math.min(s.length(),120)).replaceAll("[\\p{Cntrl}§]"," ");
    }

    private static CompoundTag row(Context c,CourierAccess.Binding b,String phase) {
        var row=new CompoundTag();
        var worker=c.level().getEntity(b.worker());
        row.putString("Worker",worker==null?"Кладовщик":label(worker.getName().getString()));
        row.putLong("Source",b.source().asLong());
        row.putString("Phase",phase);
        row.putString("Item","");
        row.putString("Reason","");
        row.putInt("Count",0);
        row.putInt("Max",0);
        row.putLong("Signature",0);
        return row;
    }

    private static void sign(Map<Long,Dispatch> options,CompoundTag row,Dispatch d) {
        long signature;
        do signature=UUID.randomUUID().getLeastSignificantBits(); while (signature==0 || options.containsKey(signature));
        options.put(signature,d);
        row.putLong("Signature",signature);
    }

    private static String submit(Context c,Dispatch d,LandBook.Request q) {
        var b=d.binding();
        if (d.order()!=null) {
            var current=CourierJob.book(c.level()).owned(c.actor().getUUID(),d.order());
            require(current.b.equals(b) && current.phase()==d.phase(),"Этап рейса изменился. Проверьте груз");
            var result=CourierJob.cancel(c.actor(),d.order());
            return result.phase()==CourierJob.Phase.RETURNING?"Кладовщик возвращает груз":"Бронь снята";
        }
        var a=CourierAccess.resolve(c.level(),c.actor(),b.core(),b.worker(),b.receiver());
        require(a!=null && a.binding().equals(b) && a.source()==d.from().get() && a.receiver()==d.to().get()
                && d.stock().equals(a.source().getItem(0).saveOptional(c.level().registryAccess())),
                "Кладовщик, сундук или партия изменились. Обновите список");
        CourierJob.assign(c.actor(),b.core(),UUID.randomUUID(),b.worker(),b.receiver(),q.choice());
        return "Партия забронирована. Выдача при подходе кладовщика";
    }

    static void page(Context c,LandBook.Request q,CompoundTag out) {
        var owner=c.actor();
        require(owner.containerMenu instanceof FactoriaCoreMenu,"Откройте книгу");
        var menu=(FactoriaCoreMenu)owner.containerMenu;
        var offer=menu.deliveryOffer;
        menu.deliveryOffer=null;
        menu.supplyOffer=null;
        var town=c.town();
        var dest=q.first();
        var land=Territory.get(c.level());
        var cert=land.certificate(q.id());
        var p=land.at(dest);
        int i=cert==null?-1:cert.bins().indexOf(dest);
        require(menu.containerId==q.menu() && menu.stillValid(owner) && town.core()==menu.corePos().asLong()
                && dest.equals(q.last()) && i>=0 && WarehouseSupply.enabled(cert.bin(i))
                && p!=null && p.id().equals(q.id()) && p.owner().equals(owner.getUUID()) && p.town().equals(town.id()),
                "Выберите подключённый сундук своего склада");
        String message="";
        if (q.action()!=DELIVERY_LIST) {
            require(offer!=null,"Повторите выбор рейса");
            message=submit(c,offer.choose(q,cert,c.level().getGameTime()),q);
        }
        var rows=new ListTag();
        var options=new HashMap<Long,Dispatch>();
        var book=CourierJob.book(c.level());
        var last=book.inbound(town.id(),owner.getUUID(),dest);
        if (last!=null) {
            var row=row(c,last.b,last.phase().name());
            row.putInt("Count",last.count);
            row.putString("Reason",label(last.view(owner.getUUID()).reason()));
            if (last.phase()==CourierJob.Phase.RESERVED || last.phase()==CourierJob.Phase.CARRYING)
                sign(options,row,new Dispatch(last.b,null,null,null,0,last.id,last.phase()));
            rows.add(row);
        }
        if (!book.occupied(dest)) {
            for (var r:town.residents()) {
                var job=town.vacancy(r.vacancy());
                if (r.phase()!=SettlementRoster.Phase.HIRED || job==null || !job.role().equals("warehouse_keeper")
                        || job.work()==dest.asLong() || book.occupied(BlockPos.of(job.work()))) continue;
                try {
                    var a=CourierAccess.resolve(c.level(),owner,menu.corePos(),r.npc(),dest);
                    if (a==null) continue;
                    var row=row(c,a.binding(),"READY");
                    var goods=a.source().getItem(0);
                    var lookup=c.level().registryAccess();
                    int max=0;
                    if (!goods.isEmpty() && goods.getCount()<=goods.getMaxStackSize()) {
                        row.putString("Item",label(goods.getHoverName().getString()));
                        max=Math.min(99,goods.getCount());
                        while (max>0 && CourierOrder.space(a.receiver(),false,goods.copyWithCount(max),lookup)<0) max--;
                    }
                    if (max>0) {
                        row.putInt("Max",max);
                        sign(options,row,new Dispatch(a.binding(),new WeakReference<>(a.source()),
                                new WeakReference<>(a.receiver()),goods.save(lookup),max,null,null));
                    } else row.putString("Reason",goods.isEmpty()?"Положите товар в первую ячейку":"Нет подходящего места для груза");
                    rows.add(row);
                } catch (IllegalArgumentException|IllegalStateException unavailable) {
                    // One inaccessible workplace cannot grant rights or hide a different offer.
                }
            }
        }
        if (message.isEmpty() && options.isEmpty() && (last==null || !last.pending()))
            message=book.occupied(dest)?"Из этого сундука уже идёт отправка":
                    "Проверьте наём кладовщика, доступ к обоим сундукам и товар в первой ячейке";
        menu.deliveryOffer=new Offer(q.id(),cert,c.level().getGameTime()+1200,Map.copyOf(options));
        out.putString("Message",message);
        out.putLong("Pos",dest.asLong());
        out.putUUID("Parcel",q.id());
        out.put("Deliveries",rows);
    }
}
