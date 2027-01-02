package frontier;

import frontier.CellarJob.Delivery;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** The player keeps every manual slice. Closing a lost wheel only retires the old delivery. */
final class CellarReview {
    private static final String CHANGE="Обновите карточку погреба и сверьте остаток головки";
    private static final String MISSING="Головка исчезла. Подтвердите утрату в погребе";
    private static final String INACCESSIBLE="Проверьте доступ к погребу, сундуку и метку партии";
    record Offer(LandBook.Request request,UUID order,UUID wheel,int remaining,long revision,long expires,
                 WeakReference<ChestBlockEntity> chest,BlockState support) {}
    record Result(boolean missing,String status) {}
    private record Check(CheeseService service,ChestBlockEntity chest,Result result) {}

    static boolean reduced(CheeseCellar.Stage stage,int before) {
        return stage!=null && !stage.rack() && stage.count()>0 && stage.count()<before && before<=4;
    }

    private static Check inspect(Context c,Delivery d) {
        var l=c.level();
        var book=CellarJob.get(l);
        var s=d.plan.staff();
        var floor=d.plan.floor();
        var pos=floor.above();
        var chunk=CheeseBarrel.chunk(l,pos);
        require(!book.quarantined() && d.phase==CellarJob.Phase.RIPEN && book.jobs.get(s.worker())==d
                && chunk!=null && CellarJob.freeSite(c,floor) && CellarJob.freeSite(c,pos)
                && DairyAccess.permissions(l,c.actor(),null,null,floor,pos),INACCESSIBLE);
        var chest=DairyAccess.station(c,s.work());
        require(d.stamped(chest),INACCESSIBLE);
        var service=book.services.get(s.worker());
        if (service==null) {
            require(book.services.size()<CellarJob.LIMIT,CHANGE);
            service=new CheeseService(book,s);
        }
        require(service.staff.equals(s),CHANGE);
        service.verify(chest);
        var block=CheeseCellar.counter(l,floor);
        var stage=CheeseCellar.marked(block,d.id)?CheeseCellar.stage(block.getBlockState()):null;
        if (stage==null) {
            if (!chunk.getBlockState(pos).isAir() || chunk.getBlockEntity(pos,
                    net.minecraft.world.level.chunk.LevelChunk.EntityCreationType.CHECK)!=null)
                return new Check(service,chest,new Result(false,"Другая метка или блок. Проверьте место головки в погребе"));
            if (service.busy()) return new Check(service,chest,new Result(false,"Головки нет. Дождитесь возврата ножа и сдачи груза"));
            return new Check(service,chest,new Result(true,MISSING));
        }
        String status=null;
        if (stage.rack()) status="Снимите стойку и проверьте остаток головки";
        else if (stage.count()>d.remaining) status="Порций больше, чем в журнале. Проверьте головку";
        else {
            if (reduced(stage,d.remaining)) {
                if (service.busy()) return new Check(service,chest,new Result(false,"Сыровар завершает рейс. Обновите погреб после возврата"));
                book.checkStation(s);
                service.observed(chest,d,stage);
            }
            if (stage.count()<4 && stage.age().equals("fresh"))
                status="Свежая гауда после среза не созреет. Осталось "+stage.count()+". Снимите вручную";
        }
        return new Check(service,chest,new Result(false,status));
    }

    static Result observe(Context c,Delivery d) {
        try {return inspect(c,d).result;}
        catch (IllegalStateException | IllegalArgumentException blocked) {return new Result(false,INACCESSIBLE);}
    }

    // Ordinary work shift, including periods with no demand. Avoid resolving the entire station on an unchanged wheel.
    static void tick(ServerLevel l,Delivery d) {
        if (d==null || d.phase!=CellarJob.Phase.RIPEN) return;
        var block=CheeseCellar.counter(l,d.plan.floor());
        if (!CheeseCellar.marked(block,d.id) || !reduced(CheeseCellar.stage(block.getBlockState()),d.remaining)) return;
        var s=d.plan.staff();
        var owner=l.players().stream().filter(p->s.owner().equals(p.getUUID())).findFirst().orElse(null);
        if (owner==null) return;
        try {observe(LandFoundation.context(owner,s.core()),d);}
        catch (IllegalStateException | IllegalArgumentException unavailable) { /* defer to the next visit */ }
    }

    static void page(Context c,LandBook.Request q,CompoundTag out,FactoriaCoreMenu menu,Offer offer,UUID worker) {
        var l=c.level();
        var book=CellarJob.get(l);
        var d=book.jobs.get(worker);
        require(d!=null && q.id().equals(worker) && d.plan.staff().equals(MilkRoute.staff(c,worker))
                && d.plan.staff().work().equals(q.first()) && d.plan.floor().equals(q.last())
                && (q.action()==CHEESE_QUOTE || q.action()==CHEESE_ASSIGN),CHANGE);
        var check=inspect(c,d);
        require(check.result.missing,CHANGE);
        var service=check.service;
        var support=l.getBlockState(q.last());
        out.putBoolean("Cellar",true);
        out.putLong("Floor",q.last().asLong());
        out.putUUID("Order",d.id);
        out.putUUID("WheelOrder",d.plan.wheel());
        if (q.action()==CHEESE_QUOTE) {
            require(q.revision()==0,CHANGE);
            long nonce;
            do nonce=UUID.randomUUID().getLeastSignificantBits(); while (nonce==0);
            var sign=new LandBook.Request(q.menu(),CHEESE_ASSIGN,q.center(),q.first(),q.last(),worker,nonce,4);
            menu.lossOffer=new Offer(sign,d.id,d.plan.wheel(),d.remaining,service.revision,l.getGameTime()+1200,
                    new WeakReference<>(check.chest),support);
            out.putString("Phase",d.phase.name());
            out.putString("Status",MISSING);
            out.putBoolean("Lost",true);
            out.putInt("Remaining",d.remaining);
            out.putLong("Signature",nonce);
            out.putString("Estimate","Последний остаток по журналу — "+d.remaining+" из 4. Закрыть партию безвозвратно. "
                    +"Сыр не вернётся, заказы и норма запаса сохранятся.");
        } else {
            require(offer!=null && offer.request.equals(q) && offer.order.equals(d.id)
                    && offer.wheel.equals(d.plan.wheel()) && offer.remaining==d.remaining && offer.revision==service.revision
                    && offer.expires>l.getGameTime() && offer.chest.get()==check.chest && offer.support==support,CHANGE);
            book.checkStation(d.plan.staff());
            service.observed(check.chest,d,null);
            out.putBoolean("Cleared",true);
            out.putLong("Confirmed",q.revision());
        }
    }
}
