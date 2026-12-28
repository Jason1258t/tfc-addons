package frontier;

import frontier.KitchenAccess.Binding;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;

/** Index of live, unpaid second servings. Rebuilt in order from kitchen receipts, never from a recipe. */
final class PotLedger {
    private final Map<BlockPos,Binding> byPot=new HashMap<>(), byStore=new HashMap<>();
    private final Set<UUID> discarded=new HashSet<>(),held=new HashSet<>();

    Binding at(BlockPos pot,BlockPos store) {
        var b=byPot.get(pot);
        if (b!=byStore.get(store))
            throw new IllegalStateException("Другая кухня уже использует этот котелок или сундук");
        return b;
    }

    Binding find(BlockPos store) { return byStore.get(store); }
    boolean pending(UUID cook) { return byPot.values().stream().anyMatch(b->b.cook().equals(cook)); }
    boolean discarded(UUID source) { return discarded.contains(source); }
    boolean held(UUID source) { return held.contains(source); }
    void hold(Binding b) { held.add(b.order()); }

    void authorize(Binding b) {
        var original=at(b.pot(),b.store());
        if (original==null ? b.fromPot()!=null : !original.sameKitchen(b)
                || !original.order().equals(b.fromPot()) || held(original.order()))
            throw new IllegalStateException("Сверьте заказ и оставшуюся порцию");
    }

    Binding source(Binding b) {
        authorize(b);
        var original=byPot.get(b.pot());
        if (original==null) throw new IllegalStateException("Нет остатка");
        return original;
    }

    PotReserve.State inspect(ServerLevel level,Binding b,KitchenAccess a) {
        var original=source(b);
        var state=PotReserve.inspect(level,original,a);
        if (state==null || !state.order().equals(original.order())) throw new IllegalStateException("Остаток не подтверждён");
        return state;
    }

    void completed(Binding b) {
        authorize(b);
        if (!b.single()) return;
        if (b.fromPot()==null) {
            byPot.put(b.pot(),b);
            byStore.put(b.store(),b);
        } else remove(source(b));
    }

    private void remove(Binding b) {
        if (!byPot.remove(b.pot(),b) || !byStore.remove(b.store(),b))
            throw new IllegalStateException("Порция уже закрыта");
    }

    void discard(Binding b) {
        remove(b);
        discarded.add(b.order());
    }

    void write(Binding b,CompoundTag row) {
        if (discarded(b.order())) row.putBoolean("PotDiscarded",true);
        if (held(b.order())) row.putBoolean("PotHeld",true);
    }

    void restore(Binding b,CompoundTag row) {
        completed(b);
        if (row.contains("PotDiscarded") || row.contains("PotHeld")) {
            if (!b.single() || b.fromPot()!=null || row.contains("PotDiscarded")==row.contains("PotHeld"))
                throw new IllegalArgumentException("invalid pot receipt");
            if (row.contains("PotDiscarded")) discard(b);
            else hold(b);
        }
    }

    /** One real bowl, either from the pending refill or from the local pantry. Never touch the till. */
    record Disposal(SimpleContainer before,FarmInventory after,int slot,ArrayList<ItemStack> bowl) {
        static Disposal plan(ServerLevel level,KitchenAccess a,ItemStack carried) {
            var store=a.store();
            int size=store.getContainerSize();
            var copy=new SimpleContainer(size);
            for (int i=0;i<size;i++) {
                var item=store.getItem(i);
                if (!item.isEmpty()) copy.setItem(i,KitchenReadiness.detached(level,item));
            }
            var image=FarmInventory.copy(copy,size,ignored->-1);
            var bowl=new ArrayList<ItemStack>(1);
            if (carried!=null) {
                if (carried.getCount()!=1 || !KitchenTfc.plainBowl(carried)) throw new IllegalStateException("Проверьте миску повара");
                bowl.add(carried.copy());
            } else {
                for (int i=0;i<size;i++) if (KitchenTfc.plainBowl(image.get(i))) {
                    bowl.add(image.takeGoods(i,1));
                    break;
                }
            }
            if (bowl.isEmpty()) throw new IllegalArgumentException("Для списания нужна пустая керамическая миска");
            for (int i=0;i<size;i++) if (image.get(i).isEmpty()) return new Disposal(copy,image,i,bowl);
            throw new IllegalArgumentException("Освободите место для испорченной порции");
        }

        boolean apply(ServerPlayer owner,Binding original,KitchenAccess a) {
            var level=owner.serverLevel();
            if (!PotReserve.serve(level,original,a,bowl,true,owner)) return false;
            if (bowl.size()!=1 || !KitchenTfc.rottenSoup(bowl.getFirst()) || PotReserve.present(a)
                    || !a.store().canPlaceItem(slot,bowl.getFirst())) throw new IllegalStateException("Проверьте испорченное блюдо");
            after.put(bowl.getFirst(),slot,slot+1);
            var changes=after.changes(before,level.registryAccess());
            after.apply(a.store(),changes,level.registryAccess());
            a.store().setChanged();
            return true;
        }
    }
}
