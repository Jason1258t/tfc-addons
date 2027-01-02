package frontier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
    record Receipt(UUID id, UUID meal, long window, int price, boolean reserved,
                   UUID replacementFor,UUID till,int portion,boolean refunded) {
        Receipt(UUID id,UUID meal,long window,int price) { this(id,meal,window,price,false); }
        Receipt(UUID id,UUID meal,long window,int price,boolean reserved) {
            this(id,meal,window,price,reserved,null,null,-1,false);
        }
        boolean spoiled() { return till!=null; }
        int charge() { return replacementFor==null ? price : 0; }
        Receipt at(long next) {
            return new Receipt(id,meal,next,price,reserved,replacementFor,till,portion,refunded);
        }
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
        var debts=new HashMap<UUID,Receipt>();
        Receipt previous=null;
        for (var r:receipts) {
            var original=debts.remove(r.replacementFor());
            if (r.price()!=RestaurantCounter.PRICE || r.window()<0 || !ids.add(r.id())
                    || previous!=null && (r.window()<previous.window()
                        || r.window()==previous.window() && (original==null || !previous.spoiled()))
                    || (r.spoiled() ? r.portion()<0 || r.portion()>(r.reserved()?0:1) : r.portion()!=-1 || r.refunded())
                    || r.replacementFor()!=null && (!r.reserved() || original==null || r.refunded()
                        || r.spoiled() && !r.till().equals(original.till())))
                throw new IllegalArgumentException("invalid lunch receipt");
            if (r.spoiled() && r.replacementFor()==null) debts.put(r.id(),r);
            if (original!=null && original.refunded() && !r.spoiled())
                throw new IllegalArgumentException("paid and replaced");
            previous=r;
        }
        if (phase!=Phase.DONE && previous.spoiled()) throw new IllegalArgumentException("returned active dish");
    }

    @Override public CompoundTag cargo() { return cargo.copy(); }

    boolean pending() { return phase!=Phase.DONE; }

    record ClaimRow(Receipt original,Receipt replacement) {}

    private boolean open(Receipt r) {
        return r.spoiled() && r.replacementFor()==null && !r.refunded();
    }

    private boolean replaced(Receipt r) {
        return r.replacementFor()!=null && !r.spoiled()
                && !(r==receipts.getLast() && (phase==Phase.WALKING || phase==Phase.PAYING));
    }

    /** One validated replacement per original. Count in one pass, without allocating per tick. */
    public boolean outstanding() {
        int count=0;
        for (var r:receipts) {
            if (open(r)) count++;
            else if (replaced(r)) count--;
        }
        return count>0;
    }

    List<ClaimRow> claims() {
        if (receipts.isEmpty()) return List.of();
        var due=new LinkedHashMap<UUID,ClaimRow>();
        for (var r:receipts) {
            if (open(r)) due.put(r.id(),new ClaimRow(r,null));
            else if (replaced(r)) due.remove(r.replacementFor());
            else if (r.replacementFor()!=null) due.computeIfPresent(r.replacementFor(),
                    (id,prior)->new ClaimRow(prior.original(),r));
        }
        return List.copyOf(due.values());
    }

    void requireDismissal() {
        if (pending()) throw new IllegalArgumentException("Сначала завершите обед и верните миску.");
        if (outstanding()) throw new IllegalArgumentException("До увольнения выдайте замену или верните работнику деньги за обед.");
    }

    long gross() {
        long total=0;
        for (var receipt:receipts) total+=receipt.charge();
        return phase==Phase.WALKING ? total-receipts.getLast().charge() : total;
    }

    long refunds() {
        long total=0;
        for (var receipt:receipts) if (receipt.refunded()) total+=receipt.price();
        return total;
    }

    long spent() { return gross()-refunds(); }

    Receipt replacement(UUID original) {
        for (var r:receipts) if (original.equals(r.replacementFor())) return r;
        return null;
    }

    LunchLedger begin(UUID id,UUID meal,long window,int price,long available) {
        return begin(id,meal,window,price,available,false);
    }

    LunchLedger begin(UUID id,UUID meal,long window,int price,long available,boolean reserved) {
        return begin(id,meal,window,price,available,reserved,null);
    }

    LunchLedger begin(UUID id,UUID meal,long window,int price,long available,boolean reserved,UUID replacementFor) {
        if (pending()) throw new IllegalArgumentException("У работника уже есть заказ");
        if (receipts.size()>=LIMIT) throw new IllegalStateException(FULL);
        if (replacementFor==null && available<price) throw new IllegalArgumentException("Не хватает заработка на обед");
        if (!receipts.isEmpty() && receipts.getLast().window()>=window
                && !(replacementFor!=null && receipts.getLast().spoiled() && receipts.getLast().window()==window))
            throw new IllegalArgumentException("Работник уже обедал в этот перерыв");
        var next=new ArrayList<>(receipts);
        next.add(new Receipt(id,meal,window,price,reserved,replacementFor,null,-1,false));
        return new LunchLedger(next,Phase.WALKING,new CompoundTag());
    }

    /** A pre-order belongs to the break during which it is actually collected. */
    LunchLedger defer(long window) {
        if (phase!=Phase.WALKING || !receipts.getLast().reserved() || window<=receipts.getLast().window())
            throw new IllegalArgumentException("Перенос возможен только на следующий перерыв до оплаты");
        var next=new ArrayList<>(receipts);
        var last=next.removeLast();
        next.add(last.at(window));
        return new LunchLedger(next,phase,cargo);
    }

    LunchLedger cancel() {
        if (phase!=Phase.WALKING) throw new IllegalStateException("Покупка уже начата");
        return new LunchLedger(receipts.subList(0,receipts.size()-1),Phase.DONE,new CompoundTag());
    }

    LunchLedger spoiled(UUID till,int portion) {
        if (till==null || phase!=Phase.PAID && phase!=Phase.EATING)
            throw new IllegalStateException("Нет оплаченной порции");
        var next=new ArrayList<>(receipts);
        var r=next.removeLast();
        next.add(new Receipt(r.id(),r.meal(),r.window(),r.price(),r.reserved(),r.replacementFor(),till,portion,false));
        return new LunchLedger(next,Phase.DONE,new CompoundTag());
    }

    LunchLedger refund(UUID original) {
        if (pending()) throw new IllegalStateException("Дождитесь окончания обеда");
        var next=new ArrayList<>(receipts);
        for (int i=0;i<next.size();i++) {
            var r=next.get(i);
            if (r.id().equals(original) && r.spoiled() && r.replacementFor()==null && !r.refunded()) {
                next.set(i,new Receipt(r.id(),r.meal(),r.window(),r.price(),r.reserved(),null,r.till(),r.portion(),true));
                return new LunchLedger(next,Phase.DONE,cargo);
            }
        }
        throw new IllegalArgumentException("Нет неоплаченного требования");
    }

    LunchLedger advance(Phase next,CompoundTag item) {
        if (next.ordinal()!=phase.ordinal()+1) throw new IllegalStateException("invalid lunch transition");
        return new LunchLedger(receipts,next,item);
    }

    /** Both payers accept the same state transitions but keep separate receipts and balances. */
    void requireTransition(LunchLedger next,long available) {
        LunchLedger expected;
        if (next.phase()==Phase.WALKING) {
            var r=next.receipts().getLast();
            expected=phase()==Phase.WALKING ? defer(r.window())
                    : begin(r.id(),r.meal(),r.window(),r.price(),available,r.reserved(),r.replacementFor());
        } else if (phase==Phase.WALKING && next.phase()==Phase.DONE) {
            expected=cancel();
        } else if ((phase==Phase.PAID || phase==Phase.EATING) && next.phase()==Phase.DONE) {
            if (next.receipts().isEmpty()) throw new IllegalArgumentException("Нет возвращённого билета");
            var r=next.receipts().getLast();
            expected=spoiled(r.till(),r.portion());
        } else if (phase==Phase.DONE && next.phase()==Phase.DONE) {
            if (next.receipts().size()!=receipts.size()) throw new IllegalArgumentException("Изменены билеты");
            int i=0;
            while (i<receipts.size() && next.receipts().get(i).equals(receipts.get(i))) i++;
            if (i==receipts.size()) throw new IllegalArgumentException("Не найден возврат");
            expected=refund(receipts.get(i).id());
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
            if (r.replacementFor()!=null) row.putUUID("ReplacementFor",r.replacementFor());
            if (r.spoiled()) {
                row.putUUID("SpoiledAt",r.till());
                row.putInt("Portion",r.portion());
            }
            if (r.refunded()) row.putBoolean("Refunded",true);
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
            entries.add(new Receipt(n.getUUID("Receipt"),n.getUUID("Meal"),SettlementData.number(n,"Window"),
                    n.getInt("Price"),n.getBoolean("Reserved"),n.hasUUID("ReplacementFor")?n.getUUID("ReplacementFor"):null,
                    n.hasUUID("SpoiledAt")?n.getUUID("SpoiledAt"):null,n.contains("Portion")?n.getInt("Portion"):-1,n.getBoolean("Refunded")));
        }
        var result=new LunchLedger(entries,Phase.valueOf(tag.getString("Phase")),tag.getCompound("Dish"));
        if (!result.write().equals(tag)) throw new IllegalArgumentException("invalid lunch ledger");
        return result;
    }
}
