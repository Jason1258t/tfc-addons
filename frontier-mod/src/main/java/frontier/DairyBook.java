package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;

import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** One signed portion. The book never transfers milk, moves the bucket or keeps a chunk loaded. */
final class DairyBook {
    private static final String CHANGED="Условия дойки изменились. Обновите список и проверьте поручение";
    private static final int LIMIT=128;
    private DairyBook() {}

    record Terms(UUID previous,UUID town,UUID vacancy,UUID worker,BlockPos work,UUID animal,BlockPos receiver,
                 int uses,int milk,String name,String cow,String care) {}

    /** A cow can walk around its pen while the owner reads the order. Recheck the pen, not a frozen position. */
    record Offer(long nonce,long expires,Terms terms,WeakReference<Entity> worker,WeakReference<Entity> cow,
                 WeakReference<BlockEntity> chest,WeakReference<BlockEntity> barrel,ItemStack bucket) {
        boolean matches(Request q,long now,Terms current) {
            return q.action()==DAIRY_ASSIGN && q.choice()==0 && nonce!=0 && nonce==q.revision() && now<expires
                    && terms.animal.equals(q.id()) && terms.work.equals(q.first()) && terms.receiver.equals(q.last())
                    && terms.equals(current);
        }
        boolean same(DairyAccess a) {
            return worker.get()==a.npc() && cow.get()==a.cow() && chest.get()==a.chest() && barrel.get()==a.barrel()
                    && ItemStack.matches(bucket,a.chest().getItem(0));
        }
    }

    private static String animalIssue(Context c,Entity cow) {
        String issue=DairyTfc.condition(cow);
        if (!issue.isEmpty()) return issue;
        if (DairyAccess.pen(c,cow)==null) return "Проверьте загон и доступ к животному";
        return "";
    }

    private static String bucketIssue(Context c,BlockPos work) {
        try {
            var chest=DairyAccess.station(c,work);
            return DairyTfc.bucket(chest.getItem(0),false)?"":"Положите одно пустое деревянное ведро TFC в первую ячейку";
        } catch (IllegalArgumentException|IllegalStateException unavailable) {
            return "Проверьте рабочий сундук и доступ к нему";
        }
    }

    private static void rows(CompoundTag out,String key,List<CompoundTag> candidates) {
        // Keep unavailable rows so owners can see why a familiar animal or workplace was skipped.
        candidates.sort(Comparator.comparing((CompoundTag r)->!r.getString("Reason").isEmpty()));
        var rows=new ListTag();
        rows.addAll(candidates);
        out.put(key,rows);
    }

    private static void list(Context c,CompoundTag out) {
        var l=c.level();
        var core=c.core().getBlockPos();
        var workers=new ArrayList<CompoundTag>();
        var animals=new ArrayList<CompoundTag>();
        var barrels=new ArrayList<CompoundTag>();
        for (var v:c.town().vacancies()) {
            if (!v.role().equals("husbandry")) continue;
            var resident=c.roster().inhabitant(c.town(),v.id());
            if (resident==null || resident.phase()!=SettlementRoster.Phase.HIRED) continue;
            var npc=KeeperBook.worker(c,resident);
            var work=BlockPos.of(v.work());
            var b=new DairyAccess.Binding(LandBook.NONE,c.town().id(),c.town().owner(),core,v.id(),resident.npc(),
                    work,LandBook.NONE,BlockPos.ZERO);
            String reason=npc==null?"Проверьте загрузку и присутствие работника"
                    :!DairyAccess.permitted(l,b)?"Проверьте договор, жильё и выплаты":bucketIssue(c,work);
            var row=new CompoundTag();
            row.putUUID("Id",resident.npc());
            row.putLong("Work",v.work());
            row.putString("Name",npc==null?"Животновод":KeeperBook.name(npc,"Животновод"));
            row.putString("Reason",reason);
            workers.add(row);
        }
        var nearby=l.getEntities((Entity)null,new AABB(core).inflate(64),DairyTfc::cow);
        nearby.sort(Comparator.comparingDouble(e->e.blockPosition().distSqr(core)));
        for (var cow:nearby) {
            var pen=DairyAccess.pen(c,cow);
            if (pen==null) continue;
            if (animals.size()==LIMIT) {out.putBoolean("Partial",true);break;}
            var row=new CompoundTag();
            row.putUUID("Id",cow.getUUID());
            row.putUUID("Worker",pen.worker());
            row.putInt("Species",pen.milk().ordinal());
            row.putLong("Pos",cow.blockPosition().asLong());
            row.putString("Name",KeeperBook.name(cow,DairyTfc.Milk.of(cow).name));
            row.putString("Reason",animalIssue(c,cow));
            row.putString("Care",DairyTfc.care(cow));
            animals.add(row);
        }
        var positions=new ArrayList<BlockPos>();
        // Scan only block entities already present in the 9x9 chunks around this book.
        for (int x=(core.getX()>>4)-4;x<=(core.getX()>>4)+4;x++)
            for (int z=(core.getZ()>>4)-4;z<=(core.getZ()>>4)+4;z++) {
                var chunk=l.getChunkSource().getChunkNow(x,z);
                if (chunk==null) continue;
                for (var be:chunk.getBlockEntities().values()) if (!be.isRemoved() && be.getBlockPos().closerThan(core,64)
                        && (be instanceof MilkVat || BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock()).toString().equals("tfc:wood/barrel/oak")))
                    positions.add(be.getBlockPos());
            }
        positions.sort(Comparator.comparingDouble(p->p.distSqr(core)));
        for (var p:positions) {
            var destination=DairyDestination.at(c,p);
            if (destination==null) continue;
            if (barrels.size()==LIMIT) {out.putBoolean("Partial",true);break;}
            var barrel=l.getBlockEntity(p);
            var row=new CompoundTag();
            row.putLong("Pos",p.asLong());
            row.putInt("Capacity",destination.capacity());
            var fluid=DairyTfc.tank(barrel).getFluidInTank(0);
            int kind=DairyTfc.Milk.contents(fluid);
            row.putInt("Species",kind);
            boolean accepts=kind>=-1 && DairyTfc.accepts(barrel,DairyTfc.Milk.choose(Math.max(0,kind))) && !CheeseJob.occupied(l,p);
            row.putInt("Milk",kind<0?0:fluid.getAmount());
            row.putString("Reason",accepts?"":barrel instanceof MilkVat?"Освободите место для полного ведра в накопителе"
                    :"Поставьте открытую бочку вертикально. Уберите предметы и оставьте место для ведра молока");
            barrels.add(row);
        }
        rows(out,"Workers",workers);
        rows(out,"Animals",animals);
        rows(out,"Barrels",barrels);
    }

    private static void status(Context c,DairyJob job,CompoundTag out) {
        var b=job.binding();
        if (b!=null && (!b.town().equals(c.town().id()) || !b.owner().equals(c.actor().getUUID())
                || !b.core().equals(c.core().getBlockPos()))) {
            boolean free=job.phase()==DairyJob.Phase.DONE;
            out.putString("Phase",free?"FREE":"BUSY");
            out.putString("Status",free?"":"Дождитесь завершения другого поручения на дойку");
            return;
        }
        out.putString("Phase",job.phase().name());
        out.putString("Status",job.status(c));
        if (b!=null) {
            out.putUUID("Order",b.order());
            out.putInt("Species",job.milk().ordinal());
            out.putUUID("Worker",b.worker());
            out.putUUID("Animal",b.animal());
            out.putLong("Work",b.work().asLong());
            out.putLong("Receiver",b.receiver().asLong());
            if (job.phase()!=DairyJob.Phase.DONE) {
                var npc=KeeperBook.worker(c,c.town().resident(b.worker()));
                if (npc!=null) out.putString("WorkerName",KeeperBook.name(npc,"Животновод"));
                var cow=c.level().getEntity(b.animal());
                if (DairyAccess.visible(c,cow) && DairyAccess.pen(c,cow)!=null) {
                    out.putString("CowName",KeeperBook.name(cow,DairyTfc.Milk.of(cow).name));
                    out.putLong("CowPos",cow.blockPosition().asLong());
                }
            }
        }
    }

    static void page(Context c,Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу поселения");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.dairyOffer;
        menu.dairyOffer=null;
        var core=menu.corePos();
        require(menu.containerId==q.menu() && core.equals(c.core().getBlockPos()) && core.equals(q.center())
                && q.choice()==0 && menu.stillValid(c.actor()) && c.town().owner().equals(c.actor().getUUID())
                && SettlementService.hiringOpen(c.core()),"Откройте книгу действующего поселения");
        var l=c.level();
        var job=DairyJob.get(l);
        require(!job.quarantined(),"Проверьте журнал дойки");
        boolean free=job.phase()==DairyJob.Phase.FREE || job.phase()==DairyJob.Phase.DONE;
        if (q.action()==DAIRY_LIST) {
            require(core.equals(q.first()) && core.equals(q.last()) && q.id().equals(LandBook.NONE) && q.revision()==0,CHANGED);
            status(c,job,out);
            DairyPenBook.list(c,menu,out);
            if (free) list(c,out);
            return;
        }
        boolean sign=q.action()==DAIRY_ASSIGN;
        require(free && (sign?offer!=null:q.action()==DAIRY_QUOTE && q.revision()==0),CHANGED);
        var v=c.town().vacancies().stream().filter(r->r.role().equals("husbandry") && r.work()==q.first().asLong())
                .findFirst().orElseThrow(()->new IllegalArgumentException("Выберите рабочий сундук животновода"));
        var resident=c.roster().inhabitant(c.town(),v.id());
        require(resident!=null && resident.phase()==SettlementRoster.Phase.HIRED,"Наймите животновода");
        String bucket=bucketIssue(c,q.first());
        require(bucket.isEmpty(),bucket);
        var cow=l.getEntity(q.id());
        require(DairyAccess.visible(c,cow),"Проверьте животное и границы поселения");
        var issue=animalIssue(c,cow);
        require(issue.isEmpty(),issue);
        var pen=DairyAccess.pen(c,cow);
        require(pen!=null && pen.worker().equals(resident.npc()) && pen.vacancy().equals(v.id()) && pen.receiver().equals(q.last()),"Выберите животное из загона этого работника");
        require(!CheeseJob.occupied(l,q.last()) && pen.destination().equals(DairyDestination.at(c,q.last())),"Проверьте доступ и размер назначенной ёмкости");
        var b=new DairyAccess.Binding(LandBook.NONE,c.town().id(),c.town().owner(),core,v.id(),resident.npc(),
                q.first(),q.id(),q.last());
        var access=DairyAccess.check(l,b,c.actor());
        require(access!=null,"Проверьте работника, выплаты и доступ к рабочим точкам");
        require(DairyPens.batch(access.barrel(),pen.milk()),"Нужна свободная ёмкость под полную порцию молока");
        var previous=job.binding();
        int milk=DairyTfc.tank(access.barrel()).getFluidInTank(0).getAmount();
        var terms=new Terms(previous==null?null:previous.order(),b.town(),v.id(),b.worker(),b.work(),b.animal(),
                b.receiver(),DairyTfc.uses(cow),milk,KeeperBook.name(access.npc(),"Животновод"),KeeperBook.name(cow,DairyTfc.Milk.of(cow).name),DairyTfc.care(cow));
        long now=l.getGameTime();
        if (sign) {
            require(offer.matches(q,now,terms) && offer.same(access),CHANGED);
            job.assignFromBook(c,b.worker(),b.animal(),b.receiver());
            out.putUUID("Order",job.binding().order());
            out.putString("Phase",job.phase().name());
            out.putString("Status","Поручение принято. Следите за дойкой на этой странице");
        } else {
            long nonce=UUID.randomUUID().getLeastSignificantBits();
            menu.dairyOffer=new Offer(nonce,now+1200,terms,new WeakReference<>(access.npc()),new WeakReference<>(cow),
                    new WeakReference<>(access.chest()),new WeakReference<>(access.barrel()),access.chest().getItem(0).copy());
            out.putLong("Signature",nonce);
        }
        out.putInt("Capacity",pen.destination().capacity());
        out.putInt("Species",pen.milk().ordinal());
        out.putUUID("Worker",b.worker());
        out.putUUID("Animal",b.animal());
        out.putLong("Work",b.work().asLong());
        out.putLong("Receiver",b.receiver().asLong());
        out.putInt("Milk",milk);
        out.putInt("Portion",DairyTfc.PORTION);
        out.putString("Estimate",terms.name+" · один рейс в рабочую смену. Взять ведро из первой ячейки сундука "
                +b.work().toShortString()+".\n"+terms.cow+" · "+cow.blockPosition().toShortString()
                +". "+terms.care+". Надоить "+DairyTfc.PORTION+" мБ («"+pen.milk().label+"») и перелить в ёмкость "+b.receiver().toShortString()
                +". В ней будет "+(milk+DairyTfc.PORTION)+" мБ. Вернуть пустое ведро в сундук.");
    }
}
