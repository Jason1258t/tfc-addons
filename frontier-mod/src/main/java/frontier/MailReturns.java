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
        BlockPos road(Address dest) { return core.atY(dest.pos.getY()); }
        void check(Address dest) {
            // The book may stand on the raised foundation of the trading post.
            int rise=core.getY()-dest.pos.getY();
            require(town.equals(dest.town) && !owner.equals(dest.owner) && rise>=0 && rise<=1
                    && road(dest).distManhattan(dest.pos)<=48 && !road(dest).equals(dest.pos),"Сверьте адрес фактории");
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

    record Approach(BlockPos entrance,BlockPos stand) {}
    static Approach approach(TradePost.Layout post,BlockPos road,Direction direction) {
        if (post==null || direction!=post.front()) return null;
        var counter=post.customer();
        if (!counter.atY(road.getY()).equals(road.relative(direction))) return null;
        return new Approach(counter,road.relative(direction,2));
    }

    private static Approach entrance(ServerLevel level,CourierAccess access,BlockPos core) {
        if (!level.hasChunkAt(core) || !(level.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be)
                || be.isRemoved() || be.postLayout()==null) return null;
        var post=be.postLayout();
        var entry=approach(post,access.binding().source(),post.front());
        if (entry==null || !CourierWalk.clear(level,entry.stand) || !level.hasChunkAt(entry.entrance)
                || !level.getBlockState(entry.entrance).isAir()
                || !FreeFarmCounter.unclaimed(level,entry.entrance,entry.stand)) return null;
        return entry;
    }

    static boolean reachable(ServerLevel level,CourierAccess access,BlockPos core) {
        var entry=entrance(level,access,core);
        return entry!=null && PostRoute.reaches(level,access.mob(),access.binding().source(),entry.stand);
    }

    static boolean arrived(ServerLevel level,CourierAccess access,Trip t) {
        var entry=entrance(level,access,t.depot.core);
        if (entry==null) { t.walk.stop(); return false; }
        if (!entry.stand.equals(t.stand)) {
            t.walk.stop();
            t.stand=entry.stand;
        }
        // The clerk's counter may be a block above the road. Only the road belongs to the walking path.
        return t.walk.meet(level,access,entry.entrance.atY(entry.stand.getY()),entry.stand);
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
