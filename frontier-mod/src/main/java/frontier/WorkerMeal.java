package frontier;

import frontier.KeeperLunch.Diner;
import frontier.LunchLedger.Phase;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** A single reservation, never a shared wallet. Only the authenticated diner can replace its own ledger. */
record WorkerMeal(UUID meal,UUID receipt,String phase) {
    static long bookingWindow(ServerLevel level) {
        var phase=ResidentRoutinePolicy.get().phase(level.getDayTime());
        if (phase.activity()!=ResidentRoutinePolicy.Activity.FOOD && phase.activity()!=ResidentRoutinePolicy.Activity.WORK)
            throw new IllegalArgumentException("Оформите заказ в рабочее время или в перерыв на еду");
        return phase.day()*24000+phase.index();
    }

    private static LunchLedger.Receipt ticket(Diner guest,UUID order) {
        for (var r:guest.lunches().receipts()) if (r.reserved() && r.meal().equals(order)) return r;
        return null;
    }

    private static KitchenAccess.Binding binding(ServerPlayer owner,Diner guest,UUID order) {
        var b=KitchenJob.ordered(owner,order);
        if (!b.town().equals(guest.town().id())
                || !Supper.matchesWorker(owner,order,guest.npc(),b.reservation().first().receipt(),guest.privatePayer()))
            throw new IllegalArgumentException("Заказ не принадлежит этому работнику");
        return b;
    }

    private static boolean cancelled(Supper.View v) {
        return v.phase().equals("CANCELLED") || v.discarded()>0 && v.sold()==0;
    }

    /** The worker never walks to an unfinished order or collects a stale ticket as public stock. */
    static String waiting(ServerPlayer owner,Diner guest,LunchLedger.Receipt r) {
        if (!Supper.matchesWorker(owner,r.meal(),guest.npc(),r.id(),guest.privatePayer())) return "HELD";
        var job=Supper.status(owner,r.meal());
        if (cancelled(job)) return "CANCELLED";
        if (job.sold()!=0) return "HELD";
        if (!job.phase().equals("DONE")) return job.phase();
        return KeeperLunch.window(owner.serverLevel())>=r.window() ? "WALKING" : "WAITING";
    }

    private static WorkerMeal state(ServerPlayer owner,Diner guest,KitchenAccess.Binding b) {
        var job=Supper.status(owner,b.order());
        var r=ticket(guest,b.order());
        String phase;
        if (r==null) phase=cancelled(job) ? "CANCELLED" : "HELD";
        else if (!job.first().equals(r.id())) phase="HELD";
        else {
            var book=guest.lunches();
            var step=r==book.receipts().getLast() ? book.phase() : Phase.DONE;
            phase=r.spoiled()?"SPOILED":step==Phase.WALKING ? waiting(owner,guest,r) : step.name();
        }
        return new WorkerMeal(b.order(),job.first(),phase);
    }

    static WorkerMeal status(ServerPlayer owner,Diner guest,UUID order) {
        return state(owner,guest,binding(owner,guest,order));
    }

    /** Called by resident hunger policy only. The caller cannot specify an order, seller, price or purse. */
    static WorkerMeal choose(ServerPlayer owner,Diner guest) {
        var worker=guest.npc();
        var level=owner.serverLevel();
        var town=guest.town();
        var book=guest.lunches();
        long window=bookingWindow(level);
        if (book.pending()) {
            var r=book.receipts().getLast();
            if (!r.reserved()) throw new IllegalStateException("Дождитесь окончания обеда");
            return state(owner,guest,binding(owner,guest,r.meal()));
        }
        var order=guest.privatePayer() ? LunchChoice.privateOrder(town.id(),worker,window)
                : LunchChoice.order(town.id(),worker,window);
        var core=BlockPos.of(town.core());
        if (KitchenJob.known(level,order)) {
            var original=binding(owner,guest,order);
            return place(owner,guest,core,order,original.cook(),original.store(),Supper.EACH,true);
        }
        if (ticket(guest,order)!=null) throw new IllegalStateException("Сверьте билет с журналом кухни");
        if (guest.balance()<Supper.EACH) throw new IllegalArgumentException("Не хватает заработка на обед");
        if (book.receipts().size()>=LunchLedger.LIMIT) throw new IllegalStateException(LunchLedger.FULL);
        if (KitchenJob.remainingOrders(level)==0) throw new IllegalStateException(KitchenJob.FULL);
        if (!book.receipts().isEmpty() && book.receipts().getLast().window()>=window)
            throw new IllegalArgumentException("Проверьте журнал и время последнего обеда");
        KitchenJob.checkLunchHistory(level,town.id(),worker,book,guest.privatePayer());
        var counter=LunchChoice.find(owner,town,worker,chest->guest.access(owner,town.id(),chest.getBlockPos(),chest));
        return place(owner,guest,core,order,counter.cook(),counter.store(),Supper.EACH,true);
    }

    static WorkerMeal place(ServerPlayer owner,Diner guest,BlockPos core,UUID order,UUID cook,
                              BlockPos store,int price,boolean autonomous) {
        return place(owner,guest,core,order,cook,store,price,autonomous,null);
    }

    static WorkerMeal place(ServerPlayer owner,Diner guest,BlockPos core,UUID order,UUID cook,
                            BlockPos store,int price,boolean autonomous,UUID replacementFor) {
        var worker=guest.npc();
        var level=owner.serverLevel();
        if (price!=RestaurantCounter.PRICE || !BlockPos.of(guest.town().core()).equals(core))
            throw new IllegalArgumentException("Проверьте поселение и цену одного обеда");
        boolean known=KitchenJob.known(level,order);
        UUID id;
        if (known) {
            var b=binding(owner,guest,order);
            if (!b.cook().equals(cook) || !b.store().equals(store)
                    || !java.util.Objects.equals(replacementFor,b.reservation().replacementFor()))
                throw new IllegalArgumentException("Проверьте повара и адрес заказа");
            var job=Supper.status(owner,order);
            if (ticket(guest,order)!=null || cancelled(job) || job.sold()!=0) return state(owner,guest,b);
            // An uncollected kitchen ticket may have survived without the worker's request.
            // Reattach the same ticket on explicit replay. Never recreate stock or pay on replay.
            id=job.first();
        } else {
            if (ticket(guest,order)!=null) throw new IllegalStateException("Нет записи кухни для этого билета");
            id=UUID.randomUUID();
        }
        if (KeeperLunch.find(owner,id)!=null || SettlementPayroll.get(level).claimed(id))
            throw new IllegalArgumentException("Номер покупки занят");
        SettlementJournal.get(level).requireMealBooking();
        var next=guest.lunches().begin(id,order,bookingWindow(level),price,guest.balance(),true,replacementFor);
        if (!level.hasChunkAt(store) || !(level.getBlockEntity(store) instanceof ChestBlockEntity chest))
            throw new IllegalArgumentException("Прилавок недоступен");
        guest.access(owner,guest.town().id(),store,chest);
        if (!known) {
            if (replacementFor!=null) {
                var seats=new Supper.Reservation(new Supper.Ticket(worker,id),null,price,true,guest.privatePayer(),replacementFor);
                KitchenJob.chosen(owner,core,order,cook,store,seats);
            } else if (guest.privatePayer()) {
                if (!autonomous) throw new IllegalArgumentException("Частный кладовщик выбирает обед сам");
                Supper.forKeeper(owner,core,order,cook,store,worker,id);
            } else Supper.forWorker(owner,core,order,cook,store,worker,id,price,autonomous);
        }
        var b=binding(owner,guest,order);
        if (!b.reservation().first().receipt().equals(id)) throw new IllegalStateException("Проверьте билет кухни");
        guest.replace(next);
        return state(owner,guest,b);
    }

    static WorkerMeal cancel(ServerPlayer owner,Diner guest,UUID order) {
        var worker=guest.npc();
        var b=binding(owner,guest,order);
        var book=guest.lunches();
        var r=ticket(guest,order);
        var job=Supper.status(owner,order);
        if (r!=null && (r!=book.receipts().getLast() || book.phase()!=Phase.WALKING || !job.first().equals(r.id())))
            throw new IllegalArgumentException("Покупка уже начата");
        if (!cancelled(job)) {
            if (job.phase().equals("PICKUP")) Supper.cancel(owner,order);
            else if (job.sold()==0 && Supper.discardable(owner,order,1)) Supper.discard(owner,order,1);
            else throw new IllegalArgumentException("Отмена возможна до получения ингредиентов или при подтверждённой порче");
            if (!cancelled(Supper.status(owner,order))) throw new IllegalStateException("Проверьте отмену заказа");
        }
        if (r!=null) {
            KeeperLunch.stop(guest.town(),worker);
            guest.replace(book.cancel());
        }
        return state(owner,guest,b);
    }
}
