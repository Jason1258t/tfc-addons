package frontier;

import java.util.Arrays;
import java.util.BitSet;
import java.util.function.ToIntFunction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/** Detached transaction image. Only the final changed slots are written back. */
final class FarmInventory {
    static final int WALLET = 9; // 0 stock, 1..8 supplies, 9..26 private money
    private final ItemStack[] stacks;
    private final BitSet enabled;
    private final ToIntFunction<ItemStack> denomination;

    FarmInventory(int size, ToIntFunction<ItemStack> denomination) {
        this.denomination = denomination;
        stacks = new ItemStack[size];
        Arrays.fill(stacks, ItemStack.EMPTY);
        enabled = new BitSet(size);
        enabled.set(0, size);
    }

    static FarmInventory copy(Container source, int size, ToIntFunction<ItemStack> denomination) {
        var image = new FarmInventory(size, denomination);
        for (int i = 0; i < size; i++) image.stacks[i] = source.getItem(i).copy();
        return image;
    }

    ItemStack get(int slot) { return stacks[slot]; }
    private int coin(int slot) { return stacks[slot].isEmpty() ? -1 : denomination.applyAsInt(stacks[slot]); }

    private long[] coins(int first) {
        long[] counts = new long[PayrollPlan.VALUES.length];
        for (int i = first; i < stacks.length; i++) {
            int d = coin(i);
            if (d >= 0) counts[d] += stacks[i].getCount();
        }
        return counts;
    }

    long balance(int first) {
        long result = 0;
        var counts = coins(first);
        for (int i = 0; i < counts.length; i++) result += counts[i] * PayrollPlan.VALUES[i];
        return result;
    }

    ItemStack takeGoods(int slot, int count) {
        ItemStack stack = stacks[slot];
        if (count < 1 || stack.getCount() < count || stack.getCount() > stack.getMaxStackSize()
                || denomination.applyAsInt(stack) != -1) throw FarmMarket.fail("REFUSED");
        return stack.split(count);
    }

    void put(ItemStack incoming, int first, int end) {
        for (int pass = 0; pass <= 1; pass++) {
            for (int i = first; i < end && !incoming.isEmpty(); i++) {
                if (!enabled.get(i)) continue;
                ItemStack current = stacks[i];
                if (pass == 0 && ItemStack.isSameItemSameComponents(current, incoming)) {
                    int amount = Math.min(incoming.getCount(), current.getMaxStackSize() - current.getCount());
                    if (amount > 0) {
                        current.grow(amount);
                        incoming.shrink(amount);
                    }
                } else if (pass == 1 && current.isEmpty()) {
                    stacks[i] = incoming.split(incoming.getMaxStackSize());
                }
            }
        }
        if (!incoming.isEmpty()) throw FarmMarket.fail("NO_SPACE");
    }

    private void transfer(int first, int[] plan, FarmInventory recipient, int start) {
        for (int i = first; i < stacks.length; i++) {
            int d = coin(i);
            if (d < 0 || plan[d] == 0) continue;
            int n = Math.min(plan[d], stacks[i].getCount());
            plan[d] -= n;
            recipient.put(stacks[i].split(n), start, recipient.stacks.length);
        }
        for (int remaining : plan) if (remaining != 0) throw new IllegalStateException("coin plan");
    }

    // One bounded, exact exchange. No fractional item and no denominations manufactured.
    void pay(int first, FarmInventory recipient, int start, long amount, boolean allowChange) {
        long original = balance(first), other = recipient.balance(start);
        if (amount <= 0 || original < amount) throw FarmMarket.fail("NO_CHANGE");
        long[] available = coins(first), change = recipient.coins(start);
        long limit = allowChange ? Math.min(Math.min(original-amount, other), PayrollPlan.VALUES[0]-1) : 0;
        for (int extra = 0; extra <= limit; extra++) {
            // All denominations divide the next larger one. Greedy is exact if a solution exists.
            int[] payment = exact(amount + extra, available);
            if (payment == null) continue;
            int[] back = exact(extra, change);
            if (back == null) continue;
            // Keep both sides in transit so a full wallet may reuse vacated slots.
            var outgoing = new FarmInventory(stacks.length, denomination);
            var incoming = new FarmInventory(recipient.stacks.length, denomination);
            transfer(first, payment, outgoing, 0);
            recipient.transfer(start, back, incoming, 0);
            for (var item : outgoing.stacks) recipient.put(item, start, recipient.stacks.length);
            for (var item : incoming.stacks) put(item, first, stacks.length);
            if (balance(first) != original - amount || recipient.balance(start) != other + amount)
                throw new IllegalStateException("unbalanced exchange");
            return;
        }
        throw FarmMarket.fail("NO_CHANGE");
    }

    private static int[] exact(long amount, long[] available) {
        int[] plan = new int[available.length];
        for (int i = 0; i < plan.length; i++) {
            plan[i] = (int) Math.min(available[i], amount / PayrollPlan.VALUES[i]);
            amount -= plan[i] * PayrollPlan.VALUES[i];
        }
        return amount == 0 ? plan : null;
    }

    ListTag snapshot(HolderLookup.Provider lookup) {
        var list = new ListTag();
        for (int i = 0; i < stacks.length; i++) {
            if (stacks[i].isEmpty()) continue;
            var slot = new CompoundTag();
            slot.putInt("Slot",i);
            slot.put("Stack",stacks[i].save(lookup));
            list.add(slot);
        }
        return list;
    }

    ListTag changes(Container source, HolderLookup.Provider lookup) {
        var list = new ListTag();
        for (int i = 0; i < stacks.length; i++) {
            var before = source.getItem(i);
            if (ItemStack.matches(before, stacks[i])) continue;
            var row = new CompoundTag();
            row.putInt("Slot", i);
            row.put("Before", before.saveOptional(lookup));
            row.put("After", stacks[i].saveOptional(lookup));
            list.add(row);
        }
        return list;
    }

    static FarmInventory before(int size, ListTag changes, HolderLookup.Provider lookup,
                                ToIntFunction<ItemStack> denomination) {
        var result = new FarmInventory(size, denomination);
        result.enabled.clear();
        for (Tag item : changes) {
            var change = (CompoundTag) item;
            int slot = change.getInt("Slot");
            if (!change.contains("Slot", Tag.TAG_INT) || slot < 0 || slot >= size || result.enabled.get(slot))
                throw new IllegalArgumentException("bad farm slot");
            result.enabled.set(slot);
            result.stacks[slot] = parse(change, "Before", lookup);
        }
        return result;
    }

    static ItemStack parse(CompoundTag row, String name, HolderLookup.Provider lookup) {
        if (!(row.get(name) instanceof CompoundTag tag)) throw new IllegalArgumentException("missing stack");
        if (tag.isEmpty()) return ItemStack.EMPTY;
        var stack = ItemStack.parse(lookup, tag).orElseThrow();
        if (stack.getCount() > stack.getMaxStackSize() || !stack.save(lookup).equals(tag))
            throw new IllegalArgumentException("stack did not round-trip");
        return stack;
    }

    void verify(ListTag changes, HolderLookup.Provider lookup) {
        for (Tag item : changes) {
            var row = (CompoundTag) item;
            if (!get(row.getInt("Slot")).saveOptional(lookup).equals(row.get("After"))
                    || row.get("Before").equals(row.get("After"))) throw new IllegalArgumentException("farm delta");
        }
    }

    void apply(Container source, ListTag changes, HolderLookup.Provider lookup) {
        check(source, changes, lookup, "Before");
        for (Tag item : changes) {
            int slot = ((CompoundTag) item).getInt("Slot");
            source.setItem(slot, get(slot).copy());
        }
        source.setChanged();
        check(source, changes, lookup, "After");
    }

    private static void check(Container source, ListTag changes, HolderLookup.Provider lookup, String key) {
        for (Tag item : changes) {
            var row = (CompoundTag) item;
            if (!row.get(key).equals(source.getItem(row.getInt("Slot")).saveOptional(lookup)))
                throw new IllegalStateException("inventory changed");
        }
    }
}
