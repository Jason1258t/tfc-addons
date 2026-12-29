package frontier;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/** One real log per trip. Only FETCH may withdraw it. The bowl stays in Run.cargo. */
final class KitchenFuel {
    enum Step { NONE, FETCH, CARRY, RETURN, LOADED, VERIFY }
    private Step step=Step.NONE;
    private ItemStack spare=ItemStack.EMPTY;
    // Each automatic expense must be followed by observable new recipe progress before the next.
    private int confirmed;
    private int burnBefore;

    boolean store() { return step==Step.FETCH || step==Step.RETURN; }
    boolean pending() { return store() || step==Step.CARRY; }

    void write(CompoundTag row,HolderLookup.Provider lookup) {
        if (step!=Step.NONE || confirmed>0) row.putString("FuelStep",step.name());
        if (confirmed>0) row.putInt("ConfirmedBoil",confirmed);
        if (burnBefore>0) row.putInt("BurnBefore",burnBefore);
        if (!spare.isEmpty()) row.put("Spare",spare.save(lookup));
    }

    void read(CompoundTag row,HolderLookup.Provider lookup) {
        step=Step.valueOf(row.getString("FuelStep"));
        confirmed=row.getInt("ConfirmedBoil");
        burnBefore=row.getInt("BurnBefore");
        if (confirmed<0 || burnBefore<0 || burnBefore>0 && step!=Step.LOADED)
            throw new IllegalArgumentException("invalid fire history");
        if (step==Step.CARRY || step==Step.RETURN) {
            spare=FarmInventory.parse(row,"Spare",lookup);
            if (!KitchenTfc.oneLog(spare)) throw new IllegalArgumentException("invalid spare log");
        } else if (row.contains("Spare")) throw new IllegalArgumentException("unexpected spare log");
    }

    private static int stock(KitchenAccess a) {
        var chest=a.store();
        for (int i=0;i<chest.getContainerSize();i++) {
            var stack=chest.getItem(i);
            if (KitchenTfc.is(stack,KitchenTfc.INPUTS.get(3)) && stack.getCount()<=stack.getMaxStackSize()
                    && stack.getComponentsPatch().isEmpty() && KitchenTfc.accepted(a.pot(),stack.copyWithCount(1))) return i;
        }
        return -1;
    }

    String note(ServerLevel level,KitchenAccess a,ListTag ingredients) {
        var pot=a.pot();
        if (step==Step.RETURN) return "Повар возвращает полено. Оставьте место в сундуке";
        String problem=KitchenTfc.batchProblem(level,pot,ingredients);
        if (!problem.isEmpty()) return problem;
        if (level.isRainingAt(pot.getBlockPos())) return "Укройте котелок от дождя";
        if (!KitchenTfc.shortOfHeat(level,pot)) return "";
        if (step==Step.VERIFY) return "Варка не продвинулась. Проверьте котелок и разожгите огонь вручную";
        if (step==Step.CARRY) return "Повар несёт полено к котелку";
        if (KitchenTfc.queued(pot)) {
            if (KitchenTfc.lit(pot)) return "";
            return KitchenTfc.readyLog(pot)?"Повар разжигает огонь":"Проверьте топливо в котелке";
        }
        return stock(a)<0 ? "Не хватает огня. Положите обычное дубовое полено в сундук кухни"
                : "Повар идёт за дубовым поленом";
    }

    private boolean need(ServerLevel level,KitchenAccess a,ListTag ingredients) {
        return !KitchenTfc.queued(a.pot()) && KitchenTfc.batchProblem(level,a.pot(),ingredients).isEmpty()
                && KitchenTfc.shortOfHeat(level,a.pot());
    }

    /** Run.resolve and the arrival check happen again before every call. No inventory edits in transit. */
    boolean arrive(ServerLevel level,KitchenAccess a,ListTag ingredients,Runnable hold) {
        var chest=a.store();
        var pot=a.pot();
        var lookup=level.registryAccess();
        switch (step) {
            case NONE -> {
                if (KitchenTfc.queued(pot)) {
                    if (KitchenTfc.lit(pot) || !KitchenTfc.readyLog(pot)
                            || !KitchenTfc.batchProblem(level,pot,ingredients).isEmpty()
                            || !KitchenTfc.shortOfHeat(level,pot)) return false;
                    step=Step.LOADED;
                } else {
                    if (KitchenTfc.lit(pot) && KitchenTfc.boil(pot)==0 || stock(a)<0 || !need(level,a,ingredients)) return false;
                    step=Step.FETCH;
                }
            }
            case FETCH -> {
                int slot=stock(a);
                if (slot<0 || !need(level,a,ingredients)) {
                    step=Step.NONE;
                    break;
                }
                if (ResidentRoutines.adjacent(level,pot.getBlockPos())==null) return false;
                var image=FarmInventory.copy(chest,chest.getContainerSize(),ignored->-1);
                var log=image.takeGoods(slot,1);
                if (!KitchenTfc.accepted(pot,log)) return false;
                var changes=image.changes(chest,lookup);
                hold.run();
                image.apply(chest,changes,lookup);
                spare=log;
                step=Step.CARRY;
            }
            case CARRY -> {
                if (!need(level,a,ingredients) || !KitchenTfc.accepted(pot,spare)) {
                    step=Step.RETURN;
                    break;
                }
                int before=pot.saveCustomOnly(lookup).getInt("burnTicks");
                hold.run();
                KitchenTfc.addSpare(pot,spare);
                spare=ItemStack.EMPTY;
                burnBefore=before;
                confirmed=Math.max(confirmed,KitchenTfc.boil(pot));
                // The next TFC server tick moves the physical log from slot 3 to slot 0.
                step=Step.LOADED;
            }
            case RETURN -> {
                int n=chest.getContainerSize();
                var image=FarmInventory.copy(chest,n,ignored->-1);
                int slot=0;
                for (;slot<n;slot++) {
                    var item=image.get(slot);
                    if (chest.canPlaceItem(slot,spare) && (item.isEmpty() || ItemStack.isSameItemSameComponents(item,spare)
                            && item.getCount()<Math.min(chest.getMaxStackSize(),item.getMaxStackSize()))) break;
                }
                if (slot==n) return false;
                image.put(spare.copy(),slot,slot+1);
                var changes=image.changes(chest,lookup);
                hold.run();
                image.apply(chest,changes,lookup);
                spare=ItemStack.EMPTY;
                step=Step.NONE;
            }
            case LOADED -> {
                if (KitchenTfc.lit(pot) && KitchenTfc.queued(pot)) return false;
                if (!KitchenTfc.lit(pot) && KitchenTfc.readyLog(pot)) {
                    // A change of weather or a temporarily blocked stove must not retire an unused log.
                    if (!KitchenTfc.batchProblem(level,pot,ingredients).isEmpty() || !KitchenTfc.shortOfHeat(level,pot))
                        return false;
                    hold.run();
                    KitchenTfc.light(pot);
                }
                // Consumption by TFC, not a missing stack, is the evidence for a new attempt.
                boolean burned=KitchenTfc.lit(pot) && !KitchenTfc.queued(pot)
                        && pot.saveCustomOnly(lookup).getInt("burnTicks")>burnBefore;
                burnBefore=0;
                step=Step.VERIFY;
                if (!burned) confirmed=Math.max(confirmed,KitchenTfc.boil(pot));
            }
            case VERIFY -> {
                int ticks=KitchenTfc.boil(pot);
                if (ticks<=confirmed || !KitchenTfc.lit(pot) || KitchenTfc.queued(pot)) return false;
                confirmed=ticks;
                step=Step.NONE;
            }
            default -> throw new IllegalStateException("Неверное состояние розжига");
        }
        return true;
    }
}
