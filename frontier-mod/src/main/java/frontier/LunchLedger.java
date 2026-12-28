package frontier;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/**
 * Worker's expenses in the same forced checkpoint as the wage history.
 * Only the last receipt may be in progress. PAYING is a durable hold on funds,
 * never an instruction to issue coins again after a crash.
 */
record LunchLedger(List<Receipt> receipts, Phase phase, CompoundTag cargo) {
    enum Phase { WALKING, PAYING, PAID, EATING, EATEN, DONE }
    record Receipt(UUID id, UUID meal, long window, int price, boolean reserved) {
        Receipt(UUID id,UUID meal,long window,int price) { this(id,meal,window,price,false); }
    }
    static final int LIMIT=1024;
    static final String FULL="У работника заполнен журнал обедов ("+LIMIT+" чека)";
    static final LunchLedger EMPTY=new LunchLedger(List.of(),Phase.DONE,new CompoundTag());

    LunchLedger {
        receipts=List.copyOf(receipts);
        cargo=cargo.copy();
        if (receipts.size()>LIMIT || receipts.isEmpty() && phase!=Phase.DONE ||
                (phase==Phase.PAID)==cargo.isEmpty()) throw new IllegalArgumentException("invalid lunch state");
        var ids=new HashSet<UUID>();
        long previous=-1;
        for (var r:receipts) {
            if (r.price()!=RestaurantCounter.PRICE || r.window()<=previous || !ids.add(r.id()))
                throw new IllegalArgumentException("invalid lunch receipt");
            previous=r.window();
        }
    }

    @Override public CompoundTag cargo() { return cargo.copy(); }

    boolean pending() { return phase!=Phase.DONE; }

    long spent() {
        long total=0;
        for (var receipt:receipts) total+=receipt.price();
        return phase==Phase.WALKING ? total-receipts.getLast().price() : total;
    }

    LunchLedger begin(UUID id,UUID meal,long window,int price,long available) {
        return begin(id,meal,window,price,available,false);
    }

    LunchLedger begin(UUID id,UUID meal,long window,int price,long available,boolean reserved) {
        if (pending()) throw new IllegalArgumentException("У работника уже есть заказ");
        if (receipts.size()>=LIMIT) throw new IllegalStateException(FULL);
        if (available<price) throw new IllegalArgumentException("Не хватает заработка на обед");
        if (!receipts.isEmpty() && receipts.getLast().window()>=window)
            throw new IllegalArgumentException("Работник уже обедал в этот перерыв");
        var next=new ArrayList<>(receipts);
        next.add(new Receipt(id,meal,window,price,reserved));
        return new LunchLedger(next,Phase.WALKING,new CompoundTag());
    }

    /** A pre-order belongs to the break during which it is actually collected. */
    LunchLedger defer(long window) {
        if (phase!=Phase.WALKING || !receipts.getLast().reserved() || window<=receipts.getLast().window())
            throw new IllegalArgumentException("Перенос возможен только на следующий перерыв до оплаты");
        var next=new ArrayList<>(receipts);
        var r=next.removeLast();
        next.add(new Receipt(r.id(),r.meal(),window,r.price(),true));
        return new LunchLedger(next,phase,cargo);
    }

    LunchLedger cancel() {
        if (phase!=Phase.WALKING) throw new IllegalStateException("Покупка уже начата");
        return new LunchLedger(receipts.subList(0,receipts.size()-1),Phase.DONE,new CompoundTag());
    }

    LunchLedger advance(Phase next,CompoundTag item) {
        if (next.ordinal()!=phase.ordinal()+1) throw new IllegalStateException("invalid lunch transition");
        return new LunchLedger(receipts,next,item);
    }

    /** Both payers accept the same state transitions but keep separate receipts and balances. */
    void requireTransition(LunchLedger next,long available) {
        LunchLedger expected;
        if (next.phase()==LunchLedger.Phase.WALKING) {
            var r=next.receipts().getLast();
            expected=phase()==LunchLedger.Phase.WALKING ? defer(r.window())
                    : begin(r.id(),r.meal(),r.window(),r.price(),available,r.reserved());
        } else if (phase()==LunchLedger.Phase.WALKING && next.phase()==LunchLedger.Phase.DONE) {
            expected=cancel();
        } else {
            expected=advance(next.phase(),next.cargo());
        }
        if (!next.equals(expected)) throw new IllegalArgumentException("История покупок изменилась");
    }

    CompoundTag write() {
        var tag=new CompoundTag();
        var rows=new ListTag();
        for (var r:receipts) {
            var row=new CompoundTag();
            row.putUUID("Receipt",r.id());
            row.putUUID("Meal",r.meal());
            row.putLong("Window",r.window());
            row.putInt("Price",r.price());
            if (r.reserved()) row.putBoolean("Reserved",true);
            rows.add(row);
        }
        tag.put("Receipts",rows);
        tag.putString("Phase",phase.name());
        if (!cargo.isEmpty()) tag.put("Dish",cargo());
        return tag;
    }

    static LunchLedger read(CompoundTag tag) {
        var entries=new ArrayList<Receipt>();
        for (var item:SettlementData.rows(tag,"Receipts",LIMIT)) {
            var n=(CompoundTag)item;
            entries.add(new Receipt(n.getUUID("Receipt"),n.getUUID("Meal"),SettlementData.number(n,"Window"),n.getInt("Price"),n.getBoolean("Reserved")));
        }
        var result=new LunchLedger(entries,Phase.valueOf(tag.getString("Phase")),tag.getCompound("Dish"));
        if (!result.write().equals(tag)) throw new IllegalArgumentException("invalid lunch ledger");
        return result;
    }
}
