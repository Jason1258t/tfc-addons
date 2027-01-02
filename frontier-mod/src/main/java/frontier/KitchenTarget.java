package frontier;

import frontier.DiningRoom.Counter;
import frontier.LandBook.Request;
import java.lang.ref.WeakReference;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.Territory.require;

/** One standing instruction per titled counter. Spending is derived from actual sales, never from edits. */
final class KitchenTarget {
    static final String KEY="FrontierKitchenTarget";
    static final String CHANGED="Условия пополнения изменились. Обновите план";
    static final String HELD="Сверьте план закупок с именным прилавком";
    static final String OVER="Недостаточно лимита на этот период";
    private KitchenTarget() {}

    record Plan(Counter point,BlockPos core,int batches,int limit,boolean paused,UUID revision) {
        Plan {
            core=core.immutable();
            LandBook.targetChoice(batches,limit);
            require((!paused || batches>0) && !revision.equals(LandBook.NONE)
                    && !core.equals(point.store()) && !core.equals(point.pot()),HELD);
        }
        boolean enabled() {return batches>0;}
        Plan pause() {return new Plan(point,core,batches,limit,true,UUID.randomUUID());}
        CompoundTag save() {
            var n=new CompoundTag();
            n.put("Point",point.write());
            n.putLong("Core",core.asLong());
            n.putInt("Batches",batches);
            n.putInt("Limit",limit);
            n.putBoolean("Paused",paused);
            n.putUUID("Revision",revision);
            return n;
        }
        static Plan read(CompoundTag n) {
            var plan=new Plan(Counter.read(n.getCompound("Point")),BlockPos.of(n.getLong("Core")),
                    n.getInt("Batches"),n.getInt("Limit"),n.getBoolean("Paused"),n.getUUID("Revision"));
            require(plan.save().equals(n),HELD);
            return plan;
        }
        void stamp(ChestBlockEntity chest) {
            chest.getPersistentData().put(KEY,save());
            chest.setChanged();
        }
    }

    record Balance(long period,long spent,long reserved) {
        Balance {require(period>=0 && spent>=0 && reserved>=0,HELD);}
        long available(Plan plan) {
            if (plan==null || !plan.enabled()) return Long.MAX_VALUE;
            return Math.max(0,plan.limit()-spent-reserved);
        }
    }

    record Offer(Counter point,Plan previous,long period,long nonce,long expires,
                 WeakReference<ChestBlockEntity> till) {
        boolean matches(Request q,Counter current,Plan plan,long now,ChestBlockEntity chest) {
            return q.action()==LandBook.Action.FARM_TARGET_SET && nonce!=0 && nonce==q.revision()
                    && now<expires && now/24000L==period && point.equals(current)
                    && q.id().equals(LandBook.NONE) && point.store().equals(q.first())
                    && point.store().equals(q.center()) && point.pot().equals(q.last())
                    && java.util.Objects.equals(previous,plan) && chest!=null && till.get()==chest;
        }
    }

    static Plan decode(Counter point,BlockPos core,int choice) {
        int batches=choice/1000,limit=choice%1000;
        require(choice==LandBook.targetChoice(batches,limit),CHANGED);
        return new Plan(point,core,batches,limit,false,UUID.randomUUID());
    }
}
