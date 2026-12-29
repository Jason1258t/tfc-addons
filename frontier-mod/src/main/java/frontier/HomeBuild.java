package frontier;

import frontier.WarehouseVisit.Call;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.Territory.require;

/** The parcel owns the signed order. The work chest owns the materials. */
public final class HomeBuild {
    static final String STAMP="FrontierHomeBuild";
    private HomeBuild() {}

    static final class Order {
        final UUID town,owner;
        final BlockPos core,chest;
        final Call call;
        final HomeSupply supply;
        final int total;
        int shipped,done;
        boolean installing,complete;
        // Only movement and the visible explanation are transient.
        BlockPos entrance,goal;
        String note="";

        Order(UUID town,UUID owner,BlockPos core,BlockPos chest,Call call,HomeSupply supply,int total) {
            this.town=town;
            this.owner=owner;
            this.core=core.immutable();
            this.chest=chest.immutable();
            this.call=call;
            this.supply=supply;
            this.total=total;
            require(total>0 && total<=1024 && !chest.equals(core) && !owner.equals(call.worker())
                    && !java.util.List.of(town,owner,call.id(),call.worker(),call.job()).contains(LandBook.NONE)
                    && supply.trips().stream().noneMatch(t->t.from().equals(chest) || t.keeper().equals(call.worker())
                    || t.job().equals(call.job())) && supply.trips().stream().mapToInt(HomeSupply.Trip::count).sum()<=total,
                    "Проверьте назначение строителя и ведомость");
        }

        boolean complete() { return complete; }
        boolean waiting() { return shipped<supply.trips().size(); }
        int done() { return done; }
        UUID worker() { return call.worker(); }
        UUID id() { return call.id(); }

        CompoundTag save() {
            var t=new CompoundTag();
            t.putUUID("Order",call.id());
            t.putUUID("Worker",call.worker());
            t.putUUID("Job",call.job());
            t.putLong("Start",call.start());
            t.putUUID("Town",town);
            t.putUUID("Owner",owner);
            t.putLong("Core",core.asLong());
            t.putLong("Chest",chest.asLong());
            t.put("Supply",supply.save());
            t.putInt("Shipped",shipped);
            t.putInt("Done",done);
            t.putInt("Total",total);
            t.putBoolean("Installing",installing);
            t.putBoolean("Complete",complete);
            return t;
        }

        static Order load(CompoundTag t) {
            var call=new Call(t.getUUID("Order"),t.getUUID("Worker"),t.getUUID("Job"),SettlementData.number(t,"Start"));
            var r=new Order(t.getUUID("Town"),t.getUUID("Owner"),BlockPos.of(SettlementData.number(t,"Core")),
                    BlockPos.of(SettlementData.number(t,"Chest")),call,HomeSupply.read(t.getCompound("Supply")),t.getInt("Total"));
            r.shipped=t.getInt("Shipped");
            r.done=t.getInt("Done");
            r.installing=t.getBoolean("Installing");
            r.complete=t.getBoolean("Complete");
            require(t.equals(r.save()) && r.done>=0 && r.done<=r.total && r.shipped>=0 && r.shipped<=r.supply.trips().size()
                    && (!r.waiting() || r.done==0 && !r.installing)
                    && (!r.complete || r.done==r.total) && (!r.installing || r.done<r.total),
                    "Повреждена запись о строительстве дома");
            return r;
        }

        void stamp(ChestBlockEntity source) {
            source.getPersistentData().put(STAMP,save());
            source.setChanged();
        }
    }
}
