package frontier;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.ToIntFunction;
import net.minecraft.world.item.ItemStack;
import static frontier.FarmMarket.*;
import static frontier.FarmInventory.WALLET;

/** Reconstructed from confirmed physical transfers. Trial instances are discarded on refusal. */
final class FarmBook {
    record Entry(Request request, Receipt receipt) {}
    record Sale(UUID lot, ItemStack goods) {}
    record Tax(long spur, int carry) {}

    final UUID owner;
    final FarmInventory inventory;
    final Map<UUID, Entry> journal = new LinkedHashMap<>();
    private final Map<UUID, Receipt> reservations = new HashMap<>();
    private final Map<UUID, Sale> refundable = new HashMap<>();
    // Slot 0 remains the original F2 shelf. Additional stock never uses supply or money slots.
    private static final class Shelf {
        final FarmInventory bin;
        UUID lot;
        ItemStack template=ItemStack.EMPTY;
        Shelf(FarmInventory bin) {this.bin=bin;}
        ItemStack stock() {return bin.get(0);}
    }
    private final List<Shelf> shelves;
    long period = -1, closeAttempt = 1, revenue, expenses, refunds;
    int rate, carry;
    boolean due;
    UUID lastTax;
    final Map<UUID, UUID> lastPlayer = new HashMap<>();

    FarmBook(UUID owner, ToIntFunction<ItemStack> denomination) {
        this.owner = owner;
        inventory = new FarmInventory(27, denomination);
        shelves=List.of(new Shelf(inventory),new Shelf(new FarmInventory(1,denomination)),
                new Shelf(new FarmInventory(1,denomination)));
    }

    private int reserved(UUID lot) {
        return reservations.values().stream().filter(r->r.link().equals(lot)).mapToInt(Receipt::count).sum();
    }

    private Shelf shelf(UUID id) {
        return shelves.stream().filter(s->id.equals(s.lot)).findFirst().orElseThrow(()->fail("CONFLICT"));
    }

    private Shelf emptyShelf(ItemStack goods) {
        for (var s:shelves) if (!s.template.isEmpty() && goods.is(s.template.getItem())) {
            if (!s.stock().isEmpty()) throw fail("CONFLICT");
            return s;
        }
        for (var s:shelves) if (s.lot==null) return s;
        // A sold-out lot may still be refunded until its shelf is reused.
        return shelves.stream().filter(s->s.stock().isEmpty()).findFirst().orElseThrow(()->fail("CONFLICT"));
    }

    UUID saleLot(UUID link) {
        var entry=journal.get(link);
        return entry!=null && entry.request.action()==Action.RESERVE ? entry.request.link() : link;
    }

    UUID lotAt(int slot) {
        return shelves.get(slot==0?0:slot-26).lot;
    }

    net.minecraft.nbt.ListTag snapshot(net.minecraft.core.HolderLookup.Provider lookup) {
        var result=inventory.snapshot(lookup);
        for (int i=1;i<shelves.size();i++) {
            var extra=shelves.get(i).bin.snapshot(lookup);
            if (!extra.isEmpty()) {
                var row=extra.getCompound(0);
                row.putInt("Slot",26+i);
                result.add(row);
            }
        }
        return result;
    }
    UUID closeId() {
        return UUID.nameUUIDFromBytes(("frontier:farm/"+owner+"/"+closeAttempt).getBytes(StandardCharsets.UTF_8));
    }

    Tax tax() {
        long positive = Math.max(0, Math.subtractExact(revenue - refunds, expenses));
        long numerator = Math.addExact(Math.multiplyExact(positive, rate), carry);
        return new Tax(numerator / 10000, (int) (numerator % 10000));
    }

    View view() {
        return view(shelves.stream().filter(s->!s.stock().isEmpty()).findFirst().orElse(shelves.getFirst()));
    }

    List<View> views() {
        return shelves.stream().filter(s->!s.stock().isEmpty()).map(this::view).toList();
    }

    private View view(Shelf shelf) {
        int held = reserved(shelf.lot);
        var stack = shelf.stock();
        return new View(shelf.lot, stack.copy(), stack.getCount()-held, held, period, closeAttempt, closeId(),
                due ? tax().spur : 0, revenue, expenses, refunds, inventory.balance(WALLET), rate, carry);
    }

    Receipt replay(Request q, UUID actor) {
        var old = journal.get(q.id());
        if (old == null) return null;
        if (!old.request.equals(q) || !Objects.equals(old.receipt.player(), actor)) throw fail("CONFLICT");
        return old.receipt;
    }

    private void approve(FarmAccess.Terms terms, Request q) {
        if (terms == null || terms.unitSpur() != q.unitSpur() || terms.limit() < q.count())
            throw fail("REFUSED");
    }

    private Receipt reservation(UUID id, UUID buyer) {
        Receipt r = reservations.get(id);
        if (r == null || !buyer.equals(r.player())) throw fail("CONFLICT");
        return r;
    }

    void closing(Request q, long current) {
        if (q.action() != Action.CLOSE || period < 0 || current <= period || !q.id().equals(closeId()))
            throw fail("CONFLICT");
    }

    Receipt pending() {
        return new Receipt(closeId(), owner, null, Action.CLOSE, null, period, 0, 0, tax().spur, carry);
    }

    Receipt advance(Request q, UUID actor, long current, int bps, FarmAccess.Terms terms, FarmInventory external) {
        if (!owner.equals(q.farmer()) || journal.containsKey(q.id()) || current < 0 || bps < 0 || bps > 10000)
            throw fail("CONFLICT");
        if (q.playerAction() != (actor != null) || owner.equals(actor)) throw fail("DENIED");
        if (period == -1) {
            if (q.action() != Action.STOCK && q.action() != Action.FUND) throw fail("CONFLICT");
            period = current;
            rate = bps;
        }
        if (current < period || current == period && bps != rate || q.action() != Action.CLOSE
                && (q.id().equals(closeId()) || (current != period || due) && q.action() != Action.FUND))
            throw fail("CONFLICT");
        long oldPeriod = period;
        long amount = Math.multiplyExact(q.unitSpur(), q.count());
        int count = q.count();
        switch (q.action()) {
            case STOCK -> {
                count = external.get(0).getCount();
                ItemStack goods = external.takeGoods(0, count);
                var shelf=emptyShelf(goods);
                shelf.template = goods.copyWithCount(1);
                shelf.bin.put(goods, 0, 1);
                shelf.lot = q.id();
            }
            case RECALL -> {
                var shelf=shelf(q.link());
                if (shelf.stock().isEmpty() || reserved(shelf.lot)>0) throw fail("CONFLICT");
                count = shelf.stock().getCount();
                // Slot 0 is for future offers, slot 1 is the seed reserve. Preserve the actual old stack.
                external.put(shelf.bin.takeGoods(0,count),2,27);
                shelf.lot = null;
                shelf.template = ItemStack.EMPTY;
            }
            case FUND -> {
                amount = external.balance(1);
                if (amount <= 0) throw fail("NO_CHANGE");
                external.pay(1, inventory, WALLET, amount, false);
            }
            case RESERVE, BUY -> {
                approve(terms, q);
                var lot=saleLot(q.link());
                var shelf=shelf(lot);
                if (!q.link().equals(lot)) {
                    var r = reservation(q.link(), actor);
                    if (q.action() != Action.BUY || !r.link().equals(lot)
                            || count != r.count() || q.unitSpur() != journal.get(r.id()).request.unitSpur()) throw fail("CONFLICT");
                    reservations.remove(r.id());
                }
                if (count > terms.available(shelf.stock().getCount() - reserved(lot))) throw fail("REFUSED");
                if (q.action() == Action.RESERVE) {
                    // No payment or delivery until BUY.
                    amount = 0;
                } else {
                    external.pay(0, inventory, WALLET, amount, true);
                    var goods = shelf.bin.takeGoods(0, count);
                    refundable.put(q.id(), new Sale(lot, goods.copy()));
                    external.put(goods, 0, 36);
                    revenue = Math.addExact(revenue, amount);
                }
            }
            case CANCEL -> {
                var r = reservation(q.link(), actor);
                reservations.remove(r.id());
                count = r.count();
            }
            case SUPPLY -> {
                approve(terms, q);
                var inputs = external.takeGoods(q.slot(), count);
                inventory.put(inputs, 1, WALLET);
                inventory.pay(WALLET, external, 0, amount, true);
                expenses = Math.addExact(expenses, amount);
            }
            case REFUND -> {
                var sale = refundable.remove(q.link());
                if (sale == null) throw fail("CONFLICT");
                var shelf=shelf(sale.lot);
                Receipt paid = journal.get(q.link()).receipt;
                if (!actor.equals(paid.player()) || paid.period()!=period) throw fail("DENIED");
                count = paid.count();
                amount = paid.spur();
                var returned = external.takeGoods(q.slot(), count);
                if (!ItemStack.matches(returned, sale.goods) || !ItemStack.isSameItemSameComponents(shelf.template, returned))
                    throw fail("REFUSED");
                shelf.bin.put(returned, 0, 1);
                inventory.pay(WALLET, external, 0, amount, true);
                refunds = Math.addExact(refunds, amount);
            }
            case CLOSE -> {
                closing(q, current);
                var tax = tax();
                amount = tax.spur;
                if (amount > 0) {
                    inventory.pay(WALLET, external, 0, amount, false);
                    lastTax = q.id();
                }
                carry = tax.carry;
                closeAttempt++;
                period = current;
                rate = bps;
                revenue = expenses = refunds = 0;
                refundable.clear();
                due = false;
            }
        }
        var result = new Receipt(q.id(), owner, actor, q.action(), q.link(), oldPeriod, count, amount,
                q.action() == Action.CLOSE ? amount : 0, carry);
        if (q.action() == Action.RESERVE) reservations.put(q.id(), result);
        if (q.movesPlayerInventory()) lastPlayer.put(actor, q.id());
        journal.put(q.id(), new Entry(q, result));
        return result;
    }
}
