package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

/** Each explicit ticket pays for one actual TFC bowl on collection. */
public final class Supper {
    public static final int EACH=RestaurantCounter.PRICE, TOTAL=2*EACH;
    public record View(UUID order,String phase,int prepared,int sold,int discarded,UUID first,UUID second,String reason) {}
    record Ticket(UUID buyer,UUID receipt) {}
    record Reservation(Ticket first, Ticket second, int price,boolean worker,boolean keeper,UUID replacementFor) {
        Reservation(Ticket first,Ticket second,int price,boolean worker,boolean keeper) {
            this(first,second,price,worker,keeper,null);
        }
        Reservation(Ticket first,Ticket second,int price,boolean worker) { this(first,second,price,worker,false); }
        Reservation(Ticket first,Ticket second,int price) { this(first,second,price,false); }

        Reservation {
            if (price!=EACH || replacementFor!=null && (!worker || replacementFor.equals(first.receipt())) || keeper && !worker || second!=null && (worker || first.receipt().equals(second.receipt())))
                throw new IllegalArgumentException("Проверьте цену и номера двух порций");
        }

        int count() { return second==null ? 1 : 2; }
        int mask() { return (1<<count())-1; }

        Ticket at(int index) {
            if (index<0 || index>=count()) throw new IllegalArgumentException("Нет такой порции в заказе");
            return index==0 ? first : second;
        }

        int index(UUID buyer,UUID receipt) {
            for (int i=0;i<count();i++) if (at(i).equals(new Ticket(buyer,receipt))) return i;
            throw new IllegalArgumentException("Порция предназначена другому покупателю или неверна квитанция");
        }

        CompoundTag write() {
            var tag=new CompoundTag();
            tag.putInt("Price",price);
            if (second==null) tag.putBoolean("Single",true);
            if (worker) tag.putBoolean("Worker",true);
            if (keeper) tag.putBoolean("Keeper",true);
            if (replacementFor!=null) tag.putUUID("ReplacementFor",replacementFor);
            for (int i=0;i<count();i++) {
                tag.putUUID("Buyer"+i,at(i).buyer());
                tag.putUUID("Receipt"+i,at(i).receipt());
            }
            return tag;
        }

        static Reservation read(CompoundTag n) {
            var r=new Reservation(new Ticket(n.getUUID("Buyer0"),n.getUUID("Receipt0")),
                    n.getBoolean("Single") ? null : new Ticket(n.getUUID("Buyer1"),n.getUUID("Receipt1")),
                    n.getInt("Price"),n.getBoolean("Worker"),n.getBoolean("Keeper"),
                    n.hasUUID("ReplacementFor") ? n.getUUID("ReplacementFor") : null);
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

    public static View single(ServerPlayer owner,BlockPos core,UUID order,UUID cook,BlockPos store,int price) {
        player(owner);
        var seats=new Reservation(new Ticket(owner.getUUID(),UUID.randomUUID()),null,price);
        KitchenJob.reserved(owner,core,order,cook,store,seats);
        return status(owner,order);
    }

    // K8 verifies the contract and purse before assigning a municipal meal.
    static View forWorker(ServerPlayer owner,BlockPos core,UUID order,UUID cook,BlockPos store,
                          UUID worker,UUID receipt,int price) {
        return forWorker(owner,core,order,cook,store,worker,receipt,price,false);
    }

    static View forWorker(ServerPlayer owner,BlockPos core,UUID order,UUID cook,BlockPos store,
                          UUID worker,UUID receipt,int price,boolean autonomous) {
        player(owner);
        var seats=new Reservation(new Ticket(worker,receipt),null,price,true);
        if (autonomous) KitchenJob.chosen(owner,core,order,cook,store,seats);
        else KitchenJob.reserved(owner,core,order,cook,store,seats);
        return status(owner,order);
    }

    static void forKeeper(ServerPlayer owner,BlockPos core,UUID order,UUID cook,BlockPos store,
                          UUID worker,UUID receipt) {
        player(owner);
        var seats=new Reservation(new Ticket(worker,receipt),null,EACH,true,true);
        KitchenJob.chosen(owner,core,order,cook,store,seats);
    }

    static boolean matchesWorker(ServerPlayer owner,UUID order,UUID worker,UUID receipt) {
        return matchesWorker(owner,order,worker,receipt,false);
    }

    static boolean matchesWorker(ServerPlayer owner,UUID order,UUID worker,UUID receipt,boolean keeper) {
        player(owner);
        var seats=KitchenJob.ordered(owner,order).reservation();
        return seats.worker() && seats.keeper()==keeper && seats.first().equals(new Ticket(worker,receipt));
    }

    public static UUID source(ServerPlayer owner,UUID order) {
        player(owner);
        var b=KitchenJob.ordered(owner,order);
        return !b.single() ? null : b.fromPot()==null ? order : b.fromPot();
    }

    public static UUID reserveAt(ServerPlayer owner,BlockPos core,UUID cook,BlockPos store) {
        player(owner);
        return KitchenJob.reserveAt(owner,core,cook,store);
    }

    public static String remainder(ServerPlayer owner,UUID order) {
        player(owner);
        return KitchenJob.remainder(owner,order);
    }

    public static boolean canDiscardRemainder(ServerPlayer owner,UUID order) {
        try {
            player(owner);
            return KitchenJob.discardRemainder(owner,order,false).equals("AVAILABLE");
        } catch (IllegalStateException|IllegalArgumentException unavailable) {
            return false;
        }
    }

    public static String discardRemainder(ServerPlayer owner,UUID order) {
        player(owner);
        return KitchenJob.discardRemainder(owner,order,true);
    }

    public static View status(ServerPlayer owner,UUID order) {
        player(owner);
        var job=KitchenJob.status(owner,order);
        var b=KitchenJob.ordered(owner,order);
        var seats=b.reservation();
        return new View(order,job.phase(),job.served(),Integer.bitCount(KitchenJob.issued(owner.serverLevel(),order)),
                Integer.bitCount(KitchenJob.discarded(owner.serverLevel(),order)),seats.first().receipt(),
                seats.second()==null ? null : seats.second().receipt(),job.reason());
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
        if (seats==null || seats.worker() || price!=seats.price()) throw new IllegalArgumentException("Проверьте заказ и цену порции");
        var ticket=seats.at(portion-1);
        if (!ticket.buyer().equals(buyer.getUUID())) throw new IllegalArgumentException("Чужая порция");
        var counter=Restaurant.counter(buyer,order,false,true);
        return Restaurant.collect(buyer,counter,ticket.receipt());
    }
}
