package frontier;

import frontier.DairyPens.Pen;
import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

final class DairyPenBook {
    private DairyPenBook() {}
    private static final String CHANGED="Условия изменились. Проверьте поручение на загон заново";
    record Offer(Pen pen,long nonce,long expires,WeakReference<Entity> worker,WeakReference<BlockEntity> chest,
                 WeakReference<BlockEntity> barrel,ItemStack bucket,int milk) {}
    record Stop(UUID pen,long nonce,long expires) {}
    private static long nonce() {
        long n;
        do n=UUID.randomUUID().getLeastSignificantBits(); while (n==0);
        return n;
    }
    private static CompoundTag row(Context c,Pen p) {
        var row=p.describe();
        var herd=p.herd(c);
        int ready=0;
        String reason="В загоне нет доступных животных этого вида";
        for (var cow:herd) {
            var issue=DairyTfc.condition(cow);
            if (issue.isEmpty()) ready++;
            else reason=issue;
        }
        row.putInt("Cows",herd.size());
        row.putInt("Ready",ready);
        row.putString("Status",ready==0?reason:"Готовы к дойке · "+ready);
        return row;
    }
    private static String status(Context c,Pen p,String current) {
        var l=c.level();
        try {
            if (!DairyAccess.permitted(l,p.binding(LandBook.NONE))) return "Проверьте наём и оплату животновода";
            var active=DairyJob.active(l,p.worker());
            if (active!=null && active.binding().receiver().equals(p.receiver())) return active.status(c);
            if (CheeseJob.occupied(l,p.receiver())) return "Сыровар работает с бочкой";
            if (!p.destination().equals(DairyDestination.at(c,p.receiver()))) return "Проверьте доступ, кран и все секции накопителя";
            if (active!=null) return "Животновод в рейсе за другим видом молока";
            if (!DairyPens.batch(l.getBlockEntity(p.receiver()),p.milk())) return !p.destination().equals(DairyDestination.BARREL)
                    ?"Освободите место для полного ведра в накопителе":p.milk()==DairyTfc.Milk.COW?"Освободите бочку или передайте молоко сыровару":"Освободите бочку под новую порцию";
            if (!DairyTfc.bucket(DairyAccess.station(c,p.work()).getItem(0),false,p.milk())) return "Нужно пустое деревянное ведро";
            if (ResidentRoutinePolicy.get().phase(l.getDayTime()).activity()!=ResidentRoutinePolicy.Activity.WORK)
                return "Проверит стадо в рабочее время";
            return current;
        } catch (IllegalArgumentException | IllegalStateException ex) {return "Проверьте рабочие точки";}
    }
    static void list(Context c,FactoriaCoreMenu menu,CompoundTag out) {
        var list=new ListTag();
        menu.penStops.clear();
        for (var p:DairyPens.get(c.level()).owned(c)) {
            var row=row(c,p);
            if (p.destination().equals(DairyDestination.at(c,p.receiver()))) {
                var fluid=DairyTfc.tank(c.level().getBlockEntity(p.receiver())).getFluidInTank(0);
                if (fluid.isEmpty() || DairyTfc.Milk.contents(fluid)==p.milk().ordinal()) row.putInt("Milk",fluid.getAmount());
            }
            var stop=new Stop(p.id(),nonce(),c.level().getGameTime()+1200);
            menu.penStops.put(p.id(),stop);
            row.putLong("StopSignature",stop.nonce);
            row.putString("Status",status(c,p,row.getString("Status")));
            list.add(row);
        }
        out.put("Pens",list);
    }
    static void page(Context c,Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу поселения");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.penOffer;
        menu.penOffer=null;
        var milk=DairyTfc.Milk.choose(q.choice());
        var assigned=DairyPens.get(c.level()).find(q.id(),milk);
        var stop=assigned==null?null:menu.penStops.get(assigned.id());
        menu.penStops.clear();
        require(menu.containerId==q.menu() && menu.corePos().equals(c.core().getBlockPos())
                && menu.stillValid(c.actor()) && c.town().owner().equals(c.actor().getUUID()),CHANGED);
        var l=c.level();
        var pens=DairyPens.get(l);
        long now=l.getGameTime();
        if (q.action()==PEN_STOP) {
            var p=assigned;
            require(p!=null && p.belongs(c) && p.first().equals(q.first()) && p.last().equals(q.last())
                    && p.receiver().equals(q.center()) && stop!=null && stop.pen.equals(p.id())
                    && stop.nonce==q.revision() && now<stop.expires,CHANGED);
            out.merge(row(c,p));
            pens.remove(p);
            out.putString("Estimate",p.milk().label+" · автодойка остановлена. Если ведро уже в пути, животновод вернёт его в сундук.");
            return;
        }
        boolean sign=q.action()==PEN_ASSIGN;
        require(sign?offer!=null && offer.nonce==q.revision() && now<offer.expires
                :q.action()==PEN_QUOTE && q.revision()==0,CHANGED);
        require(SettlementService.hiringOpen(c.core()) && LandBook.penBounds(q.first(),q.last()),
                "Выберите до 16 × 16 клеток одного уровня при действующем посте");
        var worker=c.town().resident(q.id());
        var npc=KeeperBook.worker(c,worker);
        require(worker!=null && npc!=null,"Проверьте работника");
        var v=c.town().vacancy(worker.vacancy());
        require(v!=null && v.role().equals("husbandry"),"Нужен животновод");
        var destination=DairyDestination.at(c,q.center());
        require(destination!=null,"Проверьте доступ к бочке или всем секциям накопителя");
        var p=new Pen(sign?offer.pen.id():UUID.randomUUID(),c.town().id(),c.town().owner(),menu.corePos(),
                v.id(),worker.npc(),BlockPos.of(v.work()),q.center(),q.first(),q.last(),milk,destination);
        pens.available(p);
        p.checkArea(c);
        require(DairyAccess.permitted(l,p.binding(LandBook.NONE)) && DairyJob.active(l,q.id())==null,
                "Проверьте договор и занятость животновода");
        var chest=DairyAccess.station(c,p.work());
        var bucket=chest.getItem(0);
        require(DairyTfc.bucket(bucket,false,milk),"Положите пустое деревянное ведро в первую ячейку");
        require(!CheeseJob.occupied(l,p.receiver()) && !DairyJob.occupied(l,p.receiver())
                && DairyAccess.permissions(l,c.actor(),npc,null,p.work(),p.receiver()),"Бочка занята или недоступна");
        var barrel=l.getBlockEntity(p.receiver());
        require(DairyPens.batch(barrel,p.milk()),"Проверьте вид молока и место для целого ведра");
        int amount=DairyTfc.tank(barrel).getFluidInTank(0).getAmount();
        var info=row(c,p);
        out.merge(info);
        out.putString("Estimate",KeeperBook.name(npc,"Животновод")+" · "+p.first().toShortString()+" — "+p.last().toShortString()
                +". "+milk.label+". Доить всех готовых животных этого вида, включая новых и подросших. Ведро из "+p.work().toShortString()
                +". Ёмкость "+p.receiver().toShortString()+" · "+amount+" / "+destination.capacity()+" мБ. До остановки в книге.");
        if (sign) {
            require(offer.pen.equals(p) && offer.worker.get()==npc && offer.chest.get()==chest
                    && offer.barrel.get()==barrel && ItemStack.matches(bucket,offer.bucket) && offer.milk==amount,CHANGED);
            pens.add(p);
        } else {
            out.remove("Pen");
            menu.penOffer=new Offer(p,nonce(),now+1200,new WeakReference<>(npc),new WeakReference<>(chest),
                    new WeakReference<>(barrel),bucket.copy(),amount);
            out.putLong("Signature",menu.penOffer.nonce);
        }
    }
}
