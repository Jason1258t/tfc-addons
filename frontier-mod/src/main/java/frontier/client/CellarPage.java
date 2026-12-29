package frontier.client;

import frontier.LandBook;
import frontier.LandBook.Request;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import static frontier.LandBook.Action.*;

/** choice=2 on the cheese channel targets the support block, never the wheel's own position. */
record CellarPage(UUID worker,BlockPos work,UUID order,BlockPos floor,String phase,String status,
                  UUID wheel,int remaining,boolean lost) {
    private static final int CELLAR=2,LOSS=4;
    static Request list(int menu,BlockPos core,BlockPos work) {
        return new Request(menu,CHEESE_LIST,core,work,work,LandBook.NONE,0,CELLAR);
    }

    static BlockPos position(String x,String y,String z) {
        try {
            var p=new BlockPos(Integer.parseInt(x),Integer.parseInt(y),Integer.parseInt(z));
            return p.equals(BlockPos.of(p.asLong()))?p:null;
        } catch (NumberFormatException invalid) {return null;}
    }

    private static boolean matches(CompoundTag p,LandBook.Action action,UUID worker,BlockPos work) {
        return action.name().equals(p.getString("Action")) && p.getBoolean("Success") && !p.contains("Error")
                && p.contains("Cellar",Tag.TAG_BYTE) && p.getByte("Cellar")==1 && !p.contains("Barrels") && !p.contains("Service")
                && p.hasUUID("Worker") && worker.equals(p.getUUID("Worker")) && !worker.equals(LandBook.NONE)
                && p.contains("Work",Tag.TAG_LONG) && work.asLong()==p.getLong("Work");
    }

    static CellarPage read(UUID worker,BlockPos work,CompoundTag p) {
        if (!matches(p,CHEESE_LIST,worker,work) || p.contains("Signature") || p.contains("Cleared")
                || p.contains("Confirmed")) return null;
        if (!p.contains("Order")) {
            if (p.contains("Floor") || p.contains("Phase") || p.contains("Status") || p.contains("Lost")
                    || p.contains("Remaining") || p.contains("WheelOrder")
                    || p.contains("Reason") && !p.contains("Reason",Tag.TAG_STRING)) return null;
            return new CellarPage(worker,work,null,null,"",p.getString("Reason"),null,-1,false);
        }
        return current(worker,work,p);
    }

    private static CellarPage current(UUID worker,BlockPos work,CompoundTag p) {
        if (!p.hasUUID("Order") || p.getUUID("Order").equals(LandBook.NONE)
                || !p.contains("Floor",Tag.TAG_LONG) || p.getString("Status").isBlank()) return null;
        String phase=p.getString("Phase");
        UUID wheel=p.hasUUID("WheelOrder")?p.getUUID("WheelOrder"):null;
        if (p.contains("WheelOrder") && (wheel==null || LandBook.NONE.equals(wheel) || wheel.equals(p.getUUID("Order"))))
            return null;
        int remaining=p.contains("Remaining",Tag.TAG_INT)?p.getInt("Remaining"):-1;
        if (p.contains("Remaining") && (!phase.equals("RIPEN") || remaining<1 || remaining>4)) return null;
        if (p.contains("Lost") && (!p.contains("Lost",Tag.TAG_BYTE) || p.getByte("Lost")!=0 && p.getByte("Lost")!=1))
            return null;
        boolean lost=p.getBoolean("Lost");
        // An unavailable chunk, a translated status or a missing counter never authorizes a loss.
        if (lost && (wheel==null || remaining<1)) return null;
        return switch (phase) {
            case "PICKUP","PLACE","RIPEN","HELD" -> new CellarPage(worker,work,p.getUUID("Order"),
                    BlockPos.of(p.getLong("Floor")),phase,p.getString("Status"),wheel,remaining,lost);
            default -> null;
        };
    }

    boolean follows(CellarPage old) {
        return old==null || old.order==null || order==null || old.order.equals(order) && old.floor.equals(floor)
                && (old.wheel==null || wheel==null || old.wheel.equals(wheel));
    }

    boolean ready() {return order==null && status.isBlank();}
    Request quote(int menu,BlockPos core,BlockPos target) {
        if (!ready() || target==null || !BlockPos.of(target.asLong()).equals(target)) return null;
        return new Request(menu,CHEESE_QUOTE,core,work,target,worker,0,CELLAR);
    }

    Request lossQuote(int menu,BlockPos core) {
        return lost?new Request(menu,CHEESE_QUOTE,core,work,floor,worker,0,LOSS):null;
    }

    private static boolean target(Request q,CompoundTag p,int choice) {
        return q!=null && q.choice()==choice && matches(p,q.action(),q.id(),q.first())
                && p.contains("Floor",Tag.TAG_LONG) && q.last().asLong()==p.getLong("Floor")
                && p.hasUUID("WheelOrder") && !p.getUUID("WheelOrder").equals(LandBook.NONE);
    }
    static Offer review(Request q,CompoundTag p) {
        if (!target(q,p,CELLAR) || p.contains("Order") || p.contains("Lost")) return null;
        return bill(q,p,null,-1);
    }
    Offer reviewLoss(Request q,CompoundTag p) {
        if (!lost || !target(q,p,LOSS) || !q.equals(lossQuote(q.menu(),q.center()))) return null;
        var current=current(worker,work,p);
        if (current==null || !current.lost || !current.follows(this) || current.remaining!=remaining) return null;
        return bill(q,p,order,remaining);
    }
    private static Offer bill(Request q,CompoundTag p,UUID lostOrder,int remaining) {
        if (q.action()!=CHEESE_QUOTE || q.revision()!=0 || p.contains("Cleared") || p.contains("Confirmed")
                || !p.contains("Signature",Tag.TAG_LONG) || p.getLong("Signature")==0
                || p.getString("Estimate").isBlank()) return null;
        var confirm=new Request(q.menu(),CHEESE_ASSIGN,q.center(),q.first(),q.last(),q.id(),p.getLong("Signature"),q.choice());
        return new Offer(confirm,p.getUUID("WheelOrder"),p.getString("Estimate"),lostOrder,remaining);
    }
    record Offer(Request confirm,UUID wheel,String estimate,UUID lostOrder,int remaining) {
        boolean loss() {return lostOrder!=null;}
        boolean cleared(CompoundTag p) {
            return loss() && target(confirm,p,LOSS) && !p.contains("Signature") && wheel.equals(p.getUUID("WheelOrder"))
                    && p.hasUUID("Order") && lostOrder.equals(p.getUUID("Order"))
                    && p.contains("Cleared",Tag.TAG_BYTE) && p.getByte("Cleared")==1
                    && p.contains("Confirmed",Tag.TAG_LONG) && p.getLong("Confirmed")==confirm.revision();
        }
        CellarPage receipt(CompoundTag p) {
            if (!target(confirm,p,CELLAR) || !wheel.equals(p.getUUID("WheelOrder")) || p.contains("Signature")
                    || !"PICKUP".equals(p.getString("Phase"))) return null;
            return current(confirm.id(),confirm.first(),p);
        }
    }
}
