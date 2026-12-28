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
    private UUID lot;
    private ItemStack template = ItemStack.EMPTY;
    long period = -1, closeAttempt = 1, revenue, expenses, refunds;
    int rate, carry;
    boolean due;
    UUID lastTax;
    final Map<UUID, UUID> lastPlayer = new HashMap<>();

    FarmBook(UUID owner, ToIntFunction<ItemStack> denomination) {
        this.owner = owner;
        inventory = new FarmInventory(27, denomination);
    }

    private int reserved() { return reservations.values().stream().mapToInt(Receipt::count).sum(); }
    UUID closeId() {
        return UUID.nameUUIDFromBytes(("frontier:farm/"+owner+"/"+closeAttempt).getBytes(StandardCharsets.UTF_8));
    }

    Tax tax() {
        long positive = Math.max(0, Math.subtractExact(revenue - refunds, expenses));
        long numerator = Math.addExact(Math.multiplyExact(positive, rate), carry);
        return new Tax(numerator / 10000, (int) (numerator % 10000));
    }

    View view() {
        int held = reserved();
        var stack = inventory.get(0);
        return new View(lot, stack.copy(), stack.getCount()-held, held, period, closeAttempt, closeId(),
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
                if (!inventory.get(0).isEmpty() || !reservations.isEmpty()) throw fail("CONFLICT");
                count = external.get(0).getCount();
                ItemStack goods = external.takeGoods(0, count);
                template = goods.copyWithCount(1);
                inventory.put(goods, 0, 1);
                lot = q.id();
            }
            case RECALL -> {
                if (!q.link().equals(lot) || inventory.get(0).isEmpty() || !reservations.isEmpty())
                    throw fail("CONFLICT");
                count = inventory.get(0).getCount();
                // Slot 0 is for future offers, slot 1 is the seed reserve. Preserve the actual old stack.
                external.put(inventory.takeGoods(0,count),2,27);
                lot = null;
            }
            case FUND -> {
                amount = external.balance(1);
                if (amount <= 0) throw fail("NO_CHANGE");
                external.pay(1, inventory, WALLET, amount, false);
            }
            case RESERVE, BUY -> {
                approve(terms, q);
                if (!q.link().equals(lot)) {
                    var r = reservation(q.link(), actor);
                    if (q.action() != Action.BUY || !r.link().equals(lot)
                            || count != r.count() || q.unitSpur() != journal.get(r.id()).request.unitSpur()) throw fail("CONFLICT");
                    reservations.remove(r.id());
                }
                if (count > terms.available(inventory.get(0).getCount() - reserved())) throw fail("REFUSED");
                if (q.action() == Action.RESERVE) {
                    // No payment or delivery until BUY.
                    amount = 0;
                } else {
                    external.pay(0, inventory, WALLET, amount, true);
                    var goods = inventory.takeGoods(0, count);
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
                if (sale == null || !sale.lot.equals(lot)) throw fail("CONFLICT");
                Receipt paid = journal.get(q.link()).receipt;
                if (!actor.equals(paid.player()) || paid.period()!=period) throw fail("DENIED");
                count = paid.count();
                amount = paid.spur();
                var returned = external.takeGoods(q.slot(), count);
                if (!ItemStack.matches(returned, sale.goods) || !ItemStack.isSameItemSameComponents(template, returned))
                    throw fail("REFUSED");
                inventory.put(returned, 0, 1);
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
