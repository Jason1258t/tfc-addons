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

import static frontier.LandBook.Action.*;
import static frontier.MilkRoute.*;
import static frontier.Territory.require;

final class MilkRunBook {
    private MilkRunBook() {}
    record Offer(long nonce,long expires,MilkRoute route,MilkRun.Trip previous,WeakReference<Entity> worker,
                 WeakReference<BlockEntity> chest,WeakReference<BlockEntity> tap,WeakReference<BlockEntity> end,
                 List<ItemStack> empties,MilkParking parking) {
        boolean matches(long now,Request q,MilkRoute fresh,Access a,MilkRun.Trip last) {
            if (nonce==0 || q.revision()!=nonce || now>=expires || !route.equals(fresh) || previous!=last
                    || worker.get()!=a.npc() || chest.get()!=a.chest() || tap.get()!=a.tap() || end.get()!=a.end()) return false;
            if (route.team()!=null && parking!=MilkRun.get(a.context().level()).stands.get(route.source())) return false;
            if (parking!=null) return true;
            for (int i=0;i<route.count();i++)
                if (!ItemStack.matches(empties.get(i),a.chest().getItem(SLOT+i))) return false;
            return true;
        }
    }

    private static void route(CompoundTag out,MilkRoute r,UUID parking) {
        if (parking!=null) out.putUUID("Parking",parking);
        out.putUUID("Worker",r.staff().worker());
        out.putLong("Source",r.source().asLong());
        out.putLong("Receiver",r.receiver().asLong());
        out.putInt("Amount",r.amount());
        out.putBoolean("Cart",r.team()!=null);
        out.putString("Estimate",(r.team()==null?"Пешком":"С повозкой")+" · бочек "+r.count()
                +" по "+r.portion()/1000+" вёдер. В накопителе останется "+(r.stock()-r.amount())/1000
                +". В "+(r.to().equals(DairyDestination.BARREL)?"рабочей бочке":"приёмнике")+" будет "
                +(r.initial()+r.amount())/1000+". "
                +(r.team()==null?"Вернуть тару в сундук сыровара.":
                (parking==null?"Забрать тару из сундука. ":"Взять бочки со стоянки. ")+"Вернуть повозку с бочками к крану."));
    }
    private static void receipt(CompoundTag out,MilkRun.Trip t) {
        route(out,t.route,t.parking);
        out.putUUID("Order",t.id);
        out.putString("Phase",t.phase.name());
        out.putString("Status",t.status());
    }

    private static void list(Context c,UUID id,CompoundTag out,MilkRun.Trip last) {
        var staff=staff(c,id);
        out.putUUID("Worker",id);
        if (last!=null && last.route.staff().equals(staff)) {
            receipt(out,last);
            if (!last.finished()) return;
        } else {
            out.putString("Phase","FREE");
            out.putString("Status","Выберите накопитель и приёмник");
        }
        CheeseJob.employee(c,staff);
        var l=c.level();
        var core=staff.core();
        var candidates=new ArrayList<BlockPos>();
        for (int x=(core.getX()>>4)-4;x<=(core.getX()>>4)+4;x++)
            for (int z=(core.getZ()>>4)-4;z<=(core.getZ()>>4)+4;z++) {
                var chunk=l.getChunkSource().getChunkNow(x,z);
                if (chunk==null) continue;
                for (var be:chunk.getBlockEntities().values()) if (!be.isRemoved() && be.getBlockPos().closerThan(core,64)
                        && (be instanceof MilkVat || BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock())
                        .toString().equals("tfc:wood/barrel/oak"))) candidates.add(be.getBlockPos());
            }
        candidates.sort(Comparator.comparingDouble((BlockPos p)->p.distSqr(staff.work())).thenComparingLong(BlockPos::asLong));
        var sources=new ListTag();
        var receivers=new ListTag();
        var stands=MilkRun.get(l).stands;
        var pens=DairyPens.get(l);
        require(!pens.quarantined(),"Сверьте журнал загонов");
        for (var p:candidates) {
            if (!free(l,p)) continue;
            var dest=DairyDestination.at(c,p);
            if (dest==null) continue;
            int volume=milk(l.getBlockEntity(p));
            if (volume<0 || volume%1000!=0) continue;
            boolean vat=!dest.equals(DairyDestination.BARREL);
            var row=new CompoundTag();
            row.putLong("Pos",p.asLong());
            row.putInt("Milk",volume);
            row.putInt("Capacity",dest.capacity());
            row.putBoolean("Vat",vat);
            var pen=pens.receiver(p);
            if (vat && sources.size()<128 && (pen==null || pen.milk()==DairyTfc.Milk.COW)) {
                var parking=stands.get(p);
                var source=row.copy();
                boolean parked=parking!=null && parking.owned(c) && parking.source().equals(dest);
                source.putInt("Parked",parked?parking.cart().plan().count():0);
                if (parked) {
                    source.putUUID("Parking",parking.cart().order());
                    source.putLong("Destination",parking.cart().plan().work().asLong());
                }
                if (parked || volume>=2000) sources.add(source);
            }
            if (pen==null && receivers.size()<128 && (vat?MilkCarrier.room(l,p,staff.owner(),dest)
                    :volume==0 && MilkCarrier.accepts(l,p,2000))) receivers.add(row.copy());
            if (sources.size()==128 && receivers.size()==128) break;
        }
        out.put("Sources",sources);
        out.put("Receivers",receivers);
    }

    static void page(Context c,Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу поселения");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.milkOffer;
        menu.milkOffer=null;
        require(q.menu()==menu.containerId && menu.corePos().equals(q.center()) && menu.stillValid(c.actor())
                && q.center().equals(c.core().getBlockPos()) && SettlementService.hiringOpen(c.core()),CHANGE);
        var book=MilkRun.get(c.level());
        require(!book.quarantined(),"Сверьте журнал перевозки молока");
        if (q.action()==MILK_CANCEL) {
            var t=book.workers.values().stream().filter(v->v.id.equals(q.id())).findFirst()
                    .orElseThrow(()->new IllegalArgumentException(CHANGE));
            require(q.revision()==0 && t.route.choice()==q.choice() && t.route.source().equals(q.first())
                    && t.route.receiver().equals(q.last()),CHANGE);
            t.cancel(c);
            receipt(out,t);
            return;
        }
        var last=book.workers.get(q.id());
        if (q.action()==MILK_LIST) {
            require(q.equals(LandBook.milkList(menu.containerId,q.center(),q.id())),CHANGE);
            list(c,q.id(),out,last);
            return;
        }
        require(q.action()==MILK_QUOTE && q.revision()==0 || q.action()==MILK_ASSIGN && offer!=null,CHANGE);
        var r=MilkRoute.quote(c,q.id(),q.first(),q.last(),q.choice());
        var parking=r.team()==null?null:book.stands.get(r.source());
        var a=r.access(c,false,false,false,parking!=null);
        long now=c.level().getGameTime();
        if (q.action()==MILK_ASSIGN) {
            require(offer.matches(now,q,r,a,last),CHANGE);
            receipt(out,book.assign(r,a));
        } else {
            var items=new ArrayList<ItemStack>();
            if (parking==null) for (int i=0;i<r.count();i++) {
                var item=a.chest().getItem(SLOT+i);
                require(MilkCarrier.ready(c.level(),r.source(),r.staff().owner(),r.from(),r.portion(),item),CHANGE);
                items.add(item.copy());
            }
            long nonce;
            do nonce=UUID.randomUUID().getLeastSignificantBits(); while (nonce==0);
            menu.milkOffer=new Offer(nonce,now+1200,r,last,new WeakReference<>(a.npc()),new WeakReference<>(a.chest()),
                    new WeakReference<>(a.tap()),new WeakReference<>(a.end()),List.copyOf(items),parking);
            route(out,r,parking==null?null:parking.cart().order());
            if (r.team()!=null) {
                var team=r.team();
                var horse=c.level().getEntity(team.horse());
                require(horse!=null,CHANGE);
                var name=horse.getName().getString(32);
                out.putString("Estimate",out.getString("Estimate")+" "+name+" у "+team.hitch().toShortString()
                        +". Повозка у "+team.dock().toShortString()+". Путь "+team.length()+" бл.");
            }
            out.putLong("Signature",nonce);
        }
    }
}
