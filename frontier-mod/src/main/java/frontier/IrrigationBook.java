package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;

import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** The invitation to sign exists only in this open menu. No supplies change hands on preview. */
final class IrrigationBook {
    private static final String CHANGED="Условия монтажа изменились. Снова проверьте смету";
    private IrrigationBook() {}

    record Offer(Request approval,long expires,IrrigationSite site,IrrigationBuild.Bid bid,
                 WeakReference<BlockEntity> port,WeakReference<BlockEntity> chest) {}

    static void page(Context c,Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу фактории");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.buildOffer;
        menu.buildOffer=null;
        require(menu.containerId==q.menu() && menu.corePos().equals(c.core().getBlockPos())
                && menu.stillValid(c.actor()) && SettlementService.hiringOpen(c.core()),"Откройте книгу действующей фактории");
        var l=c.level();
        var now=l.getGameTime();
        if (q.action()==BUILD_RETURN) {
            require(q.id().equals(IrrigationBuild.delivery(c)) && q.center().equals(IrrigationBuild.deliveryAnchor(c))
                    && q.first().equals(q.center()) && q.last().equals(q.center()) && q.choice()==0,CHANGED);
            var view=CourierJob.status(c.actor(),q.id());
            require((view.phase()==CourierJob.Phase.RESERVED || view.phase()==CourierJob.Phase.CARRYING)
                    && q.revision()==view.phase().ordinal(),CHANGED);
            var result=CourierJob.cancel(c.actor(),q.id());
            out.putString("Message",result.phase()==CourierJob.Phase.RETURNING?
                    "Кладовщик возвращает детали на склад. Монтаж остановлен":"Бронь снята. Монтаж остановлен");
            return;
        }
        var plan=FieldLayout.place(q.choice(),q.center());
        boolean send=q.action()==BUILD_ASSIGN;
        require(send?offer!=null && now<offer.expires && q.equals(offer.approval)
                :q.equals(LandBook.buildQuote(menu.containerId,plan)),CHANGED);
        var site=IrrigationSite.inspect(c,q.choice(),q.center());
        require(site.missing()!=0,"Линия собрана. Поручите фермеру уход за полем");
        var bid=IrrigationBuild.quote(c,site);
        var port=l.getBlockEntity(site.tank());
        var chest=l.getBlockEntity(bid.chest());
        require(port!=null && !port.isRemoved() && chest!=null && !chest.isRemoved(),CHANGED);
        if (send) {
            require(site.equals(offer.site) && bid.equals(offer.bid) && offer.port.get()==port && offer.chest.get()==chest,CHANGED);
            IrrigationBuild.send(c,site,offer.bid);
        } else {
            long nonce;
            do {nonce=UUID.randomUUID().getLeastSignificantBits();} while (nonce==0);
            var approval=new Request(q.menu(),BUILD_ASSIGN,q.center(),q.first(),q.last(),bid.worker(),nonce,q.choice());
            menu.buildOffer=new Offer(approval,now+1200,site,bid,new WeakReference<>(port),new WeakReference<>(chest));
            out.putLong("Signature",nonce);
        }
        out.putUUID("Worker",bid.worker());
        out.putInt("Trips",bid.supply().trips().size());
        out.putInt("PipesDelivery",bid.supply().pipes());
        out.putInt("ValvesDelivery",bid.supply().valves());
        out.putInt("PipesAvailable",bid.pipes());
        out.putInt("ValvesAvailable",bid.valves());
        out.putInt("Layout",site.code());
        out.putInt("Missing",site.missing());
        out.putLong("Anchor",site.anchor().asLong());
        out.putLong("Tank",site.tank().asLong());
        out.putString("Estimate","От бака "+site.tank().toShortString()+" к вентилю "+site.anchor().toShortString()
                +"\nТрубы × "+site.pipes()+" · вентиль × "+site.valves()
                +" · уже на месте "+(site.anchor().distManhattan(site.tank())-Integer.bitCount(site.missing()))
                +"\nРабочий сундук "+bid.chest().toShortString()+"\n"+bid.summary()+bid.supply().summary());
    }
}
