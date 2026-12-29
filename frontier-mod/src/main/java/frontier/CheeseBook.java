package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** The maker is the employee of the selected chest. One inspection permits one signature. */
final class CheeseBook {
    private static final String CHANGED="Условия изменились. Осмотрите сыроварню заново";
    private CheeseBook() {}

    record Offer(long nonce,long expires,CheeseJob.Plan plan,WeakReference<Entity> worker,
                 WeakReference<BlockEntity> source,WeakReference<BlockEntity> barrel,ItemStack stock,ItemStack cloth) {
        boolean matches(long now,Request q,CheeseJob.Plan current,CheeseJob.Access a) {
            return nonce!=0 && q.revision()==nonce && now<expires && plan.equals(current)
                    && worker.get()==a.npc() && source.get()==a.source() && barrel.get()==a.barrel()
                    && ItemStack.matches(stock,a.source().getItem(0)) && ItemStack.matches(cloth,a.source().getItem(1));
        }
    }

    private static void list(Context c,BlockPos work,UUID worker,CompoundTag out) {
        var l=c.level();
        var core=c.core().getBlockPos();
        var chest=DairyAccess.station(c,work);
        var batch=CheeseJob.get(l).latest(worker);
        if (batch!=null && batch.plan.town().equals(c.town().id()) && batch.plan.work().equals(work)) {
            out.putString("Status",batch.status(c));
            out.putString("Phase",batch.phase().name());
            out.putUUID("Order",batch.id);
            if (batch.phase()!=CheeseJob.Phase.DONE) return;
        }
        var positions=new ArrayList<BlockPos>();
        for (int x=(core.getX()>>4)-4;x<=(core.getX()>>4)+4;x++)
            for (int z=(core.getZ()>>4)-4;z<=(core.getZ()>>4)+4;z++) {
                var chunk=l.getChunkSource().getChunkNow(x,z);
                if (chunk==null) continue;
                for (var be:chunk.getBlockEntities().values()) if (!be.isRemoved() && be.getBlockPos().closerThan(core,64)
                        && BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock()).toString().equals("tfc:wood/barrel/oak"))
                    positions.add(be.getBlockPos());
            }
        positions.sort(Comparator.comparingDouble(p->p.distSqr(work)));
        var rows=new ListTag();
        for (var pos:positions) {
            if (!DairyAccess.receiver(c,pos)) continue;
            var row=new CompoundTag();
            row.putLong("Pos",pos.asLong());
            int count=CheeseBarrel.required(l,pos);
            String issue=DairyJob.occupied(l,pos) || CheeseJob.occupied(l,pos)?"Завершите прежнее поручение у бочки":
                    count==0?"Поставьте открытую дубовую бочку вертикально. Оставьте только 2 000 или 4 000 мБ молока":
                    !CheeseBarrel.ready(l,pos,chest.getItem(0))?"Нужен сычуг × "+count+" в первой ячейке. Проверьте рецепт":
                    !CheeseJob.cloth(chest.getItem(1),2*count)?"Нужна сырная ткань × "+2*count+" во второй ячейке":
                    !chest.getItem(2).isEmpty()?"Освободите третью ячейку для сгустков":"";
            row.putString("Reason",issue);
            row.putInt("Count",count);
            rows.add(row);
            if (rows.size()==128) break;
        }
        out.put("Barrels",rows);
    }

    static void page(Context c,Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу поселения");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.cheeseOffer;
        menu.cheeseOffer=null;
        require(q.menu()==menu.containerId && menu.corePos().equals(q.center()) && menu.stillValid(c.actor())
                && q.center().equals(c.core().getBlockPos()) && q.choice()==0 && SettlementService.hiringOpen(c.core()),CHANGED);
        var job=c.town().vacancies().stream().filter(v->v.work()==q.first().asLong() && v.role().equals("cheesemaker"))
                .findFirst().orElseThrow(()->new IllegalArgumentException("Выберите рабочий сундук сыровара"));
        var r=c.roster().inhabitant(c.town(),job.id());
        require(r!=null && c.town().municipal(r.npc(),job.id()),"Сначала наймите сыровара");
        require(!CheeseJob.get(c.level()).quarantined(),"Нужна сверка журнала сыроварни");
        out.putUUID("Worker",r.npc());
        out.putLong("Work",job.work());
        if (q.action()==CHEESE_LIST) {
            require(q.id().equals(LandBook.NONE) && q.revision()==0 && q.last().equals(q.first()),CHANGED);
            list(c,q.first(),r.npc(),out);
            return;
        }
        require(q.id().equals(r.npc()) && (q.action()==CHEESE_QUOTE && q.revision()==0
                || q.action()==CHEESE_ASSIGN && offer!=null),CHANGED);
        var p=CheeseJob.quote(c,r.npc(),q.last());
        var a=CheeseJob.access(c,p);
        long now=c.level().getGameTime();
        out.putLong("Receiver",p.receiver().asLong());
        out.putInt("Count",p.count());
        if (q.action()==CHEESE_ASSIGN) {
            require(offer.matches(now,q,p,a),CHANGED);
            var batch=CheeseJob.assign(c,p);
            out.putUUID("Order",batch.id);
            out.putString("Status",batch.status(c));
        } else {
            long nonce;
            do nonce=UUID.randomUUID().getLeastSignificantBits(); while (nonce==0);
            menu.cheeseOffer=new Offer(nonce,now+1200,p,new WeakReference<>(a.npc()),new WeakReference<>(a.source()),
                    new WeakReference<>(a.barrel()),a.source().getItem(0).copy(),a.source().getItem(1).copy());
            out.putLong("Signature",nonce);
            out.putString("Estimate","Взять сычуг × "+p.count()+" из первой ячейки рабочего сундука. "
                    +"Запечатать "+(2000*p.count())+" мБ молока на 4 000 тиков TFC. "
                    +"Затем взять сырную ткань × "+2*p.count()+" из второй ячейки и выдержать ещё 1 000 тиков. "
                    +"В третью ячейку поступят сгустки × "+2*p.count()+". В бочке останется "+2000*p.count()+" мБ сыворотки.");
        }
    }
}
