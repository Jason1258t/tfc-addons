package frontier.client;

import frontier.LandBook;
import frontier.LandBook.Request;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import static frontier.LandBook.Action.*;

/** choice=2 on the cheese channel targets the support block, never the wheel's own position. */
record CellarPage(UUID worker,BlockPos work,UUID order,BlockPos floor,String phase,String status) {
    private static final int CELLAR=2;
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
        if (!matches(p,CHEESE_LIST,worker,work) || p.contains("Signature")) return null;
        if (!p.contains("Order")) {
            if (p.contains("Floor") || p.contains("Phase") || p.contains("Status")
                    || p.contains("Reason") && !p.contains("Reason",Tag.TAG_STRING)) return null;
            return new CellarPage(worker,work,null,null,"",p.getString("Reason"));
        }
        return current(worker,work,p);
    }

    private static CellarPage current(UUID worker,BlockPos work,CompoundTag p) {
        if (!p.hasUUID("Order") || p.getUUID("Order").equals(LandBook.NONE)
                || !p.contains("Floor",Tag.TAG_LONG) || p.getString("Status").isBlank()) return null;
        String phase=p.getString("Phase");
        return switch (phase) {
            case "PICKUP","PLACE","RIPEN","HELD" -> new CellarPage(worker,work,p.getUUID("Order"),
                    BlockPos.of(p.getLong("Floor")),phase,p.getString("Status"));
            default -> null;
        };
    }

    boolean follows(CellarPage old) {
        return old==null || old.order==null || order==null || old.order.equals(order) && old.floor.equals(floor);
    }

    boolean ready() {return order==null && status.isBlank();}
    Request quote(int menu,BlockPos core,BlockPos target) {
        if (!ready() || target==null || !BlockPos.of(target.asLong()).equals(target)) return null;
        return new Request(menu,CHEESE_QUOTE,core,work,target,worker,0,CELLAR);
    }

    private static boolean target(Request q,CompoundTag p) {
        return q!=null && q.choice()==CELLAR && matches(p,q.action(),q.id(),q.first())
                && p.contains("Floor",Tag.TAG_LONG) && q.last().asLong()==p.getLong("Floor")
                && p.hasUUID("WheelOrder") && !p.getUUID("WheelOrder").equals(LandBook.NONE);
    }
    static Offer review(Request q,CompoundTag p) {
        if (!target(q,p) || q.action()!=CHEESE_QUOTE || q.revision()!=0 || p.contains("Order")
                || !p.contains("Signature",Tag.TAG_LONG) || p.getLong("Signature")==0
                || p.getString("Estimate").isBlank()) return null;
        var confirm=new Request(q.menu(),CHEESE_ASSIGN,q.center(),q.first(),q.last(),q.id(),p.getLong("Signature"),CELLAR);
        return new Offer(confirm,p.getUUID("WheelOrder"),p.getString("Estimate"));
    }
    record Offer(Request confirm,UUID wheel,String estimate) {
        CellarPage receipt(CompoundTag p) {
            if (!target(confirm,p) || !wheel.equals(p.getUUID("WheelOrder")) || p.contains("Signature")
                    || !"PICKUP".equals(p.getString("Phase"))) return null;
            return current(confirm.id(),confirm.first(),p);
        }
    }
}
