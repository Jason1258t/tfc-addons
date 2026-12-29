package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.Territory.require;

/** The book can retire a missing counter. Only a visit to a titled chest can open one. */
final class KitchenBook {
    record Offer(UUID seal,long revision,long expires,LandBook.Action action) {
        boolean matches(DiningRoom.Counter point,LandBook.Request q,long now) {
            return point!=null && q.action()==action && now<expires
                    && point.store().equals(q.first()) && point.seal().equals(seal)
                    && seal.equals(q.id()) && revision==q.revision();
        }
    }

    private KitchenBook() {}

    private static boolean missing(SettlementService.Context c,DiningRoom.Counter point) {
        var level=c.level();
        var store=point.store();
        if (level.getChunkSource().getChunkNow(store.getX()>>4,store.getZ()>>4)==null) return false;
        if (!(level.getBlockEntity(store) instanceof ChestBlockEntity chest)) return true;
        // Never retire a still marked chest here, even if its owner, lock or cook changed.
        return !chest.getPersistentData().contains(DiningRoom.KEY);
    }

    private static void diner(ListTag people,String role,long work,String status) {
        var row=new CompoundTag();
        row.putString("Role",role);
        row.putLong("Work",work);
        row.putString("State",status);
        people.add(row);
    }

    private static boolean sameCounter(SettlementService.Context c,DiningRoom.Counter point,KitchenAccess.Binding b) {
        return b.owner().equals(c.actor().getUUID()) && b.town().equals(c.town().id())
                && b.core().equals(c.core().getBlockPos()) && b.store().equals(point.store())
                && b.cook().equals(point.cook()) && b.vacancy().equals(point.vacancy()) && b.pot().equals(point.pot());
    }

    private static String pause(SettlementService.Context c,KitchenAccess.Binding b,KitchenJob.View job) {
        var phase=ResidentRoutinePolicy.get().phase(c.level().getDayTime());
        if (job.phase().equals("HELD")) return job.reason();
        if (KitchenAccess.check(c.level(),b,c.actor(),true)==null)
            return "Проверьте повара, котелок и доступ к именной кухне";
        if (phase.activity()!=ResidentRoutinePolicy.Activity.WORK
                && !(b.single() && phase.activity()==ResidentRoutinePolicy.Activity.FOOD))
            return b.single()?"Повар продолжит в рабочее время или в обед":"Повар продолжит в рабочее время";
        var focus=job.phase().equals("PICKUP") || job.phase().equals("RETURN")?b.store():b.pot();
        if (ResidentRoutines.adjacent(c.level(),focus)==null)
            return focus.equals(b.store())?"Освободите подход к сундуку":"Освободите подход к котелку";
        var observation=ResidentRoutineData.get(c.level()).observation(b.cook());
        if (observation!=null && observation.core()==c.town().core() && observation.owner().equals(b.owner())
                && phase.equals(observation.phase()) && observation.target()!=null
                && BlockPos.of(observation.target()).distManhattan(focus)==1
                && observation.state()==ResidentRoutinePolicy.State.UNREACHABLE)
            return "Повар не может пройти. Проверьте двери и проходы";
        return job.reason().equals("Идёт варка")?"":job.reason();
    }

    // Only the phase and the counter's own work are public. No customer, receipt or wallet on the wire.
    private static void order(SettlementService.Context c,DiningRoom.Counter point,boolean open,CompoundTag out) {
        var owner=c.actor();
        var level=c.level();
        try {
            var id=KitchenJob.activeOrder(owner,point.town(),point.store());
            if (id!=null) {
                var b=KitchenJob.ordered(owner,id);
                if (!sameCounter(c,point,b)) return;
                var job=KitchenJob.status(owner,id);
                var stage=job.phase();
                if (stage.equals("COOK") && job.served()>0) stage="POUR";
                if (b.fromPot()!=null) {
                    if (stage.equals("PICKUP")) stage="BOWL";
                    else if (stage.equals("LOAD")) stage="REFILL";
                }
                out.putString("OrderStage",stage);
                out.putInt("OrderCount",b.count());
                if (open) out.putString("OrderNote",pause(c,b,job));
                return;
            }
            if (!open) return;
            for (var b:KitchenJob.latest(level,owner.getUUID(),point.town(),c.core().getBlockPos())) {
                if (b.reservation()==null || !sameCounter(c,point,b)) continue;
                var job=Supper.status(owner,b.order());
                int left=b.count()-job.sold()-job.discarded();
                if (left==0) {
                    if (job.sold()>0 && KeeperLunch.serving(level,c.town(),b.order()))
                        out.putString("OrderStage","SERVED");
                    return;
                }
                var a=KitchenAccess.check(level,b,owner,true);
                if (a==null || !KitchenJob.witnessed(level,b,a)) return;
                var counter=Restaurant.till(level,b,a.store());
                var menu=counter.inspect(item->KitchenReadiness.detached(level,item));
                if (counter.soldMask()!=KitchenJob.issued(level,b.order())
                        || counter.discardedMask()!=KitchenJob.discarded(level,b.order())) return;
                out.putInt("OrderCount",left);
                out.putString("OrderStage","READY");
                out.putString("OrderNote",menu.available()!=left?"Проверьте наличие и свежесть порций на прилавке":"");
                return;
            }
        } catch (IllegalArgumentException|IllegalStateException unavailable) {
            out.putString("OrderStage","HELD");
            out.putString("OrderNote","Сверьте заказ и прилавок");
        }
    }

    static void page(SettlementService.Context c,LandBook.Request q,CompoundTag out) {
        var level=c.level();
        var owner=c.actor();
        var town=c.town();
        require(owner.containerMenu instanceof FactoriaCoreMenu,"Откройте книгу поселения");
        var menu=(FactoriaCoreMenu)owner.containerMenu;
        var offer=menu.kitchenOffer;
        menu.kitchenOffer=null;
        require(menu.containerId==q.menu() && menu.corePos().equals(c.core().getBlockPos())
                && menu.stillValid(owner) && town.owner().equals(owner.getUUID()),"Снова откройте книгу");
        long now=level.getGameTime();
        long revision=DiningRoom.revision(level);
        if (q.action()==LandBook.Action.PANTRY_VISIT) {
            var point=DiningRoom.registered(level,q.first());
            require(offer!=null && offer.matches(point,q,now) && revision==offer.revision()
                    && point.owner().equals(owner.getUUID()) && point.town().equals(town.id())
                    && SettlementService.hiringOpen(c.core()) && DiningRoom.open(level,town.id(),point.cook(),point.store()),
                    "Прилавок изменился. Обновите список");
            KitchenPantry.select(owner,point);
            out.putLong("Store",point.store().asLong());
            out.putBoolean("Armed",true);
            return;
        }
        if (q.action()==LandBook.Action.REMOVE_COUNTER) {
            var point=DiningRoom.registered(level,q.first());
            require(offer!=null && offer.matches(point,q,now) && point.owner().equals(owner.getUUID())
                    && point.town().equals(town.id()) && missing(c,point),"Прилавок изменился. Обновите список");
            DiningRoom.get(level).stop(town.id(),owner.getUUID(),point.cook(),point.store(),q.revision());
            revision=DiningRoom.revision(level);
            out.putBoolean("Retired",true);
        }
        var people=new ListTag();
        int cooks=0;
        for (var r:town.residents()) {
            var v=town.vacancy(r.vacancy());
            if (r.phase()!=SettlementRoster.Phase.HIRED || v==null) continue;
            if (v.role().equals("cook") && r.missingSince()==-1) cooks++;
            if (!LunchChoice.eligible(v.role(),v.workBlock())) continue;
            String status;
            try {status=ResidentDining.report(owner,r.npc());}
            catch (IllegalStateException|IllegalArgumentException denied) {status="проверьте договор и ведомость";}
            diner(people,SettlementRoles.get().labels().getOrDefault(v.role(),v.role()),v.work(),status);
        }
        for (var a:town.privateAccounts.values()) {
            if (!a.employer().equals(owner.getUUID()) || (!a.available() && !a.lunches().pending())) continue;
            diner(people,"Частный кладовщик",a.person().work(),ResidentDining.report(level,a.npc(),a.lunches(),a.balance()));
        }
        int returns=0;
        if (SettlementService.hiringOpen(c.core())) {
            var claims=MealClaims.town(owner,town.id());
            for (var entry:claims) {
                var row=new CompoundTag();
                row.putString("Role","Возврат · прилавок");
                row.putLong("Work",entry.store().asLong());
                row.putString("State",MealRefund.describe(level,entry));
                people.add(0,row);
                returns++;
            }
        }
        out.putInt("Returns",returns);
        out.put("People",people);
        out.putInt("Cooks",cooks);
        if (q.action()==LandBook.Action.MARK_COUNTER) {
            require(cooks>0 && SettlementService.hiringOpen(c.core()),"Сначала наймите повара у котелка");
            CounterPlacement.arm(c);
            out.putBoolean("Armed",true);
        }
        out.putInt("Price",RestaurantCounter.PRICE);
        var counters=DiningRoom.list(level,town.id()).stream().filter(p->owner.getUUID().equals(p.owner())).toList();
        out.putInt("Count",counters.size());
        if (counters.isEmpty()) return;
        int n=Math.floorMod(q.choice(),counters.size());
        var point=counters.get(n);
        var store=point.store();
        out.putInt("Index",n);
        out.putLong("Store",store.asLong());
        out.putLong("Pot",point.pot().asLong());
        boolean open=false;
        if (level.getChunkSource().getChunkNow(store.getX()>>4,store.getZ()>>4)==null) {
            out.putString("Reason","Подойдите к прилавку, чтобы загрузить участок");
        } else if (missing(c,point)) {
            out.putString("Reason","Прежнего прилавка нет. Можно убрать запись. Принятые заказы сохранятся.");
            menu.kitchenOffer=new Offer(point.seal(),revision,now+1200,LandBook.Action.REMOVE_COUNTER);
            out.putUUID("Seal",point.seal());
            out.putLong("Version",revision);
        } else if (!DiningRoom.open(level,town.id(),point.cook(),store)) {
            out.putString("Reason","Проверьте повара и именной сундук. Приём заказов приостановлен.");
        } else {
            open=true;
            if (SettlementService.hiringOpen(c.core())) {
                menu.kitchenOffer=new Offer(point.seal(),revision,now+1200,LandBook.Action.PANTRY_VISIT);
                out.putUUID("Visit",point.seal());
                out.putLong("Version",revision);
            }
            var state=KitchenReadiness.orders(owner,menu.corePos(),point.cook(),store);
            out.putBoolean("Ready",state.canPrepare() && state.route());
            out.putString("Reason",state.reason());
        }
        order(c,point,open,out);
    }
}
