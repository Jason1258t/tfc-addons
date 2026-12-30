package frontier;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import static frontier.MailRoutes.*;
import static frontier.Territory.require;

/** The sender's explicit departure covers only parcels already delivered in this town. */
final class MailReturns {
    private MailReturns() {}
    record Depot(UUID owner,UUID town,BlockPos core) {
        Depot {
            require(!owner.equals(LandBook.NONE) && !town.equals(LandBook.NONE),"Сверьте владельца возврата");
            core=core.immutable();
        }
        CompoundTag write() {
            var n=new CompoundTag();
            n.putUUID("Owner",owner);
            n.putUUID("Town",town);
            n.putLong("Core",core.asLong());
            return n;
        }
        static Depot read(CompoundTag n) {
            return new Depot(n.getUUID("Owner"),n.getUUID("Town"),BlockPos.of(SettlementData.number(n,"Core")));
        }
        void check(Address dest) {
            require(town.equals(dest.town) && !owner.equals(dest.owner) && core.getY()==dest.pos.getY()
                    && core.distManhattan(dest.pos)<=48 && !core.equals(dest.pos),"Сверьте адрес фактории");
        }
    }

    record Stored(Depot depot,ItemStack cargo) {
        Stored { require(MailMenu.sendable(cargo),"Сверьте содержимое возврата"); }
        CompoundTag write(UUID receipt,HolderLookup.Provider lookup) {
            var n=depot.write();
            n.putUUID("Receipt",receipt);
            n.put("Cargo",cargo.save(lookup));
            return n;
        }
    }

    static void depart(MailRoutes book,Address src,BlockPos core) {
        var depot=new Depot(src.owner,src.town,core);
        var parcels=book.boxes.values().stream()
                .filter(a->a.town.equals(src.town) && src.owner.equals(a.sender)).toList();
        // Keep the address unchanged if even one return would have no supported flat route.
        for (var a:parcels) depot.check(a);
        book.remove(src);
        for (var a:parcels) a.forward=depot;
    }

    static boolean full(MailRoutes book) {
        return book.returnsAtCore.size()+book.trips.values().stream().filter(t->t.depot!=null).count()>=LIMIT;
    }

    static void validate(MailRoutes book,Trip t,Address dest) {
        t.depot.check(dest);
        require(t.from==null && t.ticket==null && t.follows==null && t.purse.isEmpty() && MailMenu.sendable(t.cargo)
                && (t.phase==Phase.COLLECT || t.phase==Phase.BACK || t.phase==Phase.RESCUE || t.phase==Phase.HELD)
                && (t.seal==null || t.seal.returning()) && !full(book),"Сверьте обратный рейс к фактории");
    }

    // The roof leaves only one clear block under it. Stop outside the pavilion at its open side.
    static BlockPos stand(ServerLevel level,CourierAccess access,BlockPos core) {
        int shortest=Integer.MAX_VALUE;
        BlockPos result=null;
        for (var d:Direction.Plane.HORIZONTAL) {
            var entrance=core.relative(d);
            var p=core.relative(d,2);
            if (!CourierWalk.clear(level,p) || !level.hasChunkAt(entrance) || !level.getBlockState(entrance).isAir()
                    || !FreeFarmCounter.unclaimed(level,entrance,p)) continue;
            int steps=PostRoute.distance(level,access.mob(),core,p);
            if (steps<shortest) { shortest=steps; result=p; }
        }
        return result;
    }

    static boolean arrived(ServerLevel level,CourierAccess access,Trip t) {
        var core=t.depot.core;
        if (t.stand==null) t.stand=stand(level,access,core);
        if (t.stand==null) return false;
        var entrance=BlockPos.containing(core.getCenter().lerp(t.stand.getCenter(),.5));
        return level.hasChunkAt(entrance) && level.getBlockState(entrance).isAir()
                && FreeFarmCounter.unclaimed(level,t.stand,entrance)
                && t.walk.meet(level,access,entrance,t.stand);
    }

    static void store(MailRoutes book,Trip t) {
        book.mutable();
        require(book.trips.get(t.id)==t && t.depot!=null && (t.phase==Phase.BACK || t.phase==Phase.RESCUE)
                && !book.returnsAtCore.containsKey(t.id) && book.returnsAtCore.size()<LIMIT,"Сверьте квитанцию возврата");
        var entry=new Stored(t.depot,t.cargo);
        book.close(t);
        book.returnsAtCore.put(t.id,entry);
        t.cargo=ItemStack.EMPTY;
        book.boxes.get(t.to).note="Возврат хранится для отправителя в фактории";
    }

    static void claim(MailRoutes book,Depot claimant,UUID receipt,Container inventory) {
        book.mutable();
        var entry=book.returnsAtCore.get(receipt);
        require(entry!=null && entry.depot.equals(claimant) && inventory.getContainerSize()>=36,
                "Возврат не найден. Проверьте владельца и факторию");
        var transfer=MailFunds.insert(inventory,36,List.of(entry.cargo),book.lookup);
        transfer.apply();
        book.returnsAtCore.remove(receipt);
        book.changed();
    }
}
