package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

/** One explicit two-serving order. Each ticket pays for one actual TFC bowl on collection. */
public final class Supper {
    public static final int EACH=RestaurantCounter.PRICE, TOTAL=2*EACH;
    public record View(UUID order,String phase,int prepared,int sold,int discarded,UUID first,UUID second,String reason) {}
    record Ticket(UUID buyer,UUID receipt) {}
    record Reservation(Ticket first, Ticket second, int price) {
        Reservation {
            if (price!=EACH || first.receipt().equals(second.receipt()))
                throw new IllegalArgumentException("Проверьте цену и номера двух порций");
        }

        Ticket at(int index) {
            if (index!=0 && index!=1) throw new IllegalArgumentException("Выберите порцию 1 или 2");
            return index==0 ? first : second;
        }

        int index(UUID buyer,UUID receipt) {
            for (int i=0;i<2;i++) if (at(i).equals(new Ticket(buyer,receipt))) return i;
            throw new IllegalArgumentException("Порция предназначена другому покупателю или неверна квитанция");
        }

        CompoundTag write() {
            var tag=new CompoundTag();
            tag.putInt("Price",price);
            for (int i=0;i<2;i++) {
                tag.putUUID("Buyer"+i,at(i).buyer());
                tag.putUUID("Receipt"+i,at(i).receipt());
            }
            return tag;
        }

        static Reservation read(CompoundTag n) {
            var r=new Reservation(new Ticket(n.getUUID("Buyer0"),n.getUUID("Receipt0")),
                    new Ticket(n.getUUID("Buyer1"),n.getUUID("Receipt1")),n.getInt("Price"));
            if (!r.write().equals(n)) throw new IllegalArgumentException("Неверная запись заказа");
            return r;
        }
    }

    private Supper() {}

    private static void player(ServerPlayer owner) {
        if (!owner.serverLevel().getServer().isSameThread() || owner.isSpectator() || !owner.isAlive() || !owner.mayBuild())
            throw new IllegalArgumentException("Нужен владелец кухни");
    }

    public static View order(ServerPlayer owner,BlockPos core,UUID order,UUID cook,BlockPos store,int total) {
        player(owner);
        if (total!=TOTAL) throw new IllegalArgumentException("Две порции стоят "+TOTAL+" spur, оплата при получении");
        var id=owner.getUUID();
        var seats=new Reservation(new Ticket(id,UUID.randomUUID()),new Ticket(id,UUID.randomUUID()),EACH);
        KitchenJob.reserved(owner,core,order,cook,store,seats);
        return status(owner,order);
    }

    public static View status(ServerPlayer owner,UUID order) {
        player(owner);
        var job=KitchenJob.status(owner,order);
        var b=KitchenJob.ordered(owner,order);
        var seats=b.reservation();
        return new View(order,job.phase(),job.served(),Integer.bitCount(KitchenJob.issued(owner.serverLevel(),order)),
                Integer.bitCount(KitchenJob.discarded(owner.serverLevel(),order)),seats.first().receipt(),seats.second().receipt(),job.reason());
    }

    public static View cancel(ServerPlayer owner,UUID order) {
        player(owner);
        KitchenJob.ordered(owner,order);
        KitchenJob.cancel(owner,order);
        return status(owner,order);
    }

    public static boolean discardable(ServerPlayer owner,UUID order,int portion) {
        try {
            player(owner);
            var counter=Restaurant.counter(owner,order,true,true);
            return counter.till().discardable(portion-1,s->KitchenReadiness.detached(owner.serverLevel(),s),KitchenTfc::rottenSoup);
        } catch (IllegalArgumentException|IllegalStateException unavailable) {
            return false;
        }
    }

    public static String discard(ServerPlayer owner,UUID order,int portion) {
        player(owner);
        var level=owner.serverLevel();
        var counter=Restaurant.counter(owner,order,true,true);
        var till=counter.till();
        int before=till.discardedMask();
        var result=till.discard(portion-1,s->KitchenReadiness.detached(level,s),KitchenTfc::rottenSoup);
        if ("OK".equals(result)) KitchenJob.recordDiscard(level,counter.binding(),before,till.discardedMask());
        return result;
    }

    public static String collect(ServerPlayer buyer,UUID order,int portion,int price) {
        player(buyer);
        var b=KitchenJob.completed(buyer.serverLevel(),order);
        var seats=b.reservation();
        if (seats==null || price!=seats.price()) throw new IllegalArgumentException("Проверьте заказ и цену порции");
        var ticket=seats.at(portion-1);
        if (!ticket.buyer().equals(buyer.getUUID())) throw new IllegalArgumentException("Чужая порция");
        var counter=Restaurant.counter(buyer,order,false,true);
        return Restaurant.collect(buyer,counter,ticket.receipt());
    }
}
